# Quarkus 后端隐藏问题与改造设计

日期：2026-12-01。状态：用户已明确确认“采用方案 A 进行实施”；设计批准门槛满足。基准为 `782df19e71495992b03fe943ea4b8827127def69`，当前本地分支 `codex/quarkus-backend-hardening`。细化与执行由 `docs/superpowers/plans/2026-12-01-quarkus-backend-hardening.md` 及既有执行记录维护，不重复请求设计批准。

## 目标、约束与现状

用户要求继续发掘 Quarkus 后端隐藏问题，制定分步计划后改造。目标是修复权限、会话、持久幂等、工作流、RAG 和缓存的一致性问题，并证明原缺陷及修复结果。沿用 Quarkus 3.39.4、Java 25、MyBatis Plus、现有 REST/WebSocket 与 MySQL/Redis/Kafka/ES。

产品修改限于 `C:\Users\tutic\IdeaProjects\Final-Assignment\final_assignment_backend_quarkus`，以及确实需要的数据库迁移、回归测试和文档；不改 Go/Spring/Flutter/React 业务代码，不升级依赖，不重写框架。当前 Go 改造已提交并通过 CI，不把那一阶段的提交/推送授权扩展到本次 Quarkus 改造。没有部署、真实业务库迁移或索引变更授权。

现有支付管理角色 SUPER_ADMIN/ADMIN/TRAFFIC_POLICE/FINANCE 保留；普通 USER 的读取必须限定本人。Flutter 已调用 `/api/payments/driver/{driverId}` 的本人创建和查询入口，创建入口需补充明确的 USER 例外及归属检查。不得通过调用带财务角色限制的公共 controller 方法实现 USER 例外，避免 CDI 自调用的安全拦截重新拒绝正常请求。

所有数据库实验使用独立测试实例及随机 `quarkus_hardening_test_*` 数据库。测试 URL 必须显式提供；缺少时跳过，不 fallback 到 traffic。使用 Docker Desktop 已运行的环境仅为隔离测试，不能清理其他容器或数据。

正常 HTTP、WebSocket 业务 action、分页、缓存名称和响应字段尽量保持。既有必填/可选 Idempotency-Key 范围保持；不能借修复强制所有历史无 key 接口新增必填头。401 表示无效凭据，403 表示无权访问，409 表示冲突；既有 208/409 重放约定按入口保留，依赖不可用明确分类为 503。

## 已观察的验证

原有 `gradlew.bat --offline --console=plain test classes` 新鲜运行退出 0：49 测试类、229 用例、0 失败、0 错误、1 个原本禁用的完整应用启动用例。228 个实际通过；这不是完整 HTTP/CDI/MyBatis/Redis 运行链路验证。

另在被忽略的 artifacts 中添加独立诊断源集，调用已有编译产品类，没有修改产品源集、启动应用或连接数据库。18 个具有明确期望的探针全部出现断言失败，0 错误；覆盖真实 controller/service/decider/worker 方法以及本机 Quarkus 3.39.4 的 CacheInterceptor.getCacheKey。故障注入和存储替身只证明相应代码路径，不能替代后续真实事务、SQL 和 ES 验证。

证据目录：`C:\Users\tutic\IdeaProjects\Final-Assignment\artifacts\quarkus-hardening-2026-12-01`。`audit-red.txt` 及 probes 保存复现；Gradle 的 `build/test-results/quarkusAudit` 保存 XML。基线输出为仓库根 artifacts 下 `quarkus-baseline-2026-12-01.txt`。

## 问题清单

