# Quarkus 架构与双前端对接

Date: 2027-01-01. Mode: Lightweight; high product risk, one implementation owner and bounded independent read-only reviewers. Native Goal: none. This plan owns the current stage; previous completed plans are historical evidence.

## 契约与范围

用户授权 Quarkus 架构排查和参考 Spring 完成 Flutter/React 对接。遵守 ADR-001/002/003，保留 Quarkus 3.39、现有 API 和两套前端；服务拥有业务状态和事务，协议入口负责身份绑定与输入转换，共享账本拥有 claim/重放/成功，提交后机制拥有外部效果。实施与验证使用本地代码和隔离测试数据；用户随后明确授权提交、推送并通过CI，部署和既有业务数据改写仍不在范围内。

当前阶段覆盖登录/注册/本人资料、管理员用户编辑、驾驶员字段及日期、申诉分页/归属/审核、支付净退款与关联罚款、反馈重放、相关 AI/WS 调用。模型质量、生产容量、混合历史 writer 数据治理与持久 outbox 不属于此阶段。

Spring 已确定新密码8–100字符且UTF8≤72字节，历史登录保持原始值；支付100退款30按70净额；日期为日历日期，业务DATETIME为墙钟值。分页返回真实总数。申诉状态变更经过统一状态机；本人请求不得伪造归属或系统字段。

## 基线与决策

`code-drifted`: Quarkus缺/page、注册无driver、新密码无统一验证且本人改密trim、管理员编辑要求密码、USER驾驶员可写关联/积分、支付CRUD不重算罚款、工作流混用支付尝试/结算状态、反馈只验用户名。

`doc-outdated`: ADR003第7项和统一方案第12节的“暂不移植Quarkus”由本次指令开启Quarkus阶段；旧报告的已验证范围不是本轮结果。架构方向见ADR008。

## 执行与验收

- [x] Q0：形成可证伪基线；独立静态审查；隔离MySQL/Redis/ES。
- [x] Q1：密码/账号/驾驶员的窄命令、原始密码与关联同步。
- [x] Q2：申诉真实分页、身份绑定、统一状态规则与相关违法状态。
- [x] Q3：支付锁/CAS/净额、反馈不可变指纹、共享提交后效果。
- [x] Q4：最终Quarkus全量测试/构建和结构检查；双前端对实际Quarkus运行验证。
- [x] Q5：最终独立四轴复审、报告与Stop。

每项行为修复先观察针对性失败，再修复并执行有效回归。最终验证必须基于最终代码。已有原始Go/Cloud修改和本地证据保留；只读审查者不写产品文件、不操作数据库。Spec、Standards、Implementation Quality、Verification & Evidence分别判定，任何未满足检查保持显式缺口。

## 观察证据

基线12项反例全失败；复审新增首个角色竞争、Unicode密码和跨司机关联3项反例均失败；空审核请求415和尾随JSON409由实际HTTP复现。最终Quarkus75套件356测试、355通过、0失败/错误、1原有禁用；18套必需集成均执行。最终测试与构建见artifacts/quarkus-alignment-20270101/final-verified-test-build.log（测试通过，构建时QA进程占用JAR）和final-verified-build.log（释放本轮进程后构建通过）。不把中间端口冲突/EOF/JAR占用日志视为最终结果。

Flutter全量151通过、严格分析无问题、release Web构建通过；React相关13通过和类型检查/Web构建通过。本人列表实际50/55遗漏已由Flutter翻页及服务端归属收口修复。两套最终构建使用API8080，Flutter使用WS8080，无产品源码硬编码QA端口。

实际内置浏览器：React管理员原始带空格密码登录、55条50+5跨页、开始审核后驳回并立即回读；Flutter本人登录、部分退款展示、重载恢复、最终全部55条本人申诉。两端实际390×844、document宽度390；临时页已关闭。实际WS提交后通知owner1/other0，净已缴60/未缴40。独立静态审查已修复所有已验证发现；quarkus_completion_review最终四轴均PASS，浏览器证据明确归/root。

最后JSON尾随内容修复后最终356测试355通过、0失败/错误、1原有禁用；final-verified-test-build.log的测试通过，运行QA占用JAR造成打包失败，停止已核实本轮进程后final-verified-build.log重新构建通过。Flutter151通过、严格分析和最终release构建通过。最终报告artifacts/quarkus-alignment-20270101/REPORT.md。Stop: Completed（本轮明确范围）；没有持续监控或发布任务。

用户随后同意复核最终差异和ADR008。/root复核38个交付文件哈希一致及关键源码/调用者，未发现新增代码阻断项；证据归档根目录为旧355测试快照，最终356测试XML的规范引用修正为artifacts/quarkus-alignment-20270101/final-test-results/test/，历史快照保留。本轮未重跑未变化的产品测试或执行数据库写入。四轴复核PASS及保留边界见artifacts/quarkus-alignment-20270101/FINAL-DIFF-REVIEW.md。

## 提交与CI授权

用户明确要求提交、推送并通过CI。发布收尾沿用Lightweight、单负责人；范围为已复核的38个源码/设计/测试文件及[公开验证摘要](../superpowers/reports/2027-01-01-quarkus-architecture-frontend-alignment.md)。保留无关Go/Cloud修改；本地日志、QA凭据和历史数据材料不进入提交。以推送SHA对应的完整CI矩阵为最终远端证据，失败时保留完整日志并诊断修复，不降低检查要求。发布进度由本地CHECKPOINT及GitHub Actions运行状态维护，不用历史绿色结果替代当前提交。
