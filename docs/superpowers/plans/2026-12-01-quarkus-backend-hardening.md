# Quarkus Backend Hardening Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Checkbox steps track the approved route. The user confirmed方案 A on 2026-12-01; use one implementation owner and a final independent review.

**Goal:** 修复 Q01–Q14，保持正常接口，证明真实权限/事务/并发/检索边界。
**Architecture:** 现有 REST/service/MyBatis；统一 Claim/LedgerExecutor，普通进度与操作账本分离；同快照状态更新；受影响实体直接读库；RAG 领取/代次/删除/检索共享持久协议。
**Tech Stack:** Java 25 / Quarkus 3.39.4 / MyBatis Plus / MySQL / Redis / Kafka / ES 8.11；依赖版本不变。
**Spec:** `docs/superpowers/specs/2026-12-01-quarkus-backend-hardening-design.md`。

## Global Constraints

- Quarkus、必要迁移/测试/文档；不改其他后端与前端。当前 checkout 的本地 codex/quarkus-backend-hardening 分支，保持未提交；未获新提交/推送/部署授权。
- 复用既有执行记录 `artifacts/quarkus-hardening-2026-12-01/progress.md`；不用依赖提交的技能脚本，不创建竞争计划或清理未提交证据。
- 实验仅新建本任务容器及 `quarkus_hardening_test_*` 数据库。显式 QUARKUS_HARDENING_MYSQL_URL/USER/PASSWORD，无生产 fallback；缺少 URL 时跳过集成类。
- 通用支付保留 SUPER_ADMIN/ADMIN/TRAFFIC_POLICE/FINANCE；USER 的 driver 创建/读取限本人，并校验罚款归属。不能通过财务角色 controller 自调用实现 USER 例外。
- 保留原必填/可选 key、正常 JSON 和 WS action。凭据 401，权限 403，冲突 409，既有重放 208/409，依赖 503。
- 账号 8 次/分钟、IP 40 次/分钟、锁 120 秒。容量实现取两个 map 各 10,000 桶，180 秒无活动回收，活动锁不逐出；用户名固定长度摘要。
- 指纹包括操作/目标/写字段，排除服务器生成字段；密码等凭据先做服务器密钥 HMAC，不把弱密码的快速公开摘要存入账本。
- quarkus_generation/owner/error/fingerprint、record_kind 迁移前置。LEGACY 保护；GENERAL 分类须核对来源/其他 owner，操作账本不由进度 CRUD 修改。
- RAG 通用 schema 复用 canonical Go 000005；已存在不重复，部分存在失败，Quarkus down 不删通用字段/计数器。单 Quarkus 协议不代表混合写者保证。

## Review Focus

- USER 自付经过真实 CDI 角色拦截；WS 调用登录不能绕过账号配额或阻塞事件循环中的业务调用。
- 外层 registerUser 回滚后已提交的 Acquire 可恢复；MyBatis/JDBC 业务与 SUCCESS 同一事务；回调故障不冒充无事务。
- 普通 progress 能正常编辑，但不能构造/删除/改写 LEGACY/LEDGER；请求不能通过改 kind/owner/指纹绕过条件更新。
- 旧付款事件不能用重新读到的 v2 覆盖 Waived；普通申诉 PUT 与 workflow 也必须竞争同一快照。
- RAG 相同代次不同内容不能“成功”；删除版本过期后旧 INDEX、延迟 DELETE、两实例旧 activeIndex 都不能造成错误可见结果。

## Task 0: 隔离设施与真实事务基线

**Files:** 新建 testutil/HardeningTestResource.java、HardeningTestProfile.java、TransactionProbeMapper.java、TransactionProbeBean.java，以及 reliability/TransactionBoundaryTest.java（均位于 Quarkus src/test/java/finalassignmentbackend）；诊断源集继续保留在 artifacts。
**Interfaces:** test resource `start(): Map<String,String>` 只为随机数据库返回隔离配置；测试 probe `commitPair(int id, boolean abort)` 通过实际 MyBatis/JDBC 写同一测试表并注册提交回调。

