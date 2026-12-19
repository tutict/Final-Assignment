# Spring Boot Backend Hardening Implementation Plan

Date: 2026-12-16. **Mode:** Lightweight (one owner, single Spring runtime, high product risk → deep risk-matched verification). Mode record and authority boundary are in `artifacts/spring-hardening-2026-12-16/progress.md`.

**Goal:** fix S01–S06 in `finalAssignmentBackend` with direct RED→GREEN evidence, keeping API contracts, dependency versions and unrelated working-tree changes untouched.

**Architecture:** auth status/dependency gate in `AuthWsService` + `AuthController`; pure WS revocation policy used by `NetWorkHandler`; conditional SQL ownership on `sys_request_history` for ledger retry claims and terminal failure markers; conditional fencing for `rag_embedding_task` claim/completion. Details in `docs/superpowers/specs/2026-12-16-spring-boot-backend-hardening-design.md`.

## Global Constraints

- Only `finalAssignmentBackend` sources/tests, new docs and ignored artifacts; never touch uncommitted Go files or untracked user folders.
- No dependency version changes, no schema migration, no commit/push/deploy, no production database writes.
- Existing tests stay meaningful; changes to `RagEmbeddingServiceTest` only adapt mocks to the conditional-update contract while keeping status assertions.
- Evidence commands run with `.venv`-independent Maven `mvn -o`; raw outputs saved in `artifacts/spring-hardening-2026-12-16/`.
- Deferred findings S07–S11 are documented, not silently fixed or claimed.

## Task 1: Auth status and dependency classification (S01/S02)

**Files:** `service/auth/AuthWsService.java`, `controller/auth/AuthController.java`; new tests under `src/test/java/com/tutict/finalassignmentbackend/service/auth/` and `controller/auth/`.

- [x] RED: `AuthWsServiceHardeningTest` proves inactive login/refresh currently succeed and role data-access failure is swallowed into 401-style runtime error; `AuthControllerHardeningTest` proves dependency failure currently returns 401 and records failure.
- [x] Implement `requireActiveUser` for login and refresh; `IllegalArgumentException` for invalid login input; rethrow `DataAccessException` from `aggregateRoles`.
- [x] Map in controller: `IllegalArgumentException` → 400 `INVALID_ARGUMENT`; `DataAccessException` → 503 `AUTH_DEPENDENCY_UNAVAILABLE` + `Retry-After: 1`; no `recordFailure` on those paths.
- [x] GREEN: focused auth tests pass.

## Task 2: WebSocket revocation gate (S03)

**Files:** new `reliability/WsTokenAccessPolicy.java`, `config/NetWorkHandler.java`; new `WsTokenAccessPolicyTest`.

- [x] RED: policy stub currently allows all verdicts; test expects REVOKED→DENY, UNAVAILABLE→SHED, CLEAR→ALLOW.
- [x] Implement policy and wire `inspect` + policy into `/api/ws-ticket` and `/eventbus` handshake (401 on DENY, 503 + `Retry-After: 1` on SHED).
- [x] GREEN: policy test passes; module compiles.

## Task 3: Ledger retry claim and terminal guard (S04/S05)

**Files:** `mapper/system/SysRequestHistoryMapper.java`, `reliability/LedgerHistoryReserve.java`, `service/payment/PaymentRecordService.java`, `service/admin/SysUserService.java`, `service/offense/OffenseRecordService.java`, `common/idempotency/IdempotentRequestExecutor.java`; tests `LedgerHistoryReserveRetryRaceTest`, `IdempotentRequestExecutorTest`, `TerminalFailureMarkerTest`.

- [x] RED: concurrent retry test with deterministic 8-thread barrier yields >1 winner on the old unconditional update; executor tests fail on markFailure during claim failure and after markSuccess failure; terminal marker tests fail because SUCCESS history is overwritten via `updateById`.
- [x] Implement conditional `claimProcessing` / `markFailedIfNotSuccess` SQL and wire all four call sites; restructure executor phases.
- [x] GREEN: race/executor/terminal tests pass; existing `LedgerHistoryReserveTest` unchanged and passing.
- [x] Real MySQL protocol test (`SysRequestHistoryMapperProtocolIntegrationTest`) for both SQL predicates, run only against the local test database when reachable.

## Task 4: RAG embedding claim fencing (S06)

**Files:** `rag/embedding/RagEmbeddingService.java`; tests `RagEmbeddingServiceFencingTest`, adapted `RagEmbeddingServiceTest`.

- [x] RED: stale-worker tests prove old code embeds/indexes after a lost claim and updates chunk after a lost completion fence.
- [x] Implement conditional claim (`status` + `attempt_count`), fenced completion/failure/poison, explicit `SET NULL` for `next_retry_at`, task-before-chunk ordering.
- [x] GREEN: new fencing tests and adapted existing test pass.

