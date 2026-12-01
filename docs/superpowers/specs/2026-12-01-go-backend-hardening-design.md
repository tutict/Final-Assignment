# Go 后端隐藏问题审计与分步改造设计

日期：2026-12-01。审计基线：`5dc5104d0bdd619f320bed98de1d4c30aff8ff08`。

状态：用户于 2026-12-01 明确批准方案 A 进行实施。执行细节和进度由 `docs/superpowers/plans/2026-12-01-go-backend-hardening.md` 及其执行记录维护。

## 目标与范围

用户要求：先发掘 Go 后端隐藏问题，再制定分步计划并改造。

本设计针对 `final_assignment_backend_go` 的生产入口、认证、支付、幂等账本、工作流、请求体处理及 RAG 任务。重点是普通成功路径测试不容易发现的权限、并发、事务和失败恢复问题。本次不是整个仓库或所有依赖的穷尽审计。

成功条件：每个修复都有能够触发原缺陷的回归检查；原有正常用户流程和响应结构仍然可用；不再把未完成的业务、撤销或任务当作成功；并发场景只有正确的请求取得修改权。

保留现有 Gin/go-zero、GORM、MySQL、Redis、Kafka、ES 技术栈和路由。保留 Spring 对齐的有效接口约定；现有越权、假成功和数据错误属于需要纠正的行为。前端及 Java 后端仅作为契约参考，当前改造范围不包含修改它们。

不包含生产部署、提交或推送、修改真实业务数据、替换整个框架。现有未跟踪的缓存、测试产物及简历文件属于用户已有工作，不能纳入改造或清理。

## 已观察证据

### 测试基线

- 工具链：`go1.27.2 windows/amd64`；模块声明 `go 1.25.0`。编译缓存和模块缓存使用仓库内已有目录。
- 原始 `go test -mod=readonly -count=1 -timeout=90s ./...` 在 `GOPROXY=off` 下退出 1：缺少 `theine-go` 依赖。其他已运行包通过。
- 随后的 JSON 基线记录了 24 个测试包通过、252 个顶层测试通过；缓存组件仍因缺少传递依赖失败。补齐 `theine-go`、`xxh3`、`cpuid/v2` 后，单独执行缓存组件测试命令退出 0，该包没有测试文件。这些结果不能合称为一次完整的全量通过记录。
- JSON 基线中跳过了两个 Baidu 搜索子用例和 `TestRuntimeLiveElasticsearchMySQL`。部分现有 MySQL 测试会连接本机 `traffic` 数据库，因此后续数据库故障与并发实验必须使用隔离数据库，不能直接重复默认测试修改业务状态。
- Go telemetry 尝试写宿主目录时出现权限警告。该警告与上述产品缺陷分开记录。
- 修正证据文件扩展名后，`go vet -mod=readonly ./...` 已执行并退出 0。最初复现文件采用 `.go` 扩展名，导致 Go 全量扫描证据目录时出现包冲突，已改为 `.go.txt`，不改变生产包的文件清单。

基线日志：`final_assignment_backend_go/artifacts/backend-audit-2026-12-01/baseline.jsonl`。

### 隔离复现

通过 Go overlay 给原包临时增加测试，不修改生产源码；服务和存储使用合成数据、GORM 回调及内存替身。以下 8 个顶层探针全部按预期失败，证明原实现不满足对应边界条件。其中支付探针包含 6 个 HTTP 子用例。

| 探针 | 实际观察 |
| --- | --- |
| `TestAuditPaymentGenericRoutesRejectOrdinaryUser` | 普通 USER 请求支付列表、单条读取、删除、创建、更新、状态更新，分别得到 200/200/204/201/200/200，均调用了业务服务 |
| `TestAuditRefreshRejectsDisabledAccount` | 状态 Disabled 的合成账号获得新 access token 和 refresh token，返回错误为 nil |
| `TestAuditRefreshRotationUsesSingleTransaction` | 撤销和新令牌插入使用了不同的 GORM 事务连接对象 |
| `TestAuditLogoutPropagatesRevocationFailure` | 撤销回调返回合成错误后，Logout 仍返回 nil |
| `TestAuditDateNormalizationPreservesOpaqueStrings` | username、password、content 中的日期字符串全部被追加时间和时区 |
| `TestAuditLoginLimiterDoesNotSerializeHandlers` | 第一个账号的 handler 阻塞时，第二个账号一秒内无法进入 handler；释放第一个请求后两个请求结束 |
| `TestAuditRagTransientReadFailureRemainsRetryable` | 合成数据库读取超时把任务置为 POISONED |
| `TestAuditRagPostIndexSaveFailureCanRecover` | 向量写入后的 chunk 保存失败把任务留在 RUNNING，下一次 runnable 查询为 0 |

