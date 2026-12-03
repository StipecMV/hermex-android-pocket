# Tick 64 — independent verification of `master` `e7fee194` (#254, #249, #250, #257)

2026-12-03. Verified head `e7fee1943a68d78361f2f3389160200c9dbb9fa1` — *Merge pull request #257
from StipecMV/arch/tick-61* — whose first parent is `8b175a38` (*#250*) ← `ee8975b4` (*#249*) ←
`395f48d1` (*#254*) ← `a846e29c`. The four merges this tick is asked about are therefore all in
the measured tree: #254 bot-request classification (`395f48d1`), #249 roster seen watermarks
(`ee8975b4`), #250 tick-61 verification doc (`8b175a38`), #257 tick-61 architecture doc
(`e7fee194`).

Worktree `/home/hp-z6-workstation/workspace/wt-t64-test`, branch `tests/tick-64`, cut from
`origin/master` at `e7fee194`. `origin/master` advanced during the run to `511a9495`
(`docs(phases): tick 64 — release gate queue empty … [skip ci]`), which touches `PHASES.md` only
(+17 lines, `git diff --name-only e7fee194..origin/master | grep -c app/src` = 0), so the numbers
below stand for both commits.

No workflow was dispatched and no CI run was awaited; nothing was merged. No production file was
edited by this verification.

## Environment

- Linux, Gradle 9.6.1 via wrapper, JDK 17, Python 3 (stdlib `unittest` for the CI gate tests).
- A fresh worktree has no `android/local.properties` (gitignored, `.gitignore:50`), so the first
  Gradle invocation failed before any task ran with *SDK location not found. Define a valid SDK
  location with an ANDROID_HOME environment variable or by setting the sdk.dir path …*. The run
  below used a gitignored `android/local.properties` containing
  `sdk.dir=/home/hp-z6-workstation/Android/Sdk`; that file is untracked and not part of the commit.

## Test suite — green, re-executed

Exactly the tick command:

```
cd android && ./gradlew :app:testDebugUnitTest --rerun :app:lintDebug
```

**BUILD SUCCESSFUL in 6m 58s**, 40 actionable tasks: 24 executed, 16 from cache. With `--rerun`
the test task was re-executed (`> Task :app:testDebugUnitTest`), not taken `UP-TO-DATE`.

Counts are enumerated from the JUnit XML suite attributes under
`android/app/build/test-results/testDebugUnitTest/*.xml`; the `<testcase>` element count matches
the `tests` attribute in all 233 suites (zero mismatches), so nothing is double-counted or missing.

| Task | Classes | Tests | Failures | Errors | Skipped |
|---|---|---|---|---|---|
| `:app:testDebugUnitTest` | 233 | 1786 | 0 | 0 | 0 |

XML `timestamp` window of the run: `2026-12-03T09:12:31.944Z` – `2026-12-03T09:12:52.695Z`. No
`<failure>` or `<error>` element exists in any suite.

Suites added or extended by this tick's merges, all green:

| Suite | Tests | Failures |
|---|---|---|
| `ui.bots.BotConnectionOperationTest` | 14 | 0 |
| `ui.bots.ApprovalScopeTest` | 10 | 0 |
| `ui.bots.BotSeenTest` | 12 | 0 |
| `ui.bots.BotServerRequestTest` | 10 | 0 |
| `ui.bots.BotPendingRequestTest` | 14 | 0 |

Absolute counts, as enumerated from the XML; no per-suite delta against an earlier tick was
measured in this run.

## Lint — no errors, warnings only

`> Task :app:lintDebug` executed after `lintAnalyzeDebug` / `lintAnalyzeDebugUnitTest` /
`lintAnalyzeDebugAndroidTest` and wrote `app/build/reports/lint-results-debug.{xml,html,txt}`.
`lint-results-debug.xml` contains **1601 issues: 0 Error, 1600 Warning, 1 Hint**
(`AutoboxingStateCreation`). Dominant ids are pre-existing bulk noise: `UnusedQuantity` 848,
`TypographyEllipsis` 623, `Typos` 69, `UseKtx` 20, `GradleDependency` 13.

Filtering the lint report for the files this tick touched (`BotSeen.kt`, `ApprovalScope.kt`,
`BotPendingRequest.kt`, `BotPendingRequestCard.kt`, `SessionListViewModel.kt`, `ChatViewModel.kt`)
yields only three pre-existing `UseKtx` warnings in `ChatViewModel.kt` (lines 236, 4897, 4900),
none of them on the three lines #254 added at 708–713. **Lint errors: 0.**

## CI gates — all six exit 0

Run from the repo root; every script named in the tick command exists (none skipped).

| Gate | Exit | Output (tail) |
|---|---|---|
| `python3 ci/endpoint_parity.py` | 0 | `Endpoint parity OK: 130 iOS paths, 129 Android paths (1 android-only, 2 iOS pending port).` |
| `python3 ci/endpoint_parity_test.py` | 0 | `Ran 13 tests in 0.208s` / `OK` |
| `python3 ci/generate_android_localization_catalog.py --check` | 0 | `Verified 3384 Android localization keys from 3267 iOS entries for 18 locales.` |
| `python3 ci/migrate_android_compose_literals.py --check` | 0 | `Verified that all catalog-backed Compose literals are localized.` |
| `python3 ci/check_android_ui_copy.py` | 0 | `41 literals found, 41 baselined, 0 new unregistered strings in 27 Compose files.` (note: 13 baseline entries now unused; prune with `--update-baseline`) |
| `python3 ci/check_android_ui_copy_test.py` | 0 | `Ran 23 tests in 1.636s` / `OK` |

## Call sites — are the merged rows reachable from production?

`android/app/src/main` only; test-only references are called out separately.

| Row | Definition | Production caller | Reachability |
|---|---|---|---|
| `BotSeen.seed` | `ui/bots/BotSeen.kt:43` | `ui/sessions/SessionListViewModel.kt:698` (inside `refreshBotChats()`, `:682`) | **Wired.** `refreshBotChats` is invoked from `ui/sessions/SessionListRoute.kt:369` (`LaunchedEffect`) and `SessionListViewModel.kt:657` (`botModeEnabled`). `BotSeen.isUnread` is consumed at `ui/bots/BotsPreviewScreen.kt:141`; `opened`/`noteReturn` at `SessionListViewModel.kt:782`/`:803`; persistence at `:809` → `LocalSettingsRepository.saveBotSeen` (`:481`). |
| `ApprovalScope` / `scopeLine` | `ui/bots/ApprovalScope.kt:18`; property `BotPendingRequest.kt:156-157` | `ApprovalScope.line(...)` at `ui/bots/BotPendingRequest.kt:157`; rendered at `ui/bots/BotPendingRequestCard.kt:161` | **Wired.** The card is composed at `ui/chat/ChatRoute.kt:2001`, and the approval it renders is parsed in production by `BotServerRequest.pending(...)` (`BotPendingRequest.kt:111` → `BotApprovalRequest.fromJson`, `:187`) from `ChatViewModel.kt:703`. |
| `BotConnectionOperation` | `ui/bots/BotPendingRequest.kt:474` | **none outside its own file** | **Seam-only (must fix).** `BotConnectionOperation.fromJson` (`:714`) has zero callers in `android/app/src/main`; the type is constructed only inside that parser (`:725`) and referenced only by its own members (`:662`, `:705`). `BotPendingRequest.Connection` (`:66`) is never produced — `BotServerRequest.pending` classifies only `approval`, `clarify`, credential and desktop-task methods — and is consumed only as a no-op at `BotPendingRequestCard.kt:120` (`-> Unit`) and `ChatViewModel.kt:713` (`-> return`). Its only references anywhere are in `android/app/src/test/.../BotConnectionOperationTest.kt` (14 tests), i.e. the row is exercised by tests but has no production entry point. |

### Must-fix

**#254's `BotConnectionOperation` / `BotPendingRequest.Connection` row is seam-only.** A full
`BotConnectionOperation` model plus 14 passing tests exist, but no production code parses a
`manage_connections` event or operation into `Connection`, and no card draws one;
`manage_connections` appears only in comments.
The two `Connection` branches in `BotPendingRequestCard.kt:120` and `ChatViewModel.kt:713` are
exhaustiveness no-ops, so the merge compiles and is green while the feature is unreachable. Land a
follow-up that ingests the event into `BotPendingRequest.Connection` and renders it before this row
is counted as delivered.

## Failures

None. The suite, the lint task and all six gates are green; the only red item is the reachability
finding above, which the build cannot detect.
