# Go Backend Hardening Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox syntax for tracking. The user approved方案 A and its single implementation owner on 2026-12-01.

**Goal:** 修复审计 G01–G14，保留正常接口契约，提供可复现的故障与并发验证。

**Architecture:** 沿用现有 handler/service/repo；统一财务授权，显式传递事务；持久账本领取、完成和对账共享所有权。RAG 任务和向量写入使用同一处理代次，输入兼容只处理声明的时间字段。

**Tech Stack:** Go/Gin/go-zero/GORM/MySQL/Redis/Kafka/Elasticsearch；不更换依赖版本。

**Spec:** `docs/superpowers/specs/2026-12-01-go-backend-hardening-design.md`。

## Global Constraints

- 生产修改仅限 Go 后端及必要的迁移、测试和文档；保留现有用户文件。
- 初次实施阶段保留当前工作区差异、不创建工作树。用户随后于 2026-12-01 授权提交、推送并跟进 CI；该授权不包含部署或真实业务库迁移。
- 所有数据库实验使用独立测试数据库。MySQL helper 无显式测试 DSN 时跳过，禁止 fallback 到 traffic。
- 普通 JSON 默认 1 MiB；文件上传保留 parser 8 MiB 限制及 multipart 余量；不采用破坏 SSE 的统一短 WriteTimeout。
- 通用支付角色 SUPER_ADMIN/ADMIN/FINANCE；driver 例外仅本人并验证罚款归属。
- 无效/停用刷新凭据 401；依赖故障 503；208/409 幂等响应保留。
- 新字段通过前向/回滚 SQL 迁移，不自动修改真实库。混合运行时旧写者保证边界必须披露。

## Review Focus

- 重试者接管后旧请求完成：旧 claim 不能写终态或提交业务，任务 2 覆盖。
- Refresh/Logout 数据库失败而 access blacklist 正常：返回依赖失败且尽可能撤销 access，任务 1 覆盖。
- 嵌套自由文本、日期型密码、超过 JS 精度的整数：仅时间字段改变，任务 4 覆盖。
- 人工 requeue 与延迟向量请求并发：旧处理代次不能覆盖新结果，任务 5 覆盖。
- ledger 显式事务使用 releasingTx：所有查询和写入不得从事务外借连接，任务 2 覆盖。

## Task 0: 独立测试数据库与红灯基线

**Files:** 新增 `project/internal/testutil/mysqltest/mysqltest.go`；修改 `project/internal/reliability/{ledger_mysql_test,ledger_pool_test}.go`、`project/configs/gorm_timeout_test.go` 的基础设施选择。实验产物放 `artifacts/backend-hardening-2026-12-01`。

**Interfaces:** `mysqltest.Open(t testing.TB, models ...any) *gorm.DB` 从 `GO_TEST_MYSQL_DSN` 连接测试服务器，为每个用例创建 `go_hardening_test_<随机值>` 数据库；清理仅该数据库；缺少 DSN 时 Skip。测试 DSN 不使用生产环境变量。

- [x] 在仓库内初始化本机独立 MySQL datadir，监听 127.0.0.1:13306；Docker 若不可用不影响本机隔离实例。
- [x] 基础设施 helper 创建隔离库并迁移所需测试模型；替换所有 hardcoded traffic 测试连接。
- [x] 将阶段 1 的认证/支付审计探针转为正式测试，运行 `go test -run 'TestAudit(Refresh|Logout|Payment)' ./project/internal/handler ./project/internal/service/auth`，观察原缺陷失败。
- [x] 验证新 helper 的测试数据库名及清理范围，记录红灯输出。

## Task 1: 支付与会话安全（G01–G04）

**Files:** 修改 `handler/payment_controller.go`、`handler/auth_handler.go`、`service/auth/{auth_service,refresh_token_service}.go`、`repo/refresh_token_repo.go`、`internal/app/http.go`；新增对应 regression/transaction tests。