| ID / 级别 | 触发与实际影响 | 定位与证据 |
| --- | --- | --- |
| Q01 / P1 | USER 调用支付 driver 查询时，传入他人的 driverId 仍返回 200 和该驾驶员数据；本人创建入口继承类角色而没有 USER 例外 | PaymentRecordController.findByDriver/createDriverPayment；探针 ordinaryUserCannotReadAnotherDriversPayments 实际为 200，guard 单独判断为 false。本人 POST 的角色缺口有源码及 Flutter 调用依据，完整角色拦截待验收 |
| Q02 / P1 | Disabled 账号仍可正常登录、刷新并取得新凭据 | AuthWsService.login/refresh 未检查账号状态；disabledUserCannotLogin、disabledUserCannotRefresh 均没有抛出凭据错误，返回了正常凭据结果 |
| Q03 / P2 | Redis 可用而数据库/角色查询失败时仍按无效凭据返回 401；aggregateRoles 吞掉依赖错误并返回空角色 | AuthController 与 AuthWsService.aggregateRoles；refreshDatabaseFailureIsServiceUnavailable 实际为 401。登出顺序及部分撤销也需明确依赖失败语义 |
| Q04 / P1 | FAILED 和过期 PROCESSING 不先核对指纹；失败原因覆盖原始指纹；相同 ID/event 的不同业务被视为重放 | LedgerIdempotencyDecider、HistoryReserve、WorkflowEventLedger；FAILED/expired changed payload 均得到 RETRY，markFailed 写入错误文本，不同业务得到 REPLAY |
| Q05 / P1 | 两个请求从同一 FAILED 快照重试，都能无条件改为 PROCESSING；完成/失败只凭 key，旧请求能覆盖替代请求 | HistoryReserve.reserve、WorkflowEventLedger.applyExisting/mark*、各服务 markHistory*；failedRetryHasOnlyOneOwner 得到 2 个胜者，生产 mapper 为 updateById |
| Q06 / P1 | controller 把领取、业务写入、账本成功分开调用；对账仅因业务行存在就认定状态更新成功；注册等路径还可能遗漏成功标记 | PaymentRecordController、WorkflowController、各 keyed CRUD、LedgerReconciliation、AuthWsService.registerUser；reconciliationDoesNotInferMutationSuccessFromRowExistence 实际标为 SUCCESS。完整事务回滚尚未实际验证，不把分立注解当作原子性证据 |
| Q07 / P1 | controller 用旧状态/v1 算事件，service 重新读取终态/v2 后按新版本写旧决定，乐观锁仍成功；普通申诉更新也无状态条件 | WorkflowController、PaymentRecordService.updatePaymentStatus、OffenseRecordService.updateProcessStatus、AppealManagementService.updateAppeal/updateProcessStatus；并发免除后旧支付事件实际返回 200，把 Waived/v2 改为 Paid |
| Q08 / P1 | payment PUT 捕获成功重放/冲突后走普通异常分支，把已有 SUCCESS 标为 FAILED 并返回 500 | PaymentRecordController.updatePayment；replayedPaymentUpdateDoesNotPoisonSuccessfulLedger 观察到 HTTP 500 且调用 markHistoryFailure。需要同时核查其他 keyed controller 的同类分支 |
| Q09 / P2 | 支付指纹遗漏修改目标、操作及部分写字段；工作流指纹没有驳回 reason | PaymentRecordService.fingerprint、WorkflowEventLedger.fingerprint、WorkflowController.triggerAppealEvent；paymentFingerprintIncludesMutationTarget 对不同 paymentId 得到相同指纹；reason 未传入 reserve 的源码证据 |
| Q10 / P1 | RAG 有初次状态领取，但没有持久 owner/代次终态校验；requeue 与旧完成竞争会覆盖新状态；INDEX/DELETE 不带代次，延迟副作用可破坏重建向量 | MyBatisRagEmbeddingTaskStore、RagEmbeddingWorker、RagIndexManager、RagDocumentDeletionService；ragOldCompletionCannotOverwriteRequeuedTask 实际覆盖 PENDING。真实 ES 的延迟 INDEX/DELETE 尚需验证 |
| Q11 / P2 | RAG claim/reload/findChunk/findDocument 位于错误处理范围外，临时读取失败直接退出整个 batch，任务留在 RUNNING；过期回收不足以证明有限重试 | RagEmbeddingWorker.processTask；ragReadFailureIsRecordedAndDoesNotAbortTheBatch 抛出临时 DB 错误，未记失败；终态保存失败与下一任务仍需实测 |
| Q12 / P2 | 登录 account/IP map 无容量及过期删除；IP 已被限流的请求仍先分配新账号桶；WS 直接调用 AuthWsService.login 不经过 HTTP limiter | LoginAttemptLimiter、AuthController、NetWorkHandler；2,000 个已被 IP 拒绝的不同账号把桶从 41 增为 2,041。WS action 为 allowAuthenticated，服务登录没有限流；完整传输复验仍需进行 |
| Q13 / P2 | 缓存读取按 ID，修改失效按实体或复合参数，无法清掉同一条读缓存；申诉三参数状态更新还缺少该失效注解 | 各服务 CacheResult/CacheInvalidate；paymentUpdateInvalidatesTheReadCacheKey 使用实际框架 getCacheKey，读 key 为 7，更新失效 key 为 PaymentRecord 实体。Redis/CDI 的读-改-读及提交顺序尚需验证 |
| Q14 / P1 | 普通 USER 可通过 progress POST 写入 PAYMENT_STATUS/SUCCESS/DONE；progress 的管理更新/删除也能绕过 Claim 改动同表操作账本 | ProgressItemController、SysRequestHistoryService；ordinaryProgressCreationCannotForgeAnOperationLedger 实际返回 201 并保存 PAYMENT_STATUS。单独移除 WS reserve action 不足以关闭这个入口 |

