# Independent Spring Boot four-axis review

Date: 2026-12-18. Task: `SPRING-PUB-REVIEW-1`, revision 1 of limit 2. Reviewer: `/root/spring_four_axis_review`; supervisor/integrator: `/root`. This final judgment supersedes the initial revision-requested verdict.

Reviewed the proposed working tree against base `e603939f5cef6db425b3236e715fa7a7b3d25452`, including untracked source, tests, and documents. This is not an empty committed-range review. All 46 files in `artifacts/spring-publication-review-2026-12-18/review-manifest.json` matched their recorded SHA-256 hashes. The approved manifest's SHA-256 is `0B613BC5266E5D027FD4CDC455DE1F1C0046391E482530C14BD3AF8E1C351118`. Approval is limited to those bytes and this owned review deliverable; subsequent changes require scoped rereview.

The requirement sources are the accepted S01–S18 plan and design continuation, the current hardening report, the requesting-code-review reviewer template, and LoopPilot's four-axis review rules. The review was read-only except for this report. No product file, index, HEAD, branch, Docker resource, or external publication was changed by the reviewer.

## Strengths

- Workflow reservation, mutation, and durable success recording share a transaction; optimistic payment conflicts are translated after rollback. Existing after-commit business listeners respect this boundary.
- Conditional ledger claims and RAG attempt fences address concurrent ownership directly. RAG completion obtains the task fence before synchronous vector publication, and failed or missing chunk completion rolls back tentative success.
- Invalid explicit ACL scopes are rejected before database access. Logout preserves committed refresh revocation when blacklist writes fail, and WS login uses the shared guard with the actual socket peer.
- Tests retain substantive assertions and add deterministic races, real MySQL rollback/CAS checks, and opt-in MySQL/Redis/Elasticsearch/Kafka checks. The S18 child-before-parent deletion correction preserves the real FK and rollback assertions.

## Issues

### Critical

None.

### Important

None.

### Minor

None unresolved. The initial Minor finding was corrected: `IdempotentRequestExecutor.java:28` now directly calls `registerProcessing.run()` outside the action catch. The unnecessary catch/rethrow is gone; claim failures still propagate without marking a business failure. The four unchanged executor behavior tests passed after fresh production and test compilation.

The only other revised manifest files are the hardening report and publication plan: they record the cleanup/focused evidence and clarify pre-publication snapshots. These additions make no unobserved commit/push claim. The remaining 43 manifest hashes are unchanged from the initial review.

## Four independent axis decisions

| Axis | Decision | Evidence and reasoning |
| --- | --- | --- |
| Spec | PASS | The tracked diff and all untracked manifest contents implement accepted S01–S18. Transaction, revocation, payload fingerprint, ACL, explicit NULL clearing, monotonic attempt count, lease recovery, fencing, and FK deletion ordering align with the final continuation. Historical sections are labelled as snapshots, and publication remains conditional. |
| Standards | PASS | Spring-only manifest scope, dependency/schema preservation, read-only review, authority boundaries, and isolated validation are respected. The scoped correction removes the sole catch/rethrow conflict; the publication checklist explicitly identifies its pre-commit snapshot status. No nested reviewer was dispatched. |
| Implementation Quality | PASS | Reviewed the changed code and relevant callers, schema, transaction listeners, vector service, ticket service, and guard. The revised executor preserves the intended phase boundary with less unnecessary code. No unresolved actionable security, data-integrity, concurrency, API, or maintainability issue was found. The synchronous external-call lock duration and best-effort deletion limitations are disclosed. |
| Verification & Evidence | PASS | Independently inspected saved execution logs and actual Surefire XML, not only self-review summaries. Prior full-validation XML totals are 113 suites / 500 tests / 0 failures / 0 errors / 1 original disabled case. All eight Docker IT methods passed; actual filenames preserve all 112 preceding suites. Fixture SHA-256 is identical to the tested artifact fixture. The S18 RED log contains the real FK rejection. For the scoped final correction, `executor-rereview-tests.txt` recompiles 490 production and 111 test sources; `executor-rereview.xml` confirms all four unchanged executor cases passed with zero failures/errors/skips. The updated 46-file manifest matches current bytes. |