输出：`final_assignment_backend_go/artifacts/backend-audit-2026-12-01/probes.txt`。
输入：同目录中的 `*_probe_test.go.txt` 与 `overlay.json`。

复现命令在 Go 模块目录执行；overlay 包含本机绝对路径，迁移环境时需重新生成：

```powershell
$env:GOCACHE = "$PWD\.gocache"
$env:GOMODCACHE = "$PWD\.gomodcache"
$env:GOTOOLCHAIN = 'local'
$env:GOPROXY = 'off'
go test -mod=readonly -overlay artifacts/backend-audit-2026-12-01/overlay.json -run '^TestAudit' -count=1 -timeout=30s -v ./project/internal/handler ./project/internal/reliability ./project/internal/service/auth ./project/internal/service/rag
```

这些复现证明应用层行为和事务路由，尚不证明真实 MySQL 的回滚、锁竞争、ES 写入或进程重启恢复。

## 问题清单

P1：权限、令牌撤销或业务一致性问题，优先修复。P2：输入正确性、可用性和任务恢复问题。静态确认项已有明确调用链，但仍需故障注入或真实隔离数据库复现；不能与已运行探针混为一谈。

### G01 / P1：支付通用入口缺少授权

位置：`project/internal/handler/payment_controller.go:76,94,123,141,156,166,230,290`；`project/internal/handler/access_policy.go`。

通用 CRUD、按罚款查询和搜索入口没有角色检查，path policy 也没有覆盖 `/api/payments`。只有 driver 入口调用了 `canAccessDriver`，不能保护其他入口。已运行探针确认普通 USER 可以触达通用服务。

契约依据：现有 Spring `controller/business/PaymentRecordController.java` 类级 `@RolesAllowed({"SUPER_ADMIN", "ADMIN", "FINANCE"})`；driver 方法单独允许 USER 并检查归属；Go 已有 `ResourcePayments` 的财务读取角色表。

改造边界：通用入口统一使用 SUPER_ADMIN/ADMIN/FINANCE；保留 driver 方法的本人读取及支付例外，额外验证所关联的罚款确实属于该驾驶员，不能仅信任 path 或 body 的 driverId。

### G02 / P1：刷新接口绕过账号停用状态

位置：`project/internal/service/auth/auth_service.go:194`。

Login 检查 `isActiveUser`，持久化 Refresh 在查询账号后直接签发令牌。停用账号持有旧 refresh token 时仍可继续获得会话。已复现。

改造边界：签发前检查当前账号状态及存在性；拒绝时不能轮换旧令牌或产生新令牌。只有明确 not-found 才采用兼容查找，数据库/上下文错误原样分类向上传播；账号查询的所谓 legacy 路径仍映射同一张 sys_user 表，不能据此假设有两个账号来源。Refresh handler 对无效/停用凭据返回 401，对依赖不可用返回 503，不能让客户端因数据库抖动误清理有效会话。生产默认启用持久化刷新服务；未注入服务的历史 fallback 需单独记录并验证，不以放宽生产约束来维持它。

### G03 / P1：刷新轮换事务没有包含新令牌插入

位置：`project/internal/service/auth/refresh_token_service.go:56,90`；`project/internal/repo/refresh_token_repo.go:24`。

Transaction 中调用 `createRefreshTokenFor`，它最终调用原 repo 的 Insert；现有 InsertTx 未使用。已复现连接对象不同。外层提交失败可能留下孤立的新令牌；池满且只有一个可用连接时，持有事务再从原池插入也可能阻塞。

