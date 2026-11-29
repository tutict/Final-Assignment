# Flutter frontend refinement implementation plan

> **For agentic workers:** Use superpowers:executing-plans to implement the checked steps in the current workspace. The user subsequently authorized committing and pushing these changes after a passing four-axis review. Dependency upgrades and deployment remain outside scope.

**Goal:** Find and fix hidden Flutter frontend defects and refine the existing light/dark traffic-management UI.

**Architecture:** Keep the existing Flutter/GetX architecture and blue theme. Fix shared state and layout at the common component boundary so driver and manager pages receive the same behavior.

**Tech Stack:** Flutter 3.47.5, Dart 3.13.4, GetX, shared_preferences, flutter_test.

**Spec:** The user's request and confirmed preference to preserve the existing theme; UI constraints in `final_assignment_front/README.md`.

## Global constraints

- Flutter Web is the primary verification target; retain the existing supported platforms.
- Preserve product content, API contracts, role boundaries, existing light/dark palettes, and reduced-motion behavior.
- Use existing components and dependencies. No particle backgrounds.
- Preserve unrelated user files and caches. Keep screenshots and command logs in the OS temporary directory.
- LoopPilot mode: Lightweight, one implementation owner plus bounded final review. Risk: asynchronous preference loading, text input synchronization, accessibility, and responsive layout. Required evidence: regression tests, full Flutter test suite, analyzer, Web build, and rendered checks.
- Work in the existing checkout because the tracked frontend baseline is clean and changes are local and reversible.

## Review focus

- Concurrent preference loading must settle before the caller renders the persisted theme.
- Clearing or replacing a search controller must update the visible query without stale filters or damaged IME selection.
- Disabled text search must not fetch text suggestions; date mode must retain usable type and date controls, as required by existing callers.
- Long filter labels and enlarged text must fit narrow business pages without overflow.
- Error/loading states must remain readable and reachable in short windows; warning colors must contrast in both themes.

## Task 1: Establish and correct application state

**Files:** `lib/core/theme/theme_controller.dart`, `lib/main.dart`, new tests under `test/theme/` and `test/` in `final_assignment_front`.

- [x] Inspect repository state, existing UI constraints, Flutter SDK and dependencies.
- [x] Restore missing local package configuration from the existing offline dependency cache; analyzer reports no issues.
- [x] Record the full existing test baseline: 84 tests passed.
- [x] Add and run regression tests for concurrent theme loads and system text scaling before changing production code: three failing cases observed.
- [x] Fix verified root causes and run the relevant tests: 4 application-state tests passed.

## Task 2: Search and filter behavior and layout

**Files:** `lib/utils/widgets/search_filter_bar.dart`, new `test/widgets/search_filter_bar_test.dart` in `final_assignment_front`.

- [x] Reproduce externally cleared queries, filter-chip updates, narrow/large-text layouts, and disabled text/date-mode behavior.
- [x] Fix verified controller ownership/synchronization defects at the shared component boundary.
- [x] Refine search/type/date controls using the current theme, consistent spacing, focus treatment, and responsive stacking.
- [x] Verify controller replacement, suggestions, query submission, clear callbacks, selection/composing preservation, and detached date-picker ownership: 10 search tests passed.

## Task 3: Shared status surfaces and verification

**Files:** `lib/utils/widgets/async_state_view.dart`, `lib/features/dashboard/views/shared/widgets/dashboard_page_template.dart`, `lib/features/dashboard/views/manager/pages/main_process/manager_business_page_chrome.dart`, `lib/features/dashboard/views/manager/pages/main_process/manager_record_table.dart`, `lib/features/dashboard/views/shared/widgets/skeleton.dart`, `lib/config/themes/app_theme.dart`, and corresponding widget tests.