## Task 5: Verification and handoff

- [x] `mvn -o -q -DskipTests compile` exits 0.
- [x] Focused regression run (all touched tests + existing `LedgerHistoryReserveTest`, `LoginAttemptGuardTest`, `RagEmbeddingServiceTest`) exits 0; capture surefire summary.
- [x] Optional integration runs (`AuthErrorSanitizationIntegrationTest`, auth flow, mapper protocol) captured or explicitly reported as not run.
- [x] Fill `progress.md` and final report; state deferred S07–S11 and environment limits explicitly.

## Deferred backlog (found, not implemented this round)

These checkboxes describe the December 16 snapshot. The continuation below owns the current work.

- [ ] S07 `WorkflowController` reserve/state/update transaction boundary + replay semantics.
- [ ] S08 `AuthWsService.logout` partial-failure: keep refresh revocation committed when Redis blacklist fails, decide response contract.
- [ ] S09 Share login rate limiter between HTTP and WS login action.
- [ ] S10 Move RAG vector deletion after DB commit.
- [ ] S11 Bound local revocation cache.

## Continuation — 2026-12-18 (S07–S13 completed slice)

Mode: Lightweight, one owner, high security/data risk with low coordination necessity. No delegation, migration, dependency change, publication or production mutation. Preserve earlier uncommitted Spring changes and all Cloud/Go/frontend work. This plan extends the existing plan; root CHECKPOINT.md describes a completed Quarkus task and is historical for this request.

Success criteria: reproduce concrete failures; fix S07–S13; observe transaction rollback and committed side effects; keep HTTP login throttling counted once, WS messages compatible and replay HTTP 208 unchanged; run focused and full Spring suites against final sources; disclose infrastructure and pre-existing failures separately. The existing report receives the final continuation results.

1. [x] Baseline and discovery: archive full module test results; verify S07–S11 and new S12 (appeal reason absent from workflow fingerprint), S13 (legacy refresh digest backfill can overwrite concurrent revocation).
2. [x] S07/S12: put workflow lookup/reserve/state update/success recording in one transaction; translate optimistic conflict outside that transaction; require durable success update; include appeal reason in fingerprint. Test rollback on success-marker failure, replay before state calculation, failed transition and payload conflict.
3. [x] S08/S09: commit refresh revocation before Redis blacklist effects; close WS connections/tickets on blacklist failure; map dependency failure to sanitized 503. Gate WS login through the same LoginAttemptGuard using the actual socket peer, preserving HTTP's existing single gate. Test Redis failure and shared HTTP/WS account/IP budgets.
4. [x] S10/S11: execute vector deletion only after DB commit; bound and expire local revocations, extend TTL monotonically, conservatively deny on Redis outage if active entries were evicted. Test commit/rollback and bounded-cache eviction/expiration.
5. [x] S13: replace whole-row legacy digest backfill with a conditional digest-only update; reject a token when concurrent revocation wins. Test real stale-row race semantics and active-token backfill.
6. [x] Final verification: focused RED→GREEN, real transaction/integration checks, compile/full suite, diff and four-axis self-review (Spec, Standards, Implementation Quality, Verification & Evidence); update report with exact selected tests, counts, gaps and stop reason. Final result: 108 suites / 468 tests / 0 failures/errors / 1 original skipped, BUILD SUCCESS; 19 final product/test hashes match. See the existing report's December 18 continuation.

The S07–S13 slice deferred three candidates: invalid RAG ACL values default to PUBLIC; RAG requeue ignores null next_retry_at; crashed RUNNING tasks have no lease recovery. The RAG continuation below now owns their investigation and implementation.

## RAG continuation — 2026-12-18 (completed plan)

The user authorized continuing the ACL/requeue/lease investigation and implementation. Mode: Lightweight, one owner, no delegation; high security/data risk requires failure, transaction and concurrency evidence. Preserve all previous work. No publication, migration or dependency changes. The prior 468-test full result is a retained baseline, not proof of this new change.

Findings under verification: S14 invalid ACL becomes PUBLIC; S15 indexing requeue does not explicitly clear next_retry_at and admin requeue resets the attempt fencing counter; S16 crashed RUNNING tasks are not selected; S17 old workers publish vectors before their completion fence is checked (must be fixed before enabling lease recovery).

