# Spring Cloud Backend Hardening Design (2026-12-16)

Scope: `finalAssignmentCloud` only (9 Maven modules, Java 25, Spring Boot 4.1.1, Spring Cloud 2025.1.3). No API contract, schema, or dependency version change. Existing Spring Boot / Go working-tree changes are untouched.

## User-prioritized contract — December 19, 2026

This later contract supersedes the earlier pending RAG/WS residuals and permits the narrowly requested credential fixture/report edits in `finalAssignmentBackend` and the shared script/ignore rules. Other backend source changes remain outside scope.

1. Replace current exposed test fixture/report credentials with a random local secret file excluded from Git, while explicitly including the public setup script. Validate both fixture health and the same integration behavior. Historical/remote incident closure and unknown account reuse are external unresolved steps, not a local fixed claim.
2. RAG timeout evidence must distinguish connection from response waiting. External TEST-NET networking is not a deterministic fault fixture. Preserve the provider's configured model budget and the existing 3-second failure assertion; use local failure/slow-success/response-timeout/fallback tests.
3. A WebSocket ticket must bind to the user's persistent Redis generation. Issuance shares one generation under concurrent initialization; logout replaces it. Consumption is single-use and checks the latest generation. Old or generation-less tickets cannot authenticate. Ticket-controlled keys must never address generation state.
4. Existing sockets retain the generation. Logout notifies gateway instances; notifications and pushes re-read current state so old sockets close and late notifications do not invalidate new sessions. Initial authorization and registry insertion have a second authoritative check between them and receiving, covering logout before insertion. Redis errors deny delivery rather than weakening revocation.
5. Logout's service operation runs before ticket revocation; Redis revocation/publication failure returns 503/Retry-After and does not reverse the committed refresh-token operation. Do not claim distributed atomicity or durable Pub/Sub delivery. Coordinate rolling auth/common/gateway deployment; legacy tickets expire after 30 seconds and are rejected during the new protocol.

Required evidence: a deterministic registration race, forged-ticket namespace test, real Redis issuance/consumption/PubSub cases and old/new generation controls, original login/gateway regressions, local HTTP contract cases, and a complete final reactor run with identical source/configuration bytes. The final run passed 296 tests, 0 failures/errors/skips. An idle socket missing a notification is checked at its next push; in-flight frames and production socket/capacity guarantees are not asserted.

## Continuation contract — 2026-12-18 (S11–S15)

This section supersedes earlier deferred/no-op behavior only for the following five boundaries. The existing step plan remains the single plan; progress and actual commands are under `artifacts/spring-cloud-hardening-2026-12-16/`.

- **S11 / ticket lookup:** null lookup results are empty reactive publishers. Reject an empty lookup before dispatch; do not apply an empty fallback to the downstream `Mono<Void>`. Invalid ticket → 401, lookup outage → 503, downstream errors retain their original cause.
- **S12 / refresh backfill:** verify ciphertext before any write. Update only `lookup_digest` with predicates on id, active flag, expiration and observed digest. A lost CAS rejects the stale request, including a concurrent revocation. Validation may perform backfill and must therefore use a writable transaction. Keep the default lookup key and existing digest format.
- **S13 / workflow request identity:** bind an existing key to business type, URL and business id, and compare present fingerprints even on stale PROCESSING rows. FAILED retains its fingerprint; same request may retry and changed request must conflict. An appeal REJECT reason participates after trimming, matching persistence semantics; reasons supplied for other events do not participate because those events do not persist them. Old successful appeal rows without a reason-aware digest cannot prove a reason-bearing replay and return conflict conservatively. Preserve the legacy no-body fingerprint format.
- **S14 / auth outcome:** record successful authentication with `recordSuccess`, bad credentials with `recordFailure`; validation/dependency errors are separate. Null registration returns the existing 400/BAD_REQUEST shape before async dispatch. Failure penalties remain non-blocking; this slice connects outcome tracking, not delay scheduling.
- **S15 / workflow transaction:** transaction spans reserve, state transition, business mutation and success marker. A caught runtime mutation/ledger failure marks that transaction rollback-only and returns the existing 500. A missing/lost success claim throws instead of returning silently; terminal rows remain unchanged. Rejected transitions still commit FAILED with a fingerprint and return 409. Appeal notifications join the existing after-commit boundary and are never emitted on rollback.

Verification must include actual filter subscriptions, digest-only SQL predicates and revocation race tests, cross-domain/body conflict and fingerprint-preserving retries, controller outcomes, and Spring transaction interception/synchronization for all three workflows. The resource used by the workflow rollback test is in-memory; it proves Spring transaction placement and callback behavior, not MySQL isolation, mixed writers or distributed rollback. Run the full reactor and disclose pre-existing failures.