改造边界：生成密文与持久化分开；撤销和新令牌 InsertTx 使用同一个 tx。撤销条件还应涵盖未过期，以防事务前检查与消费之间跨越过期时间。真实回滚和并发消费必须在隔离 MySQL 验证。

### G04 / P1：登出忽略 refresh token 撤销失败

位置：`project/internal/service/auth/auth_service.go:249`。

`RevokeUserTokens` 错误被 `_ =` 丢弃。即使数据库撤销失败，客户端仍看到成功；仍有效的 refresh token 可重新取得会话。已复现。

改造边界：尽可能尝试必要的撤销动作，返回实际失败，并把凭据错误与依赖错误分开映射，避免把数据库失败伪装成 401 或成功。不能声称 Redis 与 MySQL 操作是一个原子事务。

### G05 / P1：幂等重试领取没有并发条件

位置：`project/internal/reliability/ledger.go:40,114`。

两次读取 FAILED 或过期 PROCESSING 的请求均可通过 Decide，再分别用无条件 Save 置为 PROCESSING，两者都认为取得了修改权。首次 INSERT 的唯一键只保护首次领取。静态确认，现有并发测试仅覆盖首次 INSERT。

改造边界：按已观察的状态和版本/更新时间执行条件 UPDATE，只允许一个 RowsAffected=1 的领取者；失败者重新读取后返回冲突或进行中。领取、终态写入、失败标记和对账必须使用同一份领取代次/所有权条件：旧执行者不能完成或标记失败一条已被新请求领取的记录。指纹必须覆盖业务类型、操作、目标记录和影响写入的字段，不能只比较部分 payload。

代理提出的内部选择：领取返回包含 key、代次和 payload 身份的 claim，完成/失败 API 显式接收 claim，并通过条件 UPDATE 校验代次；对账也校验所读代次。新增列时采用与共享 schema 兼容的前向迁移。旧 Java/其他运行时若仍无条件写该表，不能宣称混合写者拥有相同的所有权保证；这需要兼容性验证，必要时另行协调那些运行时，当前不授权修改它们。

### G06 / P1：业务成功与账本成功分开提交

位置：`project/internal/service/payment/payment_record_service.go:39`；`project/internal/service/offense/fine_information_service.go:32`；`project/internal/service/appeal/appeal_management_service.go:32`；`project/internal/reliability/ledger.go:74,139`。

Reserve、业务写入、MarkSuccess 分开执行。业务落库后，MarkSuccess 失败或进程退出会留下 PROCESSING。创建时 BusinessID 通常为 nil；超时后自动 Retry 或 Reconcile 标记失败会允许再次创建。查询数据库失败也被 `ledgerRowExists` 当成不存在。静态确认。

改造边界：同一数据库里的业务写入和账本完成共享事务；事务中验证当前 claim 所有权，失去所有权时回滚业务写入；保留稳定指纹和失败原因的独立语义；对不确定的历史记录不自动重放，不把数据库查询错误变成“业务不存在”。

现有 borrowLedgerConn 仅识别 *sql.Tx，而 NewLedgerPool 对 ledger 事务返回 releasingTx 包装。正式回归必须在安装实际 callbacks/pool 的显式 Ledger Transaction 内执行查询、业务写入和账本终态，确认全过程仍使用该事务且不二次借池。不能仅靠 repo 方法接收 tx 参数的测试通过就认定原子性成立。

Kafka 当前契约是发布失败计数、业务仍成功；可靠 Outbox 属于另一个交付保证，不能在本次偷偷改变该契约。如需保证业务事件不丢失，应另行明确接受条件。

### G07 / P1：工作流状态更新会覆盖并发状态

位置：`project/internal/service/statemachine/workflow_state_machine_service.go:188,240`。

先读取状态，后按 ID 更新，WHERE 不包含原状态或版本，也不检查零行更新。并发 START/CANCEL 或 APPROVE/REJECT 可以各自基于旧状态成功；不同幂等键不会互相阻止。静态确认。

改造边界：当前状态/版本参与条件更新；零行更新返回工作流冲突；状态和账本完成沿用 G06 的事务边界。reason 应进入申诉事件指纹。支付状态计算也必须使用参与条件更新的同一份状态。

### G08 / P2：日期兼容层改写普通字符串