1. [x] Reproduce invalid ACL without DB writes, stale retry timestamp and counter reset, expired/fresh RUNNING selection, lost completion fence before vector publish; archive RED tests (13 cases/7 assertion failures/0 errors). Current focused baseline: 20 passing cases; starting source hashes retained.
2. [x] S14: reject unsupported explicit ACL values before any mapper access; keep four supported scopes and existing default PUBLIC for unspecified source scope. Verify restrictive scope survives indexing and rejected input cannot create a public document.
3. [x] S15: explicitly clear retry/error fields with a targeted task update; preserve monotonic attempt count in both indexing and admin requeue. Verify DB null clearing and stale-worker counter safety. Explicit manual requeue permits another attempt but does not reset lifetime fencing count; after exhaustion its next failure is terminal.
4. [x] S16/S17: introduce configurable positive lease duration (default 5 minutes) using existing updated_at; select and conditionally reclaim expired RUNNING rows; stop automatic recovery at maxAttempts. Fence task completion in one DB transaction before vector publish, holding the task row through publishing and chunk state update. Verify only one recovery owner, fresh lease rejection, terminal exhausted lease, stale worker cannot publish, and rollback on publish/chunk failure. Focused/related + real MySQL: 44 cases all passed, including 10 protocol cases.
5. [x] Verify with focused tests, real MySQL integration for null/CAS/rollback/concurrent claims, current full Spring suite and four-axis self-review. Final full suite: 112 suites / 492 tests / 0 failures/errors / 1 original skipped, BUILD SUCCESS. All 24 new cases passed. Existing report, actual XML and 11-file source manifest updated. No claim of DB/Elasticsearch atomicity, heartbeat, mixed-backend protocol or live-model capacity.

## Docker validation — 2026-12-18 (completed plan)

User authorized local Docker validation. Lightweight, one owner; validation-only source additions plus existing documents, no production change unless a real failure warrants a scoped fix. Risk: real external side effects and DB/ES consistency; create an isolated loopback-only Compose project using cached images, preserve all existing containers/data, and remove only this project's resources afterwards. Default BaseIntegrationTest mocks Redis/Kafka/search, so its result must be distinguished from the new real-service checks.

1. [x] Record container/source baseline; start isolated MySQL/Redis/ES/Redpanda and observe readiness. All four containers healthy; original 15 containers retained.
2. [x] Add opt-in Docker IT using actual Spring Data Elasticsearch client/vector service, actual MySQL and actual Redis. Verify vector/ACL indexing, requeue + old/new owner publication, commit/rollback vector deletion, real ES rejection and DB failure state, Redis cross-instance revocation/TTL and unreachable-dependency behavior. Added actual Kafka broker roundtrip. All eight IT cases passed. Deterministic embedding fixtures are allowed; no live-model claim.
3. [x] Run Docker IT and full current Spring suite with explicit isolated endpoints; retain real XML and verify the original 112 suites remain included. Final: 113 suites / 500 tests / 0 failures/errors / 1 original skipped, BUILD SUCCESS; missing original suites: 0. Assertions preserved; scoped S18 deletion-order correction verified with actual FK/rollback.
4. [x] Review source/evidence, update report with actual results and limitations, clean up only the task Compose project, and verify original container IDs/states are preserved. Four containers and four task volumes removed; original 15 names/states unchanged. Evidence in artifacts/spring-docker-validation-2026-12-18/.

Observed new finding S18: real MySQL rejects reindex deletion because RagChunkService deletes a chunk before its child embedding tasks. Reassessed mode: Lightweight retained (one owner, bounded existing transaction surface, no coordination need); data risk requires actual FK/rollback and full regression evidence. Add a scoped correction: collect stale IDs, delete child tasks, then chunks within the indexing transaction. Preserve the original live-service rollback/commit assertions. A Docker IT compilation issue with legacy client overloads was resolved using the current ElasticsearchClient factory; that issue is test infrastructure, not a product finding.

## Publication — 2026-12-18 (pre-commit snapshot)

Latest user authority: if four-axis review is clean, commit and push. One bounded independent reviewer is requested through the requesting-code-review skill; Lightweight remains appropriate for one owner plus bounded review. No main merge, release or deployment.

This checklist is frozen before publication; the actual commit/remote result is recorded in the final response and local publication evidence after it occurs. It must not override observed Git state or a newer user instruction.

1. [ ] Freeze exact Spring-only source/test/docs manifest; make Docker fixture reproducible from committed test resources; independently review all four applicable axes against final files and actual evidence.
2. [ ] Fix any actionable findings and obtain scoped rereview before approval; preserve evidence and unrelated files. Do not treat a clean test run as review approval.
3. [ ] Create codex/spring-boot-backend-hardening from current e603939f, stage only approved manifest, inspect staged bytes, commit, push normally and confirm remote exact SHA. Preserve the existing Quarkus branch/PR and all Cloud/Go/user work.
