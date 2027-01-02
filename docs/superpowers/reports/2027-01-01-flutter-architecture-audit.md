# Flutter 前端架构腐化审计

日期：2027-01-01。基线：`b25f27cffe92679bfe7ed23eada86f4c488de2d7`。范围：`final_assignment_front`。

**最新阶段**：FA-01–FA-04 已完成。2027-01-02 的 FA-03/FA-04 最终 195 项测试、严格分析、release Web 构建、隔离 API/浏览器检查及独立四轴复审通过，详见文末。下面保留修复前审计，源码行号与“未修复”处置均属于基线记录。

排查已完成，发现两项有反例证据的 Major 问题和两项 Minor 结构问题。主要腐化信号是身份与分页的重复权威、页面绕过已有业务边界，以及基础层承担界面副作用。当前代码能够通过静态分析和既有测试；这不能证明这些边界没有问题。

本轮采用 Lightweight，单人负责审计；未修改业务源码、常规测试、依赖或后端。后续治理方向记录在 [ADR-010](../../adr/ADR-010-flutter-application-boundaries.md)，状态为 Proposed。本轮没有实施或发布该方案。

## 依据与方法

- 读取前端 README、现有 Flutter 优化记录及 ADR-001/003/008/009。保留 Flutter/GetX、现代设计库兼容桥、路由、API/WS 契约、角色边界和现有主题。
- 扫描全部 256 个 Dart 源文件，按 import/export/part 构建依赖关系，计入条件导入分支。文件包含 65,817 行，包含空行与注释，不是逻辑代码量。
- 合并 `part/part of` 的同库文件后得到 240 个库，未发现库间导入闭环；原始文件图的六组闭环都是同库组成关系，不作为架构缺陷。
- 从 `main.dart` 静态可达 228 个文件，28 个文件仅列作未连接候选，不能直接判定为废代码。
- 查看最近 30 次涉及前端 lib 的提交。管理端申诉页被修改 8 次，用户申诉页 6 次，申诉 API 5 次；这是热点证据，不单独证明每次修改都不合理。
- 执行静态分析、既有完整测试及四个临时反例。反例使用合成身份与模拟 HTTP；F1 挂载实际 `UserAppealPage`，没有连接业务后端。

结构统计只用于定位：dashboard 包含 96 个文件、38,660 行；29 个 views/controllers 文件有 57 条直接导入 features/api 的边。文件大小和直接导入本身不自动构成违规，以下结论结合实际调用与状态所有权。

## 实质发现

### FA-01 — Major：身份规则仍由页面、表单和会话服务分别决定

**证据**：

- `lib/features/dashboard/views/user/pages/main_process/user_appeal.dart:170` 将 roles 转成字符串再按逗号拆分，并在第 172 行用 `contains('USER')` 判定。合法的数组 `['USER']` 被转成 `[USER]`，与既有 `RoleUtils` 和 `UserProfileService` 的规则不同。
- F1 用未过期的数组角色令牌及已关联司机资料挂载实际页面，观察到“加载失败: Exception: 权限不足：仅用户可访问此页面”。这证明界面误拒绝，不证明后端越权。
- `lib/features/offense/controllers/offense_form_controller.dart:45` 自己读取并判断令牌过期；第 52–54 行直接拒绝，没有调用统一续期能力。
- F2 对同一组过期 access token 和有效 refresh token，观察到表单 `false`，核心 `AuthService.ensureValidSession()` 在模拟续期成功后为 `true`。
- 管理申诉页第 85、560 行各有一份验证逻辑，第 138、608 行各有角色检查及 JWT 回退。用户申诉页仍读取本地姓名缓存和自行解析 JWT。

**影响**：中央会话规则修改后，页面继续保留旧规则；合法角色格式、可恢复会话在不同入口得到不同结果。重复角色回退还增加资料与 JWT 角色变化时的维护成本。未据此断言发生数据泄漏或服务端授权绕过。

**治理**：续期结果由 `AuthService` 决定；当前身份由 `UserProfileService` 投影；角色格式由 `RoleUtils` 解释。页面只呈现状态和调用能力。保留 rejected 与 transient failure 的区分，迁移时核实原有回退需求，避免简单增加另一层校验。

**处置**：已确认，未修复，优先处理。核验：F1/F2 已观察到预期反例失败。

### FA-02 — Major：“全量”分页存在三套终止策略，完整性被丢弃

**证据**：

