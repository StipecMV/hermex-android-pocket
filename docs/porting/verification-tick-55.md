# Verification — tick 55 (2026-12-03 06:44–06:50 UTC)

Measured by the tester agent in `wt-t55-test` on `tests/tick-55`, branched from
`origin/master` `e782a06f` (docs tip over the code head `e2509eb3`, the merge of #230 /
#157 S2). During the run `origin/master` advanced to `9c8bde80`
(`docs(phases): tick 55 (job B) … [skip ci]`), which changes `PHASES.md` only — the code
measured below is byte-identical to current master's code head.

## Environment

- Repo: `StipecMV/hermex-android-pocket`, worktree `wt-t55-test`, branch `tests/tick-55`.
- `JAVA_HOME=/usr/lib/jvm/java-17-openjdk` (`openjdk 17.0.21.1`),
  `ANDROID_HOME=/home/hp-z6-workstation/Android/Sdk`. A fresh worktree has no
  `android/local.properties` (gitignored), so the env vars are mandatory or Gradle fails with
  "SDK location not found".
- Modules (`android/settings.gradle.kts`): `:app`, `:core:hermes-transport`. No relay module.

## Test suite — green, re-executed

Command (exactly as specified for this tick):

```
./gradlew :core:hermes-transport:test :app:testDebugUnitTest --rerun-tasks
```

**BUILD SUCCESSFUL in 1m 46s**, 33 actionable tasks: 33 executed. Counts below are enumerated
from the JUnit XML (`tests`/`failures`/`errors`/`skipped` suite attributes and `<testcase>`
element counts agree exactly on both tasks — 1723 elements, 1723 summed attribute):

| Task | Classes | Tests | Failures | Errors | Skipped |
|---|---|---|---|---|---|
| `:app:testDebugUnitTest` | 224 | 1723 | 0 | 0 | 0 |
| `:core:hermes-transport:test` | 19 | 138 | 0 | 0 | 0 |
| **Total** | **243** | **1861** | **0** | **0** | **0** |

Delta against the tick-51 report (1789 tests / 234 classes): **+72 tests, +9 classes**
(app +7 classes/+54 tests, transport +2 classes/+18 tests) for the code merges since
`a55c0b13` — #221 duplicate, #227 move 503, #229 i18n, #230 screen S2.

Evidence the numbers come from this run, not a cache:

- `--rerun-tasks` made all 33 tasks execute (`33 actionable tasks: 33 executed`); nothing was
  `UP-TO-DATE` for either test task.
- XML mtimes are 07:46:28–07:47:45 local, inside the 07:44–07:47 window the run occupied.
- Newest suite `timestamp` is `2026-12-03T06:47:45.228Z`, oldest
  `2026-12-03T06:46:03.321Z` (the run started at 06:44:xx UTC).

Tick-relevant classes are present in the result set: `RfbDecoderTest`, `ScreenHoldStoreTest`,
`ScreenLeaseTest`, `ScreenPluginStateTest`, `ScreenSourceTest`, `SessionArchiveUndoWindowTest`,
`SessionDuplicateRepositoryTest`, `BotSeenTest`.

## Lint

`./gradlew :app:lintDebug` — **BUILD SUCCESSFUL in 3m 27s**. From
`app/build/reports/lint-results-debug.xml`: **0 errors, 1599 warnings, 1 hint** (1600 issues).
Unchanged from tick-51/48, so the merges in between added no lint debt.

## Parity gates — all exit 0

Commands read from `.github/workflows/android-ci.yml`.

| Gate | Exit | Headline |
|---|---|---|
| `python3 ci/endpoint_parity.py` | 0 | 125 iOS paths, 129 Android paths (6 android-only, 2 iOS pending port) |
| `python3 ci/generate_android_localization_catalog.py --check` | 0 | 3375 Android keys from 3267 iOS entries, 18 locales |
| `python3 ci/migrate_android_compose_literals.py --check` | 0 | all catalog-backed Compose literals localized |
| `python3 ci/check_android_ui_copy.py` | 0 | 41 literals found, 41 baselined, 0 new unregistered strings in 27 Compose files (13 stale baseline entries) |
| `python3 ci/check_android_ui_copy_test.py` | 0 | 23 tests OK |

The workflow calls five commands for four gates: the copy gate's own test suite is the fifth line.

Movement since tick-51, all explained by the merges under test:

- Android paths 123 → 129: the five `/api/plugins/hermex-screen/*` routes (#230) plus
  `/api/session/duplicate` (#221). iOS pending dropped 3 → 2 because `duplicate` is now an
  Android path (the remaining two are `/api/crons/recent`, `/api/provider/quota`).
- Localization keys 3363 → 3375 (+12, #229's second i18n slice).

**Caveat on the green endpoint gate** — the five screen paths pass as *accepted android-only*
entries in `ci/endpoint_parity_baseline.json`, not because the gate can see the iOS side: iOS
builds those routes dynamically in `HermesREST.screenRoute`. That is the blind spot filed as
**#231** (open, `status:todo, area:tests, role:dev, phase:F9`), which `e782a06f` references. The
gate is green today on a documented baseline entry, not on a both-sides match.

## CI wiring — `:core:hermes-transport:test` runs in both workflows

Exact lines, re-verified this tick:

- `.github/workflows/android-ci.yml:103` —
  `run: ./gradlew :core:hermes-transport:test testDebugUnitTest lintDebug assembleDebug`
- `.github/workflows/android-named-release.yml:127` —
  `run: ./gradlew :core:hermes-transport:test testDebugUnitTest lintRelease assembleRelease bundleRelease`
  with the rationale at `:125-126`: "`testDebugUnitTest` only matches Android modules, so the
  Kotlin-JVM transport module (:core:hermes-transport) has to be named explicitly or its tests
  never run in the gate (issue #220)".

Both name the module explicitly, so #220's fix is intact in the merge gate **and** the release
gate. Note the CI task is the root `testDebugUnitTest`, not `:app:testDebugUnitTest`; the two
resolve to the same `:app` task.

## Dead-code audit — classes merged in the last ~10 code merges

Greps are over `android/app/src/main` (tests excluded). Definition → first production caller.

| Feature / class | Definition | Production caller | Verdict |
|---|---|---|---|
| RFB decoder (slice 1, #215) | `data/screen/RfbDecoder.kt:87` (`internal class`) | **none**; only `app/src/test/.../RfbDecoderTest.kt` | **intentional** — slice 4 wires it; `ScreenSession.kt`/`ScreenStream.kt`/`RfbSocket.kt` are absent from the tree, so the consumer it was written for does not exist yet |
| Screen hold store (S2, #230) | `data/screen/ScreenHoldStore.kt:43` | **none** outside `data/screen` | **intentional** — S2 is the data layer only |
| Screen lease (S2, #230) | `data/screen/ScreenLease.kt:12` | `ScreenHoldStore.kt:30`, `ScreenStatus.kt:24,43,58` | referenced only inside `data/screen`; no UI caller |
| Screen source / status / idle policy (S2, #230) | `ScreenSource.kt:40` (`enum class ScreenSource`), `ScreenStatus.kt:16`, `ScreenIdlePolicy.kt:15` (`object`) | `ScreenSource.kt:56` uses `Endpoint.ScreenStatus`; `ScreenHoldStore.kt:27,109` uses `ScreenSource`; `ScreenIdlePolicy` has **no** reference anywhere outside its own file | **intentional**, same standing as tick-51's `RfbDecoder`: #157 stays open, so iron rule 1 permits the unwired slice |
| Archive Undo (#217) | `ui/sessions/SessionListViewModel.kt:108` (`data class SessionArchiveUndo`), window `SessionArchiveUndoWindow.kt:20` | produced `SessionListViewModel.kt:1016` (`showArchiveUndo`), state field `:126`, window held at `:333`; rendered `SessionListRoute.kt:594` and `:972` via `ArchiveUndoToast` (`:1193-1194`) | **wired** |
| Move to Hermes rows / screen | `ui/move/MoveToHermesRoute.kt:62`; data layer `ProductionMoveToHermesEnvironment` | nav destination `ui/HermexApp.kt:579`; environment built `HermexApplication.kt:302` (`container.moveToHermes()`), passed at `HermexApp.kt:582`; ViewModel created `MoveToHermesRoute.kt:79-84` | **wired** |
| Move to Hermes Settings entry | `ui/settings/SettingsRoute.kt:2700` (`SettingsMoveToHermes`), section const `:2692` | `SettingsRoute.kt:606` inside the live Settings list; callback from `HermexApp.kt:562` | **wired** |
| Bots canonical-chat refusal (#216) | `ui/bots/BotChatOpen.kt` | `SessionListViewModel.kt:742-746` — `resolveBotChat` returns `BotChatOpen.Session` (opens the chat) or `.MissingChat` (shows the #205 refusal) | **wired** |
| Bot roster unread / seen seeding | `ui/bots/BotSeen.kt:12`; `isUnread` used `BotsPreviewScreen.kt:141`, `opened`/`noteReturn` used `SessionListViewModel.kt:736,757` | UI is wired, **the seeding step is missing** — see finding below | **defect — #233** |
| Bot roster avatars (carried from tick-48/51 F4) | `ui/bots/BotAvatarStore.kt` | `BotsPreviewScreen.kt:58` defaults `avatars = emptyMap()`; the only call site (`SessionListRoute.kt:365-383`) passes no `avatars`, so the map is always empty and no avatar is ever fetched | **still inert**, already owned by #224 |

Every other class added by the last ten code merges has a production caller. `BotProfileScreen.kt`
(grep: 0 callers) does not exist on this tree — it was renamed to `BotProfileEditorScreen.kt`,
which is wired at `SessionListRoute.kt:695,702`.

## Findings

### F1 — bot roster seen watermarks are never seeded (must-fix, filed as #233)

`BotSeen.isUnread` returns `false` for a bot with no watermark, and its own KDoc plus
`BotSeenTest.aRowWithoutAWatermarkReadsSeen` justify that with "the first roster load seeds the
map". No code seeds it: the only writers are `BotSeen.opened` (`SessionListViewModel.kt:736`) and
`BotSeen.noteReturn` (`:757`), both driven by opening a chat; `refreshBotChats()` (`:656-667`)
overlays the canonical rows — the only rows that carry `lastActiveAt` (`BotSummary.kt:116`) — and
writes no watermark. `BotSeen.watermarkFor` (`:36`) has zero callers.

Observable effect: the roster's unread dot (`BotsPreviewScreen.kt:141`, documented at `:152-154`)
never appears for a bot the user has not opened at least once, so the first unread for a fresh
bot is silently dropped. iOS does seed: `Features/Bots/BotInbox.swift:669-675` watermarks every
profile after the roster read, then `persistSeen()`.

Filed: **#233** — `status:todo, area:bots, role:dev, phase:F8`, milestone
*F8 · Android parity and adaptations*. Suggested fix is a pure `BotSeen.seed(...)` called from
`refreshBotChats()` after the overlay, plus a test that fails against today's code.

## Verdict

- Master code at `e2509eb3` (docs tip `9c8bde80`): **1861/1861 tests green** across both modules,
  lint 0 errors, all four parity gates green, and `:core:hermes-transport:test` still named
  explicitly in both the CI and the release workflow.
- The only zero-caller production code is the screen-port data layer — `RfbDecoder`,
  `ScreenHoldStore`, `ScreenLease`, `ScreenSource`, `ScreenStatus`, `ScreenIdlePolicy` — which is
  the expected shape of #157 while it is open (S3 is the consumer and is not written yet).
- One user-facing defect found this tick: the bots roster's unread dot is dead for never-opened
  bots because the seen map is never seeded (**#233**). Everything else merged into master is
  wired or intentionally staged.