- [x] 启动仅本任务 MySQL 8.0、Redis 7、ES 8.11 容器（13316/16379/19210），记录 ID/label；不拉取或升级产品依赖。
- [x] 测试 resource 从公共 schema 提取 CREATE TABLE，在随机库内建立表；不执行原脚本的 USE/DROP/业务 INSERT。禁止其他数据库名；teardown 仅本随机库。
- [x] profile 关闭 dev services/scheduler，把全部外部地址指向隔离服务，配置 HTTP/WS 测试端口。运行 TransactionBoundaryTest，证明同连接写入、真实提交/回滚、提交后回调；记录实际组件边界。
- [x] 保存既有 228 pass/1 disabled 基线与 18 个原缺陷诊断；缺失 runtime 验证不能记作完成。

## Task 1: 权限、会话、限流（Q01–Q03/Q12）

**Files:** controller/AuthController.java、PaymentRecordController.java、service/auth/{AuthWsService,LoginAttemptLimiter,RefreshTokenService}.java、config/NetWorkHandler.java；新增 AuthFailure.java、LoginRateLimitedException.java；测试 controller/AuthAccessRegressionTest.java、service/auth/LoginLimiterRegressionTest.java、reliability/AuthHttpIntegrationTest.java。
**Interfaces:** limiter `reserveIp(String)` / `reserveAccount(String)`，legacy reserve 委托这两者且 IP 优先；`AuthFailure.credential(String)` / `dependency(Throwable)`；内部支付创建函数不带公共角色拦截。

- [x] 迁入本人/他人查询、Disabled 登录/刷新、DB 503、IP 拒绝不新增账号等红灯；补充部分撤销、过期/容量/活动锁、正常账户例。
- [x] 加入共有 AuthWsService 状态与账号配额检查；HTTP 只收 IP 配额；分类角色/DB 故障，分别尝试撤销；不要改变密码兼容或真实无效凭据响应。
- [x] driver 查询先 guard；driver POST 明确 USER 角色并使用内部创建函数，现有 fine 验证保留。真实 HTTP 证明 USER 自付成功、通用支付拒绝、他人 fine 无写入。
- [x] 真实 WS 请求验证同一配额；若反射业务阻塞事件循环，按该入口将调用移至工作线程，保持 requestId/正常响应并传播受控错误。
- [x] 跑 focused tests、全量 test/classes、隔离 AuthHttpIntegrationTest；所有新增断言先失败再通过。

## Task 2: 持久账本与进度隔离（Q04–Q06/Q08/Q09/Q14）

**Files:** 新建 reliability/{LedgerClaim,LedgerScope,LedgerFingerprint,LedgerStore,LedgerExecutor,LedgerHttp}.java、mapper 的领取/终态 SQL；修改 SysRequestHistory、SysRequestHistoryMapper、LedgerReconciliation、ProgressItemController、SysRequestHistoryService；新建 database/migrations/quarkus/000001_ledger_claims.{up,down}.sql、进度 DTO；所有原 HistoryReserve/WorkflowEventLedger/checkAndInsert/markHistory 调用者按 inventory 转入统一执行。
**Writer inventory:** admin SysUser/Role/Permission/UserRole/RolePermission/Settings/Dict/BackupRestore；driver DriverInformation/VehicleInformation/DriverVehicle；offense Offense/Fine/Deduction/OffenseTypeDict；appeal Management/Review；audit OperationLog；payment PaymentRecord；auth registerUser；对应 keyed controller、WS 和消费者。保存并核对 rg 生成的实际 inventory，不能只迁财务入口。
**Interfaces:** `LedgerScope(String businessType,String method,String target)`；`LedgerClaim(long id,String key,long generation,String owner,String fingerprint,LedgerScope scope)`；`LedgerExecutor.execute<T>(key,scope,payload,Supplier<T>,Function<T,? extends Number>)`；store acquire/business/fail 分立 REQUIRES_NEW，协调入口 NOT_SUPPORTED；DB 时钟管理租约/年龄，不依赖 JVM 时区猜测。