- `lib/core/network/base_api_client.dart:721` 的 `requestAllPages` 默认 `maxRows=500`，第 795–797 行成功返回裁剪列表，类型没有 total/complete 状态。
- F3 模拟服务端 total=550、每页 100 条：函数请求 5 页后返回 500 条，未抛异常。
- `lib/features/api/appeal_management_controller_api.dart:130` 的 `listAllAppealsPaged` 在达到 maxPages 后直接返回列表；本人版本在第 101 行显式报错，两者上限语义不同。
- F4 模拟 5 条申诉、每页 2 条、最多 2 页：管理员版本返回 4 条，未抛异常。
- 实际调用链：`VehicleInformationControllerApi.listVehicles` → `requestAllPages` → `vehicle_list.dart:127`，页面第 131 行认为没有后续页，第 388 行使用本地长度作为总数。
- 管理申诉页第 234 行调用 `listAllAppealsPaged`，第 474 行使用 `_appeals.length` 作为总数。

**影响**：达到预算后，列表、筛选和总数继续表现为完整数据，末尾记录无法被发现。本人版本默认上限的保守报错是已披露限制，不把该保护本身算成新缺陷。

**治理**：收敛分页协议与完成条件。优先使用已有 `PageResult<T>` 承载服务端 total/page/size，按页展示；确实需要全量统计的调用必须显式说明完整性。读取预算可以保留，不能用成功的普通 List 隐藏截断，也不应通过无限增大上限解决。

**处置**：已确认，未修复，优先处理。核验：F3/F4 已观察到预期反例失败。

### FA-03 — Minor：已引入 Repository，页面仍维护另一套业务状态

**证据**：

- `lib/features/vehicle/bindings/vehicle_binding.dart:16` 注册 Repository 与 Controller；`VehicleController` 第 17、18、28、44 行管理完整列表、过滤列表、读取和过滤。
- `vehicle_list.dart:57` 同时取 Controller，第 58 行构造 API，第 63–72 行维护另一组列表、筛选、分页、错误状态；第 127 行直接读取 API，第 183 行自己过滤。
- 同一文件第 574、942 行的创建/更新又通过 Controller。这形成“页面读取与过滤、Controller 写入与列表更新”的双状态路径。
- offense/vehicle 目录中的 bindings 反向引用 dashboard/controllers；控制器仍在壳模块，而领域目录承载 Repository，业务职责并没有按目录边界收敛。

**影响**：读写成功后的刷新、错误处理和筛选需要协调页面与控制器；只移动目录或继续添加转发 Repository 无法统一状态。当前代码有刷新路径，本轮未声称已经复现写后界面陈旧。

**治理**：先把车辆或申诉作为一个完整纵向切片收敛：Controller 负责用例及列表状态，Repository/API 负责数据访问，页面保留布局和输入。再移动归属，不一次性重写 dashboard 全部页面。

**处置**：已确认结构问题，后续分批治理；核验为源码及调用链审查。

### FA-04 — Minor：网络与实时适配承担 Snackbar 和路由副作用

**证据**：

- `lib/core/network/api_client.dart:7` 依赖 UI ErrorHandler，第 721 行在重连预算耗尽时弹出错误；第 713 行在续期失败时直接导航。
- `lib/shared/utils/error_handler.dart:16` 调用 `Get.snackbar` 并选择固定颜色。
- `lib/core/realtime/business_event_listener.dart:149` 在解码事件时决定提示文案、橙色背景和展示时长。

**影响**：传输生命周期与界面生命周期耦合，基础能力难以复用；页面与连接服务可能分别决定提示位置和恢复动作。重试预算与会话保护是必要控制，应保留。

**治理**：网络层产生结构化失败，实时层解码类型化事件；由应用壳统一决定通知与导航。核心 auth/network 对 features 的直接依赖已被清除，应保留既有能力接口，不把现在没有的循环报告为残留缺陷。

**处置**：已确认结构问题，后续治理；核验为源码审查，未验证实际浏览器重复通知。

## 次级观察与反证

