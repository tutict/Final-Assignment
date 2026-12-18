# Spring Boot Backend Hardening Design

This file records the original December 16 S01–S06 design. The accepted December 18 continuation below and the existing implementation plan own the final S01–S18 scope. Original deferred/non-goal statements below are historical, not a prohibition on the subsequently authorized slices.

Date: 2026-12-16. Scope: `finalAssignmentBackend` (`com.tutict.finalassignmentbackend`). Status: design + first implementation slice (S01–S06); deferred findings listed explicitly.

## Goal

Find and fix remaining hidden reliability/security problems in the Spring Boot backend that earlier Go and Quarkus hardening rounds covered on their side, while keeping API contracts, dependency versions and existing tests intact. Evidence must be direct (RED→GREEN command outputs), not inferred.

## Boundaries and compatibility

- Only `finalAssignmentBackend` main/test sources, new docs and ignored artifacts are touched. Uncommitted Go files and untracked user files are not modified.
- No database schema migration. Idempotency fencing reuses existing `sys_request_history` columns; RAG fencing reuses `rag_embedding_task.status/attempt_count/next_retry_at`.
- API error contract additions are additive: login now returns `400 INVALID_ARGUMENT` for invalid input and `503 AUTH_DEPENDENCY_UNAVAILABLE` + `Retry-After: 1` when the credential database fails; existing 401 body for bad credentials is unchanged. WS ticket/handshake return `503` + `Retry-After: 1` when the blacklist store cannot be reached, `401` when revoked.
- No new dependencies. Java 25 / Spring Boot 4.1.1 / MyBatis-Plus 3.5.17 unchanged.
- Behavior parity target with the Quarkus round: only `status = Active` accounts may log in or refresh; dependency failure is 503, not an authentication failure.

## Findings

| ID | Severity | Evidence (pre-fix) | Consequence | Disposition |
| --- | --- | --- | --- | --- |
| S01 | High | `AuthWsService.login` authenticates any user with matching password; `refresh` issues a new access token for any user found by id; neither checks `SysUser.status`. Quarkus reference: `requireActiveUser` requires `"Active"`. | Disabled/Locked accounts keep full API access and can refresh indefinitely. | Fixed |
| S02 | High | `AuthController.login` catches every `Exception` → 401 `Invalid credentials` and `loginAttemptGuard.recordFailure`; `AuthWsService.aggregateRoles` catches every `Exception` → empty roles → `RuntimeException("No roles assigned")` → 401. | Database outage looks like wrong password; clients discard sessions; accounts get locked out by infrastructure failure. | Fixed |
| S03 | High | `NetWorkHandler` `/api/ws-ticket` and `authenticateWebSocketHandshake` call `tokenBlacklistService.isBlacklisted`, which is `inspect(...) == REVOKED`; `inspect` returns `UNAVAILABLE` on Redis failure and `isBlacklisted` returns `false`. | While Redis is down, logged-out access tokens can still mint WS tickets and open `/eventbus`, including WS actions with write side effects. | Fixed |
| S04 | High | `LedgerHistoryReserve.apply` and `PaymentRecordService.applyExistingHistory` mark a FAILED or stale-PROCESSING key as PROCESSING via `updateById` without a conditional predicate. Existing reserve test only races the initial INSERT. | Two concurrent retries of the same `Idempotency-Key` can both claim the key and both execute the mutation (double payment/workflow update). | Fixed |
| S05 | Medium | `SysUserService.markHistoryFailure`, `OffenseRecordService.markHistoryFailure` overwrite any history row, including SUCCESS; `IdempotentRequestExecutor` calls `markFailure` even when `duplicateCheck`/`registerProcessing` threw or when `markSuccess` threw. | A losing concurrent duplicate can turn a committed SUCCESS into FAILED; claim failures are misreported as business failures. | Fixed |
| S06 | Medium | `RagEmbeddingService.processTask` re-reads, checks runnable, then calls unconditional `updateById` for RUNNING/SUCCEEDED/FAILED/POISONED; `attempt_count` is not a fence; `updateById` ignores null fields so `next_retry_at=null` does not clear the column. | Two instances can both process the same task; a stale worker can overwrite task/chunk state or mark a requeued task FAILED. | Fixed |
| S07 | Medium | `WorkflowController.triggerPaymentEvent`/`triggerAppealEvent` call `reserveWorkflow`, state machine and `updatePaymentStatus`/`updateProcessStatus` outside one transaction, then `markSuccess`. | Crash or exception between business update and success marker leaves PROCESSING; retry after TTL hits "already <state>" and returns 409 instead of replay. | Deferred — requires transaction-boundary redesign with state-machine and event publishing; documented for next slice. |
| S08 | Medium | `AuthWsService.logout` is `@Transactional`; `TokenBlacklistService.blacklist` throws when Redis is unavailable and `fail-open=false`, so the earlier `revokeUserTokens` DB update rolls back while the in-memory revocation remains. | After a failed logout, refresh tokens stay valid in DB; a thief holding the refresh token can obtain a fresh access token once Redis recovers. | Deferred — needs split transaction/propagation decision and Redis-down integration coverage. |
| S09 | Medium | `AuthWsService.login` is exposed as `@WsAction(action="login", allowAuthenticated=true)`; `LoginAttemptGuard` is only invoked by `AuthController`. | Any already-authenticated low-privilege user can brute-force other accounts over WebSocket without account lockout. | Deferred — requires sharing limiter decision state between HTTP and WS with peer/IP semantics. |
| S10 | Low | `RagIndexingService.index` deletes removed chunks' vectors before the DB transaction commits. | Rolled-back re-index can leave DB chunk present but vector deleted. | Deferred — move vector deletion to after-commit callback. |
| S11 | Low | `TokenBlacklistService.localRevocations` is an unbounded `ConcurrentHashMap` with lazy expiry. | Memory growth proportional to unique revoked tokens until each is touched again. | Deferred — bounded cache/periodic cleanup. |