Out of this bounded change contract: logout revocation of outstanding WS tickets/connections, distributed registration cleanup, mixed-backend key rollout, durable event delivery/outbox, concurrent different-key workflows on unversioned offense/appeal rows, and cache/index reconciliation. These remain explicit follow-up risks.

## S01 — Account status gate on login and refresh

Observed:
- `InternalUserView` only carries userId/username/password/realName/idCardNumber/email/contactNumber; `InternalUserProfile` drops status too. `InternalUserController#getAuthenticationView` and `#getById` both build from `SysUser` which has `status` ("Active, Inactive, Locked, Expired").
- `AuthWsService.login` only checks `passwordEncoder.matches`; `AuthWsService.refresh` only checks user existence, role list, then rotates the refresh token.

Fix:
- Add `status` to `InternalUserView` and `InternalUserProfile` (`fromEntity`/`toEntity` round-trip).
- `AuthWsService.login`: after credential match, require status `Active` (case-insensitive); otherwise record failed login audit with reason `ACCOUNT_INACTIVE` and throw `BadCredentialsException("Invalid username or password.")` so the response does not distinguish inactive accounts.
- `AuthWsService.refresh`: after `safeGetById`, require status `Active`; otherwise throw `BadCredentialsException("Refresh token user is inactive")` (HTTP 401 via the auth exception handler).

## S02 — Auth dependency-failure classification

Observed:
- `AuthController.login` wraps the service call in `catch (Exception ex)` and always returns `401 {"error":"Invalid username or password."}`. A user-service 503/timeout arrives as `DependencyUnavailableException` (from `safeGetByUsername`/`safeListUserRoles`/`safeGetRoleById` via `rethrowIfUnavailable`) and is misreported as bad credentials; no `Retry-After`, `dependency_timeout_total` not incremented.
- `AuthWsService.aggregateRoles` catches `Exception` and returns `RoleAggregation.empty()`, swallowing `DependencyUnavailableException` so login reports "No roles assigned" and refresh reports `BadCredentialsException` instead of 503.
- `AuthWsService.validateLoginRequest` throws plain `RuntimeException` for blank username/password; controller already returns 400 only for null fields, so blank strings reach the catch-all and return 401.

Fix:
- `validateLoginRequest`: throw `IllegalArgumentException("Username/Password must not be blank")`.
- `AuthController.login`: catch `IllegalArgumentException` → 400 `BAD_REQUEST`; catch `DependencyUnavailableException` → 503 + `Retry-After: 1` + `dependency_timeout_total` (reuse `redisDown()` which emits `DEPENDENCY_TIMEOUT`); keep `Exception` → 401 for invalid credentials. No failure audit for 400/503.
- `AuthWsService.aggregateRoles`: rethrow `DependencyUnavailableException` before the generic catch. `AuthController.refresh` has no catch, so the existing `GlobalExceptionHandler` maps the rethrown dependency failure to 503 + `Retry-After: 1` `DEPENDENCY_TIMEOUT`.

## S03 — Payment idempotency reserve atomicity

Observed: `PaymentRecordService.checkAndInsertIdempotency` does:
1. `selectByIdempotencyKey` (snapshot read), 2. `insert` on miss (no duplicate-key recovery), 3. on RETRY `history.setBusinessStatus("PROCESSING"); updateById(history)` unconditionally (no CAS on old status/`updated_at`).

Failure modes: two concurrent retries both execute the payment creation; a stale `updateById` can overwrite a concurrently committed SUCCESS row back to PROCESSING; concurrent first inserts surface DuplicateKeyException instead of replay/in-progress semantics. All other traffic services already delegate to `HistoryReserve.reserve` (atomic insert + current-read re-read + CAS retry).

Fix: delegate to `HistoryReserve.reserve(sysRequestHistoryMapper, idempotencyKey, "PAYMENT_" + action.toUpperCase(Locale.ROOT), fingerprint(paymentRecord))`; keep the existing `fingerprint(PaymentRecord)` value (prefixed `sha256:`) so ledger rows stay compatible. `markHistorySuccess`/`markHistoryFailure` already use `HistoryReserve`. Remove the redundant second `markHistorySuccess` call from `PaymentRecordController#createPayment` after `createPaymentRecord(request, key)` (which already marks success inside its transaction).

## S04 — Workflow ledger conditional transitions