- ThemeController、ManagerDashboardController、UserDashboardController 都保存 `isDarkMode`，后两者还有独立主题状态和缓存键。建议统一写入与主题投影；目前 dashboard 会调用 ThemeController.updateTheme，本轮没有证明视觉回归，不把缓存投影一概判成错误。
- `test/architecture/session_boundary_test.dart` 用 AST 检查 core/auth、core/network 的直接 URI，不覆盖 core/realtime 的界面依赖，也没有约束页面的身份旁路、分页完整性或业务状态归属。既有 157 项全绿与四个反例失败共同表明这些边界缺少回归覆盖。后续增加有业务反例的约束，避免仅按路径或文件行数禁用代码。
- `core/errors/app_exception.dart` 是 re-export，`utils/services/api_client.dart` 是兼容导出，均非第二份异常或客户端实现。ADR-001 的 MaterialUiCompatibilityBridge 属于有依据的兼容边界，保留。
- 28 个未连接候选包括旧 UI 组件、认证模板和 UserRealtimeService。先检查测试、工具及平台入口，再决定清理；本轮没有删除文件。
- 历史 Flutter 优化计划的技术栈版本属于旧阶段记录；当前 README、pubspec 与 ADR-001 已明确新版本。本轮未把历史计划当成当前环境要求，也未改写历史文档。

## 治理顺序与验收

1. 收敛身份与分页完整性：将 F1–F4 转成正式回归，修复后通过；覆盖字符串/数组角色、合法续期、瞬时失败与真实拒绝、上限/服务端页大小/末页条件。
2. 收敛一个业务切片：先车辆或申诉，统一读写、筛选与错误状态；保留 API、幂等和角色契约，验证详情保存后的刷新及空/错误/加载状态。
3. 将基础层 UI 副作用移至应用壳，统一主题写入，再清理已证明未使用的模板与旧导出。

涉及会话、权限、幂等的实施需静态审查、相关反例、完整 Flutter 测试、严格分析、Web 构建及实际角色/业务联调；原生平台构建按实施触及的范围另定。按切片回退，沿用既有依赖，暂不更换 GetX 或引入大型 DI 框架。

## 实际验证与停止记录

| 检查 | 观察结果 |
|---|---|
| `flutter analyze --no-pub` | exit 0；No issues found |
| `flutter test --no-pub --reporter expanded` | exit 0；157 项全部通过 |
| F1 实际用户申诉页角色反例 | 独立执行 exit 1；观察到错误拒绝 USER 数组角色 |
| F2 表单会话反例 | 表单 false、核心 true；预期断言失败 |
| F3 通用分页反例 | total 550、返回 500、5 次请求、无异常 |
| F4 管理申诉分页反例 | 可用 5、返回 4、页 [1,2]、无异常 |
| 源码图与历史 | 全量源文件扫描；同库关系已排除；热点调用链人工核实 |

临时探针位于 `.dart_tool/flutter-architecture-audit/`，不进入常规测试目录。首次探针编译时使用了对 void 的 await；随后 F1 缺少 dashboard 夹具导致 Obx 报错。修正夹具后仅重跑 F1，得到权限误判的有效证据。F2–F4 原测试已有效执行，其测试体未改变，未重复执行。没有把夹具错误计作产品问题。

本地证据：`artifacts/flutter-architecture-20270101/structure-facts.json`、`recent-history.txt`、`verified-probe-results.log`、`audit_probe_test.dart`、`verification-summary.json`。反例日志明确区分两次执行，并非声称四项在一次最终执行中完成。

**完成工作**：源码/依赖/历史审计、四项反例验证、风险与分批治理建议、Proposed ADR。

**验证证据**：如上；最终 256 个源码文件与审计哈希一致，业务源码未变化。

**剩余缺口**：已确认问题尚未修复；本轮未运行 Web 构建、实际后端/浏览器联调或原生构建，因为交付范围是审计，没有产品实现变更。未验证全应用的所有运行路径。

**停止原因：Completed（审计）**。这不表示架构问题已经解决；没有正在等待的监控、提交、推送或部署。

**最佳下一步**：先实施 FA-01/FA-02 的统一身份与分页边界，将 F1–F4 纳入正式回归后按最终源码完成上述验收。

## FA-01/FA-02 实施与最终验收

本阶段由用户明确授权本地实现与验证，采用高风险 Lightweight：单一实现负责人加独立只读静态审查。目标是统一会话和当前身份判断、禁止成功列表隐藏分页截断，并将 F1–F4 纳入常规测试。保留 Flutter/GetX、路由、HTTP/WS 字段、本人司机关联、角色和幂等契约；FA-03/FA-04 继续留在后续阶段。修复前发现属于 `code-drifted`，上方审计是历史基线，不再代表当前处置。