**Interfaces:** `PaymentFineSource.GetFineByID(string) (*domain.FineInformation,error)`；controller `WithFines(source PaymentFineSource)`；`auth.IsCredentialError(error) bool`；刷新签发 helper `newRefreshToken(userID uint64) (string,*domain.RefreshToken,error)`。

- [x] 写本人/他人 driver 罚款、各通用支付路由的 USER 拒绝及 FINANCE 成功测试；断言错误请求不调用修改服务。
- [x] 写 Disabled 刷新、DB 查询失败 503、Logout 撤销失败、同一令牌并发仅一成功、Insert/Commit 失败回滚测试；先观察失败。
- [x] 通用路由注册财务能力 middleware；driver 入口校验 Profile 和 Fine 归属。将实际 fine service 注入 controller。
- [x] 签发只用当前 tx InsertTx；撤销同时检查过期；not-found 与依赖错误分开；Logout 合并独立撤销结果；HTTP 分类凭据/依赖错误。
- [x] 运行 handler/auth 全包测试和隔离 MySQL rollback/并发用例，记录通过。

## Task 2: 持久幂等与原子完成（G05/G06/G12/G13）

**Files:** 修改 `reliability/{ledger,ledger_acquire}.go`；新增 `reliability/ledger_claim.go` 和迁移 `database/migrations/000004_go_ledger_claims.{up,down}.sql`；修改 payment/fine/deduction/appeal 及所有 shared.CheckIdempotency 调用者。

**Interfaces:** `reliability.Claim{ID,Key,Generation,Owner}`；`Acquire(db,key,businessType,method,path,fingerprint string,businessID *int64) (Claim,error)`；`Complete(tx *gorm.DB, claim Claim,businessID int64) error`；`Fail(db *gorm.DB,claim Claim,cause error) error`；`Run(db,key,businessType,method,path,fingerprint string,write func(*gorm.DB)(int64,error)) error`；`PayloadFingerprint(any) (string,error)`；`shared.WithIdempotency(db,key,operation string,payload any,write func(*gorm.DB)error) error`。

- [x] 写 FAILED/超时重试双请求单胜者、旧 claim 完成/失败拒绝、业务写完后完成失败回滚、支付状态正确终态、依赖对账失败不重放测试；旧代码先失败。
- [x] 增加 go_generation/go_owner/go_error 列；Acquire 条件更新已读代次/状态，持久保留指纹；历史未知 PROCESSING 不自动重试。
- [x] Run 领取后在同一事务内锁定并验证 claim，执行业务及 Complete；失败只对自己的 claim 标记；Complete/Fail/Reconcile 均使用所有权条件。
- [x] ledger callback 识别事务 wrapper，回归证明显式 Ledger Transaction 不二次借池；保留 200ms 获取连接边界。
- [x] 所有业务服务显式用 tx 写入和完成；shared 调用者统一复用账本，空 key 保留原来的非幂等调用；生成指纹包含目标和实际写字段，排除服务器时间。
- [x] 运行 reliability/service 全包与隔离 MySQL 故障/并发测试；发布 Kafka 保留提交后 best-effort。

## Task 3: 工作流条件更新（G07）

**Files:** 修改 `service/statemachine/workflow_state_machine_service.go`、payment 状态内部更新；新增 workflow concurrency tests。

**Consumes:** Task 2 `Run/Claim`，业务更新使用同一 tx。

- [x] 写 START/CANCEL、APPROVE/REJECT 竞争、零行更新、同 key 不同 reason、支付读状态与更新状态一致测试并运行红灯。
- [x] 状态计算与 `WHERE id AND current_status/version` 使用同一快照；零行返回冲突；事件和 reason 纳入指纹；状态/账本同事务完成。
- [x] 跑工作流包、handler 契约及真实并发测试。

## Task 4: 输入与登录并发（G08/G09/G14）

**Files:** 修改 `handler/flexible_time.go`、`reliability/edge.go`、`cmd/app/main.go`；新增 request-body middleware 与 focused tests。

**Interfaces:** `handler.RequestBodyLimit(maxJSON,maxUpload int64) gin.HandlerFunc`；时间字段由实际 domain/DTO schema 确定，保留非时间字段的原始 JSON token。

