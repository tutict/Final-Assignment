# Spring Boot Backend Hardening Report

Latest result: the **Docker validation at the end of this report** verifies real MySQL/Redis/Elasticsearch/Kafka, finds and fixes S18 following S01–S17. Earlier sections are historical snapshots. Final full suite: 113 suites, 500 tests, 499 passed, 1 original skipped, 0 failures/errors, BUILD SUCCESS; all eight real-service IT cases passed.

Date: 2026-12-16. Scope: `finalAssignmentBackend` only. Mode: Lightweight (high product risk, low coordination necessity — recorded before first edit in `artifacts/spring-hardening-2026-12-16/progress.md`).

## Result

Found 11 hidden problems (S01–S11), fixed S01–S06 this round with RED→GREEN evidence, and left S07–S11 documented as deferred. API contracts, dependency versions, schema, Go working-tree changes and untracked user files were not modified. No commit, push, deployment or migration was performed.

## Fixed findings

| ID | Problem | Fix | Evidence |
| --- | --- | --- | --- |
| S01 | Inactive/Locked/Expired accounts could log in and refresh tokens (`AuthWsService` did not read `SysUser.status`) | `requireActiveUser` rejects non-`Active` on login (after password match, generic 401 message, audit `ACCOUNT_INACTIVE`) and on refresh before token issuance | `AuthWsServiceHardeningTest` inactive login/refresh RED→GREEN |
| S02 | DB outage during login returned 401 `Invalid credentials` and counted as credential failure; `aggregateRoles` swallowed `DataAccessException` into empty roles | `aggregateRoles` rethrows `DataAccessException`; `validateLoginRequest` throws `IllegalArgumentException`; controller maps 400 `INVALID_ARGUMENT`, 503 `AUTH_DEPENDENCY_UNAVAILABLE` + `Retry-After: 1` without `recordFailure`, keeps 401 + failure accounting for bad credentials | `AuthWsServiceHardeningTest.roleDataAccessFailurePropagatesInsteadOfBecomingAnEmptyRoleSet`, `AuthControllerHardeningTest` |
| S03 | `/api/ws-ticket` and WS handshake treated blacklist `UNAVAILABLE` as not revoked (`isBlacklisted`), admitting revoked tokens while Redis was down | New `WsTokenAccessPolicy` (CLEAR→ALLOW, REVOKED→DENY, UNAVAILABLE→SHED); `NetWorkHandler` uses `inspect` + policy for both paths: 401 on DENY, 503 + `Retry-After: 1` on SHED | `WsTokenAccessPolicyTest` RED→GREEN; module compiles |
| S04 | Retry claim on `sys_request_history` reset PROCESSING unconditionally; concurrent retries could both run | New conditional SQL `claimProcessing` (id + deleted_at + observed status + observed updated_at snapshot); 0 rows → `IdempotencyInProgressException`; used by `LedgerHistoryReserve` and `PaymentRecordService` | `LedgerHistoryReserveRetryRaceTest` (8 threads, 1 winner/7 in-progress) RED→GREEN; real MySQL `SysRequestHistoryMapperProtocolIntegrationTest` |
| S05 | Failure marker overwrote SUCCESS rows (`SysUserService`, `OffenseRecordService`); `IdempotentRequestExecutor` marked failure when claim failed or when recording success failed | New conditional SQL `markFailedIfNotSuccess` (`business_status <> 'SUCCESS'`), wired into all four history writers; executor separates claim / action / success phases | `TerminalFailureMarkerTest`, `IdempotentRequestExecutorTest` RED→GREEN; real MySQL protocol test |
| S06 | RAG embedding tasks were claimed/finished with unconditional `updateById`; stale workers could embed/overwrite state; `updateById` ignored null `next_retry_at` | Conditional claim on `status` + `attempt_count`; completion/failure/poison fenced by `status=RUNNING AND attempt_count=myAttempt`; explicit SQL `SET NULL`; task SUCCEEDED fenced before chunk update | `RagEmbeddingServiceFencingTest` (claim lost, completion fence lost, failure fence lost) RED→GREEN; adapted `RagEmbeddingServiceTest` GREEN |

## Verification (directly observed)

