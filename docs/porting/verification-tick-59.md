# Verification — tick 59 (2026-12-03 07:37–07:52 UTC)

Measured by the tester agent in `wt-t59-test` on `tests/tick-59`, branched from
`origin/master` `8b47d213` — the merge of #239 (`#223` slice: server-request decode,
`BotPendingRequestCard` in `ChatRoute`, `respondToHostRequest`). `8b47d213` is the code head;
during the run `origin/master` advanced to `ac440ed0` (`docs(phases): tick 59 — release gate queue
empty [skip ci]`), which touches `PHASES.md` only, so the code measured below is unchanged.

## Environment

- Repo: `StipecMV/hermex-android-pocket`, worktree `wt-t59-test`, branch `tests/tick-59`.
- `JAVA_HOME=/usr/lib/jvm/java-17-openjdk` (`openjdk 17.0.21.1`),
  `ANDROID_HOME=/home/hp-z6-workstation/Android/Sdk`; a fresh worktree has no
  `android/local.properties` (gitignored), so this tick wrote one with `sdk.dir`.
- Gradle modules (`android/settings.gradle.kts`): `:app`, `:core:hermes-transport`. The relay is
  not a Gradle module — it is `relay/hermes_relay.py` with a stdlib `unittest` suite.

## Test suite — green, re-executed

Command (exactly as specified for this tick):

```
./gradlew :app:testDebugUnitTest :core:hermes-transport:test :app:lintDebug --rerun-tasks
```

**BUILD SUCCESSFUL in 5m 17s**, 42 actionable tasks: 42 executed. Counts below are enumerated
from the JUnit XML `tests`/`failures`/`errors`/`skipped` suite attributes; `<testcase>` element
counts agree exactly (1695 and 143 — no double-counted or missing cases):

| Task | Classes | Tests | Failures | Errors | Skipped |
|---|---|---|---|---|---|
| `:app:testDebugUnitTest` | 224 | 1695 | 0 | 0 | 0 |
| `:core:hermes-transport:test` | 19 | 143 | 0 | 0 | 0 |
| **Total** | **243** | **1838** | **0** | **0** | **0** |

Relay contract suite (not part of the Gradle run): `python3 -m unittest discover -s relay -v` —
**Ran 46 tests … OK** in 16.877s.

Provenance — these numbers are from this run, not a cache:

- `--rerun-tasks` forced all 42 tasks to execute; neither test task was `UP-TO-DATE`.
- XML `timestamp` window: transport `2026-12-03T07:39:00.801Z`–`07:39:25.534Z`, app
  `2026-12-03T07:40:27.091Z`–`07:40:46.682Z`; the run started 07:37Z and the file mtimes are
  07:39–07:41Z local-offset equivalent.
- Tick-relevant suites are present with their own counts: `BotServerRequestTest` 9,
  `ChatTranscriptPendingRowsTest` 8, `BotPendingRequestTest` 11, `HermesFrameCodecTest` (+5).

Delta against the tick-55 report (224 classes / 1723 app tests, 19 / 138 transport):

- app **1723 → 1695 (−28)**, classes **224 → 224**.
- transport **138 → 143 (+5)**; classes 19 → 19.

Both moves are explained by the diff `e2509eb3..8b47d213`, not by a lost test class:

