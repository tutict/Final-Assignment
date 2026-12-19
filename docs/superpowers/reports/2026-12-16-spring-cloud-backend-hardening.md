# Spring Cloud Backend Hardening Report

Date: 2026-12-16. Scope: `finalAssignmentCloud` only (9 Maven modules). Mode: Lightweight (high product risk, low coordination necessity — recorded before first edit in `artifacts/spring-cloud-hardening-2026-12-16/progress.md`).

## Latest local account rotation — after commit06c02db1

Delivery note: the latest user authorized committing this configuration stage and processing remote exposure. This report accompanies that configuration commit. Statements below about uncommitted/no-push work are pre-delivery snapshots; the final delivery evidence records actual commit/remote results. The authorized remote path is a normal update of the existing hardening branch plus available secret-scanning/incident handling, not a main merge, deployment or forced history replacement.

The user requested committing the completed work first; local commit `06c02db178fa7e38fa71bba5bb05a28c6834206f` contains52files (3254insertions/169deletions), no secrets/caches/unrelatedGo edits. It was not pushed. Post-commit inspection then confirmed a real local reuse path, and the user explicitly authorized this account rotation and local-configuration migration.

**Actual account:** read-only JDBC probes confirmed that the incident credential was accepted at127.0.0.1:3306 asroot@localhost. Preflight found0otherroot sessions and general SQL logging disabled. A recovery connection stayed open while only that account was updated with a random replacement and retained-old-password access was discarded. An independent new-credential connection succeeded; the incident credential was rejected withSQLState28000/error1045. No restoration was needed. The replacement was atomically published to Git-ignored `.secrets/local-mysql/password`; no password value was printed, staged or copied into source/logs. Other accounts, database schema/business data and remote deployments were not mutated.

**Local consumers:**15monolith/Cloud datasource YAMLs no longer default to the exposed value. New `scripts/use-local-mysql.ps1` and `.sh` load the ignored credential only for loopback3306/root, preserve explicit environment values and reject remote/other-port/other-account auto-loading. Windows/POSIX main/Cloud/monolith launchers use them. The Quarkus batch runner now inherits the password via environment rather than serializing it into the generated file. Original Go source remains untouched; its runtime consumesDB_PASSWORD.

**Verification:**7PowerShell and5POSIX helper behavior cases passed,4shell syntax checks/3PowerShell parses passed, and2generated-runner credential checks passed. Final security reread reproduced a case-distinct account receiving the local credential; the PowerShell guard now matches only the exact lowercase account and the extra negative case passed. Startup loading connected to the real localtraffic DB, and real Spring YAML loading bound all15datasource configurations to the current credential. Regression used only isolated13316MySQL/Redis/ES/Kafka with an independent fixture credential:19monolith cases and the nine-module296-test Cloud reactor passed with0failures/errors/skips. Cloud final regression finishedDecember19,2026 15:41:28+08:00,exit0. Source-only validation checked697source/configuration files, all matching the tested copy. Earlier801-file counts mixed in compiledconfigurationclasses and are superseded by this source-only count; runtime results remain as observed. The actual replacement occurs in0publishable files/0final test logs.

**Review/limits:** single-owner Spec/Standards/ImplementationQuality/VerificationEvidence PASS for the authorized local scope. Direct callers and generated runners were reviewed; explicit credentials remain supported, while missing local credentials fail clearly. The publicPowerShell helper has a Gitignore exception and credential files stay ignored. This verifies configuration binding and database connectivity, not a full production-capacity or all-backend process startup claim. Localrotation changes after06c02db1are not yet committed. SevenCI/labfixture references, other possible remote users and historicalpublicGit data remain unresolved; no push, GitGuardianclosure or historyrewrite is claimed.

Final cleanup observed:4task-ownedtestcontainers/2volumes/network removed,remaining0/0. Actual3306MySQLremainsrunningwiththeauthorizedrotatedcredential. No regressionprocess ispending. Source-only hash checks and finaldiffcheckpassed; the additional PowerShellcaseguard was checked with its own affected controls and did not change the validated Java/configuration bytes.

Rotation-stage artifact accounting snapshot (whole current files, not net additions): Product 23files/5186lines; Evaluation/Research 3reused source docs/807lines plus6managed plans/reports/evidence files/27501lines; Governance1reused progress file/119lines. This paragraph follows the snapshot. No new competing governance plan or agent coordination artifacts.