位置：`project/internal/handler/flexible_time.go:19,39`。

正则匹配全部带引号的日期值，没有字段或类型边界。日期形式的密码、用户名、AI 内容及 JSON key 都可能被修改。已复现。文本密码更新与 JSON 登录采用不同处理路径时会产生不能登录的情况。

改造边界：只规范已声明的时间字段；优先基于实际 DTO/schema 的时间字段处理，保留数字精度及非时间内容。保留现有本地日期、带小数秒和 +08:00 契约。不能用“所有名称以 Date/Time 结尾”的猜测识别字段。

### G09 / P2：登录限流把认证处理串行化

位置：`project/internal/reliability/edge.go:39,51,62`。

mutex defer 解锁在 `c.Next()` 之后执行，锁覆盖数据库、bcrypt 和令牌签发。不同账号/IP 也互相阻塞。已用两个不同账号/IP 和通道屏障复现。

改造边界：锁只保护 bucket 检查与更新；在任何下游 handler 或响应写入之前释放。保留现有账号/IP 配额、锁定时间和忽略不可信转发头的行为。

### G10 / P2：RAG 把临时读取失败当成数据缺失

位置：`project/internal/service/rag/rag_embedding_task_service.go:41,123`；`project/internal/service/rag/rag_chunk_service.go:19`。

chunk/document 查找的所有错误都触发 poison；EnsurePendingTask 与 UpsertChunk 又把任意查找错误当成不存在。临时数据库问题可能使任务不可重试或触发不正确的覆盖。读取超时到 POISONED 已复现。

改造边界：只对明确 not-found 采用创建/缺失策略；网络、上下文和数据库错误保留原因并进入有限重试或向调用者返回。已有的 poisoned 重置操作不替代自动错误分类。

### G11 / P2：RAG RUNNING 状态没有领取租约和失败恢复

位置：`project/internal/service/rag/rag_embedding_task_service.go:123`；`project/internal/repo/rag_repo.go` 的 `ListRunnable`。

任务先保存 RUNNING；向量索引后 chunk 保存或最终任务保存失败直接退出，未结束状态。ListRunnable 只选 PENDING/FAILED；进程内 atomic.Bool 不能在重启后恢复，也不协调多个实例。chunk 保存失败后的 RUNNING/runnable=0 已复现。

改造边界：数据库领取及过期恢复具有条件更新/租约所有者；失败路径保留可恢复状态；取消或进程退出由过期租约接管。需要显式区分未领取、运行中、已完成，不能仅扩大 ListRunnable 让所有实例同时执行 RUNNING。

代理提出的内部选择：每个 chunk 的处理代次单调递增，领取者保存 owner/代次，任务和 chunk 的完成写入校验该代次。EnsurePendingTask 不隐式重置正在运行的有效租约；显式 requeue 通过条件更新开启新代次，使旧完成写入失效。所有 Reset/Upsert/完成入口都纳入这一规则。

向量写入还需要携带处理代次，旧代次的延迟写入不能覆盖新结果。拟扩展内部 vector store 契约并使用 ES 的版本条件；仅按 chunk ID 幂等不满足该条件。若现有索引版本不能安全承接，沿用已有索引迁移服务准备新索引和别名切换方案，先在隔离环境验证，不直接改真实索引。重试同一已获准代次的副作用必须幂等，过期执行者不得写当前 chunk 的终态。

### G12 / P2：进程内幂等表在实际写入前永久消耗 key

位置：`project/internal/service/shared/helpers.go:24` 及其调用者。

CheckIdempotency 先记入 seen，后续验证/数据库失败没有释放或失败状态；同 key 重试必定 Duplicate。表无过期或大小约束，重启会丢失所有去重记录，多实例也各自记账。静态确认。

改造边界：复用经过 G05/G06 修复的持久账本，明确业务作用域、成功后 replay 与失败后 retry；空 key 的历史调用约定需保留或单独明确。不要另外再造一套重试状态机。

### G13 / P2：支付状态接口遗漏账本终态

位置：`project/internal/service/payment/payment_record_service.go:158`。

