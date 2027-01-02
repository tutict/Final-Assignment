# ADR-010：Flutter 身份、分页与业务页面边界

Status: Accepted for FA-01–FA-04. Date: 2027-01-02. Supersedes: none.

保留 Flutter/GetX 和现有外部契约。用户已批准 FA-01–FA-04 的分批实施：统一身份与分页完整性、车辆 Controller/Repository 页面状态及基础层事件与应用壳的界面副作用。F1–F4 和新增业务/实时边界用例进入正式回归。ADR-001/003/008/009 继续有效。

## 证据

- 用户申诉页自行解析 roles：`user_appeal.dart:170` 对合法 USER 数组角色误拒绝，实际 widget 反例确认。
- 违法表单的 `offense_form_controller.dart:45` 拒绝可被 AuthService 成功续期的会话。
- `base_api_client.dart:721` 在 total=550 时返回 500 条成功列表；管理申诉分页在 5 条/2 页预算时返回 4 条，没有完整性状态。
- 车辆页面直接读取 API、自行过滤，却通过 Controller 创建/更新；同一列表有两处状态与错误权威。
- ApiClient 与 BusinessEventListener 直接决定提示和路由；当前库间导入环为零，不以不存在的循环推动重写。

详细文件、反例与验证范围见 [审计报告](../superpowers/reports/2027-01-01-flutter-architecture-audit.md)。

## 选项比较

| 选项 | 架构影响与腐化风险 | 改动成本 | 可回退性 |
|---|---|---|---|
| A：在各页面继续修角色、续期、分页循环 | 短期可修个案；重复权威和不一致终止条件继续存在，其他入口仍需逐个跟进 | 单次较小、后续重复 | 单处代码回退 |
| B：统一共享契约，逐个收敛业务切片 | AuthService/UserProfileService/RoleUtils 各拥有明确职责；分页明确完成状态；页面只持有界面输入与布局 | 中等，需覆盖调用方、上限和角色反例 | 按身份、分页、业务切片分批回退，保留兼容导出 |

选择 B。AuthService 统一可用会话及失败分类，RoleUtils 解释角色，UserProfileService 提供当前资料；两类申诉全量读取复用 requestAllPages。车辆切片收敛列表、筛选和命令状态，应用壳接管背景通知与失效会话恢复。先完成有证据的边界，不扩展到其他业务页面整体重写或未证明无用的模板删除。

## 边界与后续

1. AuthService 负责会话恢复及 rejected/transient failure 区分；UserProfileService 负责当前账号与司机投影；RoleUtils 负责角色解释。页面不独立复制 JWT、续期和身份回退决策。
2. 全量读取保留服务端分页元数据直到证明完整，预算耗尽、页号倒退或空页与总数矛盾时显式报错。管理申诉使用既有 /page；Spring 本人 /my 的 total 只是当前页长度，该适配入口明确不使用它作完成条件。本人裸数组保留原有保守页长规则。按页展示与 PageResult 进一步推广属于后续工作。
3. 车辆切片的列表、筛选、读取、写入、错误及 loading 由 features/vehicle 的 Controller 负责；Repository/API 负责数据访问；页面持有输入与布局。旧 dashboard 控制器路径是同一类的兼容导出，offense 的绑定也使用领域控制器。账号代际和读取版本隔离旧响应；未取得完整快照时，命令成功后只补一次完整读取，读取失败不重试已成功命令，也不把局部列表标成完整。共享页面在状态切换时保持搜索子树挂载，加载/错误状态仍禁止下拉刷新。
4. ApiClient 输出 RealtimeConnectionFailure，BusinessEventListener 解码业务事件并输出 AsyncOperationFailure；ApplicationEventCoordinator 决定通知及调用既有 AuthService 的失效会话恢复。保留订阅关闭、旧账号事件隔离和有限重试。普通连接与认证恢复共用五次重试预算，耗尽通知每轮只发一次；手动关闭开启新生命周期并重置预算，内部重连关闭保留预算。
5. 延续 ADR-001 的设计库兼容桥；ThemeController 是主题模式和持久化写入权威，两类 dashboard 只投影模式并保留展示风格。未连接、re-export 或同库 part 关系不自动等于腐化，未证明无用的模板不删除。

## 约束与验收

保持路由、HTTP/WS 字段与动作、角色边界、本人司机关联、幂等语义、主题与可访问性；不改后端数据库，不更换框架，不引入新依赖。原始业务设计和历史优化记录保持原文。

2027-01-01 的 FA-01/FA-02 阶段最终 172 项测试、严格分析和 release Web 构建通过。实际隔离 Cloud 网关验证本人55/另一用户0、管理端50+5/total55；浏览器恢复驾驶员会话并显示55条申诉，最旧记录可被搜索。独立源码复审确认初审发现的11处会话检查错误处理缺口闭合。FA-03/FA-04 的最终源码、专项反例、完整测试、严格分析、Web 构建、实际车辆页面/主题及角色/实时联调证据由审计报告的新阶段实施记录维护。会话、权限与幂等改动仍要求独立静态审查，公开 API 或权限契约变化时重新评估。

Go /my 忽略 page/size 并返回完整裸数组的协议缺口是既有问题，本轮不修改后端；其保守加载限制继续披露。未运行原生构建或重做全部后端及 WebSocket 运行验收，不扩大本轮 Flutter Web 的验证结论。

当前没有 Supersession：已有 ADR 的能力接口与兼容桥仍适用，本决策补充前端业务状态和应用事件边界。