源码基准目录为 Quarkus 后端 `src/main/java/finalassignmentbackend`。前述探针位于 `probes/finalassignmentbackend/reliability/QuarkusHiddenIssueProbeTest.java`。Q06 的原子事务、Q10 的实际 ES 外部版本、Q12 的完整 WS 登录和 Q13 的实际缓存生命周期不能用这些替身结果标为通过。

已排除的误报：支付 service 已检查非空 fine 的驾驶员归属，不声称这项检查缺失；刷新轮换已有外层 Transactional 和 revoked 条件更新，不照搬 Go 的 tx 句柄缺陷；一般支付管理已有角色限制；密码兼容、ML-KEM 临时密钥和现有 best-effort Kafka 不因风格偏好改动。

## 方案

**方案 A（推荐）：** 沿现有 controller/service/mapper 边界补齐权限和 typed error，增加一个统一持久账本执行边界，将所有原 keyed 写者迁入，隔离普通进度与操作账本，工作流使用同一快照条件更新；RAG store 统一 owner/代次/租约和外部版本。对本次受影响的可变 MyBatis 实体按主键读缓存，改为直接查询权威数据库，避免引入另一套跨实例缓存一致性协议。代价是增加数据库读取；查询数与耗时将实测记录。这能分别验证和回滚每类缺陷，保持框架及主要接口。

**方案 B：** 统一替换 REST/数据访问和消息处理架构，再迁移所有业务入口。代价是扩大 DTO、事务、前端和跨后端兼容范围，现有问题的修复依据较难单独复验。本次目标下选择 A 更合适。

单一实施负责人按阶段执行，沿用上次本地逐项实现加独立评审的方式；不是并行修改多个后端。设计先做一次独立 builder check。修复后进行一次独立四轴 review，再按问题严重性处理，并用回归及全量验证确认修复；区分独立评审和实施负责人修后验收。

## 核心设计与不变量

### 权限、会话、限流

所有 USER 数据查询在调用 service 前验证本人归属；本人创建支付明确允许 USER，校验 driver/fine，抽取不带额外财务角色限制的内部业务执行函数。真实 HTTP 与 CDI 安全拦截必须验证，直接 controller 调用不能替代它。

账号状态检查放在 AuthWsService 的共同登录/刷新边界，覆盖 HTTP 与 WS。保留真实无效凭据 401；数据库、角色依赖、签发配置等依赖失败不能伪装为错误密码或空角色。角色聚合不吞掉未知故障。登出分别尝试 refresh/access 撤销，明确报告部分失败；不声称 MySQL 与 Redis 是一个分布式原子事务。

限流保留每分钟账号 8 次、IP 40 次、120 秒锁定。HTTP/IP 拒绝不新增账号状态；共同服务负责账号配额，避免 HTTP 与 WS 绕过或重复收费。账号键固定长度，两个 map 均有容量和过期回收，不通过逐出活动锁来腾容量；满时明确拒绝新增桶。具体容量及回收频率由实现者选择并写入测试，不改变上述已有配额。

### 持久账本与原子写入

增加明确的 Claim（行 ID、key、代次、owner）。Acquire、完成、失败、对账全部校验同一 Claim；指纹、错误、操作作用域分开保存。FAILED/过期 PROCESSING 也必须比较操作、目标和原指纹；失败不得覆盖指纹。历史无法证明归属/效果的记录保留人工核对路径，不因记录存在推断成功。

采用 Quarkus 专用领取列 `quarkus_generation`、`quarkus_owner`、`quarkus_error`、`quarkus_fingerprint`，以及 `record_kind`（GENERAL/LEDGER/LEGACY）。指纹不可变且单独保存；普通进度的 request_params 仍可作为用户说明，不与操作指纹混用。不改 Go 的已有 owner 列或业务行为。新列缺省代次 0，record_kind 缺省 LEGACY；历史不确定记录不自动接管。多运行时共享写者不在本次保证范围；混合写同一 key/业务/索引前必须协调协议或停止旧写者。

