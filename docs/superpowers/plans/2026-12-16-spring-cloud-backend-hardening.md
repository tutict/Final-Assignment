# Spring Cloud Backend Hardening Implementation Plan

## Current publication stage — 2027-01-01 commit, push and CI

The latest user instruction explicitly authorizes committing the completed Cloud/Flutter/React delivery, normally pushing main, and correcting necessary CI failures until the new commit's full CI matrix passes. This supersedes earlier no-commit/no-push limits for this publication stage. Deployment, original business database changes, force-push, unrelated Go changes and private QA artifacts remain outside scope.

Mode remains Lightweight: one owner, bounded publication and CI configuration work. The high-risk product changes retain their completed independent four-axis review and final-byte verification; unchanged product checks are reused. The publication contract is to verify the accepted source manifest, stage only delivery paths and necessary CI fixes, preserve unrelated work, confirm the remote SHA, and observe all eight CI jobs passing for that exact SHA. Major/Blocker findings or repeated unsuccessful fixes require reassessment; queued or historical runs cannot satisfy completion.

The Cloud CI seed must apply `database/migrations/20270101_cloud_appeal_reason.sql` to both isolated CI databases after the baseline schema, matching the locally verified 500-character rejection-reason contract. This changes CI setup only; deployment still requires the database owner's migration.

Publication status and GitHub run evidence are recorded in the existing local checkpoint and ignored `artifacts/cloud-alignment-20270101/` evidence. The completed implementation stage below remains historical evidence.

## Completed implementation stage — 2027-01-01 architecture and dual frontend alignment

This section owns the current user-authorized stage; older completed stages below are historical. Mode: Lightweight, high product risk, one implementation owner with independent read-only auth and traffic reviews. Native Goal: none. Preserve pre-existing Go changes, private artifacts and the existing plan history. Local implementation and isolated verification are authorized; no new commit/push/deployment or original business database mutation is inferred.

Target: gateway keeps the public routes; user owns account writes; traffic owns driver, appeal, payment and workflow commands; system owns settings/history/backup. Commands read authoritative SQL state. Shared mechanisms own idempotency/CAS and after-commit scheduling. Flutter and React retain their current frameworks and public contracts (ADR-001/002/003). This instruction opens Cloud alignment previously deferred by ADR-003 section 7 (`doc-outdated`); duplicate system appeal authority and split traffic ledger/write are `code-drifted`.

Contracts: raw historical login passwords, new passwords 8–100 code points and UTF-8 <=72 bytes; narrow profile/driver writes preserve account links and points; real appeal totals and owner scope; uniform workflow transitions and <=500-character optional rejection reason; paid net amount = successful gross minus refunds; only owner receives after-commit events. Distributed outbox, mixed-writer historical data governance, live AI quality and production capacity remain separate stages.

- [x] C0: falsifying baseline and service/route/caller inventory; record structural option comparison in ADR-009.
- [x] C1: account/password/driver command boundaries and frontend contract regression.
- [x] C2: appeal SQL pagination, create/update ownership, ledger transaction and workflow authority; remove unused competing system implementation where proven safe.
- [x] C3: payment settlement/feedback immutable idempotency and related event boundaries.
- [x] C4: final full Cloud reactor tests/build, structure checks, affected Flutter/React checks and actual gateway/frontend runtime verification with synthetic data.
- [x] C5: independent four-axis final review, evidence report and honest Stop.

Each reproducible behavior change gets an observed failing check before its fix. Final checks run on final bytes; required unavailable checks stay unmet. Major/Blocker findings, repeated failed corrections, scope drift or context pressure trigger reassessment. Review axes: Spec, Standards, Implementation Quality, Verification & Evidence. All must pass for Completed.

Observed final evidence: full reactor375 passed; later changed traffic83 and gateway21 passed with packaging, unchanged other-module results reused (379 unique tests total, zero fail/error/skip). Flutter157/full analyze/no issues/release build and React125/full tests/typecheck/Web build passed. Actual gateway55 appeals50+5, owner55/other0,500Chinese rejection reason, ISO calendar dates, net100−30=70 then refund40→60/40. Actual HTTP rollback500→409/ledger0; actual WS owner1/other0. Final browser reload retained both sessions; React saved rejection reason readonly and second page5/total55; Flutter open appeals53 and fine60/40. Product source frozen; independent final evidence review closed C5. Records: artifacts/cloud-alignment-20270101/ and the public report below. Original Go changes and older plan history preserved.

