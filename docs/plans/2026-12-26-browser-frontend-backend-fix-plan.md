# 统一代码更新与架构重构方案

日期：2026-12-26。范围：Flutter + Spring Boot 主线，补查 React。基线：`3efb3c76`。

状态：用户已授权按统一方案实施，当前为 Running。F01–F11 为功能问题；R01–R08 为架构风险。统一方案见第 10 节，历史审查状态见第 11 节，当前实施记录见第 12 节。

采用 LoopPilot Lightweight：单人负责浏览器复现、接口对照和计划；认证问题需要深入验证，但当前没有多实现者协调需求。本文件是用户要求的计划交付物，不替代其他历史任务的状态。

## 1. 已观察的基线

- Codex 内置浏览器访问原 Flutter 入口时连接被拒绝；当时前后端没有运行。这属于环境状态，不能据此判定产品代码有缺陷。
- 重建当前 Flutter 源码后，内置浏览器正常显示登录页；管理员登录进入工作台，驾驶员列表显示独立测试数据库中的两条测试档案。
- React 管理员登录、首页、驾驶员列表、账号列表、驾驶员新增表单和账号新增表单均已通过内置浏览器检查。空登录表单显示“请输入邮箱或用户名”。未提交业务新增/删除操作。
- Spring 当前源码离线打包成功；`/actuator/health` 返回 HTTP 200。使用独立 Docker MySQL/Redis 和 `codex_browser_audit` 数据库，未连接原有 3306 业务库。
- React 类型检查通过；现有认证测试 3 个文件、13 个用例通过。
- Flutter 现有登录主题和会话恢复测试共 11 个用例通过；release Web 构建成功。

这些通过项说明现有主路径可运行，不表示下述边界缺陷已经修复。

## 2. 问题、证据与影响

### F01：Flutter 改变了密码内容（P1 / Major，已复现）

`final_assignment_front/lib/features/login_screen/login.dart:385` 在提交前执行 `_passwordController.text.trim()`，注册确认也在第 395 行裁剪。Spring 的 `AuthWsService.java:269` 原样编码注册密码，第 458 行按原始密码校验。

独立测试账户以带首尾空格的密码注册得到 HTTP 201；用原始密码登录得到 HTTP 200，用裁剪后的密码登录得到 HTTP 401。内置浏览器输入原始密码后，Flutter 仍停留在登录页；对应运行日志在 `spring-server.log:985` 记录失败。

影响：合法密码在 Flutter 上无法使用；注册表单显示的密码和实际提交密码也可能不同。这里应保留密码原文，用户名的裁剪可继续保留。

### F02：公开注册与登录校验策略不一致（P1 / Major，已复现）

Spring `AuthWsService.RegisterRequest`（`AuthWsService.java:666`）仅对用户名和密码加 `@NotBlank`，服务内 `validateRegisterRequest`（第 447 行）同样只检查非空。

公开接口接受单字符密码：注册 HTTP 201，登录 HTTP 200，角色为 `USER`。同一账户在 Flutter 登录时被“密码至少 5 位”拦截，截图见下方。Flutter `core/validation/credentials.dart:3` 把最低 5 位共用于登录、注册和重置；React `LoginPage.tsx:16` 的注册最低也是 5 位，但登录只检查非空。管理员创建/编辑密码则已有 8–100 位规则。

影响：公开接口能够创建前端无法登录的账户，且可以绕过前端的新密码约束。文档与代码存在 `ambiguous-conflict`：公开注册的最低长度并没有统一到后端；管理员与公开注册的规则也不同。

![Spring 接受的账户被 Flutter 拦截](../../artifacts/browser-audit-20261225/flutter-short-password.jpg)

### F03：React 驾驶员表单把兼容别名展示成两个独立字段（P2 / Minor，界面与代码已确认）

内置浏览器的新增表单同时展示“准驾车型”和“准驾车辆类型”。`src/config/entities.ts:33` 同时把 `licenseType`、`allowedVehicleType` 列为编辑字段。

Spring `DriverCreateRequest.java:64` 仅保存一个 `licenseType`：有 `licenseType` 时优先使用，只有它为空时才采用 `allowedVehicleType`。因此这不是两个独立的存储字段；两个值不同时后者不会被保存。本轮没有提交这个表单，所以不声称已完成写入后回读复现。

影响：用户可能认为两项都会保存。应收敛界面字段，保留后端兼容旧请求的别名行为。

## 3. 分阶段修改计划

### 阶段 A：先修复 F01，保持原始密码

修改范围：Flutter `login.dart`、`core/validation/credentials.dart` 及相关测试。

1. 登录、注册和确认密码使用原始字符串；只对账号标识执行规范化。
2. 拆分登录与新密码验证。登录不应用新密码最低长度政策；密码为空或全空白仍有明确提示。注册与密码确认按同一原始值验证。
3. 保留已存在的会话恢复、角色跳转、主题和 GetX 路由行为，遵循 ADR-001；不更换 UI 库或认证架构。
4. 先添加能重现失败的回归用例，再修改代码并验证通过。

验收：带首尾空格的合法密码可在 Flutter 与 React 登录；错误的裁剪版本继续被服务端拒绝；注册密码与确认密码逐字符一致；正常管理员登录不回归。

### 阶段 B：修复 F02，确定并统一新密码政策

修改范围：Spring `AuthWsService` 的注册 DTO/服务验证，必要的公共验证组件；Flutter credentials；React LoginPage；三端相关测试。

建议把新注册密码统一为现有管理端的 **8–100 字符**；这是本计划的建议，尚未生效。如果产品明确需要继续公开注册 5 位，则后端至少必须执行同样的规则，并在各入口明确区分。实施时先在设计记录中选定规则，避免仅修改某一前端。