| Change | `@Test` |
|---|---|
| `BotAnsweringTest.kt` deleted (649 lines, the old bot-inbox path #239 replaced) | −30 |
| `BotRequestInboxEdgeCaseTest.kt` deleted (218 lines, same path) | −10 |
| `BotPendingRequestTest.kt` trimmed from 17 to the 11 surviving classification tests | −6 |
| `BotServerRequestTest.kt` added | +9 |
| `ChatTranscriptPendingRowsTest.kt` added | +8 |
| `ComposeLocalizedStringCatalogTest.kt` (slice-3 catalogue key) | +1 |
| **Net** | **−46 / +18 = −28** |

Class count is unchanged because two test classes were deleted and two added. On the transport
side `HermesFrameCodecTest` gained 5 cases for `HermesServerFrame.ServerRequest` framing.

## Lint

`./gradlew :app:lintDebug` (same invocation) wrote `app/build/reports/lint-results-debug.xml`:
**0 errors, 1600 warnings, 1 hint — 1601 issues**. Against the report left in the tick-55 worktree
(1600), the only delta is one additional `TypographyEllipsis`, and none of the issues sits in a
file added this tick (`BotPendingRequest.kt`, `BotPendingRequestCard.kt`,
`ChatTranscriptPendingRows.kt`).
Five issues touch the changed chat files (`ChatViewModel.kt` 3× `UseKtx`, `ChatRoute.kt` 1×
`UseKtx` + 1× `ModifierParameter`). Top ids unchanged: `UnusedQuantity` 848,
`TypographyEllipsis` 623, `Typos` 69, `UseKtx` 20.

## Parity gates — all exit 0

Commands read from `.github/workflows/android-ci.yml` (lines 93, 96, 100–101, 106, 109):

| Gate | Exit | Headline |
|---|---|---|
| `python3 ci/endpoint_parity.py` | 0 | 130 iOS paths, 129 Android paths (1 android-only, 2 iOS pending port) |
| `python3 ci/endpoint_parity_test.py` | 0 | 13 tests OK |
| `python3 ci/generate_android_localization_catalog.py --check` | 0 | 3384 Android keys from 3267 iOS entries, 18 locales |
| `python3 ci/migrate_android_compose_literals.py --check` | 0 | all catalog-backed Compose literals localized |
| `python3 ci/check_android_ui_copy.py` | 0 | 41 literals found, 41 baselined, 0 new unregistered strings in 27 Compose files (13 stale baseline entries) |
| `python3 ci/check_android_ui_copy_test.py` | 0 | 23 tests OK |

Movement since tick-55, both explained:

- **iOS paths 125 → 130, android-only 6 → 1.** #234 (`fix/231-endpoint-gate`, `969893ed`)
  taught `ci/endpoint_parity.py` to expand the *route builders* in
  `HermesMobile/Networking/Hermes/HermesREST.swift` (`ROUTE_BUILDERS`, `screenRoute`), so the five
  `/api/plugins/hermex-screen/*` paths are now matched from the iOS side instead of being carried
  as android-only baseline debt. This closes the blind spot the tick-55 report flagged as #231,
  and the gate now fails if a new path-composing helper is added unlisted.
- **Catalogue keys 3375 → 3384 (+9).** #232 (`issue/53-i18n-keys-3`, `649e1693`), 19 files.

Remaining baseline debt, unchanged: `/api/session/usage` (android-only) and
`/api/crons/recent`, `/api/provider/quota` (iOS pending port).

## CI on master's newest code commit — green

`gh run list --repo StipecMV/hermex-android-pocket`:

| Run | SHA | Workflow | Result |
|---|---|---|---|
| 47059421289 | `8b47d213` | Android CI [master] | **success** (completed 2026-12-03T07:46:28Z; one job, *Kotlin, Lint, Build And Parity*) |
| 47056346151 | `530e91d4` | Android CI [master] | success (13m29s) |

The run for the newest commit was still `in_progress` when this tick started (07:37Z) and
finished green mid-run, so master's head is backed by a green Android CI of its own — the local
numbers above are the independent cross-check, not the substitute.

## Dead-code audit — classes merged in ticks 55/59

Greps are over `android/app/src/main` only (tests excluded). Definition → production caller.

| Class / symbol | Definition | Production caller | Verdict |
|---|---|---|---|
| `BotPendingRequestCard` | `ui/bots/BotPendingRequestCard.kt:53` | `ui/chat/ChatRoute.kt:1975` (imported `:223`), inside `state.pendingServerRequest?.let{…}` — the transcript request slot | **wired** |
| `BotServerRequest` (and `pending`) | `ui/bots/BotPendingRequest.kt:60`, `:68` | `ChatViewModel.kt:679` `BotServerRequest.from(frame)` → `applyHostServerRequest` (`:678`), fed by `repository.hostServerRequests().collect` (`:1111`) | **wired** |
| `ChatRepository.hostServerRequests` / `respondToHostRequest` | `data/repository/ChatRepository.kt:290`, `:298` | `ChatViewModel.kt:1111` and `:718` (`answerServerRequest` → `:724`); transport leg `HostChatSession.kt:217` → `HermesSocketHostTransport.kt:62` → `socket.respondToServerRequest` | **wired** |
| `HostChatSession.serverRequests` / `respondToRequest` | `data/transport/HostChatSession.kt:112-116`, `:217` | as above (repository → ViewModel) | **wired** |
| `ChatHostTransport.respond` | `data/transport/ChatHostTransport.kt:55` (default `false`) | overridden by `HermesSocketHostTransport.kt:62` and `TicketMintingChatHostTransport.kt:96`; called from `HostChatSession.respondToRequest` | **wired** |
| `WaitingSend`, `WaitingSendRow` | `ui/chat/ChatTranscriptPendingRows.kt:15`; `ChatRoute.kt:6087` | `ChatRoute.kt:1151-1152` (`item(WaitingSend.ROW_ID)` → `WaitingSendRow(… onCancel = viewModel::cancelWaitingSend)`); state at `ChatViewModel.kt:186,380,2128` | **wired** |
| `LostTurn`, `LostTurnRow` | `ChatTranscriptPendingRows.kt:28`; `ChatRoute.kt:6135` | `ChatRoute.kt:1137-1138`; state `ChatViewModel.kt:385`, produced `:4349` | **wired** |
| `ChatWaitingSendPolicy` | `ChatTranscriptPendingRows.kt:41` | `ChatRoute.kt:364,2372`; `ChatViewModel.kt:2104,2162` | **wired** |
| `ChatLostTurnPolicy` | `ChatTranscriptPendingRows.kt:81` | `ChatViewModel.kt:4349` | **wired** |
| `composerDraftAfterReturnedSend` | `ChatTranscriptPendingRows.kt:103` | `ChatViewModel.kt:2143,4500` | **wired** |
| `BotRequestInbox` (deleted by #239) | — | file gone; `grep -rn BotRequestInbox android/app/src/main` = 0 hits, no dangling references | **removed cleanly** |

Re-checked zero-caller set carried from tick-55 — unchanged, all still owned:

| Symbol | Callers | Standing |
|---|---|---|
| `RfbDecoder` | **0** (only `RfbDecoderTest`) | #157 open, S4 consumer not written |
| `ScreenHoldStore` | **0** outside `data/screen` | #157 S2 data layer only |
| `ScreenIdlePolicy` | **0** | #157 S2, same |
| `ScreenLease` | only `data/screen/*` (`ScreenHoldStore.kt:30`, `ScreenStatus.kt:24,43,58`) | no UI caller |
| `ScreenSource` | only `ScreenHoldStore.kt:27,109` | no UI caller |
| `BotAvatarStore` | **0** — never constructed outside its own file; `BotsPreviewScreen.kt:58` still defaults `avatars = emptyMap()` and the only call site passes none | #224 owns the roster work |
| `BotSeen.watermarkFor` | **0** | #233 still open; `opened`/`noteReturn` are the only writers (`SessionListViewModel.kt:736,757`) |

**No class merged in ticks 55/59 has zero production callers.** The only zero-caller production
code on this tree is the screen-port data layer (#157, staged) plus the two known inert bot
symbols already owned by #224 and #233 — none of them new.

## Findings

- This tick's merges are clean: every class #237/#239 added is reachable from `ChatRoute` /
  `ChatViewModel` in production, and #239's deletion left no reference behind.
- The #223 slice still carries the three deviations the arch pass filed against it, all open:
  **#241** (legacy approval/clarify server request dropped, no session filter), **#242**
  (`request.answer` unused, ok/expired receipt lost), **#243** (classification departs from iOS:
  choices fallback, approval scope, invented `mcp.setup`). #223 itself remains `status:doing`.
- #231 (gate blind spot) is now closed by code, not by baseline: the gate reads iOS route
  builders and fails on an unlisted one.
- #233 (roster seen seeding) and #224 (roster organization, avatar map never supplied) are
  untouched by these merges and still reproduce on this head.

## Verdict

- Master code at `8b47d213`: **1838/1838 tests green** (1695 app + 143 transport) across 243
  classes, relay **46/46**, lint **0 errors** (1601 warnings/hints), all **six** gate commands
  exit 0, and Android CI on that exact commit is **success** (run 47059421289).
- Net test change against tick-55 is −28 app / +5 transport, fully accounted for by the deleted
  bot-inbox tests and the new `BotServerRequest` / transcript-pending / server-frame tests.
- Dead code: none new. Everything merged in ticks 55/59 has a production caller.