**Stop reason:** the user-authorized initial commit, actuallocalaccountrotation and localconfigsync are complete with observed verification. Broaderremote publication/historycleanup and CI/labdefault migration require separate scope. Best next action: review/commit the new configsync stage, then publish and coordinate the remaining incident boundaries when authorized.

## Latest result — user-prioritized continuation, December 19, 2026

Local delivery note: this report accompanies the user-authorized commit of the completed Spring Cloud changes and test-credential cleanup. Statements below about no commit describe the verification snapshots before that authorization. The local commit includes source/test/config/docs only; no push, history rewrite, deployment, live-account rotation or remote GitGuardian closure is performed by it. The final chat records the resulting commit SHA.

This section supersedes the earlier RAG full-suite failure and outstanding WebSocket revocation residuals below. User order was credential exposure first, then the annotated RAG timeout and WebSocket logout work. All local source changes and the annotated fixes are implemented and verified; external credential incident closure remains incomplete.

**Credential source cleanup:** the current Docker validation fixture/report no longer embed the fixed test password or password arguments. `scripts/start-spring-verification.ps1` generates and reuses an ignored local secret file for the Docker/test processes. The script has an explicit Git ignore exception; the secret directory stays ignored. PowerShell parsing and Compose config passed; four services became healthy; 19 real monolith integration cases passed with the generated credential. Generated secret text occurred in neither the publishable files nor the final validation logs. Detailed incident evidence is retained in the target-bound Codex Security collection as `hardening/credential-incident-bb02905.md`; no credential values are copied here. Historical commit `bb02905` still contains old text, and the user cannot yet rule out reuse elsewhere. No account rotation, commit/push or history rewrite was performed; the GitGuardian incident is not claimed closed.

**RAG timeout:** JDK channel diagnostics showed that the external `192.0.2.1:81` fault target completed TCP connection in this environment and then waited for HTTP response under the 60-second provider budget. A connection timeout cannot reject an already connected socket. The test now uses a controlled local socket reset, keeping the original 3-second assertion. Four additional local HTTP tests prove configured response timeout, successful model response after the 1-second connection budget, legacy-404 endpoint fallback, and no fallback on 503. Production model budgets/implementation were preserved; this fixes an invalid external-network test assumption, not a claimed production networking fault.

**WebSocket logout:** tickets carry a shared Redis generation. Logout commits the existing service logout first, rotates generation and publishes a notification; rotation/publication failure returns 503 with Retry-After rather than reporting success. Ticket consumption compares generations after single-use GETDEL. Legacy generation-less tickets fail closed. Ticket and generation keys use distinct prefixes so forged ticket parameters cannot delete revocation state. Gateway principals and session holders retain the generation; revocation notifications close obsolete sockets, and event dispatch rechecks Redis if a notification was missed. Registration checks both before and after adding the socket, covering a notification that arrives between initial authorization and registration. Delayed notifications re-read current state and preserve new-generation sessions.

**Observed verification:** final temporary-copy `mvn -o -fae test` finished at 13:57:35 +08:00 on December 19, 2026, exit 0 / BUILD SUCCESS. All 801 source/configuration files checked matched the current workspace. The final focused run selected 34 tests, all passing. Earlier runs that missed shared `config/local-dev.yml` or the fresh MySQL test schema were corrected by supplying existing inputs; assertions were preserved.

| Final module | Tests | Failures / errors / skips |
| --- | ---: | ---: |
| common | 56 | 0 / 0 / 0 |
| gateway | 20 | 0 / 0 / 0 |
| auth | 67 | 0 / 0 / 0 |
| user | 1 | 0 / 0 / 0 |
| traffic | 61 | 0 / 0 / 0 |
| audit | 2 | 0 / 0 / 0 |
| system | 1 | 0 / 0 / 0 |
| ai | 79 | 0 / 0 / 0 |
| rag | 9 | 0 / 0 / 0 |
| Total | 296 | 0 / 0 / 0 |

Security and compatibility self-review: Spec/Standards/Implementation Quality/Verification & Evidence PASS for the local change contract. Original APIs, business payloads and model budgets remain; logout now truthfully reports partial revocation failure. Real Redis clients and Pub/Sub were used; WebSocket session objects in the active-connection tests were mocked, so a production real-socket disconnect test and capacity measurement are not claimed. The forged-key and registration-race defects were reproduced before correction. No independent reviewer was used.

