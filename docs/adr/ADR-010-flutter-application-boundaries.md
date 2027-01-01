# ADR-010：Flutter 身份、分页与业务页面边界

Status: Accepted for FA-01/FA-02; FA-03/FA-04 remain Proposed. Date: 2027-01-01. Supersedes: none.

保留 Flutter/GetX 和现有外部契约。用户已批准并实施 FA-01/FA-02 的统一身份与分页完整性，F1–F4 已进入正式回归；Controller/Repository 页面状态及基础层 UI 副作用仍属于后续治理。ADR-001/003/008/009 继续有效。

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

选择 B 的身份与分页部分。AuthService 统一可用会话及失败分类，RoleUtils 解释角色，UserProfileService 提供当前资料；两类申诉全量读取复用 requestAllPages。其他结构迁移保留提案状态，不纳入本轮实现。

## 边界与后续

1. AuthService 负责会话恢复及 rejected/transient failure 区分；UserProfileService 负责当前账号与司机投影；RoleUtils 负责角色解释。页面不独立复制 JWT、续期和身份回退决策。
2. 全量读取保留服务端分页元数据直到证明完整，预算耗尽、页号倒退或空页与总数矛盾时显式报错。管理申诉使用既有 /page；Spring 本人 /my 的 total 只是当前页长度，该适配入口明确不使用它作完成条件。本人裸数组保留原有保守页长规则。按页展示与 PageResult 进一步推广属于后续工作。
3. 单个业务切片的列表、查询与命令状态由其 Controller 负责；Repository/API 负责数据访问；dashboard 保留导航壳和布局职责。
4. 网络与实时适配输出类型化事件/失败，应用壳决定通知和导航。保留重试上限、会话代际隔离、后端授权与数据完整性控制。
5. 延续 ADR-001 的设计库兼容桥；先统一主题写入，再核实并清理未连接模板。未连接、re-export 或同库 part 关系不自动等于腐化。

## 约束与验收

保持路由、HTTP/WS 字段与动作、角色边界、本人司机关联、幂等语义、主题与可访问性；不改后端数据库，不更换框架，不引入新依赖。原始业务设计和历史优化记录保持原文。

本轮最终 172 项测试通过、严格分析无问题、release Web 构建通过。实际隔离 Cloud 网关验证本人55/另一用户0、管理端50+5/total55；最终浏览器恢复驾驶员会话并显示55条申诉，最旧记录可被搜索。独立源码复审已确认初审发现的11处会话检查错误处理缺口闭合，最终四轴证据状态由审计报告的实施记录维护。会话、权限与幂等改动仍要求独立静态审查，公开 API 或权限契约变化时重新评估。

Go /my 忽略 page/size 并返回完整裸数组的协议缺口是既有问题，本轮不修改后端；其保守加载限制继续披露。未运行原生构建或重做全部后端及 WebSocket 运行验收，不扩大本轮 Flutter Web 的验证结论。

当前没有 Supersession：已有 ADR 的能力接口与兼容桥仍适用，本提案补充尚未收敛的前端边界。