`git diff --check e603939f -- finalAssignmentBackend` reported no whitespace errors. The final XML's selector is `*Test,RagDockerValidationIT`, consistent with the documented opt-in command and unchanged ordinary Surefire selection. The only skipped method is `ai_chat_stream_disabled_returns_503_with_api_response`.

The reviewer did not rerun resource-mutating tests: the task explicitly limits review to existing evidence. Run results are retained outputs produced by the supervisor, independently inspected here. Current manifest hashes and actual XML were directly checked by the reviewer. The reproduction instructions and committed fixture provide a usable clean-checkout path; a fresh machine needs the declared dependencies and fixture images.

The 500-test run predates the equivalence-only executor cleanup and is retained as the prior full snapshot, not represented as a second full run against the final executor. The current focused compile/test result is sufficient for the only runtime-source revision; all other runtime/test bytes remain unchanged. The revised executor SHA-256 is `4CC23E61230786DD800347701B4E35F9D21C5105ED0427701D7C2FAF5357EC42`. HEAD remained at the fixed base during rereview.

Container evidence was also checked: before/after inventories each contain the same 15 original IDs; `cleanup-result.json` reports zero changed original names/states and zero task containers/volumes remaining, consistent with the cleanup log and four-volume inventory.

## Declined to judge

- Live model quality and latency, load/capacity, and production lease calibration: explicitly outside the accepted deterministic-fixture validation scope.
- Delayed/lost remote acknowledgements, remote write reordering, and DB/Elasticsearch atomic commit: explicitly disclosed residual limits; synchronous ownership and rejection/rollback behavior were reviewed.
- Heartbeat-based lease extension: not implemented or claimed; the accepted lease mechanism uses `updated_at` and fencing.
- Mixed Go/Quarkus/Spring ledger writers and other model/provider writers: explicitly outside this Spring-local protocol guarantee.
- Stronger generation fencing for an original ledger worker still executing after the existing processing TTL: the accepted change addresses retry claim CAS and terminal-success safety; no broader execution lease guarantee is claimed.
- Cross-instance WS ticket invalidation and shared ticket/session-generation storage: the unchanged local ticket service is outside this patch's scope; new bearer-token gates and local logout cleanup were reviewed.
- Cross-instance monotonic Redis TTL under callers supplying shorter TTLs: this was pre-existing behavior; S11's accepted guarantee concerns the bounded local revocation cache.
- Durable outbox/retry for best-effort after-commit vector deletion: explicitly disclosed; commit/rollback timing and FK ordering were reviewed.
- Repairing the original disabled AI stream case and historical Ollama timeout instability: untouched baseline behavior, accurately retained as limitations.
- Cloud/Go/frontend/Quarkus work, prior rounds' independent approval, merge, release, and deployment: outside the authorized manifest and this review's authority.

## Assessment

**Ready to commit/push: Yes.** All four applicable axes pass, with zero unresolved actionable issues in the approved manifest. No Critical, Important, or Minor correction remains.

The implementation and evidence satisfy the accepted S01–S18 hardening scope and the user's clean four-axis publication condition. The initial standards correction is complete and independently rereviewed; the current four executor cases establish the final scoped equivalence without rerunning Docker resources.

**Completed work:** independent four-axis review and scoped revision verification; this report records final approval and its limits. **Remaining gaps:** no unmet publication-review criterion; the disclosed out-of-scope runtime limits above remain. **Stop reason:** Completed — the sole finding is corrected, final evidence is sufficient, and every applicable review axis passes. **Best next action:** supervisor stages only the approved manifest and this report, checks staged bytes, then performs the user-authorized commit/push and verifies the remote SHA. This verdict grants no merge or deployment authority.