| Command / suite | Result |
| --- | --- |
| RED focused run (`red-focused.txt`) | exit 1 — 20 tests, 15 failures, 0 errors (all intended defects reproduced by assertion failures) |
| `mvn -o -q -DskipTests compile` (`compile-green.txt`) | exit 0 |
| GREEN focused + existing suites (`green-focused.txt`) | exit 0 — 26 tests, 0 failures/errors, BUILD SUCCESS |
| Real MySQL mapper protocol + auth/WS integration (`integration-green.txt`) | exit 0 — 23 tests, 0 failures/errors, BUILD SUCCESS |
| Related regression suites (`related-green.txt`) | exit 0 — 52 tests, 0 failures/errors, BUILD SUCCESS |
| Full suite with Docker Desktop running (`full-mvn-test-docker.txt`) | exit 1 — 445 tests, 443 passed, 1 failure, 1 skipped, 0 errors; all tests covering this round's changes pass. Failure: pre-existing `OllamaEmbeddingConnectTimeoutTest.deadModelDoesNotKeepTheProviderTimeout` (timeout after 3000 ms against `http://192.0.2.1:81`; rerun `ollama-timeout-retry.txt` reproduces; `curl -m 5` to the same address times out under the Docker/WSL route). Not modified because it is unrelated to this round and changing the test to force green is not allowed. Skipped: pre-existing `ai_chat_stream_disabled_returns_503_with_api_response`. |

Environment note: the project's existing local `traffic_test` MySQL at `localhost:3306` was reachable, so the mapper protocol integration test actually ran; Docker/Testcontainers was not used for that focused run. The later full suite is recorded in the last table row above; the original statement that no full suite ran was stale and has been corrected.

## Changed files

- Main (11 modified, 1 new): `common/idempotency/IdempotentRequestExecutor.java`, `config/NetWorkHandler.java`, `controller/auth/AuthController.java`, `mapper/system/SysRequestHistoryMapper.java`, `rag/embedding/RagEmbeddingService.java`, `reliability/LedgerHistoryReserve.java`, `service/admin/SysUserService.java`, `service/auth/AuthWsService.java`, `service/offense/OffenseRecordService.java`, `service/payment/PaymentRecordService.java`, new `reliability/WsTokenAccessPolicy.java`.
- Tests: new `AuthWsServiceHardeningTest`, `AuthControllerHardeningTest`, `WsTokenAccessPolicyTest`, `LedgerHistoryReserveRetryRaceTest`, `IdempotentRequestExecutorTest`, `TerminalFailureMarkerTest`, `RagEmbeddingServiceFencingTest`, `SysRequestHistoryMapperProtocolIntegrationTest`; adapted `RagEmbeddingServiceTest` mocks to the conditional-update contract while keeping status assertions.
- Docs/artifacts: spec, plan, this report, `artifacts/spring-hardening-2026-12-16/*`.

## Deferred findings (open, not claimed fixed)

- **S07 (Medium):** `WorkflowController.triggerPaymentEvent` / `triggerAppealEvent` run `reserveWorkflow`, state calculation and `updatePaymentStatus` / `updateProcessStatus` outside one transaction, then `markSuccess`. Crash between business update and success marker leaves PROCESSING; replay after TTL hits "already in state" → 409.
- **S08 (Medium):** `AuthWsService.logout` is `@Transactional`; when Redis blacklist write fails, refresh-token revocation in MySQL rolls back while only the in-memory revocation remains. Refresh tokens stay valid in DB.
- **S09 (Medium):** `AuthWsService.login` is exposed as `@WsAction(action="login", allowAuthenticated=true)` and bypasses `LoginAttemptGuard`, which is only wired in `AuthController`.
- **S10 (Low):** `RagIndexingService.index` deletes removed chunk vectors before the DB transaction commits.
- **S11 (Low):** `TokenBlacklistService.localRevocations` is unbounded until entries are lazily touched after expiry.

Residual risk: the conditional `sys_request_history` predicate is Spring-local and does not provide a mixed Go/Quarkus/Spring writer guarantee; RAG fencing prevents stale overwrites but has no lease expiry for crashed RUNNING workers (existing requeue path remains).

## LoopPilot stop report