UpdatePaymentStatus Reserve 后更新并返回 FindByID，没有 MarkSuccess；失败也不调用 MarkFailed。成功请求仍处于 PROCESSING；重放得到进行中，之后对账仅因支付记录存在就可能将失败的状态更新认定成功。静态确认。

改造边界：状态更新成功与账本成功同事务，确定失败记录终态；同 key 的成功重放仍返回约定 208，不重新执行状态修改。

### G14 / P2：Gin 请求读取缺少大小和慢请求边界

位置：`project/cmd/app/main.go:246`；`project/internal/handler/flexible_time.go:25`；`project/internal/reliability/edge.go:112`。

Gin 创建 http.Server 时只设置 Addr/Handler；全局 JSON 兼容层与登录用户名提取会无界 ReadAll。go-zero 配置中的 MaxBytes 不会自动限制这个 Gin server，上传限制也仅见于 go-zero 路由。限流账号/IP bucket 无清理。静态确认。

改造边界：请求体限制必须在第一次读取之前生效；普通 JSON 默认 1 MiB，上传按现有 parser 的 8 MiB 文件限制及 multipart 余量独立处理；添加 ReadHeaderTimeout/IdleTimeout，并验证慢请求和连接中断。流式 AI 响应不能被统一短 WriteTimeout 破坏。bucket 使用过期清理及明确容量策略。

## 改造方案选择

推荐方案 A：在现有模块边界逐项修复，先增加回归检查，再修正实现，逐阶段验收。复用角色表、repo 的 tx API 和持久账本。优点是可回滚、行为差异可解释、前端兼容范围清楚；代价是账本与 RAG 接口需要有针对性的内部调整。

方案 B：统一替换 handler/service/repo 架构或迁移整个框架。能同时整理重复代码，但涉及所有接口、启动配置和跨后端约定，修复原因与结构变更难以分离。本次不推荐。

用户已批准方案 A 进行实施，保留这里记录的技术边界和验收条件。

## 分步改造路线

| 步骤 | 范围及依赖 | 验收与退出条件 |
| --- | --- | --- |
| 0. 固定复现与隔离环境 | 将上述探针转为对应包的正式回归测试；建立独立 MySQL 测试数据库/容器，禁止全局修改 `traffic` | 原代码下明确红灯；测试自己的数据可完整清理；记录全部跳过项 |
| 1. 修复支付和会话边界 | G01–G04；handler/access policy、auth service、refresh repo。不依赖账本改造 | USER 通用支付入口 403 且不调用服务；本人 driver 入口保留，关联他人罚款拒绝；Disabled 刷新无新令牌；撤销失败不成功；refresh 并发仅一胜者且插入/提交失败整体回滚；刷新 DB 故障返回 503 而不是 401 |
| 2. 修复幂等领取与事务完成 | G05、G06、G12、G13；账本、tx pool、payment/fine/deduction/appeal 和 shared 调用者。依赖步骤 0 | FAILED/超时领取并发仅一胜者；旧领取者、重试者和对账不能互相覆盖终态；实际 releasingTx/callbacks 下无二次借池；提交失败无孤立业务写入；正确 replay/conflict；依赖查询错误不转失败重放；支付状态账本终态完整；记录混合运行时写者的验证边界 |
| 3. 修复工作流并发 | G07；workflow service 及支付状态更新。依赖步骤 2 | 同原状态的冲突事件仅一个成功；删除/零行更新不会成功；reason 变化触发指纹冲突；更新与账本同事务 |
| 4. 修复请求处理与登录并发 | G08、G09、G14；日期 DTO/schema、入口 body limit、http.Server、login buckets | 日期型密码/内容原样保留；时间字段原用例继续通过；不同登录并发进入；超限 413，读取错误明确响应；SSE 和文件上传回归通过；bucket 过期可回收 |
| 5. 修复 RAG 错误分类和任务恢复 | G10、G11；RAG stores/task/chunk/runtime/vector 契约。依赖隔离 DB；租约列和索引格式变化增加迁移及部署顺序说明 | 临时错误可有限重试；真正缺失才按契约 poison；保存失败与重启可恢复；双实例仅一领取者；Ensure/requeue/reset/完成共享代次规则；旧租约不能覆盖新任务、chunk 或向量结果；向量重试按 chunk ID 和代次幂等 |
| 6. 整体验收 | Go 包测试、编译、vet、重点 race、隔离 MySQL 故障/并发、按条件启用 RAG live、HTTP 契约 | 明确列出已运行、未运行、跳过与原因；四个评审轴通过后才声称范围内完成；保留日志、差异及回滚说明 |