- [x] 加入日期型密码/内容、嵌套自由对象、整数精度、读取失败、超限 413、并发登录、限流过期回收和 SSE 测试，观察红灯。
- [x] 在任何 ReadAll 前应用 body 限制；日期 token 只在声明的时间字段处理；原时间契约继续通过。
- [x] 登录 bucket 更新结束立即解锁，再进入 handler；过期 bucket 清理并限制容量；解析失败明确返回，保留限流配额。
- [x] 配置 ReadHeaderTimeout/IdleTimeout；不设置破坏 SSE 的统一短 WriteTimeout；验证大上传和流式输出。
- [x] 运行 handler/reliability/cmd/app 全包测试。

## Task 5: RAG 有限重试和持久领取（G10/G11）

**Files:** 修改 domain/rag、repo/rag_repo、service/rag task/chunk/types、gozero/rag/elasticsearch/runtime；新增 `000005_rag_processing_lease.{up,down}.sql`、lease/race/ES tests。

**Interfaces:** store 增加事务化 `ClaimTask(ctx,id,owner string,now time.Time,ttl time.Duration) (*domain.RagEmbeddingTask,error)`、`FinishTask(ctx,task,chunk,vector metadata)` 的所有权更新及 `Requeue` 代次更新；`RagChunk.ProcessingGeneration int64`、`RagEmbeddingTask.LeaseOwner/LeaseUntil/ProcessingGeneration`；vector `IndexChunk` 使用 chunk 处理代次作为外部版本。

- [x] 转入审计 RAG 失败探针；新增两个 processor 单胜者、RUNNING 到期恢复、旧 owner 完成拒绝、requeue 与向量延迟写、not-found/临时 DB 错误分类测试，观察红灯。
- [x] 查找只对明确 not-found 创建/poison；其他错误有限重试。所有领取、重排、完成均由 store 的原子接口执行，内存 test stores 实现相同契约。
- [x] 每次领取/显式重排推进 chunk 代次；有效 RUNNING 不因 Ensure 重置；失败保存或进程退出可通过过期租约恢复；terminal 写校验 owner/代次。
- [x] ES 使用处理代次的版本条件，旧结果不得覆盖；复用已有索引迁移入口，记录旧索引所需迁移条件；隔离验证实际 ES 行为。
- [x] 运行 RAG unit、MySQL 双 processor、实际 ES 条件写及重启恢复测试。

## Task 6: 交付验收

- [x] 用隔离 DSN 跑 `go test -mod=readonly -count=1 -timeout=120s ./...`，列出跳过用例及原因。
- [x] 跑 `go vet -mod=readonly ./...`；编译 cmd/app 和 cmd/gozeroapi 到 artifacts；重点包 `go test -race`。
- [x] 新鲜只读 reviewer 检查当前 diff、Spec/Standards/Implementation Quality/Verification & Evidence 四轴；修复重要发现并重新验证。
- [x] 更新本计划和执行记录，说明迁移顺序、回滚、混合写者边界和实际测试结果；不把缺失验证标成完成。

执行记录：`artifacts/backend-hardening-2026-12-01/progress.md`。用户已经授权方案 A 的实施；本计划是既有路线的实现细化，不再请求重复批准。

最终验收于 2026-12-01 完成。结果、评审修复、执行取舍和限制见 docs/superpowers/reports/2026-12-01-go-backend-hardening-report.md；测试证据保持在既有执行记录目录。代码、迁移和文档未提交，未部署。

## Task 7: 提交、推送与 CI（新增授权）

1. 核对已验证文件清单和当前差异，运行与现有 CI 对应的 Go vet/build/test；只暂存本次改造文件。
2. 提交并正常推送到现有 main 分支，不强制推送。
3. 跟进该提交对应的完整 CI；失败时读取日志并处理本次改动导致的问题，记录最终结果。

新增授权由用户“那就提交推送上去过CI吧”提供；原先的未提交状态是初次本地交付记录，提交及 CI 结果更新到既有执行记录。