- **Completed work:** discovered S01–S11 in `finalAssignmentBackend`; fixed S01–S06 across 12 main files and added/adapted 9 test files; wrote design spec, step plan, this report and execution evidence.
- **Verification evidence:** RED 20 tests/15 assertion failures (`red-focused.txt`); compile exit 0 (`compile-green.txt`); focused+existing 26/26 pass (`green-focused.txt`); real MySQL mapper + auth/WS integration 23/23 pass (`integration-green.txt`); related suites 52/52 pass (`related-green.txt`).
- **Remaining gaps (December 16 snapshot):** S07–S11 deferred and open; full-module `mvn test` has the baseline timeout failure above; no independent four-axis review run for that round; Go/Quarkus mixed-writer compatibility not claimed; no lease expiry for crashed RAG workers.
- **Stop reason:** planned first slice (S01–S06) implemented and locally verified; further changes (S07–S11) need separate transaction/contract decisions and were explicitly deferred rather than silently modified.
- **Best next action:** tackle S07 (wrap workflow reserve + state transition + business update + success marker in one transaction with replay handling) and S08 (logout partial-failure contract), then run the full Spring test suite.

## 2026-12-18 续轮结果（S07–S13 快照）

已按现有计划完成 S07–S13：复核并修复五项遗留问题，新增并修复两项相邻问题。仅改动 `finalAssignmentBackend` 的 10 个生产文件（9 修改、1 新增）、9 个测试文件（8 新增、1 扩充），以及现有计划和本报告。保留前轮 Spring 修改、Cloud/Go/前端及其他用户文件；没有提交、推送、部署、依赖升级或数据库迁移。

| ID | 已确认的问题 | 本轮改造与证据 |
| --- | --- | --- |
| S07 | 工作流业务更新与幂等成功标记不在一个事务；成功标记失败后业务已经提交 | `WorkflowController` 使用 `TransactionTemplate` 包含查找、预占、状态计算、业务更新和成功标记；乐观锁异常在回滚后映射 409；`LedgerHistoryReserve.markSuccess` 对缺失预占/零更新行抛错。真实 MySQL 验证支付及申诉回滚、成功共同提交、重放不调用状态机、拒绝转换和乐观锁冲突。 |
| S08 | Redis 撤销写入失败会回滚 refresh token 撤销，并跳过 WS 清理 | 移除登出的外层事务，refresh 撤销由现有事务服务先提交；Redis 失败仍在 finally 中撤销 WS tickets、关闭连接；HTTP 返回不泄露内部信息的 503 和 Retry-After。真实 MySQL 验证 Redis 故障后 refresh token 已撤销。 |
| S09 | WS login 绕过 HTTP 已有的登录限流 | WS 分发器用同一个 `LoginAttemptGuard.inspectPeer`，取实际 socket 对端 IP；HTTP 保持一次计数；WS 保留 requestId/error/result，补充 errorCode/retryAfterSeconds。验证双向共享账号配额、不同用户名共享对端配额、依赖异常不计为凭据失败。 |
| S10 | DB 提交前已经删除旧 chunk 向量，回滚后无法恢复 | 在真实事务存在时注册 afterCommit 删除；无事务直接调用保持原有行为。使用 Spring 事务同步机制验证提交后删除、回滚不删除；未使用真实 Elasticsearch。 |
| S11 | 本地撤销记录无容量上限，短 TTL 覆盖可能缩短撤销时间 | Caffeine 上限 20,000、按记录到期、同 token 取最长到期时间；容量淘汰后记录最晚到期边界，Redis 故障期间保守拒绝，避免已撤销 token 因遗忘被放行。验证容量、淘汰故障和 TTL 不缩短。 |
| S12（新增） | 申诉工作流幂等指纹没有 reason，更换理由被误判重放 | 有 reason 的请求加入其摘要；没有 reason 的请求保持历史指纹。真实 MySQL 验证换理由得到 payload conflict，以及历史无理由请求仍重放。 |
| S13（新增） | 旧 refresh token 摘要回填用整行 updateById，可能把并发撤销状态写回 false | 改为仅更新摘要，条件包含 id、未撤销、未过期及摘要为空；零行更新拒绝 token；允许回填的验证事务不再声明 readOnly。真实 MySQL 用独立 REQUIRES_NEW 提交撤销后再执行旧快照回填，验证撤销不会复活；单测验证正常回填及 SQL 字段边界。 |