Cleanup observed after the final run: the four task-owned `codex-spring-verify-secure` containers, two test data volumes and their network were removed. Remaining task containers/volumes: 0/0. The ignored random secret file was retained for reproducibility; no other environment was removed. Tests/diff/plan/report evidence is preserved, and no test process remains pending.

Latest artifact accounting snapshot (whole files, not net added lines): Product 18 files / 2,180 lines; Evaluation/Research 4 reused docs / 670 lines plus 6 managed reports/evidence files / 28002 lines; Governance 1 reused progress file / 97 lines. This paragraph was added after the snapshot. No competing plan, new governance tree or independent-agent report was created.

Residual limits: historical credential exposure and unknown live reuse require account inventory/rotation and separately authorized publication/history cleanup. Rolling upgrades must coordinate auth/common/gateway because old generation-less tickets are rejected (30-second ticket lifetime). Redis generation keys must persist for the account lifetime; no TTL or eviction-based revival is allowed. If Pub/Sub delivery is lost, an idle old socket can remain open until its next push, when shared generation is checked and it is closed. Already queued/in-flight frames cannot be recalled. Redis checks add one read per session dispatch and no load guarantee is inferred. Distributed registration cleanup, mixed-backend key rollout, different-key unversioned workflow races and durable index/event recovery remain outside this slice.

LoopPilot stop status: **Partially Completed** for the user request as an end-to-end security incident: local credential cleanup, RAG diagnosis/test repair and ticket/active-session logout revocation are finished and tested; remote/historical exposure and unknown credential reuse/rotation remain unresolved. **Stop reason:** no further local edit can establish rotation of unknown actual accounts or remove already published historical data without additional scope/authority. **Best next action:** confirm which real accounts reused the credential and rotate them, then authorize publication/history cleanup and re-check the authenticated GitGuardian incident. Nothing was committed, pushed or deployed.

## Continuation result — S11–S15

Started December 18, 2026; final full test finished December 19, 2026 at 00:00:58 +08:00. Existing plan/spec/progress were reused. Mode remains Lightweight, one owner, high product risk with deep verification. This section supersedes the historical S01–S10 snapshot below where behavior has changed.

Five further defect groups were found, planned and fixed. The review boundary is six main Java files and eight test files (four new suites, four extended suites). Dependency versions, server endpoints and database schema remain unchanged.

| ID | Confirmed problem | Final behavior / evidence |
| --- | --- | --- |
| S11 | Invalid/missing tickets produce an empty `Mono`, so the null branch never rejects | Empty lookup is rejected before dispatch; 401 for invalid tickets, 503 for lookup outage; valid empty downstream completion and downstream errors retain their behavior. `WsTicketHandshakeFilterTest` 3/3 |
| S12 | Digest backfill writes the entire stale token entity before ciphertext validation, potentially undoing concurrent revocation | Validate ciphertext first; digest-only CAS checks id, active flag, expiration and old digest. CAS loss rejects the stale request; validation uses a writable transaction. `RefreshTokenBackfillRaceTest` 4/4 and existing key-rotation/backfill suite 4/4 |
| S13 | Ledger key is not bound to business type/URL/id; FAILED loses its fingerprint; stale PROCESSING can claim a changed request; appeal reason is not fingerprinted | Existing identity is checked before status decisions, FAILED preserves fingerprint, changed requests conflict, identical retries work. REJECT reasons are trimmed into the fingerprint; absent-body format stays compatible. `WorkflowEventLedgerTest` 7/7, including controller-level reason A → reason B returning 409 rather than 208 |
| S14 | Login never records guard outcomes; null registration enters async handlers that dereference it | Success resets guard state; bad credentials record a failure; validation/dependency errors do not. Null registration returns existing 400/BAD_REQUEST shape before service work. `AuthControllerOutcomeTest` 4/4; existing controller regression 4/4 |
| S15 | Business mutation and ledger completion commit separately; caught exceptions do not roll back; missing/lost success marker is silently ignored; appeal notification can publish before commit | All three workflow handlers use one transaction and explicitly roll it back on caught mutation/ledger failures. Missing/lost completion claims throw. Rejected transitions still return 409 with FAILED and retained fingerprint. Appeal notification waits for commit. `WorkflowTransactionTest` 6/6, terminal-marker suite 2/2, appeal service suite 5/5 |

### Actual verification

Evidence directory: `artifacts/spring-cloud-hardening-2026-12-16/continuation-2026-12-18/`.