1. 在服务端落实最低/最高长度与非空约束，返回稳定的 HTTP 400 和可读的字段错误；验证密码编码器对字符数及 UTF-8 字节边界的实际限制。
2. 让 Flutter 和 React 的注册提示与服务端一致。复用各工程现有验证组件，不引入跨语言运行时依赖。
3. 历史账户登录只执行登录必要校验，不因新注册规则被锁在前端之外。不得修改已存在的密码哈希。
4. 不改变公开注册固定授予 `USER`、幂等重放、重复账号 409 或登录限流行为。
5. 覆盖最低长度前后、最高长度前后、全空白、含首尾空格、Unicode、重复账号与相同幂等键重放。服务端拒绝非法注册时不应留下用户、角色关联或成功历史记录。

验收：直接调用 API 无法绕过新密码规则；双前端注册提示一致；历史短密码账户仍能经正常登录路径认证；400/401/409/429/503 保持各自含义。

### 阶段 C：修复 F03，收敛驾驶员表单

修改范围：React `config/entities.ts`、必要的字段映射与 `driverEnums.test.tsx` / 表单测试；Spring 仅增加兼容契约测试，优先不改生产实现。

1. 新增/编辑只展示“准驾车型”，请求使用 `licenseType`。
2. 读取旧数据时如确有需要，在一个映射位置处理兼容值；保留服务端接受旧 `allowedVehicleType` 请求的能力。
3. 用独立测试数据库完成“创建 → 回读 → 编辑 → 再回读”，验证只存在一个可编辑值，且旧请求仍兼容。

验收：表单没有两个代表同一字段的输入；保存和回读一致；驾驶员日期、状态枚举、联系信息及既有必填校验不受影响。

## 4. 修复后的验证顺序

1. 先跑新增的针对性失败用例；每个修复完成后在最终代码上验证通过。
2. Flutter：完整测试、严格 analyze、release Web build；React：类型检查、相关回归测试与 build。
3. Spring：认证/注册/DTO/幂等相关测试，以及任务独立 MySQL/Redis 下的集成测试；认证边界改动后再跑完整 Spring suite。
4. 用 Codex 内置浏览器检查双前端正常与错误登录、带空格密码、历史短密码、注册校验、角色跳转和驾驶员保存回读。完成桌面与窄屏检查。
5. 对认证改动执行独立静态审查，覆盖权限、密码处理、限流、数据事务和四个审查轴；根据实现范围决定是否委派只读审查。

以上为未来验收要求，不是本轮已执行的修复验证。

## 5. 证据与限制

证据目录：`artifacts/browser-audit-20261225/`。目录名沿用本会话工作标识，实际检查日期为 2026-12-26。

- `auth-probes.json`：五次接口对照结果，未保存访问令牌或 refresh token。
- `spring-server.log`：浏览器对应认证请求、成功与失败日志。
- `flutter-short-password.jpg`、`flutter-driver-list.jpg`：实际内置浏览器截图。
- `react-auth-tests.log`、`react-typecheck.log`、`flutter-auth-tests.log`、`spring-package.log`：实际基线检查结果。
- `start-spring.ps1`、`serve-flutter.cjs`、`seed-audit.sql`：本次检查环境的辅助文件，均非产品修复。

检查结束后，已核实并停止本次 Flutter、React、Spring 进程；两个专用容器均正常停止（退出码 0）。测试卷、示例账户、截图和日志保留，便于实施阶段继续复现。

浏览器曾出现运行中断和控件树读取超时，随后通过原生可访问性接口及 Flutter 的“Enable accessibility”恢复，已完成上述实际交互。不能把工具中断认定为产品缺陷。

没有验证 AI/RAG 的模型答案、Elasticsearch 检索、Kafka 消息、真实缴费、申诉审批、原生产数据、大规模分页或全部角色组合。ES/Kafka/模型服务没有在本轮启动；相关日志中的连接失败不能作为这些链路的代码缺陷结论。Spring 与 Flutter/React 完整测试套件也没有在本轮全部运行；本轮只执行列出的检查。

## 6. 首轮交付状态（续查前快照）

- 已完成工作：指定范围的浏览器检查、两项认证问题复现、一项表单语义问题定位及本修改计划。
- 实际验证证据：上述浏览器页面、HTTP 201/200/401 对照、类型检查、13 个 React 测试、11 个 Flutter 测试及两项构建。
- 剩余缺口：产品修复尚未执行；F03 尚需写入回读复现；未覆盖链路见上一节。
- 停止原因：Completed（本轮“检查并制定计划”交付完成，停止在实施之前）。
- 最佳下一步：按 A → B → C 实施，先保留原始密码并拆分登录/注册校验，再落实选定的新密码政策。

## 7. 非主业务流程续查：AI/RAG、缴费、申诉与反馈

用户要求继续发掘这些流程中的问题。本节补充首轮未覆盖的实际链路，当前交付状态以第 9 节为准。范围仍为 Flutter + Spring Boot 主线，补查 React；沿用 Lightweight，由单人完成排查与计划。支付数据与申诉均为独立测试库中的虚构记录。

续查启用了同一 Docker 项目下的 MySQL、Redis、Elasticsearch 和 Redpanda，实际连接本地 Ollama。没有使用 mock 模型作为真实推理证据，也没有连接原有业务数据库。

### 7.1 业务检查矩阵

| 流程 | 实际检查 | 结果 |
|---|---|---|
| 模拟缴费 | 创建成功流水 → 罚款结清 → 将流水更新为全额退款 → 回读流水、罚款与数据库 | 流水已退款，罚款仍为已支付，见 F04 |
| 申诉列表 | 21 条违法记录，仅第 21 条关联一条申诉 → 对照接口、React 和 Flutter | 接口及 Flutter 可见，React 列表为空，见 F05 |
| 申诉处理 | Flutter 开始审核 → 填写驳回原因 → 确认 → 数据库/日志对照；随后刷新读取并经 API 驳回 | 初次被旧状态拒绝；刷新后成功，但立即回读仍旧，见 F08 |
| 申诉幂等 | 成功驳回后同键同原因重放；同键换原因 | 分别为 HTTP 208、409，已观察通过 |
| RAG 录入 | 同键同内容提交两次 → 任务执行 → ES 向量数量 → 界面试检索 | 创建两份同内容资料与两条向量，见 F06 |
| RAG 上传 | 虚构 TXT、CSV 文件解析、切片、创建任务 | 两次 HTTP 201，各产生一条切片/任务 |
| RAG 权限 | ROLE 资料按 USER、ADMIN 预检；普通用户访问管理总览 | USER 预检无结果，ADMIN 可见，普通用户管理访问为 403 |
| 反馈 | 同键同用户提交不同内容 | 第二次返回 200 和原始内容，见 F07 |
| Kafka | 支付提交成功 → 发布事件 → 读取实际死信错误头 | UUID 键发生参数转换失败，见 F09 |
| AI 工具链 | 界面调用 query_rag_status；真实模型请求；相同工具历史使用字符串/对象参数对照 | 工具读取可用，后续模型请求存在协议错误，见 F10 |
| AI 错误语义 | 提交空 message | 错误信息正确说明缺参数，但 reason 被写成模型不可用，见 F11 |