### 实际验证

证据目录：`artifacts/spring-hardening-2026-12-18/`。

| 证据 | 直接观察到的结果 |
| --- | --- |
| `baseline.txt` | 改造前完整 `mvn -o test`：445 tests / 1 failure / 0 errors / 1 skipped；唯一失败为原有 Ollama 连接超时用例。 |
| `red.txt` | 首次复现：11 tests / 9 failures / 2 fixture errors。缺少测试鉴权的两个夹具错误不作为产品缺陷证据。 |
| `red-workflow.txt` | 正确 ADMIN 夹具 + 未改造控制器：3 tests / 2 assertion failures / 0 errors；业务状态实际残留 CHANGED，换 reason 实际得到 replay。 |
| `green-focused-fresh.txt` | `mvn -o clean test` 的针对性验证：24 tests / 0 failures/errors/skipped，BUILD SUCCESS；包含真实 MySQL 事务和并发撤销验证。 |
| `full-first.txt` | 第一次最终全量：468 tests / 2 failures / 0 errors / 1 skipped；原有超时失败，以及一个配置 Mockito 时提前写夹具的测试错误。测试配置已改为 doAnswer，生产代码无需修改。 |
| `full-final.txt` | 最终 `mvn -o test`：exit 0，108 suites / 468 tests / 467 passed / 0 failures / 0 errors / 1 original skipped，BUILD SUCCESS；新增 23 个用例全部通过。 |
| `final-reports/`、`final-suites.json` | 保存最终实际 Surefire XML；汇总与完整命令结果一致。 |
| `final-source-manifest.json` | 19 个本轮生产/测试文件，共 3,534 行，保存 SHA-256；完成测试后再次比对，0 个源码不匹配。 |

验证过程中的 Maven 旧 class 复用、鉴权夹具遗漏和 Mockito 重设副作用均保留原日志；通过重新编译或修正夹具解决，未将这些基础设施/测试问题冒充产品问题。最终全量确实重新编译了生产源码。原有 Ollama 超时用例基线与第一次全量失败、最终通过，仍属于待排查的不稳定测试；未改该测试或 provider 来强行通过。原有跳过项仍是 `ai_chat_stream_disabled_returns_503_with_api_response`，没有新增跳过或排除。

### 评审及边界

由本轮唯一实施者做四轴自审，不宣称独立评审：Spec PASS（S07–S13 和现有 HTTP/WS 契约）、Standards PASS（单运行时、既有事务/服务/缓存惯例）、Implementation Quality PASS（事务覆盖完整、错误在依赖边界分类、仅摘要条件更新、有限缓存及明确保守行为）、Verification & Evidence PASS（真实事务、RED→GREEN、最终全量、最终源码哈希和 diff 检查）。安全和数据检查额外核对了 WS 对端来源、凭据/依赖错误分类、撤销保留、并发写入和提交后副作用。

兼容性限制：历史有 reason 的 SUCCESS 记录未保存 reason，无法证明与新请求相同，复用该键可能返回 409；历史无 reason 指纹保留，现有重放 HTTP 208 保留。缓存淘汰且 Redis 故障同时发生时，部分未撤销 token 也会暂时被保守拒绝。RAG 向量删除保留既有 best-effort 行为，afterCommit 不等于可持久化 outbox；未声称真实 Elasticsearch、线上容量、混合后端写入或实时 AI 验证通过。

下一批待验证候选已回写现有计划：非法 RAG ACL 值默认 PUBLIC；重排 embedding task 的整行更新忽略 null next_retry_at；崩溃 RUNNING worker 缺少租约恢复。本轮未改造、未声称修复这些候选。下一步先复现 ACL 降级及任务重排/恢复场景，再按证据分步改造，并单独排查 Ollama 超时测试稳定性。

### LoopPilot stop report