- `baseline-focused.txt`: existing selected suites passed before implementation (exit 0).
- `red-s11-s14-all.txt`: gateway invalid ticket 401 assertion failed; workflow identity/fingerprint assertions failed. Auth did not compile in this attempt because the new test used `getRevoked` instead of `isRevoked`; this is test/infrastructure evidence, not a product finding.
- `red-s12-s15.txt`: backfill/guard tests reproduced defects; all six workflow transaction cases failed before transaction changes. One auth error was caused by Mockito re-stubbing a throwing mock; it was corrected with `doThrow`, without weakening assertions.
- `red-s15-success-marker.txt`: both missing/lost claim assertions failed before success-marker enforcement.
- `red-s13-appeal-body.txt`: changed rejection reason returned 208, expected 409 (1 assertion failure).
- `green-focused-final.txt`: 44 selected tests passed, exit 0, before the final appeal-body case was added. The same ten suites contain 45 tests in the final full run, all passing.
- `compile-all.txt`: all nine modules compiled, exit 0. The later full run recompiled the final body-aware source and executed the compile lifecycle for every module.
- `full-reactor.txt`: initial full run, 280 tests; only the existing RAG model-connect timeout failed.
- `full-reactor-final.txt` + `final-test-summary.json`: final full `mvn -o -fae test`, 281 tests, 280 passed, 1 failure, 0 errors, 0 skipped, exit 1. Every affected module passed.

| Final module | Tests | Failures / errors |
| --- | ---: | ---: |
| common | 51 | 0 / 0 |
| gateway | 16 | 0 / 0 |
| auth | 65 | 0 / 0 |
| user | 1 | 0 / 0 |
| traffic | 61 | 0 / 0 |
| audit | 2 | 0 / 0 |
| system | 1 | 0 / 0 |
| ai | 79 | 0 / 0 |
| rag | 5 | 1 / 0 |

Only failure: `OllamaEmbeddingConnectTimeoutTest.deadModelDoesNotKeepTheProviderTimeout`, timeout after 3000 ms, same test/failure as the December 16 baseline. No RAG source/test was modified. Full reactor is **not green**.

### Review and limitations

Single-owner self-review, not an independent multi-agent review:

- **Spec:** PASS for S11–S15. Corrected tests that allowed a changed FAILED request to reuse a key, following the existing same-key/different-request conflict contract. Real row metadata was added to the duplicate-insert fixture; database rows created by `processing` already carry it.
- **Standards:** PASS. Existing Spring transactions, conditional MyBatis updates, auth exception classes and `AfterCommit` conventions are retained; no dependency/schema change or new server route.
- **Implementation Quality:** PASS for the bounded change. Guards are attached to ticket lookup, observed token state, ledger identity and transaction completion. Failures are not retried silently. Legacy no-body digest format is retained.
- **Verification & Evidence:** PASS for the five fixes and their affected suites; global full-reactor status remains FAIL for the pre-existing RAG test. No test was disabled or relaxed. Workflow transaction tests use actual Spring proxy/synchronization with an in-memory rollback resource, proving transaction placement/callback suppression rather than MySQL isolation or distributed transactions. Existing auth DB integration tests passed in the full run. No production/mixed-writer/isolation/load guarantee is inferred.

Residuals: outstanding WS tickets and connected sessions are not invalidated on logout; registration cleanup and cross-backend refresh-key rollout remain unresolved. Concurrent different-key workflows on unversioned offense/appeal rows, cache invalidation, and index/event recovery still need a separate change contract. A failing index after-commit callback can prevent a later callback; there is no durable outbox guarantee. Legacy FAILED rows that already lost their fingerprint retain shared legacy retry semantics; metadata-less historical rows and old reason-less successful appeal rows cannot prove the new identity and may return 409.

The test Redis `final-assignment-redis-bak` was initially stopped, started for tests, then restored to stopped after verification. No other container was started/stopped. Existing unrelated working-tree edits remain intact. No commit/push/deployment was performed.

Artifact accounting snapshot (whole files, not net additions): Product 14 files / 2,711 lines; Evaluation/Research 3 reused docs / 391 lines plus 20 evidence files / 14,986 lines; Governance 1 reused progress file / 83 lines. No new governance tree, ledger, checkpoint or competing plan was created. This accounting line and final Git-check output were added after the snapshot.

### LoopPilot stop report — continuation