### F04：退款更新未同步罚款余额（P1 / Major，接口、界面和数据库已复现）

支付流水 1 对应罚款 `90100001`：创建 100 元成功流水后，罚款为 `Paid / paidAmount=100 / unpaidAmount=0`；经 `PUT /api/payments/1` 更新为 `Refunded / refundAmount=100`，接口返回 200，数据库也已更新流水，但罚款三项仍保持原值。React 的罚款和流水页面显示同样的不一致。

`PaymentRecordService.java:103`、`:122` 的创建路径调用 `reconcileFinePayment`，但第 133、148 行的两个更新路径没有调用；删除路径也没有同步汇总。更新或删除一条支付记录后，关联罚款可能继续被当成已经结清。

证据：`business-results.json`、`database-results.txt`、`react-fine-stale.jpg`。另外观察到 `Success + refundAmount=60` 仍按原支付额汇总；部分退款的净额政策须确认，不能把这项尚未确认的业务口径与已证实的全额退款更新缺陷混为一谈。

### F05：React 申诉审核遗漏第 21 条违法的申诉（P1 / Major，双前端对照已复现）

`useAppealManagement.ts:13` 默认只取 20 条违法，`:95` 执行 `.slice(0, offenseLimit)` 后逐条拉取申诉。即使 `listEntities` 已翻页获得全部违法，后续仍被截断。

本次 21 条违法中，申诉 1 关联 `90100021`，不在前 20 条之内。`/api/appeals` 返回这条申诉，Flutter 审核列表显示它，React 显示“暂无记录”。这会直接遗漏审核待办。

证据：`business-summary.json`、`react-appeal-missing.jpg`。React 还允许对 `Unprocessed` 直接执行 APPROVE/REJECT，却没有 START_REVIEW 步骤；后端状态机要求先进入审核中。此动作编排差异需在修复中补充针对性验证。

### F06：RAG 手工录入忽略幂等键（P1 / Major，持久化与检索已复现）

React `api/rag.ts:322` 发送 `Idempotency-Key`，但 Spring `RagManagementController.java:390` 不接收该头，`:399`、`:400` 每次生成新的来源 ID 和版本。

同键、同内容的两次请求均返回 HTTP 201，生成 `doc_1dcef81f9f040424d93f0b50fd8c145b` 和 `doc_70bcd6def7f7e9459a242f42a496cb48`，内容 hash 相同。数据库中为两份 READY 资料、两条成功向量任务，ES 中为两条向量，界面试检索重复返回两份内容。

影响：网络重试可能重复录入资料、增加任务和索引成本，并让检索证据重复。不能通过要求用户手工填来源编号来替代服务端幂等。

### F07：反馈同键换内容被静默当成成功重放（P2 / Major，接口已复现）

第一次提交反馈返回 201；同一用户、同一键提交另一份内容时返回 200，响应内容仍是第一份。`ConsultationFeedbackService.java:89` 提前按键返回，`:172` 的 replay 仅比较用户名，不比较请求内容。

影响：调用方无法知道新内容被丢弃，违背项目“同键异内容返回 409”的幂等契约。证据在 `business-summary.json` 的 feedbackFirst/feedbackRetry。

### F08：申诉提交后的缓存清理被再次延后（P1 / Major，业务与依赖行为均已复现）

Flutter 成功开始审核后，数据库为 `Under_Review`，但两次后续 REJECT 被日志记录为从 `UNPROCESSED` 转移而拒绝。之后读取到新状态并再次提交，驳回成功，数据库为 `Rejected`；紧接着 `GET /api/appeals/1` 却仍返回 `Under_Review`。

根因链：`RedisConfig.java:90` 使用 `transactionAware()`；`AppealCachePolicy.java:38` 又把 `cacheService.evictAll` 包在 after-commit 中。`AppealRecordCacheService` 的 `cache.clear()` 在事务同步仍活跃时再次注册提交后回调，错过当前回调执行批次，旧缓存没有被清理。

使用应用包内实际 Spring 7.0.12 依赖运行 `CacheAfterCommitRepro.java`：提交后仍读到 `Unprocessed`，回调从 1 增为 2，断言按预期失败。这是缺陷反例，不是修复通过证据。

影响：审核按钮、查询和服务端工作流决策可能使用旧状态。`WorkflowController.java:134` 当前还通过可缓存的 `getAppealById` 来作状态机决策，进一步放大影响。

证据：`cache-after-commit.log`、`workflow-results.json`、`workflow-final-database.txt`、`flutter-reject-stuck.jpg`。

### F09：Kafka 字符串键与监听器参数类型不匹配（P1 / Major，真实死信已验证）

`KafkaConfig` 配置 `StringDeserializer`，而 `PaymentRecordKafkaListener` 的 RECEIVED_KEY 参数要求 `byte[]`。本次两个创建事件和一个更新事件都进入 DLT。

实际死信头为 `ConversionFailedException`：无法将 UUID 字符串转换为 `@Header byte`，根因是 `NumberFormatException`。错误发生在进入业务监听方法之前，因此业务中的幂等判断没有机会执行。

证据：`payment-dlt.json` 的完整错误头和堆栈、`spring.log:18742` 等行。其他多处业务监听器存在同样的参数模式，目前仅静态确认，实施时必须补查它们的真实绑定与消费行为。