- **Completed work:** 本轮计划 S07–S13 全部落地，保存问题、计划、代码和实际验证证据。
- **Verification evidence:** 最终全量 108 suites / 468 tests / 0 failures/errors / 1 原有 skipped，新增 23 个测试通过；真实 MySQL 事务验证、源码哈希复核和 diff 检查通过。
- **Remaining gaps:** 原有跳过用例和超时测试不稳定性；上述 RAG 候选、线上/混合写入/真实 ES 及独立评审未覆盖。
- **Stop reason:** Completed — 本轮授权改造及所需验证已完成，无已知新增回归；剩余项明确进入后续调查范围。
- **Best next action:** 复现 RAG ACL 降级和 embedding task 重排/租约问题，另行稳定 Ollama 超时验证。

## 2026-12-18 RAG 续轮结果（S14–S17 快照）

已完成用户指定的 ACL 降级、任务重排和租约恢复调查与改造，并修复恢复机制必须覆盖的旧 worker 提前发布窗口：S14–S17。本轮修改 5 个生产/配置文件及 6 个测试文件（4 新增、2 保留原行为断言并补接事务管理器/成功更新行），更新现有计划和本报告。前轮改造及其他工作区文件保留，没有提交、推送、部署、依赖升级或 schema 变更。

| ID | 复现的问题 | 实施与验证 |
| --- | --- | --- |
| S14 | 非法显式 ACL 如 USRE 被转换为 PUBLIC，可把限制文档改成公开 | `RagDocumentService.upsert` 在 mapper 访问前验证；保留 PUBLIC/ROLE/USER/DEPARTMENT 四个合法值及缺省 PUBLIC，非法值抛 IllegalArgumentException。单测证明无 DB 访问，真实 MySQL 证明原 ROLE 文档保持限制状态。 |
| S15 | indexing 重排用整行 updateById，null retry/error 未明确写回；admin 重排把 attempt_count 清零，复用旧 worker fencing 编号 | indexing 只更新 PENDING、retry/error 的显式 NULL 和时间；两个重排路径都保留递增 attempt_count。真实 MySQL 验证空值清理、计数保留，以及重排后仍可执行下一次尝试。 |
| S16 | RUNNING 不在候选集合中，崩溃 worker 留下永久运行任务 | 增加正值配置 `rag.embedding.lease-duration`，默认 PT5M，可由 `RAG_EMBEDDING_LEASE_DURATION` 设置。用现有 updated_at 判断过期，按 id/status/attempt/time 条件接管并增加 attempt；过期且已耗尽 maxAttempts 的任务 POISONED。验证新租约不被接管、过期恢复、终止上限及两个 worker 争抢同一快照只有一个成功。 |
| S17 | 旧 worker 在完成权限检查前已经写向量；task/chunk 完成不在同一事务 | `RagEmbeddingService` 先在完成事务中执行 conditional SUCCESS update，取得并保持 task 行锁，再发布向量、更新 chunk；失去权限时直接跳过发布。发布异常或 chunk 异常/零行导致暂存 SUCCESS 回滚，再按原有 fenced 失败路径记录状态。真实 MySQL 验证新 owner 发布后旧 owner 不再发布，以及三种失败回滚边界。 |

### 当前验证与证据

目录：`artifacts/spring-rag-hardening-2026-12-18/`。

| 文件 | 实际结果 |
| --- | --- |
| `baseline-focused.txt` | 当前旧实现相关基线：20 tests / 0 failures/errors/skipped，exit 0。前轮完整 468-test 结果仅作为历史证据。 |
| `red.txt` | 13 tests / 7 assertion failures / 0 errors/skipped，exit 1；四类问题均复现，没有夹具错误。 |
| `green-unit.txt` | 首批改造回归：23 tests / 0 failures/errors/skipped，exit 0；含原有生命周期、embedding 和 fencing 用例。 |
| `green-integration.txt` | 当前针对性及相关回归：44 tests / 0 failures/errors/skipped，exit 0；其中 10 个为真实 MySQL 协议测试。 |
| `full-final.txt` | 最终 `mvn -o test`：112 suites / 492 tests / 491 passed / 0 failures / 0 errors / 1 original skipped，exit 0，BUILD SUCCESS；新增 24 个用例全部通过。 |
| `final-reports/`、`final-suites.json` | 保留最终实际 Surefire XML，112 个套件汇总与命令结果一致。 |
| `starting-source.json`、`final-source-manifest.json` | 初始 RAG 源码哈希和最终 11 个本轮生产/测试文件哈希（共 2,139 行）；完成验证后再次比对。 |