- **Completed work:** discovered, planned and implemented S11–S15; updated the existing spec, step plan, progress and report, with raw evidence.
- **Verification evidence:** final relevant 45/45 pass, all-module compilation passed, full 281-test run observed with only the unchanged RAG failure; final diff/source boundary checked.
- **Remaining gaps:** full reactor has the known RAG timeout failure; distributed/mixed-writer/isolation/cache/event recovery residuals above are not claimed solved.
- **Stop reason:** Completed for the bounded S11–S15 change contract: all five fixes and relevant checks are finished. Full-project clean-test/release readiness is not claimed. Further work belongs to the explicit residual boundaries.
- **Best next action:** investigate the existing RAG connect-timeout boundary, then address logout ticket/session revocation and concurrent different-key workflow consistency in separate verifiable steps.

## Result — historical December 16 snapshot

Found 10 hidden problems (S01–S10), fixed all ten: S01–S08 in the first slice and S09–S10 in the continuation slice, each with RED→GREEN evidence. API contracts (no new server endpoints; only an auth Feign client method calling an already-existing internal PUT endpoint), dependency versions, database schema, the existing Spring Boot working-tree changes (11 files + new tests) and Go changes (4 files) were not touched. No commit, push, deployment or migration was performed.

## Fixed findings

| ID | Problem | Fix | Evidence |
| --- | --- | --- | --- |
| S01 | `AuthWsService.login`/`refresh` ignored `SysUser.status`; `InternalUserView`/`InternalUserProfile` dropped the `status` field, so Inactive/Locked/Expired accounts could still log in and rotate refresh tokens | Added `status` to both internal DTOs with `fromEntity`/`toEntity` round-trip; login requires `Active` (case-insensitive) after password match, records failed-login audit `ACCOUNT_INACTIVE` and throws generic `BadCredentialsException`; refresh rejects non-`Active` before issuing tokens | `AuthWsServiceHardeningTest.inactiveUserCannotLogin`, `inactiveUserCannotRefresh`, `activeUserCanStillLogin` RED→GREEN |
| S02 | `AuthController.login` caught every exception as 401 `Invalid username or password.` (including `DependencyUnavailableException`); `aggregateRoles` swallowed dependency failures into empty roles; blank credentials threw `RuntimeException` → 401 | `validateLoginRequest` throws `IllegalArgumentException`; controller maps it to 400 `BAD_REQUEST`, maps `DependencyUnavailableException` to 503 `DEPENDENCY_TIMEOUT` + `Retry-After: 1` + dependency-timeout metric, keeps 401 for credentials; `aggregateRoles` rethrows `DependencyUnavailableException` before generic catch | `AuthWsServiceHardeningTest` (blank credentials, 3 dependency-failure paths) and `AuthControllerHardeningTest` (4 tests) RED→GREEN |
| S03 | `PaymentRecordService.checkAndInsertIdempotency` used legacy select→insert→unconditional `updateById`, the only traffic service not delegating to `HistoryReserve`: concurrent retries could both claim PROCESSING and stale `updateById` could overwrite SUCCESS back to PROCESSING | Delegates to `HistoryReserve.reserve(mapper, key, "PAYMENT_" + action, fingerprint(paymentRecord))` (atomic insert/duplicate absorbs/CAS retry); fingerprint format unchanged; removed duplicate `markHistorySuccess` call from `PaymentRecordController.createPayment` | `PaymentRecordServiceIdempotencyTest` (4 tests: CAS retry claim, lost CAS → in-progress, duplicate-insert absorbed by current read, replay) RED→GREEN |
| S04 | `WorkflowEventLedger` retry/success/failure writes were unconditional `updateById` and duplicate-insert recovery used snapshot select: two concurrent retries could both take over, and `markSuccess` could overwrite a FAILED row | Added `SysRequestHistoryMapper.selectByIdempotencyKeyForUpdate` (`FOR UPDATE`); `Store` gets `findForUpdate`, `claimRetry`, `markSuccessIfProcessing`, `markFailedIfProcessing` (default methods so existing test doubles compile); production store uses conditional `UpdateWrapper` on `idempotency_key` + `business_status` [+ `updated_at`]; duplicate insert does current read; CAS-lost retry throws `IdempotencyInProgressException`; terminal-state rows are left unchanged with warning/no-op | `WorkflowEventLedgerTerminalTest.markSuccessDoesNotResurrectFailedRow` + existing `WorkflowEventLedgerTest` RED→GREEN |
| S05 | Gateway WebSocket dispatch: `BusinessWebSocketHandler.pushToUser` treated blank target as broadcast to all sessions; `BusinessEventSubscriber` passed empty target when envelope lacked one and logged raw payload on parse failure | Blank username logs warning and drops event (never broadcasts); subscriber requires non-blank target and non-missing event else warns and returns; parse failure logs only exception text and payload length, not payload bytes | `BusinessWebSocketDispatchTest` (6 tests incl. blank-target drop, targeted delivery, subscriber drop/dispatch) RED→GREEN |
| S06 | `LoginRateLimitGlobalFilter.accounts`/`ips` were unbounded `ConcurrentHashMap`s with per-key lazy cleanup only: random usernames accumulated `Window` objects forever | `Window` tracks `lastTouched`; after each reserve, when total buckets exceed `MAX_BUCKETS = 4_096`, opportunistic sweep removes expired-lock/stale-stamp entries then oldest-touched entries (skipping current keys); active-key contract unchanged (8/account, 40/IP, 120 s lock, 429 + `Retry-After`) | `LoginRateLimitGlobalFilterTest` (6,000 seeded usernames → `accounts.size() <= 4096`; 8-then-429 account lock; 40 IP lock) RED→GREEN |
| S07 | `WsTicketHandshakeFilter.isOriginAllowed` allowed every origin when `app.websocket.allowed-origins` was empty (fail-open); missing/blank `Origin` was also unconditionally allowed | Empty allowlist rejects all origins (fail-closed); with non-empty allowlist, blank `Origin` (non-browser client, still requires one-time ticket) is allowed and browser origins must match the lower-cased allowlist | `BusinessWebSocketDispatchTest.originAllowlistEmptyFailsClosed`, `allowedOriginPassesOriginGate` RED→GREEN |
| S08 | `AuthWsService.logout` (`@Transactional`) revoked refresh tokens then wrote the access-token blacklist to Redis; when Redis was unavailable the exception rolled back the refresh-token revocation in MySQL | Catch `RuntimeException` around `tokenBlacklistService.blacklist`, log warning, let transaction commit refresh-token revocation; local blacklist entry still rejects the access token on the current instance | `AuthWsServiceLogoutTest.redisBlacklistFailureDoesNotAbortLogoutAfterRefreshRevocation` RED→GREEN |
| S09 | `TokenBlacklistService.localRevocations` unbounded (one entry per logout token, removed only on later inspect); `inspect` cached Redis hits with a fresh 30 min TTL on every call, so local entries could outlive the token's Redis TTL | Cap local map at 4,096 entries (trim expired, then soonest-expiring entries to 75% low-water mark, keeping current digest); `inspect` uses `getExpire(MILLISECONDS)` and caches only `min(remaining, 30 min)`; Redis failure path unchanged | `TokenBlacklistServiceTest` (4 tests: 6,000 logouts bounded, TTL not extended, missing key CLEAR, Redis failure UNAVAILABLE/local REVOKED) RED→GREEN |
| S10a | `RefreshTokenService` HMAC lookup key hard-coded (`refresh-token-lookup-v1`) and `legacyLookup` capped at `LIMIT 100`, so legacy null-digest rows beyond 100 could never refresh | Configurable `jwt.refresh-token-lookup-key` (blank falls back to legacy literal for shared `refresh_tokens` compatibility with monolith/Quarkus); configured-key lookup falls back to legacy digest and backfills the row; legacy scan pages by ascending `id` in batches of 200 until match/exhaustion | `RefreshTokenServiceHardeningTest` (4 tests: page-2 match, legacy default digest, configured-key digest, legacy fallback + backfill) RED→GREEN |
| S10b | `AuthWsService.registerUser` (`@Transactional` local ledger) created an Active user then resolved role remotely; role/assignment failure left an Active roleless orphan user; local transaction rolled back ledger on failure; transaction spanned remote Feign calls | Resolve/create `USER` role before user creation; create user as `Inactive`, assign role, then activate via existing internal `PUT /api/users/internal/{userId}` (added `updateUser` to `UserClient`); best-effort deactivate on post-creation failure; removed `@Transactional` from `registerUser` so the ledger reserve commits before remote side effects | `AuthWsServiceRegistrationTest` (5 new tests: role failure before create, Inactive→Active order, deactivate on role failure, activation failure, no `@Transactional`) RED→GREEN |
| S10c | Gateway default `application.yml` enabled both `spring.cloud.gateway.discovery.locator.enabled` and `spring.cloud.gateway.server.webflux.discovery.locator.enabled`, exposing auto-generated `/{serviceId}/**` routes | Both flags set to `false`; only explicit `/api/**` routes remain | `GatewayDefaultConfigTest` parses default `application.yml` RED→GREEN |