- **身份**：`AuthService.requireValidSession` 统一可用会话及失效分类，使用会话代际避免旧检查拒绝新登录；JWT 角色解释复用 `RoleUtils`。用户和管理员申诉页复用 `PageAuthMixin`、`UserProfileService`，移除页面的 JWT/姓名缓存/角色回退判断。违法表单使用同一续期能力；瞬时失败保留令牌并提示重试，明确拒绝后清除会话。用户申诉页只接受已关联司机资料，不在打开页面时创建身份。
- **分页**：两种申诉全量读取复用 `requestAllPages`，管理端使用已有 `/api/appeals/page`。可靠 total、服务端页大小和页号保留到完成判断；达到预算但不能证明完整、空页与 total 矛盾、页号倒退时抛出 `INCOMPLETE_PAGINATION`。真实 total 证明恰好达到上限时允许返回完整列表；未知 total 使用保守末页条件。Spring 本人 `/my` 的 total 仅表示当前页长度，该适配入口明确不将其当全局 total。
- **正式回归**：`test/architecture/identity_pagination_regression_test.dart` 覆盖 F1 字符串/数组 USER 角色的实际页面、F2 表单合法续期、F3 total=550 超出 500 行预算、F4 申诉页数预算耗尽；另覆盖瞬时失败/真实拒绝、重试恢复、会话代际和重复服务端页。分页 API 测试覆盖服务端缩小页大小、本人完整 55/105 条与恰好达到预算。
- **调用方与审查修正**：核对七个全量分页入口、页面/Repository/Controller/首页计数和共享身份调用方。独立初审发现 1 项 Major：罚款、扣分、车辆及两类日志共 11 处按钮入口在 `try` 外执行会话检查。全部移入已有错误处理，保留失败不写入和 loading 的 `finally`。实际罚款编辑表单的 503 反例先抛出未处理网络异常，修复后提示续期失败、无写请求且保留 refresh token。高风险与范围重新评估后仍由单一负责人完成，不需要多实现负责人协调。

| 最终检查 | 实际观察 |
|---|---|
| 完整 `flutter test --no-pub --reporter expanded` | exit 0；172 项全部通过，包含 F1–F4 和真实表单按钮回归 |
| `flutter analyze --no-pub --fatal-infos --fatal-warnings` | exit 0；No issues found，未放宽警告或提示检查 |
| `flutter build web --no-pub --release`，带隔离 API/WS 地址和任务预览 base-href | exit 0；Wasm dry run succeeded；Built build/web |
| 构建与实际预览 | 两份 main.dart.js 的 SHA-256 相等：`486e076740ef439da2e337d14058128ca82d4c467a9c1f3f378a7138d1b623e7` |
| 隔离 Cloud HTTP | 本人 55 条、另一用户 0 条；管理员两页 50+5、total=55；返回的角色数组及司机关联有效 |
| 内置浏览器，操作与观察归属主代理 | 恢复原有合成驾驶员会话；首页 1/53/0；申诉页显示 55 条。搜索 `Cloud QA appeal 0` 得到最旧编号 356 的一条记录，清除搜索后恢复 55 条；临时页已关闭，未覆盖 viewport |
| 静态复审及源码冻结 | 独立复审已确认初审 11 处调用点闭合；18 个产品/测试路径的最终 SHA-256 全部匹配；Spec、Standards、Implementation Quality、Verification & Evidence 均 PASS |

本地原始证据在 `artifacts/flutter-architecture-20270101/`：`verified-probe-results.log` 保留修复前 F1–F4；`caller-refresh-red.log`、`caller-refresh-green.log` 保留调用方反例；`implementation-final-tests.log`、`implementation-final-analysis.log`、`implementation-final-web-build.log` 为最终必需检查；`implementation-live-facts.json`、`implementation-browser-facts.json`、`implementation-source-manifest.json` 记录联调和字节范围。独立审查者拥有 `independent-final-review.md` 的四轴判定，不把主代理的浏览器操作归给审查者。

**完成工作**：FA-01/FA-02、F1–F4 正式回归、受影响调用方修正、ADR-010 的本阶段决策及最终产品验收。

**验证证据**：如上；检查均针对当前最终产品/测试源码。第一次新增按钮夹具的控件/输入问题，以及补丁缺少导入和测试初始化警告，已定位并修正，不计作最终通过结果；沙箱进程与遥测写权限问题通过获准执行检查解决。

**剩余缺口**：本范围必需验证缺口无。未执行原生构建或重验所有后端/WS 重连，属于本轮 Flutter Web 范围之外；Go 本人 `/my` 忽略 page/size 并返回完整裸数组的既有协议限制继续保留，保守预算可能报不完整。本阶段不声称所有应用运行路径或 FA-03/FA-04 已解决。