真实 DB 测试为每个用例创建 UUID 独占 document/chunk/task；worker 查询限定该 task，admin 查询限定该 chunk，清理只删除这些 ID。竞争用 CyclicBarrier 固定共同快照，旧/新 worker 用 CountDownLatch 固定发布顺序；未用随机等待冒充并发验证。向量服务是测试替身，未调用真实 Elasticsearch 或外部模型。测试未增加排除或禁用；唯一跳过仍是原有 `ai_chat_stream_disabled_returns_503_with_api_response`。原有 Ollama 超时用例这次通过，但之前的不稳定性记录保留。

### 评审与配置边界

唯一实施者四轴自审：Spec PASS（S14–S17 和既有合法 ACL/重排行为）、Standards PASS（现有 wrapper/事务/配置惯例，单运行时和范围约束）、Implementation Quality PASS（输入边界拒绝降级、NULL 明确写入、计数不复用、接管 CAS、发布前 fence 和失败回滚）、Verification & Evidence PASS（RED→GREEN、10 项真实 MySQL、最终全量、实际 XML、源码/diff 检查）。另做安全与数据边界自查，不宣称独立 reviewer 结论。

行为边界：attempt_count 现在作为生命周期内递增 fencing 计数，显式重排可再发起一次尝试但不清零；如果已有计数超过 maxAttempts，这次尝试的下一次失败即终止。租约默认 5 分钟，应高于正常模型请求耗时；没有心跳，因此很慢的仍活跃 worker 也可能被接管，但旧 owner 的完成发布会被 fencing 阻止。旧 RUNNING 数据若没有 updated_at，需显式重排，不能凭缺失时间安全认定过期。

完成事务在同步向量调用期间持有 task 行锁；这会增加事务持锁时间。DB 和 ES 不具备跨系统原子提交，超时后的远端写入顺序、真实 ES 故障、线上容量及多后端/多模型写入均未验证或声称解决；本轮防护针对可观察的 task ownership 与同步发布顺序。后续应在真实 ES 故障场景验证远端写入一致性，并按模型耗时校准租约，继续排查原有 Ollama 超时测试稳定性。

### LoopPilot stop report（当前）

- **Completed work:** S14–S17 的复现、分步改造、回归和现有文档更新已完成。
- **Verification evidence:** RED 13/7/0；当前 focused 44/0/0，其中真实 DB 10；最终完整 492/0/0、1 原有 skipped；新增 24 用例通过，源码与 diff 已检查。
- **Remaining gaps:** 原有跳过和超时测试不稳定性；无真实 ES/模型/线上容量、心跳、跨系统原子性或独立评审结论。
- **Stop reason:** Completed — 本轮授权切片及所需验证已完成，没有已知新增回归。
- **Best next action:** 真实 ES 故障一致性验证和租约时长校准；单独稳定 Ollama 超时测试。

## 2026-12-18 Docker 实服务验证（当前）

已按用户要求完成本地 Docker 验证。创建独立 Compose 项目 `codex-spring-verify-20261218`，仅绑定 127.0.0.1，使用已缓存镜像。实际服务为 MySQL 8.4.13、Redis 7.4.11、Elasticsearch 9.4.1、Redpanda v26.1.9；四个服务健康检查通过。没有重启或修改原有容器。测试与业务数据均位于独立数据库、UUID 文档/索引/消息 topic 中。

原有 `BaseIntegrationTest` 会替换 Redis、Kafka 和搜索仓库，因此完整回归与真实服务证据分别标注。新增 `RagDockerValidationIT` 显式使用实际 ElasticsearchClient、Spring Data ElasticsearchTemplate、生产向量服务、真实 MySQL mapper/事务、Lettuce Redis 连接及 Kafka Admin/Producer/Consumer；没有用 mock 向量、Redis 或 Kafka 服务冒充真实验证。embedding 向量为确定性夹具，不代表真实模型质量或耗时。

### 新发现并修复 S18