Final closure: cloud_delivery_review independently passed Spec, Standards, Implementation Quality and Verification & Evidence after reading final source and attributed browser evidence. The final homepage profile-failure case is included in Flutter157. Stop reason: Completed for the authorized local architecture/frontend stage. Required gaps: none. Deployment migration, durable distributed delivery, historical mixed writers, live AI/capacity and actual payment-channel integration remain explicitly separate. Best next action: review the public report/ADR009 and local diff; no monitor or publication action is pending.

Date: 2026-12-16. **Mode:** Lightweight (one owner, single Java/Spring Cloud repo, high product risk → deep risk-matched verification). Mode record is in `artifacts/spring-cloud-hardening-2026-12-16/progress.md`.

**Goal:** fix S01–S08 in `finalAssignmentCloud` with direct RED→GREEN evidence, keeping API contracts, dependency versions and unrelated working-tree changes untouched.

## Global Constraints

- Only `finalAssignmentCloud` sources/tests, new docs and ignored artifacts (`artifacts/spring-cloud-hardening-2026-12-16/`); never touch `finalAssignmentBackend` / Go / other uncommitted user files.
- No dependency version changes, no schema migration, no commit/push/deploy, no production database writes.
- Existing tests stay meaningful; no test assertions loosened to force green.
- Evidence commands use `mvn -o`; raw outputs saved under `artifacts/spring-cloud-hardening-2026-12-16/`.
- Deferred findings S09–S10 stay documented, not silently fixed.

## Task 1: Auth account status + dependency classification (S01/S02)

**Files:** `finalassignmentcloud-common/.../dto/internal/InternalUserView.java`, `InternalUserProfile.java`; `finalassignmentcloud-auth/.../service/AuthWsService.java`, `controller/AuthController.java`; tests `auth/service/AuthWsServiceHardeningTest.java`, `auth/controller/AuthControllerHardeningTest.java`.

- [x] RED: tests prove inactive login/refresh currently succeed, dependency failures become 401/empty roles, blank credentials become 401. (`red-auth.txt`: 12 tests / 9 failures)
- [x] Implement status fields + `requireActiveUser` in login/refresh; `IllegalArgumentException` validation; rethrow `DependencyUnavailableException` in `aggregateRoles`.
- [x] Controller maps `IllegalArgumentException` → 400 `BAD_REQUEST`, `DependencyUnavailableException` → 503 `DEPENDENCY_TIMEOUT` + `Retry-After: 1` + metrics, other failures → 401.
- [x] GREEN focused tests. (`green-auth.txt`, exit 0)

## Task 2: Payment idempotency reserve (S03)

**Files:** `traffic/.../service/PaymentRecordService.java`, `controller/PaymentRecordController.java`; test `traffic/service/PaymentRecordServiceIdempotencyTest.java`.

- [x] RED: concurrent same-key first insert / stale retry overwriting SUCCESS. (`red-traffic.txt`: 5 tests / 5 failures)
- [x] Delegate `checkAndInsertIdempotency` to `HistoryReserve.reserve`; drop redundant `markHistorySuccess` in controller.
- [x] GREEN focused test + compile. (`green-traffic.txt`, exit 0)

## Task 3: Workflow ledger CAS transitions (S04)

**Files:** `traffic/.../reliability/WorkflowEventLedger.java`, `traffic/.../mapper/SysRequestHistoryMapper.java`; tests `traffic/reliability/WorkflowEventLedgerTest.java` (extend) + new race/terminal tests.

- [x] RED: unconditional retry claim yields two winners; `markSuccess` on FAILED row overwrites it. (`red-traffic.txt`: 5 tests / 5 failures)
- [x] Add `FOR UPDATE` current read + conditional update methods on mapper/store; CAS retry/markSuccess/markFailed.
- [x] GREEN existing + new ledger tests. (`green-traffic.txt`, exit 0)

## Task 4: Gateway WS dispatch + origin gate (S05/S07)

**Files:** `gateway/.../realtime/BusinessWebSocketHandler.java`, `BusinessEventSubscriber.java`, `WsTicketHandshakeFilter.java`; tests `gateway/realtime/BusinessWebSocketDispatchTest.java`, `gateway/realtime/WsTicketHandshakeFilterOriginTest.java`.