Observed: `WorkflowEventLedger` uses a `Store` abstraction whose production implementation is `mapper.selectByIdempotencyKey` / `insert` / `mapper.updateById`:
- duplicate-insert recovery uses snapshot read `find` (not current read), so the concurrent winner can be invisible in REPEATABLE READ;
- RETRY branch updates unconditionally, so two retries both claim the key;
- `markSuccess` unconditionally writes SUCCESS (can overwrite FAILED or a newer state), `markFailed` checks status then writes unconditionally.

Fix:
- Extend `Store` with default methods so existing tests compile unchanged: `findForUpdate(key)`, `claimRetry(row, expectedStatus, expectedUpdatedAt)`, `markSuccessIfProcessing(row)`, `markFailedIfProcessing(row)`.
- Production store implements real SQL predicates through `traffic` `SysRequestHistoryMapper` (new `@Select ... FOR UPDATE` for current read and `UpdateWrapper` conditional updates on `idempotency_key` + `business_status` [+ `updated_at` snapshot for retry]).
- `WorkflowEventLedger`: duplicate insert → `findForUpdate`; RETRY → CAS claim, 0 rows → `IdempotencyInProgressException`; `markSuccess` → only PROCESSING→SUCCESS, otherwise warn and leave row; `markFailed` → only PROCESSING→FAILED, otherwise no-op.
- Controller-level transaction boundary (reserve + state-machine update + markSuccess in one DB transaction) remains deferred; this change removes ledger row races only.

## S05 — WebSocket dispatch fail-closed + payload-safe logging

Observed: `BusinessWebSocketHandler.pushToUser(username, payload)` calls `broadcast(payload)` when username is null/blank; `BusinessEventSubscriber.onMessage` extracts `target = root.path("target").asText("")` and always calls `pushToUser(target, ...)`. Any event envelope missing/blank `target` is delivered to every connected session. On parse failure the subscriber logs `log.warn("Failed to dispatch business event payload={}", body, ex)` which writes the raw payload to logs.

Fix:
- `pushToUser`: blank username → log warning without payload and return (drop); never broadcast. Keep `broadcast()` only as an explicit method (not called from `pushToUser`).
- `BusinessEventSubscriber`: require non-blank target and non-missing event before dispatch; on parse failure log only exception class/message and payload length, not payload bytes.

## S06 — Login rate-limit bucket retention

Observed: `LoginRateLimitGlobalFilter.accounts`/`ips` are `ConcurrentHashMap<String, Window>`; `reserve` only clears the current key's stamps when that key is revisited. Keys created by random usernames remain forever, each holding a `Window` with up to `limit` stamps.

Fix: bound both bucket maps in `LoginRateLimitGlobalFilter`: each `Window` tracks `lastTouched`; after every `reserve`, `trimBuckets(now, accountKey, ipKey)` checks total size against a soft threshold (`MAX_BUCKETS = 4_096`) and, when exceeded, first sweeps entries whose lock has expired and whose stamps are stale (`sweepStale`, with `Window.evictExpiredStamps(now)` dropping stamps outside the 60 s window), then if still over threshold drops entries ordered by oldest `lastTouched` while skipping the keys just touched by the current request. Behaviour for active keys (8/account/min, 40/IP/min, 120 s lock, 429 `LOGIN_RATE_LIMITED` + `Retry-After`) is unchanged. `LoginRateLimitGlobalFilterTest` verifies the bound by seeding 6,000 usernames and reading `accounts` via reflection (package-private helpers were not exposed to keep the production surface unchanged).

## S07 — WS origin allowlist fail-closed

Observed: `WsTicketHandshakeFilter.isOriginAllowed` returns true when `allowedOrigins.isEmpty()` or when the `Origin` header is missing/blank. With an empty configured allowlist, any browser origin passes; missing `Origin` from non-browser clients remains allowed.

Fix: empty configured allowlist rejects all origins (403 `ORIGIN_NOT_ALLOWED`); keep missing/blank `Origin` allowed only when a non-empty allowlist is configured (non-browser clients do not send Origin and cannot rely on browser ambient authority; the ticket itself is still required).

## S08 — Logout must not roll back refresh revocation on Redis failure

Observed: `AuthWsService.logout` is `@Transactional`; `refreshTokenService.revokeUserTokens` executes first, then `tokenBlacklistService.blacklist(token, remaining)` writes local map then Redis. With default `fail-open=false`, Redis failure throws, the transaction rolls back the refresh-token revocation while the caller gets 500.

Fix: catch `RuntimeException` around `blacklist`, log a warning, and let the transaction commit the refresh-token revocation. `TokenBlacklistService.blacklist` already records the local revocation before the Redis write, so the current instance still rejects the access token; other instances may not see it until Redis recovers, which is strictly better than leaving refresh tokens valid.

