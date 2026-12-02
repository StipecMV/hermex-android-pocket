# Tick 39 — independent verification of `master` `3985d1e7` (#170, #146)

2026-12-02. `master` at `3985d1e7` (`Merge pull request #173 from StipecMV/issue/170-status-401-fallthrough`),
which carries the two slices merged since tick-38: `f36ead3c` (`#170`, port(settings): a JSON 401
from `/api/status` falls through to the webui path) and `956ecdca` (`#146`, port(move): resumable
runner + journal). Worktree `/home/hp-z6-workstation/workspace/wt-t39-test`, branch `tests/tick-39`
cut clean from `origin/master`; no tracked file edited beyond this report, no product code touched,
no CI run dispatched or awaited.

Environment: Linux, JDK 17.0.21.1, Gradle 9.6.1 (wrapper), Python 3.14.9. A fresh worktree has no
`android/local.properties`, so every Gradle command below ran with
`ANDROID_HOME=/home/hp-z6-workstation/Android/Sdk`. Wall time for row 1 is shell-timed around the
wrapper (`272s`), not the Gradle-reported line.

## Results

| # | Check | Command | Result |
|---|---|---|---|
| 1 | App unit suite + lint | `cd android && ./gradlew :app:testDebugUnitTest --rerun :app:lintDebug` | **PASS** — `BUILD SUCCESSFUL in 4m 31s`, 272s wall, 40 actionable tasks (24 executed, 16 from cache) |
| 2 | App suite totals | JUnit XML under `app/build/test-results/testDebugUnitTest/` | **187 classes, 1329 tests, 0 failures, 0 errors, 0 skipped** |
| 3 | Lint totals | `app/build/reports/lint-results-debug.xml` | **0 errors**, 747 warnings, 1 hint (748 issues; AGP 9.2.1) |
| 4 | Transport module suite | `./gradlew :core:hermes-transport:test --rerun` | **PASS** — 17 classes, 118 tests, 0 failures, 0 errors, `BUILD SUCCESSFUL in 31s` |
| 5 | Relay contract suite | `python3 -m unittest discover relay -v` | **PASS** — `Ran 46 tests in 17.318s` / `OK` |
| 6 | Endpoint parity | `python3 ci/endpoint_parity.py` | **exit 0** — `Endpoint parity OK: 123 paths` |
| 7 | Localization catalog | `python3 ci/generate_android_localization_catalog.py --check` | **exit 0** — 1345 Android keys from 1223 iOS entries, 18 locales |
| 8 | Literal migration | `python3 ci/migrate_android_compose_literals.py --check` | **exit 0** — all catalog-backed Compose literals localized |
| 9 | UI copy gate | `python3 ci/check_android_ui_copy.py` | **exit 0** — 50 literals, 50 baselined, 0 new in 24 Compose files |
| 10 | UI copy gate's own tests | `python3 ci/check_android_ui_copy_test.py` | **exit 0** — `Ran 23 tests in 0.676s` / `OK` |

Row 2 was summed from all 187 `TEST-*.xml` files, every one of them reporting
`failures="0" errors="0" skipped="0"`; the console summary was not used. Row 3 is the
machine-readable lint report.

Against the tick-38 baseline (`84334acb`: 185 suites, 1302 tests) the app suite is now
**187 suites / 1329 tests (+2 classes, +27 tests)**. The delta reconciles exactly:

| Test class | Change | Tests |
|---|---|---|
| `move/MoveToHermesJournalTest` | new in `#146` | +9 |
| `move/MoveToHermesRunnerTest` | new in `#146` | +13 |
| `data/repository/AuthRepositoryTest` | +3 in `#170` | 26 → 29 |
| `core/network/ApiErrorTest` | +1 in `#170` | 7 → 8 |
| `ui/settings/AddServerProbeTest` | +1 in `#170` | 9 → 10 |

`#170` did not create test classes — it extended three existing ones, so `+2` classes is
`#146`'s pair only. No test class lost a test: the declared-class set at `3985d1e7` is a strict
superset of `84334acb`'s (197 → 199 declared `class` declarations, difference exactly the two Move
tests), and every class that declares tests produced a `TEST-*.xml` (the only declarations without
XML are the 12 shared fakes/rules, e.g. `FakeChatHostTransport`, `RecordingCacheDao`).

## Gaps

Three known reachability gaps, all still open at `3985d1e7`. None of them is a regression — nothing
here failed a gate, they are features shipped ahead of their consumer.

1. **WebSocket gateway still dark.** `ChatHostSessionPolicy.ENABLED_BY_DEFAULT = false`
   (`android/app/src/main/java/com/uzairansar/hermex/data/transport/ChatHostSessionPolicy.kt:12`),
   and `ChatRepository` takes it as the default for `hostSocketsEnabled`
   (`.../data/repository/ChatRepository.kt:115`). `ChatRepository.openHostSession` is defined at
   `ChatRepository.kt:230`; a grep of `android/app/src/main` for `openHostSession` returns only that
   definition and two KDoc mentions (`ChatRepository.kt:105`, `ChatHostSessionPolicy.kt:8`) — **zero
   production call sites**. The only callers are
   `app/src/test/java/com/uzairansar/hermex/data/repository/ChatRepositoryHostSessionTest.kt:64,76,94,126`.
   Chat still runs `/api/chat/stream` (SSE); the socket path waits on #158.