执行时，每阶段先产生可失败的测试、再修复对应根因并验证；步骤 1 的各项修复可独立回滚。每一步都不应把尚未执行的后续验证说成已通过。

## 内部设计约束

- 支付授权在单一策略来源表达；通用财务能力与 driver 本人例外分开，不能让局部例外绕过其他入口。
- tx 必须显式传入实际写入位置；不用修改共享 service/repo 字段临时指向 tx，避免并发污染。
- 必须区分“失败且无业务效果”和“结果未知”。无法证明没有落库时不允许盲目自动重做。
- 账本升级遵循共享 MySQL schema 和跨后端既有列；新增字段需要迁移兼容说明及独立评审，不能静默 AutoMigrate 真实库。
- 日期兼容只在明确时间类型/字段处理；不能改变不透明字符串、JSON 数字精度及嵌套自由内容。
- RAG 自动恢复需要持久领取所有权；临时错误不等于 not-found；终态写入失败必须有租约接管路径。
- 所有权不仅约束领取，也约束完成、失败标记、对账、人工 requeue 和外部向量副作用；迁移和旧写者的兼容验证不能省略。
- 不新增没有具体故障依据的 fallback、无限重试或第二套状态存储。Kafka best-effort 契约保留。

## 评审与执行状态

实现机制核对（Research Brief，2026-12-01）：只核对事务句柄和向量版本条件是否可行，不把文档当作本项目运行证据。GORM 官方 Transactions 文档要求事务内部使用 tx，并说明回调错误回滚、nil 提交；本机 `gorm@v1.31.2/finisher_api.go` 也已核对。Elastic 官方 8.11.2 客户端 VersionType 文档区分严格更高的 external 与可接受相同版本的 external_gte，并提示后者需要谨慎使用。后续实现不能把外部版本冲突统一当作重试成功，必须验证代次及内容身份。

来源：`https://gorm.io/docs/transactions.html`；`https://artifacts.elastic.co/javadoc/co/elastic/clients/elasticsearch-java/8.11.2/co/elastic/clients/elasticsearch/_types/VersionType.html`。仓库 compose 使用 ES 8.11.0，Go 客户端为 8.19.7 且包含 WithVersion/WithVersionType；这些证据仅证明接口选择有依据，实际服务版本、索引迁移和条件写语义仍需步骤 5 的隔离测试。官方 8.11 index REST 页面本次无法由浏览工具读取，未据此声称该页面已验证。

LoopPilot 选择单一实现负责人按阶段执行的 Lightweight 路径，配合一次有边界的独立设计检查。风险较高，必须保留权限、数据及兼容性的验证深度；当前不需要并行实现或独立集成交付，因此不创建 Full Loop 文件组。若迁移、跨运行时契约或所有权要求使该路径不再足够，先重新评估再推进。

原生宿主没有暴露 Plan/Todo 工具，本文件的路线是当前唯一持久计划提案，不另建竞争计划。产品修改 0 个文件；当前新增 1 个设计文档，复现代码和输出在已忽略的 artifacts 下。

评审轴：Spec（请求范围和顺序）、Standards（仓库/技能/权限约束）、Implementation Quality（设计的模块边界和失败语义）、Verification & Evidence（复现、基线和未满足验证）分别检查。设计检查不能替代修复后的代码评审。

独立设计检查结果：第一轮指出终态所有权、RAG 重排/向量副作用及刷新错误分类三处遗漏；已补充并由同一只读 reviewer 再次核对。第二轮四轴均为设计范围内通过，结论为没有剩余重大设计问题。该 reviewer 没有运行测试；真实回滚、并发、ES 和重启验证仍未完成，也没有批准产品实施或父任务完成。

授权：用户明确选择方案 A 进行实施，设计批准门槛已满足；按已批准顺序推进本地修改与验证，无需重复请求设计批准。