## Architecture of fixes

1. **Auth gate (S01/S02).** Add `AuthWsService.requireActiveUser(SysUser)` used by `login` (after password verification, same generic 401 message, logs `ACCOUNT_INACTIVE`) and `refresh` (before issuing token). `validateLoginRequest` throws `IllegalArgumentException`. `aggregateRoles` rethrows `DataAccessException` instead of swallowing it. `AuthController.login` maps `IllegalArgumentException` → 400, `DataAccessException` → 503 + `Retry-After: 1` (`AUTH_DEPENDENCY_UNAVAILABLE`), without calling `recordFailure`; all other failures keep 401 + failure accounting.
2. **WS revocation gate (S03).** Add pure policy `reliability.WsTokenAccessPolicy.decide(Verdict)` → `ALLOW` (CLEAR), `DENY` (REVOKED), `SHED` (UNAVAILABLE). `NetWorkHandler` uses `tokenBlacklistService.inspect(token)` + policy for both `/api/ws-ticket` and the `/eventbus` handshake; `DENY` returns 401, `SHED` returns 503 with `Retry-After: 1`.
3. **Persistent ledger claim and terminal guard (S04/S05).** Add two conditional SQL methods on `SysRequestHistoryMapper`:
   - `claimProcessing(id, businessType, requestMethod, requestUrl, requestParams, businessId, updatedAt, expectedStatus, expectedUpdatedAt)` — updates only when `id`, `deleted_at IS NULL`, `business_status = expectedStatus`, and `updated_at` still equals the observed value (null-safe). 0 rows → `IdempotencyInProgressException`. Used by `LedgerHistoryReserve.apply` and `PaymentRecordService.applyExistingHistory`.
   - `markFailedIfNotSuccess(id, requestParams, updatedAt)` — updates only when `deleted_at IS NULL AND (business_status IS NULL OR business_status <> 'SUCCESS')`. Used by `LedgerHistoryReserve.markFailed`, `PaymentRecordService.markHistoryFailure`, `SysUserService.markHistoryFailure`, `OffenseRecordService.markHistoryFailure`.
   - `IdempotentRequestExecutor` separates claim phase from execution phase: failure to claim propagates without `markFailure`; action failure calls `markFailure`; `markSuccess` runs after the action catch so a failure to record success cannot mark the business result FAILED.
