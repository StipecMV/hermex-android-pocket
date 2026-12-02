# Tick 38 — independent verification of `master` `84334acb` (#166, #169)

2026-12-02. `master` at `84334acb` (`docs(porting): tick-37 architecture review (#168)`), which
contains the two slices merged this tick: `abd6d579` (`#166`, port(bots): profiles.describe /
configure call shapes) and `ee8b1dc3` (`#169`, port(bots): open a bot from the roster).
Worktree `/home/hp-z6-workstation/workspace/wt-t38-test`, branch `tests/tick-38` cut clean from
`origin/master`; no tracked file edited beyond this report, no product code touched, no CI run
dispatched or awaited.

Environment: Linux, JDK 17.0.21.1, Gradle 9.6.1 (wrapper), Python 3.14.9. A fresh worktree has
no `android/local.properties`, so every Gradle command below ran with
`ANDROID_HOME=/home/hp-z6-workstation/Android/Sdk`; without it the first attempt died in
`952ms` with `SDK location not found` (same caveat as tick-37).

## Results

| # | Check | Command | Result |
|---|---|---|---|
| 1 | App unit suite + lint | `cd android && ./gradlew :app:testDebugUnitTest --rerun :app:lintDebug` | **PASS** — `BUILD SUCCESSFUL in 4m 13s`, 40 actionable tasks (24 executed, 16 from cache) |
| 2 | App suite totals | JUnit XML under `app/build/test-results/testDebugUnitTest/` | **185 classes, 1302 tests, 0 failures, 0 errors, 0 skipped** |
| 3 | Lint totals | `app/build/reports/lint-results-debug.xml` | **0 errors**, 747 warnings, 1 hint (748 issues; AGP 9.2.1) |
| 4 | Transport module suite | `./gradlew :core:hermes-transport:test --rerun` | **PASS** — 17 classes, 118 tests, 0 failures, 0 errors, `BUILD SUCCESSFUL in 51s` |
| 5 | Relay contract suite | `python3 -m unittest discover relay -v` | **PASS** — `Ran 46 tests in 17.266s` / `OK` |
| 6 | Endpoint parity | `python3 ci/endpoint_parity.py` | **exit 0** — `Endpoint parity OK: 123 paths` |
| 7 | Localization catalog | `python3 ci/generate_android_localization_catalog.py --check` | **exit 0** — 1345 Android keys from 1223 iOS entries, 18 locales |
| 8 | Literal migration | `python3 ci/migrate_android_compose_literals.py --check` | **exit 0** — all catalog-backed Compose literals localized |
| 9 | UI copy gate | `python3 ci/check_android_ui_copy.py` | **exit 0** — 50 literals, 50 baselined, 0 new in 24 Compose files |
| 10 | UI copy gate's own tests | `python3 ci/check_android_ui_copy_test.py` | **exit 0** — `Ran 23 tests` / `OK` |

Row 2 was summed from all 185 `TEST-*.xml` files; every suite reports
`failures="0" errors="0" skipped="0"`. Row 3 is the machine-readable lint report (the HTML report
carries the same 748 issues).

Against the tick-37 baseline (`0d608ab0`: 184 suites, 1296 tests) the app suite is now
**185 suites / 1302 tests (+1 class, +6 tests)**. The only new app test class in #166/#169 is
`ui/bots/BotSeenTest.kt` (8 tests); `BotChatTargetTest` and `BotSummaryTest` were edited but keep
the same test-method counts, so the measured delta is two tests short of a pure addition. No
other app test file changed in these two merges, so this is a counting difference against the
recorded baseline, not a removed test — nobody should read it as coverage loss.

## Reachability of the merged slices