2. **`HermesProfileCalls` (#166) still has no caller.** The object exists at
   `android/core/hermes-transport/src/main/kotlin/com/uzairansar/hermex/transport/HermesProfileCalls.kt:29`,
   with the method constants at `HermesMethod.kt:15` (`profiles.describe`) and `:17`
   (`profiles.configure`). Grepping `android/app/src/main` for
   `HermesProfileCalls|ProfilesDescribe|ProfilesConfigure|profiles\.describe|profiles\.configure`
   returns **nothing** — no screen, ViewModel or repository constructs them. 12 transport tests,
   zero call sites; the bot-persona editor implied by the slice still does not exist.

3. **`#146`'s runner and journal are also dark (new this tick).** `MoveToHermesRunner`
   (`android/app/src/main/java/com/uzairansar/hermex/move/MoveToHermesRunner.kt:113`) has no
   construction site: the only reference outside its own file is a KDoc link at
   `MoveToHermesReview.kt:8`, and grepping `android/app/src/main` for `MoveToHermesRunner` finds no
   DI module, ViewModel or screen. Its storage side is wired only to itself — the Room
   implementation `MoveJournalDatabase.create` (`data/db/MoveJournalDatabase.kt:94`) is never called,
   and `MoveToHermesJournalStorage` (`move/MoveToHermesJournal.kt:113`) is implemented solely by
   `RoomMoveJournalStorage` (`MoveJournalDatabase.kt:109`, `:112`) for the runner to consume. So the
   resumable runner, its journal codec and its database ship with **22 tests and no reachable entry
   point** — the same shape as `#166`, and worth flagging because it is a whole DB + codec + state
   machine (`MoveJournalCodec.kt` 434 lines, `MoveToHermesRunner.kt` 334, `MoveJournalDatabase.kt`
   225) sitting behind no UI yet.

For contrast, `#170` is **reachable**: `SettingsViewModel.kt:1220` calls
`authRepository.probeServer(...)`, which reaches `AuthRepository.probeHost`
(`AuthRepository.kt:117-131`) and its `401/403` body-shape branch at `:128-131`; the client-side
half is `HermesApiClient.hostStatus` (`HermesApiClient.kt:87`, 401/403 classification at `:106`) and
the same-origin rule at `:758,787`. The Add Server sheet is a shipped screen, so this slice is
exercised by real users, not just by `AddServerProbeTest`.

## Verdict

**Green at `3985d1e7`.** App suite 187 classes / 1329 tests with zero failures, errors or skips;
lint 0 errors; transport 17/118; relay 46/46; all four parity gates exit 0; the UI-copy gate's own
23 tests OK. The two merges added 2 classes and 27 tests with no coverage loss and no count
anomaly. The ported slices are correct but only `#170` is wired into the app; the socket gateway,
`profiles.describe`/`configure` and the Move runner/journal remain unreachable from production code
(gap 1–3 above) and are the next ticks' consumer work, not defects in this one.

## Gate coverage notes

1. **No regression on the merge gate.** Every check the CI job `test`
   (`.github/workflows/android-ci.yml:85-98`) runs is green at the same commit: the four parity
   scripts, the UI-copy gate's own tests, app unit tests, lint with 0 errors.
2. **Two gate filenames in this tick's brief do not exist.** `ci/check_localization_catalog.py` and
   `ci/check_literal_migration.py` are not in the tree (`ci/` holds
   `generate_android_localization_catalog.py` and `migrate_android_compose_literals.py`), so those
   two invocations exit **2** with `python3: can't open file`. Rows 7 and 8 above are the real gates
   the workflow invokes. The brief's names look like the earlier ones this repo used; the exit-2 is
   "no such file", not a gate failure.
3. **The transport module's tests are still outside CI.** CI runs `testDebugUnitTest`, while
   `:core:hermes-transport` is a plain JVM project whose task is `test` — its 118 tests are green
   only when run by hand (row 4). `PHASES.md:15` still records "74 unit tests" for F3, stale by 44.
4. **The relay suite is outside CI too.** `relay/README.md:54` and `:178` document the unittest
   invocation; the workflow never runs it. Row 5 is a hand run: 46 tests, OK.
5. **`ci/check_android_ui_copy.py` has no `--check` flag** — it is check-by-default and exits 2 on
   `unrecognized arguments: --check`. Row 9 is the bare invocation.
6. **Worktree setup caveat, again:** without `ANDROID_HOME` the first Gradle invocation dies with
   `SDK location not found`. Not a code problem; it reproduces on every fresh worktree.

## Scope

Measurement only. The single added file is this report, committed on `tests/tick-39`; no production
code, test code or workflow was modified, and no CI run was dispatched or awaited.