### F10：AI 工具历史未适配 Ollama 参数格式（P1 / Major，真实模型对照已复现）

应用实际 AI 请求在工具执行后出现 Ollama HTTP 400，并退化为不可用/缺少可靠来源提示。模型本身可访问，普通请求与原生工具请求均返回 200。

`AgentRuntime.java:192` 为共享工具历史把 arguments 序列化成 JSON 字符串；`OllamaAiProvider.java:136` 原样转发这些 messages，没有按 Ollama 的对象参数格式适配。

最小对照：同一工具历史使用 arguments=`"{}"` 时返回 400，错误为 `Value looks like object, but can't find closing '}' symbol`；使用 arguments=`{}` 时返回 200。这是提供者协议适配问题，不能归咎于 Ollama 服务没有启动。

证据：`ollama-history-results.json`、`ollama-results.json`、`spring.log:18746`、`react-ai-rag.jpg`。对照请求的 200 仅用于验证协议，模型生成内容不作为答案质量证明。

### F11：AI 输入错误被标成模型不可用（P2 / Minor，实际 SSE 已复现）

空 message 的响应说明 `message is required`，但 payload 同时包含 `reason=model_unavailable` 与 `isFallback=true`。`AiChatService.java:44` 使用通用错误工厂，`ChatStreamEvent.java:56` 固定写这两项。

影响：调用方无法可靠区分输入错误和推理服务故障，重试与故障统计会受到误导。证据见 `business-summary.json` 的 aiEmpty。无需仅为修正分类而改变整个 SSE HTTP 状态契约。

## 8. 续查对应的代码修改阶段

| 阶段 | 修改边界 | 主要验收 |
|---|---|---|
| D / F04 | PaymentRecordService 的创建、更新、删除及罚款汇总/缓存边界 | 全额退款后余额正确；变更关联罚款时旧、新罚款均正确；失败回滚；接口、库与双前端一致 |
| E / F08 | AppealCachePolicy、缓存执行边界、WorkflowController 的权威状态读取 | 提交后失效只由一层负责；回滚不错误发布；立即回读新状态；ES 延迟不会阻塞正确审批 |
| F / F09 | Kafka 配置与实际监听器参数契约 | UUID String 键正常绑定；成功事件不误入 DLT；同键重放不重复写；真实格式错误仍进入死信 |
| G / F05 | useAppealManagement、React 审核动作编排 | 第 21 条、超过 50 条及跨页申诉可见；先审核再批准/驳回；错误可重试且不显示为无数据 |
| H / F06 | RAG 管理写入入口及现有幂等账本 | 同键同内容只产生一份资料/任务/索引；异内容 409；解析或索引失败不标成功；保留 ACL |
| I / F07 | ConsultationFeedbackService 的重放判断 | 同键同内容返回原记录；同键异内容 409；跨用户复用键不泄露内容；并发只有一次创建 |
| J / F10 | OllamaAiProvider 的消息适配边界 | 工具参数为合法对象；OpenAI 的既有字符串协议保持兼容；两轮工具调用可完成；保留权限和引用规则 |
| K / F11 | ChatStreamEvent 错误分类与其调用者 | 输入、会话权限、限流、模型故障分类准确；前端错误/完成/取消各执行一次 |

优先实施 **E → F → D → J**，解除状态、消息和 AI 工具链的阻塞；再实施 G/H/I/K，之后处理首轮 A/B/C。阶段 D 的退款净额口径应先明确，再处理部分退款；不能只为让用例通过而自行更改业务政策。

每个阶段先保留可失败的反例，再修改产品代码。对于事务、幂等和消息边界，在独立 MySQL/Redis/Kafka/ES 环境中验证回滚、并发与重放，并在最终代码上进行静态审查。当前只是计划，以上验收尚未在修复代码上执行。

缓存修复要协调 `AfterCommitExecutor` 与事务感知缓存的职责，保留非事务缓存配置的行为；不要通过关闭全局缓存事务支持来规避缺陷。工作流决策应从事务内的数据库权威状态读取，并保留条件更新/并发冲突语义。

AI 修复应在 Ollama 适配器中转换提供者特定格式，保留共享 Agent 工具模型与 OpenAI 兼容请求。不得用关闭引用校验、权限校验或直接改成假回答来掩盖协议失败。

## 9. 续查证据、限制与交付快照

证据目录：`artifacts/browser-audit-20261225/extended/`。

- 接口与数据库：`business-results.json`、`business-summary.json`、`database-results.txt`、`workflow-results.json`、`workflow-final-database.txt`。
- 模型、索引与上传：`followup-results.json`、`ollama-results.json`、`ollama-history-results.json`、`upload-results.json`。
- 根因反例：`CacheAfterCommitRepro.java`、`cache-after-commit.log`、`payment-dlt.json`。
- 浏览器：`react-appeal-missing.jpg`、`react-fine-stale.jpg`、`react-ai-rag.jpg`、`flutter-reject-stuck.jpg`。
- 现有测试基线：React AI 生命周期 8 个用例通过；Spring Kafka 配置/支付治理 6 个用例通过。它们未覆盖本次的实际 Kafka 参数绑定和提交后缓存反例，不能当成这些缺陷已解决。

续查结束后，已停止本次 Spring、Flutter、React 进程及四个专用容器；保留测试卷、案例数据和证据文件。既有 Ollama 服务未改动。

没有运行完整 Spring/Flutter/React 测试套件，没有实施产品修复。真实支付通道、复杂 PDF/Excel 文档、备份恢复、消息进度全部角色组合和模型答案质量的完整评测仍未覆盖。模拟角色 RAG 预检通过不等于实际用户检索授权的全面证明。尚未确认的部分退款政策与这些验证缺口均保留。

- 已完成工作：在所选非主业务链路中新增 F04–F11 八项问题，补充根因、修改阶段及验收条件。
- 实际验证：双前端页面、接口/数据库对照、真实 Kafka 死信、本地 Ollama 格式对照、真实向量任务与 ES 数量，以及提交后缓存失败反例。
- 剩余缺口：上述未覆盖场景及所有待实施修复。
- 停止原因：Completed（本轮扩展排查与修改计划完成；没有声称业务缺陷已经修复或全部业务场景已验收）。
- 最佳下一步：优先实施 E/F/D/J 的失败反例与最小修复，再继续其他阶段。

