# Verification — tick 67 (2026-12-03 11:0x)

Measured by the tester agent in `wt-t67-test` on `tests/tick-67`, branched from `origin/master`.

## Environment

- Repo: `StipecMV/hermex-android-pocket`
- Master measured: `be340807e8fadefa89daa7ac2334c5571f4bec49` (`Merge pull request #256 …
  screen route wired to Settings + per-socket re-dial [#157]`) — the tip at fetch time.
  #253 (`91c6e9ed`) is directly below it; **#259 is not on master** (its branch is
  `origin/issue/251-turn-outcome-reattach`, tip `1815163b`).
- Worktree: `wt-t67-test`, branch `tests/tick-67` (no commits before this report).
- SDK: a fresh worktree has no `android/local.properties`, so the first Gradle run died in
  922 ms with *"SDK location not found"*. Fixed by writing
  `sdk.dir=/home/hp-z6-workstation/Android/Sdk` (git-ignored, `.gitignore:50`). `ANDROID_HOME`
  is unset in this shell.

## Test suite (measured, `--rerun-tasks`)

Command: `./gradlew :app:testDebugUnitTest --rerun-tasks :app:lintDebug --console=plain`

- **BUILD SUCCESSFUL in 5m 14s, exit 0.**
- App (`app/build/test-results/testDebugUnitTest/*.xml`): **236 classes / 1811 tests /
  0 failures / 0 errors / 0 skipped**. `@Test` annotations under `android/app/src/test` =
  1811, so nothing was filtered or dropped.
- Transport (`:core:hermes-transport:test`, run separately because the task's command does not
  include it): **19 classes / 143 tests / 0 failures / 0 errors**, exit 0.
- Lint (`:app:lintDebug`, `app/build/reports/lint-results-debug.txt`): **0 errors,
  1 600 warnings, 1 hint** — no aborting issue; zero warnings originate in
  `ui/screen` or `data/screen`, so the Screen slice added no lint debt.

No failure, so there is no JUnit XML to cite beyond the green totals.

## Parity gates (six, each as `android-ci.yml` runs it)

| Gate | Exit | Output |
|---|---|---|
| `python3 ci/endpoint_parity.py` | 0 | 130 iOS paths, 129 Android paths (1 android-only, 2 iOS pending port) |
| `python3 ci/endpoint_parity_test.py` | 0 | 13 tests, OK |
| `python3 ci/generate_android_localization_catalog.py --check` | 0 | 3 384 keys from 3 267 iOS entries, 18 locales |
| `python3 ci/migrate_android_compose_literals.py --check` | 0 | all catalog-backed Compose literals localized |
| `python3 ci/check_android_ui_copy.py` | 0 | 41 literals, 41 baselined, 0 new in 28 Compose files (13 stale baseline entries remain) |
| `python3 ci/check_android_ui_copy_test.py` | 0 | 23 tests, OK |

All six green; the 13 stale baseline rows are the same note tick-48 recorded, not drift from
this slice.

## Dead-code audit

### #253 `91c6e9ed` — legacy approval/clarify receive + `request.answer` receipts

Every added type and helper is reachable from the UI:

- `ServerRequestReply` (`data/transport/ServerRequestReply.kt:14`) — produced by
  `HostChatSession.answerRequest` (`:230`) and `ChatRepository.answerHostServerRequest`
  (`ChatRepository.kt:308`), consumed by `ChatViewModel.proxyServerRequestAnswer`
  (`ChatViewModel.kt:871`, `:879`) and `.resultOrNull()`/`.outcome()` (`:926`, `:931`).
- `HermesCalls.requestAnswer` / `clarifyLock` (`core/hermes-transport/.../HermesCalls.kt`) —
  called at `ChatViewModel.kt:881` and `:900`.
- `BotQuestionRequest.accepts` (`ui/bots/BotPendingRequest.kt:676`) — `ChatViewModel.kt:800`.
- `BotRequestResolution.Outcome.fromReceipt` (`BotPendingRequest.kt` companion) —
  `ChatViewModel.kt:931`.
- Card wiring: `ChatRoute.kt:1207-1208` passes `viewModel::approveServerRequest` and
  `viewModel::answerServerRequestQuestions`, declared `:1951`/`:1953`, bound to the card at
  `:2020-2021` `onApprove`/`onAnswer`. `onCredential` → `answerServerRequest`
  (`:1206` → `ChatViewModel.kt:757`). The approval/question bodies of
  `BotPendingRequestCard` that #241 called unreachable are now on the rendered path.
- Session filter that #241 asked for is present: `applyHostServerRequest` returns early on
  `request.sessionId != activeHostSessionId` (`ChatViewModel.kt:729`).

### #256 `be340807` — Screen route wired to Settings + per-socket re-dial