- [x] RED: blank target currently broadcasts to every session; empty allowlist currently accepts any origin. (`red-gateway.txt`: 8 tests / 4 failures)
- [x] Drop blank-target events; payload-safe warning logging; empty allowlist rejects all origins.
- [x] GREEN focused tests. (`green-gateway.txt`, exit 0)

## Task 5: Gateway login limiter bucket sweep (S06)

**Files:** `gateway/.../LoginRateLimitGlobalFilter.java`; test `gateway/LoginRateLimitGlobalFilterTest.java`.

- [x] RED: stale buckets remain after window/lock expiry; oversized map stays unbounded. (`red-gateway.txt`: 8 tests / 4 failures)
- [x] Add soft-threshold opportunistic sweep; keep 8/40/120s contract unchanged.
- [x] GREEN focused tests. (`green-gateway.txt`, exit 0)

## Task 6: Logout revocation atomicity (S08)

**Files:** `auth/.../service/AuthWsService.java`; test `auth/service/AuthWsServiceLogoutTest.java`.

- [x] RED: blacklist Redis failure propagates and would roll back refresh revocation. (`red-auth.txt`: 12 tests / 9 failures)
- [x] Catch Redis blacklist failure, log, let transaction commit refresh revocation.
- [x] GREEN focused test. (`green-auth.txt`, exit 0)

## Task 7: Verification and docs

- [x] `mvn -o -q -DskipTests compile` for all 9 modules exits 0. (`compile-all.txt`)
- [x] Focused tests for all touched suites exit 0; record summary counts. (`green-auth.txt`, `green-traffic.txt`, `green-gateway.txt`)
- [x] Attempt full module tests (`auth`, `gateway`, `traffic`, `common`); start local `finalassignment-redis` container if Docker daemon allows; report environment limits (e.g. MySQL auth test DB) explicitly without hiding failures. (`full-gateway.txt` 12 pass after switching to password-less `final-assignment-redis-bak`; `full-auth-traffic.txt` common 51 + auth 44 + traffic 49 pass; `full-all-tests.txt` 244 tests / 1 pre-existing RAG timeout failure)
- [x] Fill `progress.md`, update spec/report with evidence and deferred backlog.

## Continuation slice: S09–S10 (executed after first stop report)

Mode record for this slice is in `artifacts/spring-cloud-hardening-2026-12-16/progress.md` (`Mode record — continuation slice S09–S10`).

### Task 8: TokenBlacklistService bounded local revocations + TTL (S09)

**Files:** `auth/.../service/TokenBlacklistService.java`; test `auth/service/TokenBlacklistServiceTest.java`.

- [x] RED: 6,000 logouts keep 6,000 map entries; Redis hit cached with 30 min TTL instead of remaining token TTL. (`red-s09-s10-auth.txt`: 3 failures in `TokenBlacklistServiceTest`)
- [x] Bound `localRevocations` (max 4,096, trim to 75% low-water mark by soonest expiry, skipping current digest); `inspect` uses `getExpire(MILLISECONDS)` and caches at `min(remaining, 30 min)`.
- [x] GREEN focused test. (`green-s09-s10-auth.txt`, 4/4)

### Task 9: RefreshTokenService configurable lookup key + full legacy scan (S10a)

**Files:** `auth/.../service/RefreshTokenService.java`; test `auth/service/RefreshTokenServiceHardeningTest.java`.

- [x] RED: legacy lookup stopped after one page and failed to find the match on page 2. (`red-s09-s10-auth.txt`: 1 error `BadCredentialsException`)
- [x] Add `jwt.refresh-token-lookup-key` property (blank → legacy literal for shared-table compatibility), legacy-digest fallback with backfill on miss, id-cursor paging in batches of 200.
- [x] GREEN focused test + key rotation/backfill tests. (`green-s09-s10-auth.txt`, `green-s10-refresh-key.txt` 4/4)

### Task 10: registerUser cross-service partial failure boundary (S10b)

**Files:** `auth/.../client/UserClient.java`, `auth/.../service/AuthWsService.java`; test `auth/service/AuthWsServiceRegistrationTest.java`.