- [x] Reproduce theme contrast and short-window/long-message problems before fixing them: 5 expected failing cases observed.
- [x] Apply semantic status colors and consistent spacing/radius; preserve existing user-facing content: 7 status tests passed.
- [x] Verify complete business-page scrolling, empty-page pull-to-refresh, and reduced-motion behavior after reproducing the integration failures: 7 integration/motion tests passed.
- [x] Reproduce and fix large-text pagination overflow and low-contrast dark-theme text/focus colors; scoped tests passed and the complete suite reached 115 passing tests.
- [x] Verify login and representative business surfaces at desktop, intermediate and narrow sizes and in both themes: Chrome screenshots and interaction assertions passed, including 1.6x text, retry, detail close, accessible chip delete, and persisted login theme.
- [x] Run the complete Flutter test suite, `flutter analyze --no-pub`, `flutter build web --no-pub`, and inspect the diff: 121 tests passed, no analyzer issues, build exit 0, diff check clean.
- [x] Obtain one final read-only review covering Spec, Standards, Implementation Quality, and Verification & Evidence; fix confirmed material findings. The final evidence/disposition review passed all four axes, with no remaining required fix or in-scope verification gap.
- [x] Deliver the changes, observed evidence, and remaining out-of-scope verification limits. Final screenshots and browser result manifest are retained in the task's Codex visualization folder.

## Evidence

- The initial `flutter analyze --no-pub` ran without `.dart_tool/package_config.json`, producing missing-package cascades. This is environment evidence, not a product defect.
- `flutter pub get --offline` succeeded with the existing dependency versions.
- Corrected analyzer baseline: `No issues found!`.
- Integration reassessment: stacked filters exposed fixed-height business-page overflow and an empty-state refresh path with no vertical scrollable. Existing shimmer ignored the system reduced-motion preference. Scope remains shared Flutter UI, with one implementation owner and no cross-runtime contract; retain Lightweight and add integration/motion tests before final review.
- Browser evidence: filtering reduced four synthetic records to one, clearing restored four, and dark-theme switching refreshed the whole surface. Browser semantic inspection found duplicate dropdown announcements and disabled semantics on removable InputChip labels; use non-selectable Chip labels and exclude redundant tooltip announcements.
- Visual-method adjustment: native screenshot fixtures used test-font substitutions. Browser screenshots of real shared widgets are the visual authority; the temporary preview explicitly labels its records as synthetic and performs no backend requests.
- Independent review found optional theme-storage failures blocking startup, rejected nested table refresh notifications, and fixed-size large-text actions/details. All three were reproduced; failed preference loads now retain the usable theme and allow explicit retry, vertical nested refresh works once, actions wrap, and narrow record details use a scrollable pane. The 9 relevant state/boundary tests passed before the final full suite.
- Final evidence: `final-check-exits.txt` records exit 0 for all three required commands; `browser-qa-results.json` records observed browser checks. Live backend integration and native-platform builds were not run because this task's verified primary surface is Flutter Web.
- Outcome: Completed for the requested frontend correction/refinement scope. No additional action is required to use these source changes. Optional next verification is live backend business integration and other supported native/browser targets.
- Artifact accounting scope: authored/modified deliverables only; SDK/cache and compiler-generated bundles are excluded. Product: 9 modified source files, 8 added test files, 1 modified test file. Governance: this one plan/evidence record. Evaluation: 5 temporary harness/server/browser scripts plus generated command logs and browser PNGs; only browser PNGs are delivery visuals.
- Logs and screenshots: `C:/Users/tutic/AppData/Local/Temp/codex-flutter-front-audit/`.

Pre-flight: application preferences and shared search/status widgets expose no new interfaces to each other. Verify text scaling across all modified layout surfaces.

## Commit and push follow-up (2026-11-29)

- The user explicitly authorized commit and push after a passing four-axis review.
- The independent reviewer's final decisions were passing for Spec, Standards, Implementation Quality, and Verification & Evidence, with no remaining required fix or in-scope verification gap.
- The reviewed production and test files remain unchanged after final verification; this follow-up updates only the delivery authorization in this record.
- The commit scope is the 9 modified Flutter source files, 8 added regression test files, 1 modified palette test, and this record. Unrelated caches and artifacts are excluded.
- Authorized delivery target: the current `main` branch on `origin`; verify the remote commit matches local HEAD after pushing.