## Verification (directly observed)

| Command / suite | Result |
| --- | --- |
| Baseline (`baseline-test.txt`) | common 51 pass; gateway context errored because local Redis on 6379 was not listening at that time |
| RED focused — auth (`red-auth.txt`) | exit 1 — 12 tests, 9 failures, 0 errors (all assertion failures on intended defects) |
| RED focused — traffic (`red-traffic.txt`) | exit 1 — 5 tests, 5 failures, 0 errors |
| RED focused — gateway (`red-gateway.txt`) | exit 1 — 8 tests, 4 failures, 0 errors |
| GREEN focused (`green-auth.txt`, `green-traffic.txt`, `green-gateway.txt`) | exit 0 each; warning logs are from intentionally tested error paths |
| `mvn -o -q -DskipTests compile` across 9 modules (`compile-all.txt`) | exit 0 (only Lombok Unsafe deprecation warnings) |
| Gateway module (`full-gateway.txt`) after switching Redis container | exit 0 — 12 tests, 0 failures, BUILD SUCCESS |
| common + auth + traffic (`full-auth-traffic.txt`) | exit 0 — 51 + 44 + 49 tests, 0 failures, BUILD SUCCESS |
| Full `mvn -o test` all 9 modules (`full-all-tests.txt`) | exit 1 — 244 tests total; common 51, gateway 12, auth 44, user 1, traffic 49, audit 2, system 1, ai 79 all SUCCESS; rag 5 with 1 failure — pre-existing `OllamaEmbeddingConnectTimeoutTest.deadModelDoesNotKeepTheProviderTimeout` (3 s connect timeout against an unreachable model endpoint, same failure seen in the Spring Boot round). Test/implementation not modified for green. |
| Continuation RED — auth (`red-s09-s10-auth.txt`) | exit 1 — 15 tests, 8 failures + 1 error (all on intended S09/S10a/S10b defects; the legacy-lookup miss surfaces as `BadCredentialsException`) |
| Continuation RED — gateway (`red-s10-gateway.txt`) | exit 1 — 1 test, 1 failure (locator flags were `true`) |
| Continuation GREEN focused (`green-s09-s10-auth.txt`, `green-s10-gateway.txt`, `green-s10-refresh-key.txt`) | exit 0 each — auth focused 15/15, gateway 1/1, refresh-key suite 4/4 |
| Continuation compile (`compile-all-s09-s10.txt`) | exit 0 — all 9 modules |
| Continuation full `mvn -o test` (`full-all-tests-s09-s10.txt`) | exit 1 — 258 tests total; common 51, gateway 13, auth 57, user 1, traffic 49, audit 2, system 1, ai 79 all SUCCESS; rag 5 with the same pre-existing 1 `OllamaEmbeddingConnectTimeoutTest` failure |