- [x] 写 managed FAILED/超时双重试单胜者、旧 claim 完成/失败拒绝、指纹保留/目标/作用域冲突、完成失败回滚、外层事务暂停的回归，先保存红灯。
- [x] 增加新列和受保护 kind；新记录区分 GENERAL/LEDGER，历史默认 LEGACY。不自动 classify 旧数据或改 Go 列。
- [x] 实现 Acquire 的锁/代次及 immutable 指纹；业务和 SUCCESS 在一个真实 MyBatis 事务，异常后只失败当前 Claim；未知/旧 kind 拒绝自动重放；对账不从业务行存在推断成功。
- [x] 将各原 keyed 入口变为一个 execute callback；移除原 reserve/mark/shouldSkip 分步调用与外部 action 暴露。空 key 按原接口走业务事务；所有成功后出站事件保持 best-effort。
- [x] GENERAL 受限 DTO/保留正常状态说明，服务器设置 kind/fp/actor/time，旧记录保护，创建者+payload 重放校验。update/delete WHERE 原 kind=GENERAL；不让 body 改类型或 owner。验证 USER 不能造 PAYMENT_STATUS/SUCCESS。
- [x] 原 payment PUT 等重放/冲突正确映射，未领取请求不得标 FAILED。注册角色分配和 SUCCESS 纳入同一 callback。
- [x] 跑真实 LedgerTransactionIntegrationTest/ProgressProtectionTest、全量；执行 up/down/legacy/Go 列保存验证并记录。

## Task 3: 同快照工作流（Q07/Q09）

**Files:** WorkflowController、PaymentRecordService、OffenseRecordService、AppealManagementService 及状态 mapper；新增 WorkflowConcurrencyTest。
**Consumes:** Task 2 executor；更新函数使用原状态/可用 version，不能重新读取新版本给旧事件背书；reason 属于请求身份。

- [x] 写 Waived/v2 与旧 Unpaid/v1 事件、START/CANCEL、APPROVE/REJECT、普通 PUT 交叉写、零行、reason 改变等红灯。
- [x] 事务内读一次状态，条件 SQL 更新；支付实际 MyBatis optimistic plugin 不重复增加 version；状态和 SUCCESS 同事务。
- [x] 普通编辑保持允许字段和角色，按原状态/version 更新；验证实际并发单胜者及正确 409。
- [x] 跑全量和真实 MySQL 并发/回滚 suite。

## Task 4: 权威实体读取（Q13）

**Files:** 受影响 service 的 mutable entity 主键 CacheResult/无用 CacheInvalidate；AfterCommitBoundary 及所有其生产 new() 调用点；测试 AuthoritativeReadIntegrationTest、AfterCommitBoundaryTest。

- [x] 写真实读-改-读和工作流更新读、旧缓存回填、registry 故障等回归；保留旧 key 错配的诊断证据。
- [x] 取消这些实体主键读缓存，清理无用失效；保留其他缓存及 blacklist。registry 依赖明确，获取/注册失败不能即刻执行副作用；只有确认无事务才立即执行。
- [x] 正常/回滚/并发读取验证；默认 cache Redis 不可用而 blacklist 正常时验证实体读边界。记录实际 DB 查询次数/耗时与成本。
- [x] 跑全量、真实事务/HTTP 读取和回调 tests。

## Task 5: RAG 持久领取与可见性（Q10–Q11）

**Files:** rag entity/mapper；MyBatisRagEmbeddingTaskStore、RagEmbeddingWorker、RagIndexingService 及其 nested services、RagBackfillJob、RagDocumentDeletionService、RagIndexManager/Mapping/ChunkSourceFactory、retrieval/ElasticsearchRagSearchBackend 与候选确认；测试 RagProcessingIntegrationTest、RagVersionIntegrationTest。
**Interfaces:** claim 返回已持有 owner/gen 的 task；complete/fail/requeue/delete 全部验证 owner/gen；persistent counter 分配正代次，统一事务锁顺序；INDEX source 的处理代次+操作指纹；DELETE 持新删除代次；query 只接受 DB 存在/EMBEDDED/代次匹配/ACL 允许的 hit。