统一 LedgerExecutor：协调入口明确采用 NOT_SUPPORTED，暂停调用者已有事务；Acquire、business-with-Claim、fail 三个独立 CDI 事务边界均采用 REQUIRES_NEW。Acquire 为短事务；业务事务锁定并核对 Claim，调用 MyBatis 写者并写 SUCCESS；失败后单独事务只标记自己的 Claim。registerUser 等旧外层入口的全部业务写入和角色分配移动到 business callback，不能让写入残留在被暂停或恢复的外层事务。业务和成功账本必须共用真实连接/事务，零行完成要回滚业务。空 key 保留原接口约定，不增加幂等保证。已经提交的事务不得因出站副作用失败被标 FAILED 或重复执行。

普通 `/api/progress` 使用受限 DTO，仅能创建 GENERAL 记录；当前登录人、record_kind、指纹、owner、代次和生成时间由服务器决定。客户端提供操作 businessType 或受保护字段时拒绝，不能静默创建 LEDGER。GENERAL 的正常进度状态和说明继续允许按原角色编辑，但操作账本不能经 progress PUT/DELETE 或 WS 普通 CRUD 修改；这些路径都按数据库中的原 record_kind 作条件判断，不能先由请求改成 GENERAL 再绕过。General 创建重放需匹配不可变创建指纹（包括创建者），不能因任何同 key 行存在就返回 208；操作执行遇到 GENERAL/未确认 LEGACY 时返回冲突或要求核对。

历史记录初始保留 LEGACY 保护；迁移提供只读分类候选清单。只有确认属于普通 GENERAL 且不存在任一已部署运行时 owner/代次标记的记录，才能在迁移确认后分类为 GENERAL；其余旧操作/未知记录保持受保护。这个确认的成本是少数历史进度在分类前只读，不能自动修改/删除。DDL/分类与回滚验证要检查旧数据及 Go 领取字段的保存，禁止把未知旧账本自动洗成可编辑进度。

所有原 keyed CRUD、工作流、注册、HTTP/WS/消费者调用链纳入清单，逐项标记真实入口与内部 API。取消能让外部单独推进领取/终态的内部 action 暴露；保留正常业务 action。仓库没有引用的旧 helper 不因兼容借口保留绕过入口；仓库外消费者的变化明确披露。

### 工作流与缓存

事件计算和 SQL 条件更新使用同一原状态/版本，状态读取走事务内 mapper，不能使用缓存快照或重新读取新版本给旧决定背书。零行返回冲突，状态与 SUCCESS 同事务。普通申诉编辑使用状态/版本条件，保留原允许字段；不借并发修复悄悄重定义管理员手工编辑权限。reason 和实际修改目标/字段进入指纹，服务器生成时间不进入指纹。

本次不为可变实体缓存增加版本队列或持久失效协议。所有受影响的可变 MyBatis 实体主键读方法（包括支付、罚款、申诉、驾驶员、用户/角色及进度账本）取消 CacheResult，读取直接走数据库；无相应读缓存的旧失效注解清理。保留与这些实体无关的缓存及 Redis 黑名单。业务成功与同 key 重放没有缓存补偿工作，仍返回原有成功/重放结果；不存在失效回调丢失或旧读回填该实体缓存的问题。旧 key 诊断保留为原缺陷证据，修复验收改为真实读-改-读、并发读、默认 cache Redis 不可用但 blacklist 正常的边界测试，以及注解/缓存参与面检查。记录增加的数据库查询数和耗时，保留现有连接获取/SQL 超时；不宣称无性能成本。

仍用于 Kafka/RAG 的 AfterCommitBoundary 改为明确的事务 registry 依赖：已确认无事务才即时执行，registry 获取/状态/注册故障必须向上传递，不能吞掉异常后假装无事务。实际 JTA 提交、回滚、外层事务暂停和回调故障均需通过阶段 0/2 的真实连接测试。

### RAG

复用 RAG 的通用 `processing_generation`、`lease_owner`、`lease_until` 和持久 `rag_processing_counter`。通用 schema 只有一个 canonical 迁移来源：现有 Go 000005。若全部字段已存在，预检后复用，不再次执行；完全缺少时按部署授权先应用该迁移一次；部分存在时失败并要求人工修复，不能猜测或清零计数器。记录结构已经满足 canonical 迁移，后续 Go 部署同样先预检。Quarkus rollback 只回退本次专用账本列/标记，不移除通用 RAG 列或计数器，即便它们是本次首次准备；通用迁移的独立回退必须确认所有使用者已经停止并按索引备份恢复。不把单运行时修复扩展为混合旧 worker 的保证。