## 10. 架构腐化审查与统一更新重构方案

### 10.1 结论与证据范围

核心问题是业务规则和技术机制的权威分散：控制器、应用服务、账本实现、状态机、查询缓存和前端都承担了部分业务编排，分别演进后产生不一致。代码文件较长、兼容入口存在或导入成环，本身不足以证明产品失效；本节将它们与具体职责和 F01–F11 的运行证据关联。

静态扫描覆盖 490 个 Java、252 个 Dart、127 个 TypeScript 源文件；可解析本地导入分别为 1193、839、374 条。发现 Java 一个包含两个文件的导入环，Dart 一个包含六个文件的引用闭环；本扫描未发现 TypeScript 运行时导入环。

方法限制：扫描按显式本地 import/export 解析，Java 通配导入与 Dart 条件分支没有展开，TypeScript 明确 type-only 导入不进入运行时环检测。结果不是完整编译器、依赖注入或运行时无环证明。Java 和 Dart 的主要闭环已人工逐边核对。

扫描产物：`artifacts/browser-audit-20261225/architecture-audit.json`，包含文件大小、依赖边、引用行号及强连通分量。没有用行数或任意评分来判定腐化。

### 10.2 架构风险与证据

| ID | 问题及定位 | 影响与证据级别 | 收敛方向 |
|---|---|---|---|
| R01 | 控制器拆分了业务事务：`AppealManagementController.java:94` 保留幂等，调用创建后再标记成功；`AppealRecordApplicationService` 的对应方法各自有事务 | 静态风险：创建成功与账本成功可能分离；不能把这个未执行的故障场景声称为已复现 | 一个应用用例拥有 claim、业务变更和成功记录，控制器只做协议适配 |
| R02 | 命令依赖查询读模型，提交后责任重复：`WorkflowController.java:134` 调用可缓存的 `getAppealById`；`AppealCachePolicy.java:38` 与 `RedisConfig.java:90` 重复延后 | F08 已动态复现；ES/缓存旧状态进入命令决策，写后失效不生效 | 命令读取事务内数据库；查询继续使用 ES/缓存；提交后效果只调度一次 |
| R03 | 账本机制多处重写：LedgerHistoryReserve、支付、AppealIdempotencyService、注册与反馈各自处理 claim/replay/success | F06/F07 已复现；另有静态差异：申诉 RETRY 用 updateById，通用账本用条件 claimProcessing；支付指纹未覆盖退款等变更字段 | 复用账本状态、条件更新和重放结果；领域负责规范化后的业务指纹 |
| R04 | 状态语义重复且冲突：AppealTransitionPolicy 允许未处理直接批准并将 Rejected 视为终态；状态机要求 START_REVIEW，又支持 REOPEN_REVIEW。PaymentState 注释指向 fine_record，却用于 PaymentRecord 工作流 | 静态确认的规则冲突；对应前端审批编排差异和 F04/F05 | 单一事件转换规则；区分罚款结清状态与支付流水状态；旧协议由适配器翻译 |
| R05 | 协议差异越过适配边界：String Kafka 键被监听器接成 byte[]；Agent 的字符串 arguments 直接转发 Ollama | F09/F10 已由真实死信和模型请求对照确认 | Kafka/Ollama/HTTP/WS 分别完成自身格式转换；内部用规范类型 |
| R06 | 认证与传输互相引用：AuthWsService.java:5 依赖 NetWorkHandler，NetWorkHandler.java:12 又依赖 AuthWsService 的嵌套 DTO | 两文件导入环已人工确认；这不是依赖注入循环的自动证明。会话撤销、网络关闭及登录配额耦合 | 抽出稳定的登录输入和连接撤销能力，HTTP/WS 共享应用认证入口 |
| R07 | Flutter 核心会话依赖资料 API，API 又依赖核心网络；网络和 AuthService 各有刷新协调。页面还自行读令牌、资料、偏好和业务事件 | 六文件闭环已确认；`fine_information.dart:142` 等直接编排会话/业务请求。增加初始化、测试和修改传播成本 | 单一会话协调者；核心依赖稳定访问能力；页面通过 feature controller 获取状态 |
| R08 | 结构增加了内部转发与弱契约：申诉 service→orchestrator→application；React entities.ts 集中约 1305 行且以字符串/unknown 描述 DTO | Orchestrator 多个方法只转发；兼容 facade 有实际 WS 契约，不能一并删除。F03/F05/F11 展示契约漂移的后果 | 保留外部兼容入口，合并无独立职责的内部转发；按领域组织有类型的前端契约 |

R07 的已确认主要路径：

```text
AuthService → UserProfileService → AuthControllerApi
     ↑                                ↓
  ApiClient ← utils/services/api_client.dart（兼容导出）
```

`BusinessEventListener` 与 `ApiClient` 的互相引用把实时连接生命周期也纳入同一分量。兼容导出自身不是缺陷；闭环来自业务与会话依赖方向。

### 10.3 文档与实现对齐

- **code-drifted**：`PACKAGE_LAYOUT.md` 要求控制器只处理协议、共享机制集中和事务边界清楚；R01/R02/R03 中仍存在控制器编排及多个机制责任层。
- **doc-outdated**：该文档的 Service 层和新增代码建议仍主要描述传统 `service.<domain>`，没有完整说明现有 `appeal.application/query/domain` 的实际分工。实施时更新这些结构说明；本轮不重写原设计规格。
- **ambiguous-conflict**：公开注册密码最低长度与管理端规则不一致，部分退款净额口径仍待明确。先处理已证实缺陷，不借重构改变这些业务规则。
- ADR-001、ADR-002 继续有效；新增 [ADR-003](../adr/ADR-003-unified-business-boundaries.md) 为 **Proposed**，没有替代已接受的架构决定。

### 10.4 目标职责与依赖方向