- [x] RED: role resolution after user creation, Active user created before role binding, no compensation, `@Transactional` spanning remote calls. (`red-s09-s10-auth.txt`: 5 failures)
- [x] Resolve role before user creation; create Inactive → assign role → activate via existing internal PUT endpoint; best-effort deactivate on failure; remove `@Transactional` from `registerUser`.
- [x] GREEN focused test. (`green-s09-s10-auth.txt`, 10/10)

### Task 11: Gateway discovery locator fail-closed (S10c)

**Files:** `gateway/src/main/resources/application.yml`; test `gateway/GatewayDefaultConfigTest.java`.

- [x] RED: default config test found both discovery locator flags `true`. (`red-s10-gateway.txt`: 1 failure)
- [x] Set both `spring.cloud.gateway.discovery.locator.enabled` and `spring.cloud.gateway.server.webflux.discovery.locator.enabled` to `false`.
- [x] GREEN focused test. (`green-s10-gateway.txt`, 1/1)

### Task 12: Verification and docs (continuation)

- [x] `mvn -o -q -DskipTests compile` all 9 modules exit 0. (`compile-all-s09-s10.txt`)
- [x] Full `mvn -o test` all 9 modules: 258 tests total; common 51, gateway 13, auth 57, user 1, traffic 49, audit 2, system 1, ai 79 all SUCCESS; rag 5 with 1 pre-existing timeout failure; exit 1. (`full-all-tests-s09-s10.txt`)
- [x] Updated progress.md, spec, report, memory log.

## Continuation 2026-12-18: S11–S15

**Mode:** Lightweight, one implementation owner. Security and data-integrity risks require behavioral regression tests, conditional-SQL review and full reactor validation; no parallel ownership or new infrastructure contract is necessary. Existing working-tree changes are the baseline. This section is the authoritative continuation plan.

**Change contract:** preserve endpoints, response contracts, dependency versions and schema. Fix the five confirmed boundary defects below, add falsifiable regression tests, and record actual test outcomes. No commit, push, deployment or changes to other backends.

| ID | Confirmed defect | Required behavior |
| --- | --- | --- |
| S11 | `WsTicketHandshakeFilter` receives an empty Mono when ticket lookup returns null; its null branch never executes | Missing/expired/replayed/malformed tickets return 401; a valid downstream `Mono<Void>` completes without a second rejection; lookup failure returns 503 |
| S12 | Refresh-token digest backfill updates an entire stale entity, including `revoked=false`, before ciphertext validation | Backfill only the digest with active-row/old-digest predicates, after token verification; a concurrent revoke remains revoked and cannot be accepted |
| S13 | Workflow ledger does not bind a key to business type/URL; failure overwrites the request fingerprint | Cross-domain key reuse and changed payload retries conflict; FAILED rows retain their original fingerprint |
| S14 | Login controller never records authentication success/failure; malformed registration null dereferences inside error handlers | Credential outcomes reach the guard; dependency/validation errors do not count as bad passwords; null registration returns existing BAD_REQUEST response |
| S15 | Workflow handlers update business rows and ledger in separate transactions and swallow runtime failures | One transaction covers reserve, transition, business update and success marker; failure rolls back business changes/ledger and after-commit work; HTTP contracts remain intact |

- [x] Task 13: capture baseline, reproduce S11 with real filter subscriptions, implement and verify (`red-s11-s14-all.txt`, `green-focused-final.txt`).
- [x] Task 14: reproduce S12 with a concurrent-revocation mapper and corrupt ciphertext, implement digest-only CAS backfill and verify existing key-rotation behavior (`red-s12-s15.txt`, `green-focused-final.txt`).
- [x] Task 15: reproduce S13 with cross-domain reuse and failed-row payload mismatch; implement identity binding/fingerprint preservation. Final review also reproduced and fixed appeal rejection-reason identity (`red-s13-appeal-body.txt`, final traffic suite).
- [x] Task 16: reproduce S14 at controller boundary; wire guard outcomes and reject null registration before async execution (`red-s12-s15.txt`, `green-focused-final.txt`).
- [x] Task 17: reassess S15 implementation boundary, reproduce rollback/after-commit failure with Spring transaction infrastructure, implement atomic workflow execution. Lost/missing success markers now throw; rejected transitions retain FAILED state (`red-s12-s15.txt`, `red-s15-success-marker.txt`, `green-focused-final.txt`).
- [x] Task 18: run relevant suites, all-module compile and full reactor tests; inspect final diff; update report and progress with evidence and residual risks. Final related suites 45/45; full reactor 281 tests with only the existing RAG timeout failure, exit 1. No clean-full-suite claim.