Environment note (Docker Desktop): MySQL at `localhost:3306` was reachable; the local Redis for gateway context tests is provided by the password-less container `final-assignment-redis-bak` on 6379 (the existing `finalassignment-redis` container has `--requirepass` and produced `NOAUTH` — it was stopped to free 6379; first failed attempt is preserved in `full-touched-tests.txt`). **This container state change is still in effect.**

Workspace scope check (final: `git-status-cloud-final.txt`; first-slice baseline: `git-status-cloud.txt`, `git-diff-cloud.txt`, `git-untracked-cloud.txt`): 17 modified files (12 first slice + 5 continuation: `TokenBlacklistService`, `RefreshTokenService`, `AuthWsService`, `UserClient`, gateway `application.yml`) and 10 new + 1 extended test files under `finalAssignmentCloud`; no changes outside that subtree from this round.

## Changed files

- Main (first slice, 12 modified): `common/.../dto/internal/InternalUserView.java`, `InternalUserProfile.java`; `auth/.../service/AuthWsService.java`, `.../controller/AuthController.java`; `traffic/.../service/PaymentRecordService.java`, `.../controller/PaymentRecordController.java`, `.../mapper/SysRequestHistoryMapper.java`, `.../reliability/WorkflowEventLedger.java`; `gateway/.../realtime/BusinessWebSocketHandler.java`, `.../realtime/BusinessEventSubscriber.java`, `.../realtime/WsTicketHandshakeFilter.java`, `.../LoginRateLimitGlobalFilter.java`.
- Main (continuation slice, 5 modified): `auth/.../service/TokenBlacklistService.java`, `auth/.../service/RefreshTokenService.java`, `auth/.../service/AuthWsService.java`, `auth/.../client/UserClient.java`, `gateway/src/main/resources/application.yml`.
- Tests (10 new + 1 modified): `AuthWsServiceHardeningTest`, `AuthControllerHardeningTest`, `AuthWsServiceLogoutTest`, `PaymentRecordServiceIdempotencyTest`, `WorkflowEventLedgerTerminalTest`, `BusinessWebSocketDispatchTest`, `LoginRateLimitGlobalFilterTest`, `TokenBlacklistServiceTest`, `RefreshTokenServiceHardeningTest`, `GatewayDefaultConfigTest`; modified `AuthWsServiceRegistrationTest`.
- Docs/artifacts: spec, plan, this report, `artifacts/spring-cloud-hardening-2026-12-16/*`.