**停止原因：Completed（FA-01/FA-02 本地实施与验收）**。独立四轴报告由审查者完成；无提交、推送、部署或原始业务数据库修改。

**最佳下一步**：审阅本地差异和实施报告；后续阶段按新的明确指令执行。当前没有待监控事项，不重复运行最终源码已通过的检查。

## FA-03/FA-04 实施与最终验收（2027-01-02）

本阶段由用户明确授权本地实现与验证，采用高风险 Lightweight：一个实现负责人加独立只读静态审查。目标是收敛车辆完整切片的业务状态，将背景连接/业务事件的界面副作用交由应用壳，并统一 dashboard 的主题写入。保留 Flutter/GetX、设计库兼容桥、HTTP/WS 字段、路由、角色与本人司机边界、幂等及既有有限重试控制；其他业务切片整体重写和未证明无用的模板删除不纳入本轮。修复前发现属于 `code-drifted`，此前仅授权 FA-01/FA-02 的阶段限制已被本次用户指令扩展。

- **车辆状态**：features/vehicle 的 VehicleController 负责完整列表、筛选、CRUD、错误与 loading；Repository/API 负责访问，VehicleList 只持有输入、权限初始化及布局。车辆和违法控制器归属领域目录，旧 dashboard 路径保留同一类的兼容导出。创建、修改和删除更新同一列表并保留筛选。账号代际、读取版本及当前操作 loading 隔离旧响应，未知快照上的命令成功只补一次完整读取，读取失败不重试成功命令；未完整加载时总数显示“待确认”。
- **应用事件**：ApiClient 输出 RealtimeConnectionFailure；BusinessEventListener 输出类型化 AsyncOperationFailure；ApplicationEventCoordinator 负责通知和调用已有 AuthService 的失效会话恢复。网络/实时适配不导入通知、导航或主题组件。订阅关闭和旧账号事件隔离保留。普通连接和认证恢复共用初次连接后的五次重试，耗尽通知每轮一次；手动关闭重置新生命周期预算，内部重连关闭保留预算。
- **主题与页面稳定性**：ThemeController 负责主题模式和持久化，两类 dashboard 投影模式并保留展示风格。实际浏览器发现无匹配筛选会使共享页面移除 RefreshIndicator，从而重建搜索框并丢失焦点。正式实际页面反例确认 expected true/actual false 后，保持刷新包装器挂载，并在 notificationPredicate 保留加载/错误时禁止刷新及仅垂直滚动的控制。最终无匹配输入完整保留且搜索框保持焦点。
- **审查修正**：原独立初审确认并修正旧账号 CRUD/读取影响新账号状态、权限初始化重试不可恢复、未知快照上的成功创建显示局部列表，以及认证握手错误绕过重试预算。新生命周期继承耗尽预算的独立 Major 发现经专门反例确认并闭合。新增焦点问题是范围内 Minor；单一实现负责人足以表达修复与复验，未扩大公开契约或协调范围。

| 最终检查 | 实际观察 |
|---|---|
| 完整 `flutter test --no-pub --reporter expanded` | exit 0；195 项全部通过，包含身份/分页回归、车辆切片和共享页面检查 |
| 实时连接专项 | exit 0；六个用例逐项列名通过，包括瞬时失败、真实拒绝、一次耗尽通知、旧账号事件、认证握手预算和手动关闭后的新生命周期 |
| `flutter analyze --no-pub --fatal-infos --fatal-warnings` | exit 0；No issues found；未放宽检查 |
| `flutter build web --no-pub --release` | exit 0；55.4 秒，Wasm dry run succeeded；最终使用隔离 API/WS 地址及任务 base-href |
| 构建与实际预览 | main.dart.js 的构建与 HTTP 提供内容 SHA-256 相等：`d82fcd9886cc083d40632ebc80e99827dc51f1ec2be68929b97e507e6ece8ecf` |
| 最终隔离 Cloud HTTP，只读核验 | 车辆109保存 `FA0304 Browser Verified`；其他用户详情403；本人申诉55/其他0。最终 `/api/vehicles` 返回1条，与最终浏览器重载相符 |
| 实际浏览器，主代理操作 | 合成管理员登录；初始两车筛选F0341得到一车，实际编辑保存后筛选保留且行立即更新，清除恢复两车。最终新构建重载显示当前后端的一车与保存名称；完整输入NO-MATCH-FA0304得到0条，搜索保持焦点，清除恢复一车。浅/暗色主题及390×844窄屏通过，document宽/scrollWidth均390；恢复viewport并关闭临时tab |
| 既有隔离业务/WS观察 | 本阶段先前的实际工作流HTTP200、owner事件1/other0，保留在 fa03-04-live-facts.json；是历史观察，不声称本次最终浏览器重做该命令 |
| 最终静态检查 | diff --check exit0；最终21个产品/测试路径的manifest哈希均匹配；独立审查者 `/root/fa03_04_final_review` 的 Spec、Standards、Implementation Quality、Verification & Evidence 全部 PASS |