claim、过期接管、requeue/reset、完成、失败与树删除通过 store 的事务接口统一执行。领取和重排推进代次，终态校验 owner/代次；持久计数器不能随删文档重置。事务化重排失效旧领取者，不由 worker 分别 reset chunk/task。旧的可绕过 reset/save 接口移除或转入同一规则。明确纳入 RagIndexingService 及其嵌套 document/chunk/task services、ensurePendingTask、markPendingEmbedding、replaceExcept、removeFromIndex、RagBackfillJob 和 RagDocumentDeletionService。Indexing 已有 Transactional，问题是这些写者仍须遵守领取规则，而非声称其没有事务。

删除在 MySQL 删除 chunk/task 的同一事务中从全局计数器取得新的 deletionGeneration，并将 ID/删除代次作为提交后 DELETE 输入；不能拿被删除 chunk 的旧处理代次代替。Chunk upsert/ensurePendingTask 不能无条件改写活动 owner/代次，零行必须确认存在性与代次，不能假成功。

claim 后的 reload/findChunk/findDocument/向量/终态错误统一纳入有限失败处理；真实缺失才 poison，临时依赖错误保留重试及租约恢复。一个任务失败不能未经分类退出整批；失败保存也不能让旧 owner 覆盖新 owner。

ES INDEX 和 DELETE 都使用严格 external 代次条件。INDEX source 包含 processing_generation 和确定性 operation_fingerprint（覆盖文档/分块内容、ACL、模型、向量和代次，排除生成时间）；同代次重试使用同一操作身份。409 仅在读取的现有向量代次/指纹完全相同时可视为该 INDEX 已完成；更高代次结合 DB 的现行 Claim 判断为失效旧任务，身份不符/未知旧格式明确报错。DELETE 的 404 为幂等缺失；409 只有在确认是更高代次重建结果或同一次已完成删除时可视为旧删除失效，不能统一吞掉所有版本冲突。

删除版本保留存在 gc_deletes 期限，external DELETE 不是永久墓碑。因此 ES hit 必须携带处理代次，retrieval 重新确认 DB chunk 存在、为 EMBEDDED、代次匹配且 ACL 仍允许；缺失/旧格式代次不默认为有效。非常迟的旧 INDEX 在删除版本失效后，即便进入 ES，也不得返回给用户。该情形、重建前中间态和重建后旧 DELETE 都在实际 ES 验收范围内。

向量 INDEX/DELETE 统一通过权威 alias 写入，物理 activeIndex 仅用于建索引和管理，检索不能在 alias 错误时静默回退旧缓存物理索引。迁移暂停所有受影响写者，切换索引、分批推进全部分块代次并重排，再重启/刷新各实例；不提供未验证的零停机切换保证。已有索引使用现有迁移服务建立新版本基线，不能假设旧内部版本等于新处理代次。测试两实例缓存不同物理 target 时的 alias 切换。

机制来源：Elastic 8.x delete 文档 `https://www.elastic.co/guide/en/elasticsearch/reference/8.19/docs-delete.html` 明确说明删除版本保留受 gc_deletes 限制。实际仓库 ES 8.11 行为仍需隔离 fixture 确认，文档不是本项目运行证据。

## 分步实施路线与验收