Previously identified residuals remain explicit: distributed registration recovery, mixed-backend refresh-key rollout and mixed writers, and invalidating outstanding WebSocket tickets/connected sessions on logout. This slice does not claim those distributed contracts solved.

## User-prioritized continuation — December 19, 2026

Mode: Lightweight, one owner. Credential remediation touches a PowerShell/Docker test contract; verify generated secrets remain ignored, config/health checks use the secret file, and legitimate integration tests still connect. RAG and WebSocket security changes require real timeout/race and Redis cross-instance checks. No commit/push/history rewrite or production credential mutation is authorized.

- [x] Task 19: local remediation complete before annotation implementation: fixture/report inline credentials removed, ignored random secret-file setup added, PowerShell parse and Compose configuration passed, four services healthy, 19 real integration cases passed in a temporary source copy. Historical commit exposure and unknown reuse/rotation remain explicit gaps; no commit/push/history rewrite was performed. Security evidence is retained through the Codex Security managed artifact tool.
- [x] Task 20: diagnosed the timeout as a test-network assumption: the external TEST-NET endpoint completed TCP connection in this environment, then waited on the configured HTTP response budget. Replaced the external fault with a local reset endpoint, retained the 3-second assertion and production timeout, and verified configured response timeout, slow success, 404 fallback and no 503 fallback. Final RAG module: 9/9 pass.
- [x] Task 21: outstanding tickets and established sessions now use shared Redis generations, a separate generation namespace, revocation notifications and generation checks at consumption, registration and event dispatch. Covered first-issue concurrency, old ticket writes after logout, forged namespace input, notification loss/delay and logout-before-registration races. Final common56/gateway20/auth67 pass. Risk reassessment: one owner retained Lightweight with direct security/race tests; no independent-review claim.

Final verification finished December 19, 2026 at 13:57:35 +08:00: `mvn -o -fae test`, all nine modules SUCCESS, 296 tests / 0 failures / 0 errors / 0 skips. The 801 source/configuration files in the temporary verification copy matched the current workspace; existing isolated test schema was initialized by the 19 passing monolith integration cases. Earlier missing-config/missing-table runs are retained as environment evidence, not product regressions. The focused final run selected 34 tests, all passed.

The credential setup script is explicitly unignored; the generated secret remains ignored and does not occur in publishable files or final test logs. Publication/history cleanup and unknown credential reuse/rotation remain unfinished external incident steps. No commit/push/deployment performed.

## Authorized local delivery and incident follow-up

The latest user instruction authorizes committing the completed changes before continuing the incident follow-up. This supersedes earlier no-commit constraints for the verified Spring Cloud changes, the credential fixture/setup/report and their source docs only. Unrelated Go edits, local secrets, caches, logs and CHECKPOINT remain outside the commit; push, history rewrite, deployment and unknown live-account mutation remain unauthorized.

- [x] Task 22: created local commit `06c02db178fa7e38fa71bba5bb05a28c6834206f`, 52 scoped files / 3254 insertions / 169 deletions; no generated credential or unrelated Go changes. Current source matched the verified copy (801 files); full296 and isolated19 tests retained. No push.
- [x] Task 23: inventory found 26 redacted configuration reuse candidates; no matching direct password environment keys in 15 Docker containers. Remote branch remains `bb02905`, public repository Secret Scanning disabled. Read-only JDBC confirmed incident credential accepted at `127.0.0.1:3306` as `root@localhost`, other root sessions0 at observation. No account mutation or alert closure; source commit did not revoke this credential.
- [x] Task 24: explicit live-account/local-consumer authorization received and executed. Rotated only `root@localhost` at `127.0.0.1:3306`, retaining recovery connection until new login succeeded and old login returned1045/28000. Active credential atomically saved at ignored `.secrets/local-mysql/password`; no value printed. Migrated15local YAMLs plus Windows/POSIX startup loading;12endpoint/account/environment behavior checks and2generated-runner leakage checks passed, including an exact account-case guard added after security reread. Real local traffic DB connection and15Spring YAML bindings passed; all296Cloud and19isolated monolith cases passed. No remote account or business/schema mutation.