真实的“回滚保留向量、提交删除向量”测试发现：`RagIndexingService` 先删除 `rag_chunk`，后删除引用它的 `rag_embedding_task`。MySQL 以 `fk_rag_embedding_task_chunk` 拒绝删除父记录；内存 mapper 测试未模拟这一约束。

改为：`findStaleChunkIds` 仅查出过期 chunk ID → 删除 child embedding tasks → `deleteByIds` 删除 chunks；这些步骤仍在同一索引事务内，向量删除仍只在 afterCommit 执行。只改动这一生产文件及已有提交边界测试的 helper 名称，保留原断言。真实 MySQL/ES 证明失败事务保留原 chunk/向量，成功事务清除原 chunk/向量。没有关闭 FK、放宽测试或改变 schema。

### 真实服务用例

八项 IT 全部通过：

1. 实际 ES 保存 ROLE/ADMIN ACL、文本及 dense vector，用服务端 cosine score 验证向量值。
2. 非法 ACL 更新被拒绝，实际 ES 和 MySQL 中原限制状态保持。
3. 重建文档回滚保留实际 ES 向量，提交后删除旧向量；同时覆盖 S18 FK 顺序。
4. 旧 worker 在 embedding 阶段暂停，新 worker 接管并发布后，旧 worker 不能覆盖实际 ES 向量；最终 score 对应新向量。
5. 实际 ES 拒绝维度不符的向量，暂存 SUCCESS 回滚为可重试 FAILED，chunk 不被标记 EMBEDDED，也没有 ES 文档。
6. 两个 TokenBlacklistService 实例通过真实 Redis 共享撤销，实际 TTL 到期后新实例读到 CLEAR。
7. 真实不可连接 Redis 端点使撤销写入失败，但本地已记住的 token 仍 REVOKED，未知 token 为 UNAVAILABLE。
8. 实际 Kafka broker 完成独占 topic 的生产/消费 roundtrip，结束后删除该 topic。

### 完整验证与留存

目录：`artifacts/spring-docker-validation-2026-12-18/`。

| 证据 | 实际结果 |
| --- | --- |
| `docker-it-compile.txt` | 新验证客户端的旧工厂 overload 引用了缺失 RestClient 类型；改用当前 ElasticsearchClient.of，未加依赖。测试基础设施问题。 |
| `docker-it-red.txt` | 初次真实验证 7 tests / 1 assertion failure / 0 errors；直接复现 S18 FK 错误。其他六项通过。 |
| `docker-green.txt` | 修复 S18 后 28 tests / 0 failures / 1 fixture error；实际删除/回滚与相关 RAG 回归通过，新增 Kafka Admin 超时配置错误已修正。 |
| `full-final.txt` | `mvn -o test -Dtest=*Test,RagDockerValidationIT`：113 suites / 500 tests / 499 passed / 0 failures / 0 errors / 1 original skipped，exit 0，BUILD SUCCESS；八项 IT 通过。 |
| `final-reports/`、`final-suites.json` | 最终实际 Surefire XML 与完整日志一致。 |
| `coverage-comparison.json` | 原有 112 套件全部保留，missingOriginalSuites=0。未减少回归范围。 |
| `elasticsearch-health.json`、`task-containers.jsonl`、`service-readiness.txt` | 真实 ES 版本/集群健康及四服务容器证据。 |
| `final-source-manifest.json` | 本轮 3 个生产/测试文件，共 718 完整文件行，SHA-256 留存并复核。 |
| `cleanup.txt`、`cleanup-result.json` | 4 个任务容器、4 个任务卷及专属网络清理；原有 15 容器均存在，名称/运行状态变化为 0；任务容器/卷残留为 0。 |

完整命令使用 `TEST_DB_URL=jdbc:mysql://127.0.0.1:13316/traffic_test?...`、任务测试用户名/密码、`TEST_ES_URI=http://127.0.0.1:19210`、`TEST_REDIS_PORT=16379`、`TEST_KAFKA_SERVERS=127.0.0.1:19092`、`SPRING_ELASTICSEARCH_URIS`。这些是隔离测试服务，未访问业务生产 DB。普通回归仍按自己的 mock 配置运行；真实外部行为由显式 IT 证明。唯一跳过仍是原有 `ai_chat_stream_disabled_returns_503_with_api_response`，没有新增禁用/排除。原有 Ollama 超时用例本次也通过，历史不稳定性仍保留。