- `ScreenRoute` (`ui/screen/ScreenRoute.kt:73`) — `composable("screen/{profile}")`
  (`HermexApp.kt:590-591`), reached from Settings' Screen section
  (`SettingsRoute.kt:144` `onOpenScreen` → `:631` row → `HermexApp.kt:566`
  `navigateSingleTop("screen/…")`).
- `AppContainer.screenEnvironment` (`HermexApplication.kt:329`) — `HermexApp.kt:601`.
- `ScreenHostClient` (`data/screen/ScreenHostClient.kt:38`) — built only inside
  `screenEnvironment`'s `callsFactory` (`HermexApplication.kt:338`), consumed by
  `ScreenViewModel` (`:27 environment.calls { … }`) and by `ScreenSession` (`:352-575`).
- Per-socket re-dial is on the live path, not test-only: `gateway()` retries
  `SEND_ATTEMPTS` and calls `dropSocket()` between attempts (`ScreenHostClient.kt:174-187`),
  with `ensureSocket()` re-minting (`:218-233`); every `display.*` call goes through it.
- `ScreenPresentation` helpers — `screenNoticeFor` (`ScreenRoute.kt:143`),
  `screenSubtitle` (`:190`), `screenStatusLabel` (`:233`), `screenNoticeLine` (`:246`),
  `ScreenNoticeState` (`:327`). All live.
- `HermesApiClient.screenCall` (`HermesApiClient.kt:696`) — `ScreenHostClient.kt:168`
  (REST requests) and `:117`/`:121` (`pluginState`).

**Finding (one):** `releaseAny` has no production caller. `ScreenHostCalls.releaseAny`
(`ScreenSession.kt:667`), its impl `ScreenHostClient.releaseAny` (`ScreenHostClient.kt:113`)
and the builder `ScreenSource.releaseAnyRequest` (`ScreenSource.kt:85`) are reached only by
tests (`ScreenSessionTest.kt:380`, `ScreenSourceTest.kt:73-75`). The member arrived with the
S2 slice (`0ec02b8c`) and #256 is the merge that gives it an implementation, so it is now
dead code on master by the port's rule — its only intended consumer
(`forceHandBack`/`Take Over`) is the next slice, which this merge explicitly leaves out
(`ScreenSession.kt:33-36`, `ScreenRoute.kt:69`). Either the next slice lands soon or the
member should be deleted until it does; it is not a leak from #256's own logic.

### #259 — not merged, audited on its branch

`hostSessionSnapshot` (`ChatRepository.kt:256`) and `withRetainedFailure`
(`ChatViewModel.kt:465`) do not exist on `be340807`. On `origin/issue/251-turn-outcome-reattach`
(`1815163b`) both have production call sites: the collector
(`ChatViewModel.kt:1400 repository.hostSessionSnapshot.collect { … }`) and
`:1402 _state.update { it.withRetainedFailure(snapshot.result) }`. No dead code there, but the
PR is still unmerged, so nothing in this report measures its behaviour.

## Issue checkbox drift

| Issue | State | Checkboxes | Drift |
|---|---|---|---|
| #241 | OPEN | none in body | No checklist to drift. Every bullet of its "Fix" section is implemented on master (session filter `ChatViewModel.kt:729`, approval/question routed into the one card path `ChatRoute.kt:2020-2021`, `approval.respond` with the `execution_generation` fence via `serverRequestFence` `ChatViewModel.kt:771-789` / `:919`, `request.answer` + `clarify.lock` by `isBatch` `:891-903`, tests in `ServerRequestFlowTest` 10 cases). Still open, so closing it is a decision, not a measurement. |
| #242 | OPEN | none in body | Same: `request.answer` is now written with the receipt read as `ok`/`expired` (`ChatViewModel.kt:871-883`, `Outcome.fromReceipt` `:931`). No checklist. |
| #157 | OPEN (epic) | 5, all unchecked | **Two unchecked items have shipped.** `RFB client ported against the iOS decoder's behaviour` — `data/screen/RfbDecoder.kt`, `RfbSocket.kt`, `ScreenStream.kt` (merged `4949e8f9`) with `RfbDecoderTest` 36 tests, `ScreenStreamTest` 4, `OkHttpRfbSocketTest` 2. `Instrumented or unit tests for the decoder` — the same `RfbDecoderTest` (36) and `ScreenStreamTest`. Both should be checked. `Take/hand-back control`, `Keyboard and pointer input`, `Stop + remove-from-host paths` are correctly unchecked: no `takeOver`/`handBack`/input bytes, and no `display.start`/`display.stop` endpoint exists (`Endpoint.kt:284-288` lists only capabilities/status/observe/lease). |
| #251 | OPEN | none in body | No checklist; its PR (#259) is unmerged, so nothing shipped to compare. |

No checked item failed to ship — the only drift is the two stale-unchecked #157 rows.

## What this does not cover

- #255 (#211 host update) is still a draft and is not in the tree measured here.
- No `android-ci.yml` run was dispatched and nothing was merged, per the tick's rules.