This task-status update records investigation performed after the local source commit and is intentionally an uncommitted follow-up plan; product source and index remain clean.

Live-account authorization received: the user explicitly permits rotating the verified local account and synchronizing local configuration. Mode reassessed and retained Lightweight, one owner, with high-risk checks: non-mutating target/active-session checks, protected credential files, retained recovery session, new-login/old-rejection proof, helper endpoint/account constraints and affected local startup regressions. Only `root@localhost` at `127.0.0.1:3306` is an account-mutation target; CI, other Docker credentials, remote hosts and history rewriting remain outside this authorization.

Final local-rotation regression: `mvn -o -fae test`, finished December19,2026 15:41:28+08:00, exit0,296tests/0failures/errors/skips, all9modules pass. Correct source-only inventory is697source/configuration files, all matching the tested copy; the previous801-file inventory included generated configuration classes and is not the source-only count. 19monolith cases passed on dedicated13316testDB, with independent test credentials. Actual3306was accessed only for account rotation/read-only credential checks, not regression data mutations.

The rotation-stage source/config/docs are reviewable but not yet committed; the earlier52-file commit06c02db1is unchanged. SevenCI/labfixture references and remote publication/history/unknown-account inventory remain separate future scope. Final managed evidence: `hardening/local-mysql-rotation-result.md`, `artifacts/local-mysql-rotation-final-summary.json`, and the two rotation regression logs.

Cleanupcomplete:tasktest4containers/2volumes/networkremoved,remaining0/0; actual3306MySQLstillrunning. No pendingtests. Authorizedcommit+localrotation+configuration-syncstagefinished; broaderpublication/history/CIrequiresseparatescope.

## Authorized configuration commit and remote remediation

The latest user explicitly approved "commit the new configuration, then handle remote exposure". This authorizes committing the verified rotation-stage source/config/docs, normal publication to the existing hardening branch and necessary remote security-state checks/settings for this repository. Earlier no-push/source-uncommitted statements are historical snapshots. Preserve unrelated Go changes and ignored credentials. Do not merge main, deploy, rewrite shared history or overwrite unknown remote work under this bounded delivery.

- [x] Task 25: configuration commit `e76f06be02dc6e9ec1d34d63b0cf2bc083afbdf4`,26files/146insertions/25deletions, no private credential/unrelated Go content. Verified697Cloud source/configuration files against final296-test copy, monolith config against19-case copy,12helper boundaries and2runner checks. Index/product clean after commit.
- [x] Task 26: verified repository identity/admin access and fetched remote `bb02905`; it was an ancestor of localHEAD. Normal push published `06c02db1` and `e76f06be` to existing `codex/spring-boot-backend-hardening`; exact readback `e76f06be02dc6e9ec1d34d63b0cf2bc083afbdf4`,ahead2/behind0. Six key published files matched local text with0actual generated credentials; remote tree had0.secrets paths. No forced push/main merge/deployment.
- [x] Task 27: GitHub Secret Scanning/PushProtectionenabled/readback. Generic/validityflagsremaineddisabledafterAPI200,noclaim enabled. UserauthenticatedGitGuardian; exactoriginalincident43528946locatedattwoMockito testinputs(ServiceHardeningTest162,ControllerHardeningTest78),8focusedtestsPASS,classifiedIgnored/testcredentialwithActivityevidence. This corrects earlierDockerfixtureattribution; independentlyverifiedlocalMySQLrotationisseparate. Newincident43576176fromthreee76f06beshellrequired-variableerrormessageswasverifiednon-secret,classifiedIgnored/falsepositivewithActivityevidence. Otherworkspacealertsuntouched,noforcehistoryrewrite/globalcleanclaim.

Remote delivery andauthenticatedclassificationevidence recordedinmanagedCodexSecuritytargetcollection (`hardening/remote-credential-remediation-delivery.md`, `hardening/gitguardian-original-incident-validation.md`,8-testlog). Thisstatusupdatefollowspublishedconfigcommitandisnotitselfpublished. Authorizedscopedtaskcomplete; unrelatedhistoricalalertsandrepositoriesareseparatefuturework. Existinghistorypreservedbecauseoriginalreportedvaluesweretestfixtures; noclaimofphysicalhistoricalpurge.