| 阶段 | 交付与依赖 | 必须观察的验证 |
| --- | --- | --- |
| 0. 测试基础与红灯 | 保留当前诊断；准备独立 MySQL/Redis/ES 测试及 Quarkus 测试 profile，禁止生产 fallback；先证明真实 CDI/MyBatis 事务连接边界 | 原有基线；正式覆盖 18 个诊断的行为契约（缓存采用新直接读库契约）；完整应用可在隔离配置启动；MyBatis 业务和账本同一事务、外层暂停/回滚及 registry 故障；测试 profile 不启动业务库 |
| 1. 权限与会话 | Q01–Q03/Q12；AuthController/AuthWsService/LoginAttemptLimiter/PaymentRecordController/DriverAccessGuard；不依赖账本改造 | 本人/他人/无绑定 driver；USER 本人 POST 在真实角色拦截下成功且通用 POST 拒绝；Disabled 登录/刷新无新 token；HTTP/WS 配额相同；依赖 503；撤销部分失败；容量与过期回收 |
| 2. 账本执行边界 | Q04–Q06/Q08/Q09/Q14；HistoryReserve/WorkflowEventLedger/所有 keyed writer/ProgressItemController/SysRequestHistoryService；新增 mapper、Claim/LedgerExecutor 和前向/回滚迁移 | FAILED/超时双重试单胜者；旧 claim/对账不能覆盖新请求；指纹作用域冲突；业务已写而 SUCCESS 失败时整体回滚；注册/支付终态；重放不改 SUCCESS；USER 进度不能造操作账本，GENERAL 正常编辑、legacy/managed 不经 CRUD 删除修改；真实 MySQL 迁移/分类/回滚和旧数据保存 |
| 3. 工作流 | Q07/Q09，消费阶段 2 Claim；WorkflowController 和支付/违法/申诉 service | Waived 与旧付款事件竞争仅一合法结果；START/CANCEL、APPROVE/REJECT 与普通 PUT 竞争；零行冲突；reason 变化不是重放；状态/账本同事务 |
| 4. 权威实体读取 | Q13；受影响可变实体主键 CacheResult/无用失效注解；不增加缓存队列 | 实际 Quarkus/MySQL 的读-改-读、工作流更新、并发读、事务回滚；这些读取不参与旧实体缓存，即使旧缓存被回填也不会读取；默认 cache Redis 停止而 blacklist 正常；记录 DB 读取次数和耗时。原缓存 key 探针只保留为缺陷证据 |
| 5. RAG | Q10–Q11；完整 indexing/backfill、嵌套 service、store/worker/entity/mapper/index/deletion/retrieval，共享测试设施 | 双 worker/过期接管/重启/重排旧完成；读/终态/保存故障有限重试；真实 ES 延迟 INDEX/DELETE、相同代次不同身份、删除版本过期后旧 INDEX 不可见；两实例 alias 切换；canonical schema 缺少/完整/部分存在及 Quarkus rollback 不删共享字段 |
| 6. 交付验收 | 四轴独立 review，所有修复与迁移说明 | 全量 Gradle test/classes 与 Quarkus augmentation/build；隔离集成套件；每个修复的失败→通过；四轴及风险 review；前向/回滚及混合写者边界；无缺失检查冒充完成。没有提交/推送/部署授权时保留本地差异 |

阶段 2 的 schema/指纹/Claim 是阶段 3 的前置依赖；阶段 4 必须使用最终事务出口；阶段 5 可以独立设计但仍由同一负责人顺序实施。不会为省事跳过真实 CDI、数据库或 ES 验证。若框架绑定或跨运行时约束使这些边界不可实现，先重新评估路线，不能用注解或内存替身把它们标成完成。

## 模式、评审和授权

LoopPilot 评估：权限/数据/迁移/缓存/并发风险高，需深度验证和风险匹配评审；协调需求低，只有一个 Quarkus 实现者，按共享接口顺序推进，采用 Lightweight。四轴全部适用，不以多文件或高风险自动创建 Full Loop 文件组。若需要修改另一个运行时、并行写者或独立集成交付，则先重新评估。治理只维护必要的执行记录/设计审查/验收记录；设计、计划和测试是产品/评估材料，不堆叠协议模板。

独立设计审查要求分别判断 Spec、Standards、Implementation Quality、Verification & Evidence，并检查事务、权限、数据迁移和兼容性。当前仅为方案提案，不把用户之前批准的 Go 方案当作新的 Quarkus 设计批准。依据已加载 brainstorming 技能，产品实施须等本设计确认；用户若明确选择“方案 A 进行实施”或要求直接执行，即承接该范围和单一负责人，后续细化计划不再重复请求同一授权。

## 独立四轴设计审查结果

2026-12-01，quarkus_design_check 只读审查。首轮要求补齐进度 CRUD 绕过、缓存回填/恢复契约、全部 RAG 写者/代次/迁移范围；已用新增进度探针取证并修订。第二轮结论为“nothing important left”，四轴分别通过：Spec（设计覆盖）、Standards（范围与授权）、Implementation Quality（设计机制）、Verification & Evidence（发现阶段证据）。这不是产品修复后的四轴验收，也不是部署授权。

仍未完成的是产品实施及真实 CDI/MyBatis、HTTP/WS、直接读库性能、迁移回滚和 ES 8.11 并发验证；它们在上述路线中保留为必做检查。关键设计取舍是受影响的可变实体直接读库（增加 DB 负载）、历史未知行保持保护/只读（需要迁移确认）、共享 RAG schema 和计数器不因 Quarkus 回滚删除；用户确认方案 A 时可一并确认这些边界。