**#166 — `profiles.describe` / `profiles.configure`: core-only, no production caller.**
`HermesProfileCalls` exists only in `core/hermes-transport`
(`android/core/hermes-transport/src/main/kotlin/com/uzairansar/hermex/transport/HermesProfileCalls.kt:29`),
and the two method constants are declared at `HermesMethod.kt:15` and `:17`. Grepping the whole
tree for `HermesProfileCalls|ProfilesDescribe|ProfilesConfigure|profiles.describe|profiles.configure`
outside `.../test/` returns nothing but that file and its own KDoc. Nothing under `android/app/src/main`
constructs them: there is no `BotProfileEditor`-style screen, no ViewModel method that reads or
writes a persona, and no repository call. The only "soul" surface in the UI is the read-only
memory panel (`ui/panels/PanelsRoute.kt:2032`, `:2357`) that renders already-loaded panel content —
it never calls `profiles.configure`. So the "bot-persona editor" implied by the slice does not
exist yet: **12 unit tests, zero call sites**, the same shape as #150 in tick-37. That is a gap
in the feature, not a regression — #166 shipped transport shapes ahead of its UI, and no gate
failed.

**#169 — open a bot from the roster: reachable, wired through the real screen.**
`SessionListRoute.kt:311-321` mounts `BotsPreviewScreen` (import at `:110`) and passes
`onOpenBot = viewModel::openBotChat` (`:317`); `BotsPreviewScreen.kt:132` forwards the row tap as
`onOpen = { onOpenBot(bot) }`. `SessionListViewModel.openBotChat` (`SessionListViewModel.kt:558`)
resolves `botChatTarget(bot)` (`BotSummary.kt:112`) into `Resume(sessionId)` or `Create` and then
dispatches `OpenSession` / `createSession(profile = bot.id)` (`:563-566`). The unread watermark
(`BotSeen.kt:12`) is persisted through `LocalSettingsRepository.botSeen` / `saveBotSeen`
(`LocalSettingsRepository.kt:463,466`) and re-read on return (`SessionListViewModel.kt:576-582`),
with `state.botSeen` flowing back into the screen at `SessionListRoute.kt:318`. Nothing here is
orphaned. It is still behind the Bot Mode preview gate
(`BotModeGate.kt:23-24`, `isEnabled && userPickedBots`), which defaults off
(`LocalSettingsRepository.kt:104-106` reads "never written = off") and is toggled from
`SettingsRoute.kt:535` — a shipped, user-enableable feature, not a dark one.

## WebSocket gateway: still dark

`ChatHostSessionPolicy.ENABLED_BY_DEFAULT = false`
(`android/app/src/main/java/com/uzairansar/hermex/data/transport/ChatHostSessionPolicy.kt:12`), and
`ChatRepository` takes it as the default for `hostSocketsEnabled`
(`ChatRepository.kt:115`). The only references to `ChatRepository.openHostSession`
(`ChatRepository.kt:230`) are KDoc plus `ChatRepositoryHostSessionTest.kt:64,76,94,126` — no chat
screen, ViewModel or other production code opens a host session. This matches the tick-37 state:
the socket path stays dark until #158 lands the consumer. **Known gap, not a failure.**

## Gate coverage notes

1. **No regression on the merge gate.** Every check the CI job `test`
   (`.github/workflows/android-ci.yml`) runs is green at `84334acb`: the four parity scripts, the
   UI-copy gate's own tests, app unit tests, lint with 0 errors.
2. **The transport module's tests are still outside CI.** CI runs `./gradlew testDebugUnitTest`,
   and `:core:hermes-transport` is a plain JVM project whose task is `test` — so #166's
   `HermesProfileCallsTest` (12 tests) is green only when run by hand. Row 4 covers it; adding
   `test` to the workflow is a CI change, out of scope here.
3. **The relay suite is outside CI too.** `relay/README.md:54` documents
   `python3 -m unittest relay.test_relay` (and `:178` documents the discover form); the workflow
   never invokes it. Row 5 is a hand run: 46 tests, OK.
4. **`ci/check_android_ui_copy.py` has no `--check` flag** — `--help` offers only
   `--update-baseline`, `--root`, `--baseline`, and passing `--check` exits **2** with
   `unrecognized arguments`. The gate is check-by-default; run bare (row 9, exit 0).
5. **Worktree setup caveat, again:** without `ANDROID_HOME` the first Gradle invocation failed on
   `SDK location not found`. It reproduces on every fresh worktree and is not a code problem.

## Scope

Measurement only. The single added file is this report, committed on `tests/tick-38`; no
production code, test code or workflow was modified, and no CI run was dispatched or awaited.