## Residual findings / open risks (not claimed fixed)

- **Registration recovery (S10b residual):** a failure after user creation leaves an `Inactive` user (cannot log in/refresh) and a PROCESSING ledger row for that idempotency key. Retrying with the same username still hits `UsernameAlreadyExistsException`; recovery needs admin cleanup (no internal delete endpoint was added to preserve the server API contract). Cross-service registration is compensated/fail-safe, not a distributed transaction.
- **Refresh lookup key rotation (S10a residual):** default key remains the legacy literal for compatibility with monolith/Quarkus sharing `refresh_tokens`. Rotating `jwt.refresh-token-lookup-key` is safe for Cloud-created tokens (legacy-digest fallback + backfill), but tokens created by Cloud under a non-default key cannot be resolved by monolith/Quarkus until those services share the same key.
- **Mixed-writer ledger semantics (S03/S04 residual):** conditional SQL is Spring-local; no mixed Go/Quarkus/Spring writer guarantee. `WorkflowController` still runs reserve + state update + `markSuccess` outside one transaction (same class of gap as Spring Boot S07).
- **Untargeted business events (S05):** events missing `target` are now dropped; producers must populate `target`.
- **Not touched in continuation:** logout does not invalidate WebSocket tickets; `LoginAttemptGuard.recordSuccess/recordFailure` are still not called by the controller (inspect-rate limiting only) — noted but outside the S09–S10 slice.

## LoopPilot stop report

- **Completed work:** discovered and fixed S01–S10 in `finalAssignmentCloud`; first slice S01–S08 (12 main files, 7 new tests), continuation slice S09–S10 (5 main files, 3 new tests, 1 extended test); wrote design spec, step plan, this report and evidence under `artifacts/spring-cloud-hardening-2026-12-16/`.
- **Verification evidence:** first slice RED 25 tests/18 failures (`red-auth.txt`, `red-traffic.txt`, `red-gateway.txt`), GREEN focused exit 0, compile exit 0; continuation RED auth 15 tests/8 failures+1 error (`red-s09-s10-auth.txt`), gateway 1 failure (`red-s10-gateway.txt`), GREEN focused exit 0 (`green-s09-s10-auth.txt`, `green-s10-gateway.txt`, `green-s10-refresh-key.txt`), compile exit 0 (`compile-all-s09-s10.txt`); continuation full `mvn -o test` 258 tests, 8/9 modules SUCCESS, only pre-existing RAG timeout failure (`full-all-tests-s09-s10.txt`).
- **Remaining gaps:** no longer deferred (S09–S10 fixed in continuation); full suite remains exit 1 on the pre-existing `OllamaEmbeddingConnectTimeoutTest` (environment-related, not modified); no commit/push/deploy; residual risks listed above (registration cleanup path, cross-service key rotation, mixed-writer ledger); Docker Desktop Redis container state changed (`final-assignment-redis` stopped, `final-assignment-redis-bak` running on 6379).
- **Stop reason:** all ten discovered findings are implemented and verified by focused, compile and full-suite runs within the recorded Lightweight/deep-verification mode; remaining items are documented residuals that require product/contract decisions (internal delete endpoint, shared lookup-key rollout), not further safe code edits under the current boundary.
- **Best next action:** decide on residual items (internal user delete/compensation contract for registration if desired; coordinate refresh-lookup-key rotation across monolith/Quarkus; wrap `WorkflowController` side effects in one transaction), handle the pre-existing RAG timeout test environment separately, and commit when authorized.