- [x] 写两个 worker、过期接管、旧 owner/requeue/终态保存、临时读取失败不中断未分类 batch 等红灯；所有 task/chunk writers 纳入 inventory。
- [x] canonical schema 全缺/完整/部分存在预检；正确复用字段，保留计数器；claim/requeue/finish/delete 原子化，无无条件 reset/save 绕过。
- [x] 错误处理覆盖 claim 后 lookup/provider/index/finish；真实缺失 poison，临时错误有限重试/租约恢复；失去 Claim 不修改新请求，批次有时间预算。
- [x] INDEX/DELETE 严格版本，same-generation 相同指纹才重试成功，未知冲突不吞；两种删除写者分配新代次；向量写删走 alias。
- [x] 检索加 generation/DB 可见性检查，旧格式无有效代次不接受；实际 ES 缩短测试 gc_deletes 后验证迟到旧 INDEX 不可见、延迟 DELETE 不删重建结果。
- [x] 两实例 alias 切换、分批全量 requeue、恢复/计数器不回退、Quarkus rollback 不移除共享字段；真实 SQL/ES +全量测试。

## Task 6: 交付验收

- [x] 新鲜 `gradlew.bat --offline --console=plain test classes quarkusBuild`；配置明确，实际 Java/CDI augmentation 通过。
- [x] 真实 integration suite、全部故障/并发/权限/数据库读/迁移证据；明确原 disabled 和环境 gated 用例，不记作通过。
- [x] 一次新鲜只读 reviewer 对实际未提交 diff/新增文件做 Spec/Standards/Implementation Quality/Verification & Evidence 四轴及风险检查。重要问题一次修复并红→绿/全量，不把作者验收冒充独立复审。
- [x] 更新计划/执行记录、移交报告/迁移回滚/混合写者边界；差异/新增文件检查；清理仅本任务实例，保留证据和用户其他资源。

Task 6 证据：`post-review-test-build.txt` 退出 0；310 测试 / 309 通过 / 1 原禁用 / 0 失败错误。独立结论及作者修复分别见 `final-review.md`、`post-review-acceptance.md`；2 Important 红→绿修复，2 Minor 延期。三个本任务实例及专用匿名卷已清理，其他 15 个容器保留。实际分支/HEAD 与未提交交付边界在根 CHECKPOINT.md。

用户已经批准完整设计和路线；上述计划是既有授权的实现细化，不再请求重复确认。进度及决定仍在既有 artifacts 执行记录中。

## Task 7: 用户新增的独立验收、提交推送和 CI（2026-12-02）

用户指令：独立四轴 review 后，没问题再提交推送过 CI。此指令授权新的独立 review、必要修复、提交推送及通过 PR 触发和跟进 CI；业务部署/迁移不在本步骤。

本段保留发布前审核路线和当时的检查状态；提交后的实际执行状态、Git SHA、PR 与 CI 结果由既有 `artifacts/quarkus-hardening-2026-12-01/progress.md` 更新，根 CHECKPOINT.md 记录恢复入口，不提前勾选未观察的后续步骤。

- [x] 修复 R3 空白凭据分类、R4 持有领取的 INDEX 冲突恢复；真实 HTTP/SQL/ES 回归红→绿，完整测试和构建。
- [x] Quarkus CI 提供隔离 MySQL/Redis/ES、运行完整 test/classes/quarkusBuild、核对必需集成用例没有缺失/跳过并归档 XML。
- [x] 处理新独立 review 的 R5–R8 和真实配额测试暴露的失败审计缺失 IP：恢复提交后违法更新发布，创建测试证据目录，可信代理/真实 peer 配额，空注册 400，无效凭据 401；针对性红→绿及全新源码副本完整构建。
- [ ] 冻结提交候选，新的独立 reviewer 分别给出 Spec、Standards、Implementation Quality、Verification & Evidence 结论；有问题先处理和验证，未经 clean gate 不提交推送。
- [ ] 仅暂存审核范围内源码、测试、SQL、文档和必要 CI 文件，提交并推送当前 codex 分支，建立面向 main 的 PR 触发现有 CI。
- [ ] 跟进该提交 CI 至结果，处理必要失败，保存运行编号/结论；清理本轮测试资源，更新报告与恢复记录。
