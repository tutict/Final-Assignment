# ADR-008：Quarkus业务用例与双前端协议边界

Status: Accepted. Date: 2027-01-01. Extends: ADR-002/003. Supersedes: none.

用户开启Quarkus阶段。在现有服务中收敛账号、申诉和支付用例，让Flutter与React继续使用Spring契约；共享账本和提交后机制继续承担技术职责。以持久化状态作命令决策，不让控制器、AI或工作流各自决定同一业务状态。

## 依据与选择

Quarkus的AppealManagementController缺/page；WorkflowController自己读状态并决定流转；PaymentRecordService没有CRUD净额重算；SysUserService要求编辑时带密码且本人改密trim；DriverInformationController允许USER传入完整持久化实体；ConsultationFeedbackService的重放只比较用户名。这些边界分别造成前端分页遗漏、状态旁路、退款旧值和系统字段改写风险。

| 方案 | 架构影响与代价 | 回退 |
|---|---|---|
| 各页面绕过缺接口、各适配器补状态/权限分支 | 改动较少；规则继续重复、保存和重放仍不一致 | 页面回退但隐藏服务缺陷 |
| 现有服务收敛窄命令与事务、复用共享机制 | 保留框架与公开字段；服务边界和针对性回归一起调整 | 按领域回退代码，不迁移既有数据 |

选择后者。新密码原样编码，校验8–100字符/UTF8≤72字节，编码后的内部注册与外部原始输入区分；本人和管理命令分开，省略字段保留。驾驶员更新锁定当前行并同步关联账号，USER不可修改关联/积分/状态。申诉分页返回真实total，状态流转归服务所有。支付尝试状态与罚款结算状态分开，支付CRUD在锁定关联罚款后维护净额/CAS。反馈规范化命令进入共享账本，原请求指纹不随后续编辑变化，128字符外部键映射成64字符域键。

提交后效果每项只有一层调度；不承诺持久投递，不引入outbox。仅隔离数据库验证事务、重放、权限、日期、并发和两套前端，不把历史Go数据统一偏移或自动补关联。

## 旧状态契约的明确演进

Quarkus原000002迁移扩展付款流水ENUM，原WorkflowConcurrencyTest因此曾接受流水Waived和管理员直接从Approved改Under_Review。这些是旧实现的明确契约，并非原来无条件SQL错误。本轮参考当前Spring的LegacyPaymentStateAdapter与申诉状态策略：新付款写入只使用Pending/Success/Failed/Refunded/Cancelled；Paid/Partial归一成Success、Unpaid/Overdue归一成Pending；免除属于罚款结算，付款工作流WAIVE_FINE返回400并保持流水/罚款不变。既有扩展ENUM不收缩，历史旧值继续可读；不自动转换旧数据。

申诉管理员保留编辑权限，但不得绕开状态机从终态任意跳转。状态更新与关联违法同步在同一事务：Approved→Appeal_Approved，Rejected→Appeal_Rejected，Unprocessed/Under_Review→Appealing，Withdrawn仅将Appealing恢复Unprocessed。对应旧测试按此公开设计校准，保留版本竞争、回滚及重放断言。

审核原因复用已发布的共享500字符列契约（Go 000006 SQL）；隔离夹具应用相同扩列，不把其他后端迁移版本写进Quarkus账本。现有数据库须先满足该列容量，本轮不改写既有数据或自动执行部署DDL。新密码长度按Spring、JavaScript及Dart既有UTF-16长度计数，UTF-8字节上限单独校验。

## 文档与验证边界

ADR003第7项与2026-12-26统一方案第12节中Quarkus暂缓移植的范围是历史阶段记录，本轮开启该阶段，保留原文。验收和观察证据由[本轮计划](../plans/2027-01-01-quarkus-architecture-frontend-alignment.md)维护。采用真实数据库/HTTP、全量测试、构建、编译结构边界、实际双前端以及独立四轴审查，不把路由目录一致当作业务完成。
