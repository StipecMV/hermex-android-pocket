# Tick 61 — independent verification of `master` `b7399afa` (#246, #247)

2026-12-03. Verified head `b7399afa19299cb85659c7d21dbb88d2ffc582e3` — *Merge pull request #247
from StipecMV/issue/161-search-excerpts* — whose first parent is `ae22c7b7` (*Merge pull request
#246 from StipecMV/issue/162-composer-prefs*). Both slices this tick is asked about are therefore
in the measured tree: #246 composer prefs (`ae22c7b7`) and #247 search excerpts (`b7399afa`).

Worktree `/home/hp-z6-workstation/workspace/wt-t61-test`, branch `tests/tick-61`, cut from
`origin/master` at `b7399afa`. `origin/master` advanced during the run to `cdfe426c`
(`docs(phases): tick 61 — release gate queue empty … [skip ci]`, `PHASES.md` +19 lines only), so
`git diff HEAD..origin/master` is docs-only and the code numbers below stand for both commits.

`#248` (turn-outcome, `issue/160-turn-outcome`) is **not** in this tree and is not counted:
`gh pr view 248` reports `state: OPEN`, and `grep -rn HermesTurnOutcome android/app/src/main` = 0
hits (`PHASES.md` records the PR as `CONFLICTING`, awaiting rebase). No workflow was dispatched and
no CI run was awaited; nothing was merged.

## Environment

- Linux, JDK 17.0.21.1 (`/usr/lib/jvm/java-17-openjdk`), Gradle 9.6.1 via wrapper, Python 3.
- The fresh worktree has no `android/local.properties`, so the Gradle run used
  `ANDROID_HOME=/home/hp-z6-workstation/Android/Sdk`.
- Modules: `:app` and `:core:hermes-transport`. Relay is a plain stdlib `unittest` suite.

## Test suite — green, re-executed

Exactly the tick command:

```
cd android && ./gradlew :core:hermes-transport:test :app:testDebugUnitTest --rerun-tasks :app:lintDebug
```

**BUILD SUCCESSFUL in 4m 59s**, 42 actionable tasks: 42 executed (`--rerun-tasks`, so neither test
task was `UP-TO-DATE`). Counts are enumerated from the JUnit XML `tests`/`failures`/`errors`/
`skipped` suite attributes; the `<testcase>` element count per suite matches its `tests` attribute
in all 249 files (zero mismatches), so nothing is double-counted or missing.

| Task | Classes | Tests | Failures | Errors | Skipped |
|---|---|---|---|---|---|
| `:app:testDebugUnitTest` | 230 | 1740 | 0 | 0 | 0 |
| `:core:hermes-transport:test` | 19 | 143 | 0 | 0 | 0 |
| **Total** | **249** | **1883** | **0** | **0** | **0** |

Provenance: XML `timestamp` window is `2026-12-03T08:24:51Z`–`08:25:26Z` (transport) and
`08:26:18Z`–`08:26:37Z` (app); `lint-results-debug.xml` is written at 08:29Z. No failure or error
element exists in any suite.

Supplementary (not part of the tick command): `python3 -m unittest discover -s relay` — **Ran 46
tests … OK** in 17.389 s.

### Delta against tick 59 (`8b47d213`: 224 app / 1695 tests, 19 / 143 transport)

App **+6 classes / +45 tests**, transport unchanged. Every added case is accounted for by the two
merges plus #240 (which landed inside this window):

| New / changed suite | Tests |
|---|---|
| `data.screen.ScreenSessionTest` (#240) | 15 |
| `ui.sessions.SessionSearchExcerptTest` (#247) | 14 |
| `ui.chat.ComposerReturnKeyPolicyTest` (#246) | 5 |
| `data.screen.ScreenStreamTest` (#240) | 4 |
| `ui.sessions.SessionListUiStateTest` (11 → 14, #247) | +3 |
| `data.preferences.ComposerPreferencesTest` (#246) | 2 |
| `data.screen.OkHttpRfbSocketTest` (#240) | 2 |
| **Sum** | **+45** |

The six new classes are `ScreenSessionTest`, `SessionSearchExcerptTest`, `ComposerReturnKeyPolicyTest`,
`ScreenStreamTest`, `ComposerPreferencesTest`, `OkHttpRfbSocketTest`; `ScreenStreamFixtures.kt` is a
fixtures file and produces no suite. No test class or test case was removed in this window
(`git diff --name-status 8b47d213..HEAD -- android/app/src/test` shows only `A`/`M`).

## Lint

`app/build/reports/lint-results-debug.xml` (written by the same invocation): **0 errors, 1600
warnings, 1 hint — 1601 issues**, unchanged from tick 59 (1600 + 1). Top ids unchanged:
`UnusedQuantity` 848, `TypographyEllipsis` 623, `Typos` 69, `UseKtx` 20.

None of the three files added this tick (`SessionSearchExcerpt.kt`, `ComposerPreferences.kt`,
`ComposerReturnKeyPolicy.kt`) carries a lint issue. In the touched UI files the only issues are the
pre-existing `UseKtx`/`ModifierParameter` pair in `ChatRoute.kt`, one `UseKtx` in
`SessionListRoute.kt`, and `SettingsRoute.kt`'s `InlinedApi` at `:206`
(`POST_NOTIFICATIONS`, min 26) — line 206, not the added composer rows at 387–400.

## Parity gates — all exit 0

| Gate | Exit | Headline |
|---|---|---|
| `python3 ci/endpoint_parity.py` | **0** | 130 iOS paths, 129 Android paths (1 android-only, 2 iOS pending port) |
| `python3 ci/endpoint_parity_test.py` | **0** | Ran 13 tests / OK |
| `python3 ci/generate_android_localization_catalog.py --check` | **0** | Verified 3384 Android keys from 3267 iOS entries, 18 locales |
| `python3 ci/migrate_android_compose_literals.py --check` | **0** | all catalog-backed Compose literals localized |
| `python3 ci/check_android_ui_copy.py` | **0** | 41 literals found, 41 baselined, 0 new unregistered strings in 27 Compose files (13 stale baseline entries) |
| `python3 ci/check_android_ui_copy_test.py` | **0** | Ran 23 tests / OK |

All six numbers match the tick-59 gate run, i.e. neither merge added an endpoint, a catalogue key
or an unbaselined literal. Baseline debt is unchanged: `/api/session/usage` android-only;
`/api/crons/recent`, `/api/provider/quota` iOS-pending.

## Reachability of the merged slices

Greps are over `android/app/src/main` only (tests excluded), and the definition → caller chain was
followed to the Compose/ViewModel layer, not just to an import.

**#246 composer prefs — fully wired, end to end.**

| Piece | Definition | Production caller |
|---|---|---|
| `ComposerPreferences` (2 fields) | `data/preferences/ComposerPreferences.kt:7` | `LocalSettingsRepository.kt:96-99` reads it; `ChatRoute.kt:349-351` collects it; `SettingsViewModel.kt:77` holds it in `SettingsUiState` |
| Storage keys + setters | `LocalSettingsRepository.kt:519-520`, `:272`, `:274` | `SettingsViewModel.kt:601`/`:617` (`setDismissKeyboardAfterSend`/`setReturnSends`) |
| Settings UI | `SettingsRoute.kt:387-400` (`SettingsToggleRow`s inside the `Interaction` section, `:339`) | `onValueChange = viewModel::setDismissKeyboardAfterSend` `:391`, `::setReturnSends` `:398` |
| Dismiss keyboard on send | `ChatRoute.kt:2403-2416` (`dismissComposerKeyboard`, `submitDraft`, `submitStreamingDraft`) | send button `:2586`, Queue pill `:2612`, streaming-send pill `:2616` |
| Send with Return | `ComposerReturnKeyPolicy.kt:21` / `ComposerReturnKeyAction` `:12` | `ChatRoute.kt:2497-2512` `onPreviewKeyEvent` on the composer `TextField`, driven by `composerPreferences.returnSends` (`:2498`), `Send` → `submitDraft()` on `KeyDown` (`:2506`) |

`ChatRoute` contains no `ImeAction.Send`/`KeyboardOptions` send path, so the three composer buttons
above are the only send entry points and none bypasses `dismissComposerKeyboard`. Behaviour matches
the iOS intent as stated in the KDoc: `⇧↩`/`⌥↩` pass through, `Send` swallows an unsendable Return
so an empty draft gains no newline. Only the policy and the preference storage have unit tests
(5 + 2); the `ChatRoute` wiring itself is untested, which is a test-depth gap, not a caller gap.

**#247 search excerpts — wired into the session row.**

`SessionSearchExcerpt` (`ui/sessions/SessionSearchExcerpt.kt:12`) → `SessionListUiState.searchExcerpt`
(`SessionListViewModel.kt:231-240`) → `SessionListRoute.kt:337`
(`searchExcerpt = state.searchExcerpt(session, state.searchQuery)`) → `SessionRow(… searchExcerpt:)`
parameter `:1914` → rendered at `:2033` through `annotatedString()` (`:2453`). The excerpt map is
filled from a real content search: `repository.searchSessions(query, content = true, depth = 5)`
(`SessionListViewModel.kt:1382-1392`) → `contentMatches(...)` (`:1469`, returning
`ContentSearchMatches` `:1494`) reading `SessionSummary.matchPreview` (`core/model/Dto.kt:200`),
and cleared on every cache/empty/error
path (`:469`, `:582`, `:597`, `:612`, `:628`, `:721`, `:1397`).

**#240 screen-port S3 — zero production callers (expected, but still zero).** See the audit below.

**#237 / #239** (still inside the last-five-merges window) remain wired, re-checked here rather
than taken from the tick-59 report: `WaitingSend` — `ChatRoute.kt:1164` (`item(WaitingSend.ROW_ID)`
→ `WaitingSendRow` `:6139`), state at `ChatViewModel.kt:186`, `:380`, `:2128`; `LostTurn` —
`ChatRoute.kt:1150` → `LostTurnRow` `:6187`, `ChatViewModel.kt:385`; `BotPendingRequestCard` —
`ChatRoute.kt:1989` with import `:233`.

## Zero-caller audit — last five merges that touched `app/src/main`

Window: `b7399afa` (#247), `ae22c7b7` (#246), `e31b2932` (#240), `8b47d213` (#239), `530e91d4`
(#237). `#245`/`#244` touch no product code.

| Class | Definition | Production callers | Verdict |
|---|---|---|---|
| `SessionSearchExcerpt` (+ nested `Span`) | `ui/sessions/SessionSearchExcerpt.kt:12`, `:18` | `SessionListViewModel.kt:231,238`; `SessionListRoute.kt:337,1914,2453` | **wired** |
| `ComposerPreferences` | `data/preferences/ComposerPreferences.kt:7` | `LocalSettingsRepository.kt:96-99`; `ChatRoute.kt:349-351,2363`; `SettingsViewModel.kt:77` | **wired** |
| `ComposerReturnKeyPolicy`, `ComposerReturnKeyAction` | `ui/chat/ComposerReturnKeyPolicy.kt:21`, `:12` | `ChatRoute.kt:2497,2505-2510` | **wired** |
| `WaitingSend`, `LostTurn`, `ChatWaitingSendPolicy`, `ChatLostTurnPolicy` | `ui/chat/ChatTranscriptPendingRows.kt:15,28,41,81` | `ChatRoute.kt:1150,1164`; `ChatViewModel.kt:186,380,385,2104,2162,4349` | **wired** |
| `ScreenSession` | `data/screen/ScreenSession.kt:41` | **none** — every non-defining mention is a KDoc reference (`ScreenIdlePolicy.kt:31`, `ScreenSource.kt:14,36,38,153,167`); the only construction is `ScreenSessionTest.kt:294` | **zero callers** |
| `ScreenStream` | `data/screen/ScreenStream.kt:24` | only `ScreenSession.kt:186,443` — i.e. inside `ScreenSession`, which itself is never constructed in production; tests at `ScreenStreamTest.kt:21,53,76,99` | **inert chain** |
| `RfbSocket` / `OkHttpRfbSocket` | `data/screen/RfbSocket.kt:38`, `:61` | only `ScreenSession.kt:126,213` and `ScreenStream.kt:25`; `OkHttpRfbSocket` only from the factory `RfbSocket.kt:107`, itself uncalled; tests at `OkHttpRfbSocketTest.kt:48,71` | **inert chain** |

No other class introduced by these five merges has zero production callers: `#239` deleted
`BotRequestInbox.kt` and left no dangling reference (`grep -rn BotRequestInbox android/app/src/main`
= 0 hits), and `#237`'s pending-row types are reachable from `ChatRoute`.

## Per-area gaps

1. **Screen port (#157) has no UI consumer.** `ScreenSession` + `ScreenStream` + `RfbSocket` (S3,
   merged in #240) join the already-inert S2 symbols — nothing under `ui/`, `HermesApplication`,
   or any repository imports `com.uzairansar.hermex.data.screen`. The whole RFB chain is reachable
   only from `app/src/test`. Standing: intentional per `#157` (S4 is the Compose screen), same
   shape as ticks 51/55/59; not a regression, and no gate fails on it.
2. **`SessionSearchExcerpt.fromHermesSnippet` has no production caller**
   (`ui/sessions/SessionSearchExcerpt.kt:41`, 14 tests). Production always goes through
   `fromText` (`SessionListViewModel.kt:238`). iOS branches on a *local Hermes session* before
   that: `if session.hermes != nil … SessionSearchExcerpt(hermesSnippet:)`
   (`HermesMobile/Features/SessionList/SessionListViewModel.swift:638-640`, fed by
   `hermesSearchSnippets` at `:250`, `:2476`). Android has no snippet store
   (`grep -rn hermesSearchSnippets android/app/src/main` = 0), so the `>>>`/`<<<` marked-snippet
   path is unreachable; if a host `match_preview` ever carried those marks they would render
   literally. The factory is tested and harmless, but the iOS Hermes-session search branch is not
   ported.
3. **Composer behaviour is only unit-tested at the policy level.** `ComposerReturnKeyPolicyTest`
   (5) and `ComposerPreferencesTest` (2) cover the pure decisions and the DataStore round-trip; no
   test drives `ChatRoute`'s `onPreviewKeyEvent` or the dismiss-on-send path, so a regression in
   the wiring would not fail CI.
4. **#248 excluded by construction.** `HermesTurnOutcome` and `HermesTurnOutcomeTest` are absent
   from this head; the 249/1883 totals above do not include them, and any later comparison should
   expect that delta once #248 rebases and lands.
5. **Placement deviation, not a defect:** the two composer toggles live in Android's `Interaction`
   settings section (`SettingsRoute.kt:339,387-400`) next to notification and streaming-send rows,
   whereas iOS keeps them in its Session Chat prefs page. The copy gate baselines both labels, so
   the deviation is intentional enough to pass all six gates.

## Verdict

- `master` code at `b7399afa` (= `cdfe426c` modulo `PHASES.md`): **1883/1883 tests green**
  (1740 app + 143 transport) across **249 classes**, relay **46/46**, lint **0 errors** (1601
  warnings/hints), and **all six** parity gates exit 0.
- Both tick slices are genuinely reachable from production UI: #246 through Settings →
  `SettingsViewModel` → `LocalSettingsRepository` → `ChatRoute` composer, #247 through remote
  content search → `SessionListUiState.searchExcerpt` → the session row.
- The one zero-caller area is the screen port's S3 data layer (#240: `ScreenSession`,
  `ScreenStream`, `RfbSocket`), which is staged by design under the open #157; the one unported
  branch is iOS's Hermes-session snippet path behind `fromHermesSnippet`.
- Nothing here is a release blocker for `android-v1.1.20`; #248 still needs its rebase and is out
  of scope for these numbers.
