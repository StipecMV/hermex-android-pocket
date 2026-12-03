# Tick 70 — independent verification of `master` `92dc2fde` (#265, #267, #264, #255, #259, #253, #256)

2026-12-03. Verified head `92dc2fde1acde6b1e08c3b77d2638364e8a60c79` — *docs(phases): tick 69 —
release gate queue empty, board drift fixed [skip ci]* — whose recent history is `081c70aa`
(#265 tick-67 tests doc) ← `623ab079` (#267 arch tick-67) ← `59904550` (#264 / #260) ←
`5ca34d37` (#255 / #211) ← `5d866eac` (#259 / #251) ← `91c6e9ed` (#253 / #241+#242) ←
`be340807` (#256 / #157). `origin/master` did not move during the run (re-fetched at the end:
still `92dc2fde`).

Worktree `/home/hp-z6-workstation/workspace/wt-t70-test`, branch `tests/tick-70`, cut from
`origin/master` at `92dc2fde`. No workflow dispatched, nothing merged, no production file edited
by this verification.

## Finding of record: PR #268 (#235) is **not** in `master`

The tick brief stated that PR #268 (*port(chat): read the host pending admissions …[#235]*) was
merged into `master` with `c990fc48`. That is **false at `92dc2fde` on two independent checks**:

- `git merge-base --is-ancestor c990fc48 origin/master` → **not an ancestor** (exit 1).
- `git log origin/master --merges --grep '#268'` → **empty**. The tip's 40 commits contain no
  `Merge pull request #268`.
- `gh pr view 268`: `"state":"OPEN"`, `"mergedAt":null`, `"mergeCommit":null`,
  `"headRefOid":"c990fc48…"`, `"isDraft":false`, 13 files, +573/−105.
- `git log origin/master --grep '#268'` matches only the *plan* line in `8faccc25`
  (*"#235 rescued to PR #268 … [skip ci]"*), and `PHASES.md:930-932` also records #235 as
  *"implemented and rescued … into **PR #268** … draft"*. Repository docs are correct; only the
  tick brief's "merged" premise is wrong.

Consequence for task 2: **the #235 pending-admissions code cannot be wired on `master` because it
is not on `master`.**

| Symbol | On `master` `92dc2fde` | On PR #268 head `c990fc48` |
|---|---|---|
| `HermesPendingAdmissions` | **absent** (`android/app/src/main`, `android/core`) | `ui/chat/HermesPendingAdmissions.kt:41` |
| `hostSessionAttachSnapshots` | **absent** | `data/repository/ChatRepository.kt:306`; caller `ChatViewModel.kt:1453` |
| `promptResolveUnknown` | **absent** as a call builder | `core/.../HermesCalls.kt:390`; caller `ChatViewModel.kt:2544` |
| `HermesMethod.PromptResolveUnknown` | present, `core/.../HermesMethod.kt:45` | same + consumed at `ChatViewModel.kt:2555` |

The one residue on `master` is a **dead constant**: `HermesMethod.PromptResolveUnknown`
(`android/core/hermes-transport/src/main/kotlin/com/uzairansar/hermex/transport/HermesMethod.kt:45`)
has **zero references** in `android/app/src/main`, `android/app/src/test`, `android/core` — its only
consumer is `ChatViewModel.kt:2555` on the unmerged branch. That is dead code shipped by the #235
slice landing piecemeal (the constant came in with an earlier transport commit); it becomes live the
moment #268 merges. No test on `master` covers `PendingAdmissions` or `resolve_unknown`
(`grep -rl "PendingAdmissions\|ResolveUnknown" app/src/test app/src/androidTest` → none).

**Not a defect of `master`; do not merge-block on it.** Recording it so the next tick does not read
`master` and believe #235 is delivered.

## Dead-code audit of every class merged this tick

`android/app/src/main` only; definition → production caller.

| Merge | Symbol | Definition | Production caller | Verdict |
|---|---|---|---|---|
| #259 (#251) | `ChatUiState.withRetainedFailure` | `ui/chat/ChatViewModel.kt:466` | `ChatViewModel.kt:1409`, inside the `repository.hostSessionSnapshot` collector of `hostStateJobs` (`:1404-1412`) → `ChatRoute.kt:1151` `failure = state.turnOutcome` | **Wired** |
| #259 (#251) | `HermesTurnOutcome` | `ui/chat/HermesTurnOutcome.kt:25` | same row (`ChatRoute.kt:1151`) | **Wired** |
| #259 (#251) | `HostSessionSnapshot` | `data/transport/HostSessionState.kt:46` | `ChatRepository.hostSessionSnapshot` → collector above | **Wired** |
| #255 (#211) | `HermesUpdateSection` | `ui/settings/HermesUpdateCallout.kt:367` | `ui/settings/SettingsRoute.kt:647` (under the Version row) | **Wired** |
| #255 (#211) | `HermesUpdateViewModel` | `ui/settings/HermesUpdateViewModel.kt:75` | `HermesUpdateCallout.kt:374-379` inside `HermesUpdateSection` | **Wired** |
| #255 (#211) | `HermesUpdateMachine` | `ui/settings/HermesUpdateMachine.kt:26` | `HermesUpdateViewModel.kt:125/242/273` | **Wired** |
| #255 (#211) | `HermesUpdateClient` / `PanelsRepository.updateHost` | `core/network/HermesUpdateClient.kt:46`; `data/repository/PanelsRepository.kt:39` | `SettingsRoute.kt:648` `host = panelsRepository.updateHost()` | **Wired** |
| #264 (#260) | `BotDesktopTaskRequest.Subject` | `ui/bots/BotPendingRequest.kt:456` (reader `:471`, `:498`) | stamped `ChatViewModel.kt:781` (`subject = Sub…Hermes`), drawn `BotPendingRequestCard.kt:405`, `:407` | **Wired** |
| #256 (#157) | `ScreenRoute` | `ui/screen/ScreenRoute.kt` | `ui/HermexApp.kt:63` import, `:597` call | **Wired** |
| #253 (#241/#242) | `ServerRequestReply` | `data/transport/ServerRequestReply.kt` | `ChatRepository.kt:318-322` → `HostChatSession.answerRequest` | **Wired** |
| (pre-tick) | `LostTurn` / `ChatLostTurnPolicy` | `ui/chat/ChatTranscriptPendingRows.kt:28`, `:81` | produced `ChatViewModel.kt:4664-4669`, rendered `ChatRoute.kt:1164-1166`, row `:6352`, discard `ChatViewModel.kt:2465` | **Wired** (not a #235 symbol) |

Only dead symbol found in the tick's merges: `HermesMethod.PromptResolveUnknown` (above), and it
belongs to the unmerged #235 slice rather than to any of the seven merges in `master`.

## Test suite — green, re-executed (no cache)

Exact commands, from `/home/hp-z6-workstation/workspace/wt-t70-test/android`:

```
./gradlew :app:testDebugUnitTest --rerun --no-build-cache --console=plain
./gradlew :core:hermes-transport:test --rerun --no-build-cache --console=plain
```

`--no-build-cache` was added to the tick command so a `FROM-CACHE` result could not mask a broken
test. Counts enumerated from the JUnit XML suite attributes:

| Task | Result | Classes | Tests | Failures | Errors | Skipped |
|---|---|---|---|---|---|---|
| `:app:testDebugUnitTest` | BUILD SUCCESSFUL in 2m 4s | 239 | **1868** | 0 | 0 | 0 |
| `:core:hermes-transport:test` | BUILD SUCCESSFUL in 48s | 19 | **143** | 0 | 0 | 0 |
| **total** | | **258** | **2011** | **0** | **0** | **0** |

Source: `android/app/build/test-results/testDebugUnitTest/*.xml` (239 files) and
`android/core/hermes-transport/build/test-results/test/*.xml` (19 files); no `<failure>` or
`<error>` element exists in any suite. XML mtimes are `11:41`, i.e. written by this run.

Suites added or extended by this tick's merges, all green:

| Suite | Tests | Failures |
|---|---|---|
| `ui.settings.HermesUpdateCalloutTest` | 31 | 0 |
| `ui.settings.HermesUpdateMachineTest` | 13 | 0 |
| `ui.chat.HermesTurnOutcomeReattachTest` | 7 | 0 |
| `ui.chat.ServerRequestFlowTest` | 11 | 0 |
| `data.transport.HostChatSessionTest` | 9 | 0 |
| `ui.bots.BotPendingRequestTest` | 18 | 0 |
| `ui.bots.BotServerRequestTest` | 10 | 0 |
| `ui.screen.ScreenPresentationTest` | 11 | 0 |
| `data.screen.ScreenHostClientTest` | 4 | 0 |

### Cached results: none

| Run | Task line | Task summary | `FROM-CACHE` |
|---|---|---|---|
| app unit | `> Task :app:testDebugUnitTest` (executed, no `UP-TO-DATE` suffix) | `31 actionable tasks: 31 executed` | 0 occurrences |
| transport | `> Task :core:hermes-transport:test` (executed) | `4 actionable tasks: 2 executed, 2 up-to-date` | 0 occurrences |
| lint | `> Task :app:lintDebug` (executed) | `33 actionable tasks: 9 executed, 24 up-to-date` | 0 occurrences |

The four `UP-TO-DATE` app lines are lifecycle/`NO-SOURCE` tasks (`preBuild`, `preDebugBuild`,
`preDebugUnitTestBuild`, `:core:hermes-transport:classes`); the two transport `up-to-date` lines are
`testClasses` and `jar` (compiler inputs unchanged, tests themselves executed). No test result in
this report came from cache.

## Lint — 0 errors

`./gradlew :app:lintDebug` → **BUILD SUCCESSFUL in 4m 26s**, exit 0.
`app/build/reports/lint-results-debug.{xml,txt}`: **1601 issues — 0 Error, 1600 Warning, 1 Hint**,
identical to the tick-64 baseline (no regression). Dominant ids are pre-existing bulk noise:
`UnusedQuantity` 848, `TypographyEllipsis` 623, `Typos` 69, `UseKtx` 20, `GradleDependency` 13.

## CI gates — all exit 0

Run from the repo root. `ci/` exposes six gate scripts (the two `*_test.py` are the gates' own
self-tests); `--check` is not accepted by `check_android_ui_copy.py` (it exits **2** with
`unrecognized arguments: --check`), so that gate is run bare.

| Gate | Exit | Output (tail) |
|---|---|---|
| `python3 ci/endpoint_parity.py --check` | 0 | `Endpoint parity OK: 130 iOS paths, 129 Android paths (1 android-only, 2 iOS pending port).` |
| `python3 ci/endpoint_parity_test.py` | 0 | `Ran 13 tests in 0.186s` / `OK` |
| `python3 ci/generate_android_localization_catalog.py --check` | 0 | `Verified 3384 Android localization keys from 3267 iOS entries for 18 locales.` |
| `python3 ci/migrate_android_compose_literals.py --check` | 0 | `Verified that all catalog-backed Compose literals are localized.` |
| `python3 ci/check_android_ui_copy.py` | 0 | `41 literals found, 41 baselined, 0 new unregistered strings in 29 Compose files.` (note: 13 baseline entries unused; prune with `--update-baseline`) |
| `python3 ci/check_android_ui_copy_test.py` | 0 | `Ran 23 tests in 1.653s` / `OK` |

## Environment notes

- Linux, Gradle 9.6.1 via wrapper, JDK 17.0.21, Python 3 (stdlib `unittest` for the gate self-tests).
- A fresh worktree has no `android/local.properties` (gitignored); it was copied from the main
  worktree (`sdk.dir=/home/hp-z6-workstation/Android/Sdk`). The file is untracked and not committed.

## Failures

None in the build, the suite, lint or the gates. The single red item is documentary: **#235 is not
on `master`** (PR #268 open, `c990fc48` not an ancestor), so any brief that treats the
pending-admissions work as merged is wrong, and `HermesMethod.PromptResolveUnknown`
(`HermesMethod.kt:45`) currently has no consumer.