## Deferred backlog (found, not fixed this round)

- S09 `TokenBlacklistService.localRevocations` unbounded; `inspect` refreshes local TTL to 30 min per hit.
- S10 `RefreshTokenService` hard-coded HMAC key / `LIMIT 100` legacy lookup; `AuthWsService.registerUser` cross-service non-atomic; gateway `discovery.locator.enabled=true` exposes `/{serviceId}/**`; `AuthWsService.logout` does not invalidate WebSocket tickets; `LoginAttemptGuard.recordSuccess/recordFailure` unused by controller (inspect-rate limiting only).

## S09 — TokenBlacklistService local revocation bounds and TTL (fixed in continuation)

Observed: `localRevocations` is an unbounded `ConcurrentHashMap<sha256, expiryMillis>`. `blacklist` inserts an entry per logout token and entries are removed only when that exact token is inspected again after expiry. `inspect` on a Redis hit calls `remember(token, 30 min)`, extending the local cache expiry to 30 minutes from *now* on every validation even when the Redis key's remaining TTL is shorter, so a local entry can outlive the token's Redis TTL.

Fix:
- `remember` trims when size exceeds `MAX_LOCAL_REVOCATIONS` (4096): first removes expired entries, then removes entries with the smallest expiry (soonest-expiring, i.e. least future value) down to a low-water mark of 75% while keeping the just-inserted digest. Sweep/trim is bounded and amortised.
- `inspect` replaces `hasKey` with `getExpire(key, MILLISECONDS)`: `-2` → CLEAR; `-1` → remember capped at 30 min and REVOKED; positive → remember `min(remaining, 30 min)` and REVOKED. The local cache expiry never exceeds the Redis key's remaining lifetime. Redis failure path unchanged (local hit → REVOKED else UNAVAILABLE → policy SHED).

## S10 — Refresh token lookup, registration boundary, gateway locator exposure (fixed in continuation)

### S10a RefreshTokenService lookup key + legacy scan
Observed: HMAC lookup key is the source literal `"refresh-token-lookup-v1"` (shared with monolith/Quarkus), and `legacyLookup` runs `.isNull("lookup_digest").last("LIMIT 100")`, so a matching legacy row beyond the first 100 active null-digest rows can never be found.

Fix:
- Add `@Value("${jwt.refresh-token-lookup-key:}")`; blank falls back to the legacy literal so the default digest format and compatibility with the monolith/Quarkus shared `refresh_tokens` table are preserved.
- When a non-legacy key is configured and primary-digest lookup misses, retry lookup with the legacy digest; if found, verify decryption as usual and backfill the row's `lookup_digest` to the primary digest.
- `legacyLookup` pages by ascending `id` cursor in batches of 200 (`gt("id", lastId)` + `orderByAsc("id")` + `LIMIT 200`) until a match or an empty/short page, removing the 100-row ceiling.

### S10b registerUser cross-service partial failure
Observed: `AuthWsService.registerUser` is `@Transactional` (auth DB ledger) but calls `userClient.createUser`, `roleClient.getByCode/create`, `userClient.addUserRole` remotely in this order: user created Active → role resolved/created → role assigned → ledger success. A role lookup/creation failure leaves an Active user with no role; any later failure also leaves the user while local ledger rolls back. No compensation exists.

Fix:
- Resolve/create the `USER` role before creating the user (role service failures no longer leave an orphan user).
- Create the user with status `Inactive`, assign the role, then activate through the existing internal endpoint `PUT /api/users/internal/{userId}` (added `updateUser` to `UserClient`; server endpoint already exists). On failure after creation, best-effort deactivate the created user and rethrow; activation/assignment failures leave the account inactive (S01 blocks login/refresh) rather than an Active roleless user.
- Remove `@Transactional` from `registerUser` so the idempotency ledger `reserve` commits before remote side effects (matches reserve→side effect→markSuccess contract; a crash no longer silently rolls back the reservation). Residual: a failure leaves a PROCESSING ledger row and an inactive user; recovery requires the existing retry/expiry policy for the key and admin cleanup (no internal delete endpoint exists).

### S10c Gateway discovery locator
Observed: default `application.yml` sets `spring.cloud.gateway.discovery.locator.enabled: true` and `spring.cloud.gateway.server.webflux.discovery.locator.enabled: true`, exposing auto-generated `/{serviceId}/**` routes in addition to the explicit `/api/**` routes (dev profile already disabled both).

Fix: set both flags to `false` in default `application.yml`, leaving only explicit routes; guard with a default-config test parsing `application.yml`.