### 自审及边界

Lightweight，唯一实施者四轴自审：Spec PASS（请求的 Docker 验证及 S18 修复）、Standards PASS（独立资源、原有 schema/FK/断言保留、测试配置隔离）、Implementation Quality PASS（先删 child 再删 parent、事务/afterCommit 边界、实际客户端与资源清理）、Verification & Evidence PASS（真实服务、S18 RED→GREEN、完整 500 tests、实际 XML、原套件覆盖、源码和容器清理核对）。额外核对数据、安全和运维边界；不宣称独立 reviewer 结论。

仍未验证：真实模型质量/耗时、线上容量与压测、网络 timeout 后远端 ACK 丢失/重排、DB/ES 跨系统原子提交、心跳及租约时长的生产校准。真实 ES “拒绝无效写入”和同步 owner fencing 已验证，但不能据此宣称所有网络故障一致性已解决。没有提交、推送、发布或部署。

### LoopPilot stop report（当前）

- **Completed work:** Docker 实服务验证、S18 外键删除顺序修复、完整回归、证据更新及专属资源清理。
- **Verification evidence:** 113 suites / 500 tests / 0 failures/errors / 1 原有 skipped；八项真实 IT 通过；原 112 套件无缺失；原 15 容器保留、任务资源残留为 0。
- **Remaining gaps:** 原有跳过/历史超时不稳定性及上述模型、压测、网络/跨系统和独立评审边界。
- **Stop reason:** Completed — 请求的验证、发现问题的必要修复及清理均已完成，没有已知新增回归。
- **Best next action:** 根据需要继续做真实模型耗时和网络故障实验，校准租约。

## Reproducing Docker validation from a clean checkout

The committed fixture is `finalAssignmentBackend/src/test/resources/docker-validation/compose.yml`, byte-identical to the isolated fixture used for the passing validation. The eight IT cases are intentionally opt-in; ordinary Surefire runs keep their existing selection. From repository root, run:

```powershell
docker compose -p codex-spring-verify-20261218 -f finalAssignmentBackend/src/test/resources/docker-validation/compose.yml up -d
$env:TEST_DB_URL='jdbc:mysql://127.0.0.1:13316/traffic_test?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true&useSSL=false'
$env:TEST_DB_USERNAME='root'
$env:TEST_DB_PASSWORD='root'
$env:TEST_ES_URI='http://127.0.0.1:19210'
$env:TEST_REDIS_PORT='16379'
$env:TEST_KAFKA_SERVERS='127.0.0.1:19092'
$env:SPRING_ELASTICSEARCH_URIS=$env:TEST_ES_URI
mvn -f finalAssignmentBackend/pom.xml test '-Dtest=*Test,RagDockerValidationIT'
docker compose -p codex-spring-verify-20261218 -f finalAssignmentBackend/src/test/resources/docker-validation/compose.yml down --volumes --remove-orphans
```

Wait for all four container health checks before Maven. The local fixture credentials are test-only. Maven uses cached dependencies with `-o` when available; a fresh machine first needs the declared project dependencies and fixture images. Local raw `artifacts/` logs are intentionally not part of the source commit; this report records exact commands/results and the committed IT/fixture can reproduce the assertions.

Publication preparation: the user authorized commit/push conditional on clean four-axis review. Current report sections remain pre-publication evidence snapshots; publication SHA/remote confirmation are recorded separately after they actually occur. No merge/deployment claim is made.

Independent publication review found one minor Standards cleanup in `IdempotentRequestExecutor`: a Runnable claim was wrapped in a catch that only rethrew the same exception. It now calls `registerProcessing.run()` directly, still outside the business-action catch. The four existing executor behavior cases passed after recompiling the module (`artifacts/spring-publication-review-2026-12-18/executor-rereview-tests.txt`). The 500-test Docker run remains the prior full validation snapshot; the reviewer requested only these focused equivalence checks for this non-behavioral cleanup. Final four-axis judgment is owned by `2026-12-18-spring-boot-four-axis-review.md`, not inferred from the tests.