采用现有 Spring 模块化单体，按领域收口应用用例，保留当前前端框架。数据库是业务状态权威；搜索索引与缓存是查询投影。

```mermaid
flowchart TD
    UI[Flutter 视图 / React 页面] --> FC[Feature controller / hooks]
    FC --> API[有类型的 API 适配]
    API --> HTTP[HTTP 适配]
    WS[WebSocket 适配] --> APP[领域应用用例]
    K[Kafka 消费适配] --> APP
    HTTP --> APP
    APP --> RULE[领域状态 / 金额规则]
    APP --> TX[数据库事务与幂等账本]
    TX --> EFFECT[提交后效果：单一调度责任]
    EFFECT --> INDEX[索引更新]
    EFFECT --> EVENT[消息发布]
    EFFECT --> CACHE[缓存失效]
    HTTP --> QUERY[查询服务]
    QUERY --> READ[数据库 / ES / 缓存读模型]
    AGENT[AI Agent 工具] --> APP
    AGENT --> QUERY
    AGENT --> PROVIDER[Ollama / OpenAI 协议适配]
```

图中的应用用例、命令和查询是职责划分，不要求引入命令总线或为每个方法创建接口。

| 模块 | 最终责任 | 迁移策略 |
|---|---|---|
| auth | 登录、注册、刷新、撤销以及统一调用者/角色结果 | 保留 AuthWsService 的外部 service/action 兼容入口；传输关闭通过稳定能力调用，网络处理器不依赖服务嵌套 DTO |
| appeal.application | 创建、开始审核、批准、驳回、撤回、重开及关联违法更新 | 复用已有 ApplicationService；完整用例拥有事务；保留必要 facade，消除只转发的内部 orchestrator |
| payment | 支付流水变更及关联罚款汇总 | 在现有实现中先收口所有变更路径，再按职责迁移包；金额计算与流水状态分别建模 |
| rag | 资料录入、上传、版本、切片、任务和索引生命周期 | 复用现有解析/分块/索引服务，由资料应用入口统一幂等与事务编排 |
| common/reliability | 账本状态/CAS/重放、提交后效果的技术执行 | 统一既有机制；保留领域指纹差异和历史记录兼容，不创建第二套账本 |
| adapters | HTTP、WS、Kafka、模型提供者格式转换 | 保留线上格式，在入口规范化为内部类型；错误分类与 ACK/重试各有明确责任 |
| query | 查询、分页、展示 DTO 和可观察的读修复 | 不用于替代命令的权威状态读取；分页返回真实总量，修复/降级有明确契约 |
| frontend features | 页面交互、加载状态和用例调用 | Flutter feature controller / React hooks 承担编排；通用表单只负责渲染和交互校验 |

### 10.5 局部修补与结构收敛的选择

| 方案 | 好处 | 保留的风险 | 使用范围 |
|---|---|---|---|
| 逐项局部修补 | 修正范围清楚的故障，初始改动较小 | 事务、账本、状态和协议责任继续分散 | 密码保留原文等叶节点问题 |
| 渐进职责收敛 | 同类入口复用一致机制，减少修改传播；能按用例验证 | 需要跨入口回归和分批迁移 | 命令事务、缓存提交、幂等、状态机及协议适配 |

统一方案选择渐进收敛；已确认的关键缺陷先在正确的职责边界内修正，随后完成对应结构迁移。不能用新增一层纯转发代替责任收口。

### 10.6 统一实施顺序与交付边界

下表整合原 A–K 阶段，作为后续实施的唯一顺序。原阶段保留用于追踪具体 F 编号，不再各自独立推进重复基础机制。

| 批次 | 具体工作 | 覆盖问题 | 可独立验收的结果 |
|---|---|---|---|
| U0：冻结契约与反例 | 记录 HTTP/WS/SSE/Kafka 格式、分页基数、状态与角色；把现有反例变成针对性检查；记录待确认规则 | 全部 F，R01–R08 | 有可失败的业务用例和可追踪的接口基线 |
| U1：修复关键机制 | 缓存失效仅调度一次；Kafka String 键正确绑定；Ollama 工具历史适配；AI 错误分类 | F08–F11，R02/R05 | 写后读新状态，正常事件不误入 DLT，两轮工具调用完成 |
| U2：收口业务命令 | 申诉创建/审核完整事务；支付所有变更路径重算罚款；单一申诉转换规则，拆清流水与罚款状态 | F04/F08，R01/R04 | 业务、账本和关联数据一致，失败可回滚，旧协议保持兼容 |
| U3：统一幂等机制 | 复用 CAS/重放核心；申诉重试条件更新；RAG/反馈接入完整请求一致性；补全支付业务指纹 | F06/F07，R03 | 同键同请求重放，异请求冲突；并发只有一个执行者 |
| U4：收敛双前端契约 | React 直接分页拉申诉、补开始审核；单一驾驶证字段；DateOnly/DateTime 分开；登录/注册校验分离 | F01–F03/F05，R04/R08 | 双前端展示/提交一致，跨页无静默遗漏，历史账户可登录 |
| U5：整理依赖与兼容层 | 认证与网络拆依赖；Flutter 单一刷新协调和 feature controller；合并无职责转发；按领域拆实体配置 | R06–R08 | 关键导入闭环解除，兼容入口保留，测试可控制会话与传输 |
| U6：防回退与文档 | 契约用例、结构边界检查进入 CI；更新包结构；按同一行为矩阵校准其他后端 | 全部 | 已知问题不回归，新代码不增加跨层依赖或重复权威 |

U2/U3 存在相同命令边界时应合成同一个领域改动：claim、业务写入和成功标记在一个事务内完成；表中拆分的是验收关注点，不是要求重复改写同一用例。每批按领域和适配器切成可独立回退的改动。

### 10.7 关键设计细节

**事务与权威状态。** 应用入口负责整个数据库用例；控制器不再以多个独立事务串接保留/创建/成功标记。状态机转换前从事务内数据库读取，使用现有条件更新/CAS 校验并发。查询方法可保留 ES/缓存，但不承担命令状态判定。