4. **RAG embedding fence (S06).** Claim uses conditional `UpdateWrapper` (`id`, `status = observed status`, `attempt_count = observed value`, `deleted_at` not applicable) setting `status=RUNNING`, `attempt_count=observed+1`, provider/model, `next_retry_at=NULL`, `last_error=NULL`. 0 rows → another worker won, return false without side effects or failure marking. Completion/failure/poison updates require `status=RUNNING AND attempt_count=myAttempt`; if 0 rows the worker lost the fence and must not touch chunk or error state. Task is marked SUCCEEDED before chunk is updated; failure markers only transition from RUNNING. `next_retry_at` clearing uses explicit SQL `SET NULL` (fixes updateById null-ignore).

## Verification plan

- Unit tests: auth inactive login/refresh, dependency propagation and controller 503/400 mapping without failure accounting; `WsTokenAccessPolicyTest`; `LedgerHistoryReserveRetryRaceTest` (8 concurrent retries, one winner); `IdempotentRequestExecutorTest`; terminal guard tests for SysUser/Offense failure markers; `RagEmbeddingServiceFencingTest` (claim lost, fence lost) plus adapted `RagEmbeddingServiceTest`.
- Real MySQL mapper test (`SysRequestHistoryMapperProtocolIntegrationTest`) for `claimProcessing` and `markFailedIfNotSuccess` predicates against the project's local test database, only if the local MySQL test database is reachable; otherwise report as not executed.
- Module compile `mvn -o -q -DskipTests compile` and focused regression suites including existing `LedgerHistoryReserveTest`, `RagEmbeddingServiceTest`, `LoginAttemptGuardTest`, `AuthIntegrationTest`.
- Evidence logs saved under `artifacts/spring-hardening-2026-12-16/`.

## Explicit non-goals / residual risks

- No mixed-runtime guarantee with Go/Quarkus writers sharing `sys_request_history`; the new conditional predicate is Spring-local and only protects concurrent Spring writers using the same observed status/timestamp.
- No lease expiry for crashed RAG workers; a task left RUNNING still requires the existing requeue path. Fencing only prevents stale overwrites, not liveness.
- Deferred findings S07–S11 remain open and are not claimed fixed.

## Accepted continuation — 2026-12-18

The user authorized all subsequent local hardening and Docker validation, then requested four-axis review followed by commit/push if clean. Final implemented scope is S01–S18; publish only Spring Boot source/tests and these Spring documents, preserving Cloud/Go/frontend and unrelated working-tree changes. No main merge or deployment is authorized.

- S07 workflow reserve/state/business update/success recording share one transaction; optimistic conflicts are translated after rollback; missing/zero-row success recording fails explicitly.
- S08 refresh revocation commits through the existing service transaction before Redis effects; failed blacklist still invalidates tickets/closes WS, with sanitized 503 response.
- S09 WS login uses the HTTP guard's account budget plus actual socket-peer IP. HTTP keeps one gate; WS preserves its envelope and adds explicit rate/error/retry fields.
- S10 vector deletion runs after DB commit; S11 local revocation cache is bounded/expiring with monotonic TTL and conservative outage behavior after capacity eviction.
- S12 appeal reason participates in the workflow fingerprint, preserving historical no-reason fingerprints; S13 legacy refresh backfill updates only the digest under active-row conditions.
- S14 reject unsupported explicit ACL before mapper access; preserve supported scopes and unspecified PUBLIC default.
- S15 requeue explicitly clears retry/error fields while preserving a lifetime monotonic attempt fence, including admin requeue.
- S16 recover expired RUNNING tasks using positive configurable lease duration (default PT5M) and id/status/attempt/time CAS, bounded by automatic attempt limit.
- S17 completion transaction fences the task before synchronous vector publication and chunk update; stale owners do not publish and failed/missing chunk recording rolls back terminal success.
- S18 reindex collects stale chunk IDs, deletes child embedding tasks before parent chunks under actual FK constraints, and keeps vector cleanup after commit.

Final directly observed evidence: 113 suites / 500 tests / 0 failures/errors / 1 original disabled case, with eight explicit IT cases against isolated real MySQL/Redis/Elasticsearch/Kafka. Deterministic vectors represent the model; no live-model/load/remote-ACK atomicity or heartbeat claim. Existing report details prior snapshots, compatibility choices and limitations. Publication is conditional on clean independent Spec, Standards, Implementation Quality, and Verification & Evidence judgments.