证据在 `artifacts/flutter-architecture-20270101/`。最终使用 `fa03-04-final-v2-tests.log`、`fa03-04-final-v2-analysis.log`、`fa03-04-final-v2-build.log`、`fa03-04-final-realtime-named.log`、`fa03-04-final-v2-source-manifest.json`、`fa03-04-final-api-facts.json` 和 `fa03-04-final-browser-facts.json`。焦点验证用 `fa03-empty-focus-fixture-red.log` 和 `fa03-empty-focus-green.log`；第一次焦点夹具缺少自动补全且窗口不足，其异常不作为该产品反例。原19-vs-6认证预算、7-vs-8新生命周期和车辆初审反例保留，旧193/194项验收是后续源码修正前的历史状态。

本次恢复的隔离 QA 环境曾因同时启动六个服务而使交通服务数据库握手超时退出，浏览器首页出现500。完整错误已定位；核实并停止本轮进程后改为逐个启动，交通端口就绪，最终浏览器和只读API成功。此为执行环境故障，未修改后端产品源码或原始业务数据库。首轮新构建复验后的后端车辆数从先前两条变为一条，分别保留原始观察和最终只读结果，不把两份时间点混为同一次验收。

**完成工作**：FA-03/FA-04 本地实现、正式业务/实时/焦点回归、主题投影、ADR-010 与最终报告。

**验证证据**：如上，最终产品修正后重跑完整测试、严格分析和Web构建；实时专项源码随后未改变；当前浏览器使用与构建相同的字节。

独立审查者的返回判定记录在 `fa03-04-final-independent-review.md`，主代理保存并明确归属，不改写原审查者的旧PENDING报告。最终产品源码在检查后未变化，文档收尾不重复运行已通过的产品检查。临时浏览器已关闭，viewport已恢复；仅停止本轮身份已核实的六个QA服务、预览及四个原先停止的隔离容器，源码和合成数据保留，没有待监控任务。

**剩余缺口**：本范围必需验证缺口无。原生平台构建、所有后端和全部应用运行路径未执行，属于本轮Flutter Web边界之外；没有新增依赖或原生平台实现改动。背景事件仍是既有 best-effort 交付；Go本人裸数组分页协议限制沿用前阶段披露。未证明无用的模板保持原状。

**停止原因：Completed（FA-03/FA-04 本地实施与验收）**。必需检查均通过；无提交、推送、部署或原始业务数据库修改。

**最佳下一步**：审阅本地最终差异或按新的明确指令进入提交阶段。当前无未完成的必需步骤或待监控事项。

工件统计（完整文件行数，含空行；不计SDK、缓存和编译产物）：产品21文件/5310行；治理4文件/649行（本报告、ADR、索引、CHECKPOINT）；本次最终复验的脚本、日志和证据22文件/1223行。历史阶段未改的证据不重复计入本次复验成本。

## 提交、推送与 CI（2027-01-02）

用户在本地验收完成后明确授权提交、正常推送并通过CI。本交付阶段采用Lightweight，由一个负责人执行；产品源码和独立审查结论保持不变，复用最终21路径manifest与195项测试、严格分析、release Web构建及浏览器/API验收，不重复检查未改变的产品字节。

交付包含本阶段21个产品/测试路径及ADR-010、ADR索引和本报告，共24个路径。CHECKPOINT、忽略的本地QA/凭据证据、既有Go改动及其他无关文件留在本地。远端main当前为b25f27cffe92679bfe7ed23eada86f4c488de2d7，本地已存在依赖的FA-01/FA-02提交b1f0d5fc72e606eae3ea9bea188fb0e9709a953f；此次正常推送将同时发布该依赖提交和新的FA-03/FA-04提交。无force-push、部署或原始业务数据变更。

必需的发布验收是：提交内容与24路径范围相符，正常推送后远端main等于本地提交，GitHub Actions对应新提交SHA的8项工作全部通过。当前CI结果尚未观察；最终实际提交与CI记录保存在本地发布证据，不将计划中的成功作为结果。