**提交后效果。** 缓存事务装饰器与显式 after-commit 只能有一个调度层。数据库提交的原子性与 Kafka/ES 投递保证分别验收。当前的 after-commit、失败指标和恢复行为先保留；若业务要求持久送达，需要单独设计 outbox 表、迁移和混部兼容，首批不能宣称已保证分布式原子提交。

**幂等。** 通用核心统一 ACQUIRED/REPLAY/CONFLICT/IN_PROGRESS、条件 claim、终态保护与失败记录。规范化请求的业务身份、需要比较的字段由领域提供；服务器生成的时间/编号不应造成同请求重试冲突。认证敏感输入不明文进入账本。既有 AUTH_REGISTER/DONE 与历史指纹兼容必须明确测试。

**状态规则。** 申诉事件转换只有一个权威表，状态机适配与前端可执行动作从它派生。保留公开事件的兼容性，显式核对 REOPEN_REVIEW，而非让“终态”与“可重开”实现各自决定。金额领域分别表达罚款结清和支付流水生命周期；旧 PaymentState 只留在兼容适配处。

**协议与数据契约。** Kafka 键、消息字段和 ACK 在 Kafka 入口处理；Ollama 将参数转为对象，OpenAI 保持其合法格式。HTTP、工作流和 SSE 各自声明响应格式与错误码，不能靠一层任意 `unknown`/默认空数组隐藏契约错误。分页元数据保留，`total` 使用实际总量；原有零/一基接口在适配器中显式映射，首批不直接改变其公开语义。

**前端会话和页面。** AuthService/SessionCoordinator 是刷新与会话状态的单一责任者；资料 API 和实时连接通过稳定访问能力接入，在组合根完成装配。Flutter 的 GetX/主题桥不变；页面不再自行读取令牌和重新拼装资料身份。React 保留通用 UI，把字段配置按领域组织并约束为请求/响应类型，分别处理日期和日期时间。

### 10.8 验证与防腐化规则

1. U0 使用前两轮的 11 项反例；新增验证申诉创建成功标记失败、重试竞争、事件重开和支付指纹字段，先确认失败，再修改实现。
2. 在独立 MySQL/Redis/Kafka/ES 环境验证事务回滚、缓存提交、真实 Kafka 监听器参数绑定及重放；不能用纯方法调用代替协议入口测试。
3. 双前端验证正常/错误会话、跨页申诉、状态动作、带空格密码、驾驶证字段及日期语义；模型格式对照和模型答案质量分别报告。
4. 每批运行相关测试和构建；最终运行完整 Spring、Flutter 和 React 检查，并做高风险代码静态审查。当前旧基线通过不等于新结构已验收。
5. CI 对明确的结构规则进行检查：命令不引用搜索查询实现，领域不引用 controller，核心会话不依赖业务页面，模型协议转换不进入 Agent 公共数据模型；新增导入环必须可见。
6. 本轮正则扫描只作诊断原型。正式门禁需补充语言语法解析/编译产物和受控兼容例外，避免把 type-only、条件导入或兼容 facade 误判成运行时失败。

## 11. 当前统一交付状态

- 完成工作：静态依赖与职责审查、R01–R08 的源码证据、F01–F11 的结构归因、U0–U6 的统一实施方案和 Proposed ADR-003。
- 实际证据：869 个产品源文件的显式本地引用扫描、关键导入环人工核对、控制器/账本/状态/缓存代码对照及前两轮运行反例。没有把导入环当作依赖注入失败，也没有把静态风险当作新运行故障。
- 剩余缺口：本轮未执行产品重构；R01 的事务故障、申诉 CAS 竞争及状态重开需后续运行验证。扫描不覆盖全部条件/通配/反射依赖；其他后端本轮仅受既有架构约束，没有深度重扫。
- 停止原因：Completed（用户要求的架构排查与统一方案已完成，实施尚未开始）。
- 最佳下一步：按 U0 → U1 → U2/U3 → U4 → U5 → U6 执行，先冻结契约与反例，随后在正确边界内修复关键链路。

## 12. 实施记录

模式：Lightweight；单人实施，高风险认证/金额/事务要求针对性失败反例、真实依赖验证和只读静态审查。保留 ADR-001/002 的框架、接口与兼容语义，保留无关工作区改动。

用户已明确部分退款政策：缴费 100、退款 60 后按净额计入，已缴 40、未缴 60。新密码沿方案建议与管理端规则统一为 8–100 字符，另验证实际密码编码字节限制；历史登录仍按原始密码认证。

- [x] U0：契约与失败反例
- [x] U1：缓存、Kafka、AI 协议与错误
- [x] U2/U3：事务、状态、退款和幂等
- [x] U4：双前端契约与工作流
- [x] U5：依赖/会话/转发层收敛
- [x] U6：完整回归、运行验证、审查与文档（本轮明确实施范围）

证据写入 `artifacts/unified-refactor-20261226/`；本节只记录已观察结果。

### 已实施范围

- 缓存失效集中到提交后执行，事务缓存装饰器不再二次延迟。17 个 Kafka 监听器接受 String 键；Ollama 在 provider 边界转换工具参数，过滤排队 token，保留 toolCalls；输入、会话、队列和模型错误有独立 reason。
- 申诉创建与更新由应用用例统一 claim、变更、成功标记；工作流从数据库读取。事件转换只有一个权威表，兼容 facade 保留，纯转发 orchestrator 已删除。
- 支付创建、更新、删除、状态变更及换关联罚款均重算净额，按罚款 ID 排序提前锁定，再读取当前流水。减免保留结清状态和零未缴额，同时仍重算已缴净额。罚款查询索引和缓存随提交更新。
- 共享账本处理首次抢占、CAS 重试、操作范围与终态保护。唯一键竞争后使用独立当前锁定读取，避免旧快照误判重放。历史支付指纹须再核对持久化完整字段，修改退款等字段返回冲突。RAG 手工录入和反馈使用同一事务执行机制；反馈保留 128 字符键，映射成共享账本的 64 字符摘要键。
- 新密码统一 8–100 字符、UTF-8 不超过 72 字节，登录保留历史密码；Flutter 保留原文，包括 text/plain 修改密码请求。React 直接分页读取申诉、使用真实总数、先开始审核；第二阶段失败重试读取最新详情状态。搜索只由服务端执行，驾驶证字段与日期类型统一。
- Flutter 资料访问使用稳定 gateway，AuthService 单独协调刷新，罚款页通过 feature controller 加载，审计 DTO 移到 core 并保留旧导出。认证登录输入与连接关闭能力从传输实现中拆出。React 17 个实体配置按领域拆分，字段类型由编译器约束。
- 申诉与支付通知从持久化驾驶员/账号关联确定收件人；缺失收件人不广播。通知区分流水状态与罚款结清状态。

### 结构门禁与校准

Java 的 `ArchitectureBoundaryTest` 使用 javac 语法树检查领域、命令、认证/传输与模型边界；Flutter 的 `session_boundary_test` 使用 analyzer 语法树覆盖 import/export 及条件分支。两项通过现有 CI 测试步骤执行。React 使用实际 TypeScript 编译和领域契约测试。CI 文件已更新，未提交或触发远程 CI。

重建源文件清单的诊断扫描共 927 文件：Java 502、Dart 255、TypeScript 170，显式本地导入图均未发现闭环。它仍是诊断辅助，不是完整的通配导入、反射、DI 或运行时无环证明；正式门禁只断言明确的受控边界。

| 后端 | 本轮校准依据 | 结果与范围 |
|---|---|---|
| Spring Boot | 本轮业务与结构测试、数据库事务、双前端契约 | 主线实施；本轮最终自动检查、独立复审和双前端浏览器矩阵已完成 |
| Go | `project/internal/service/payment/payment_record_service.go` 与 auth 服务 | 有统一账本与原子支付路径；退款字段存在，仍需按本轮净额/关联罚款矩阵运行校准。本轮不改 Go |
| Quarkus | `service/payment/PaymentRecordService.java`、支付 mapper 与 auth 服务 | 有关联罚款和版本更新能力；更新/删除路径尚未复用本轮净额重算。本轮不改 Quarkus |
| Spring Cloud | traffic 支付服务与 auth 服务 | 有账本、消息和查询投影；本轮净退款与新密码完整边界需后续运行校准。本轮不改 Cloud |

已实际执行 `scripts/check-rag-config-parity.py`，四后端检索配置与聊天 topK=10 一致。其他后端的业务校准不是运行通过声明，遵循 ADR-003 第 7 项的分阶段迁移范围。

当前有效检查（2026-12-29 最终代码）：React 23 文件、124 测试、类型检查与构建通过；Flutter 严格分析无问题、149 测试与 release Web 构建通过；Spring 全量 559 测试、0 失败/错误、1 跳过及打包通过。三组独立四轴复审均通过，已修复复审发现的历史申诉幂等兼容、反馈编辑后重放、会话清理窗口、审计归属及密码对话框生命周期问题。历史失败日志保留为反例，不能当作最终结果。

### 2026-12-30 浏览器验收

已完成双前端原始带空格密码、历史单字符密码、角色跳转、用户数据范围、React 驾驶员保存回读与日期、55 条申诉跨页，以及两端审核/驳回后即时回读。专用数据库确认 START_REVIEW 与 REJECT 成功记录。退款界面显示部分支付，专用接口净已缴40、未缴60；未声称UI单独显示净额字段。

内置浏览器早期尺寸接口未实际生效，曾通过 Chrome 补验真实390×844布局。两端窄屏新密码最低长度和UTF-8上限拦截通过；React管理员与Flutter历史短密码窄屏登录通过。AI工具显示实际索引状态并正常结束，但自然语言回答出现退化提示，答案质量结论保持限定。

按用户要求返回 Codex 内置浏览器后，现有 React 标签实测390×844、clientWidth/scrollWidth均390。点击打开导航正常显示“主导航”；关闭、重新打开、跳转驾驶员页及返回申诉页均通过，菜单跳转后抽屉自动关闭。最后一项验收缺口已消除，U6在本轮明确实施与验收范围内完成。先前自动化未展开不构成已证实产品缺陷，本次没有修改产品源码或放宽来源白名单。内置浏览器保留窄屏及展开的主导航，供用户查看。

完整矩阵与截图见 [浏览器验收记录](../../artifacts/unified-refactor-20261226/browser-acceptance-20261230/REPORT.md)。本轮矩阵无待人工确认项；自然语言答案质量和其他后端的后续业务运行校准仍按上述范围限定，不作为生产验收声明。

### 2026-12-30 发布与 CI 对齐

用户随后授权提交、推送并通过 CI。统一实施以提交 `e6b722a3` 正常推送至 `origin/main`。首次远端 CI 的 Go 路由覆盖检查发现新增 Spring `GET /api/appeals/page` 未登记；本地同一检查复现。仅在 Go-zero 的既有迁移契约目录补齐该映射，沿用 `route-stubbed` 标记和现有未实现响应。这是路由目录校准，不是 Go 申诉分页业务已迁移的声明；原有权限与业务校准范围保持上述限定。

同步 `.api` 声明后，本地 Go 路由契约与实际注册检查、`go vet ./...`、`go build ./...`、`go test ./... -count=1` 均通过。修正提交只包含两份路由声明和本节记录，保留已有无关 Go 修改。

第二轮 CI 的另外七个作业全部通过，Quarkus 唯一失败为 `SpringRouteParityTest`：完整远端报告和本地复现均显示唯一差异 `GET /api/appeals/page`。依照 ADR-003 第 7 项及该测试明确的“新增未移植路由登记到基线或移植”规则，将这一条接口登记为已知待移植差异；保留精确集合比较，其他新增差异或已移植接口仍会使检查失败。Quarkus 的新分页接口尚未实现，该项后续迁移保持公开记录，不作为本轮双前端主线功能缺口。

Quarkus 路由差异的两项本地检查已执行并通过，Gradle 构建成功；随后只提交该差异基线与本节说明，等待完整远端 CI 的最终结果。
