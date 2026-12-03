# Architecture review — tick 55

Scope: the screen slice merged as #230 (`0ec02b8c`, baseline `c27c4c04`), the #223 diagnosis,
the two #160 rows the dev is porting, and the reachability of #157's S2 classes. Reference is
iOS v2.2.0 in `.codex-tmp/ios-2.2/HermesMobile`; every row cites iOS `file:line` and the
Android symbol or the grep that found nothing. Master at the start of the tick: `e782a06f`.

Method: read-only. One command was run that touches no build — `python3 ci/endpoint_parity.py`
(needs no Gradle, exit 0). No emulator, no host, no test suite; the tick's tester owns that
measurement.

## 1. The merged screen slice — is S2 wired, and is #231 accurate?

### 1.1 No production caller (measured)

`0ec02b8c` adds 16 files / 1,603 lines (5 models, 5 tests, 6 transport files). Grepping the
whole production tree:

| search over `android/app/src/main` | hits |
|---|---|
| `ScreenHoldStore\|ScreenLease\|ScreenSource\|ScreenStatus\|ScreenRequest\|ScreenPlugin\|ScreenHold` | 5 files: the four `data/screen/*.kt` themselves and `Endpoint.kt` (route constants only) |
| `ScreenIdlePolicy\|ScreenObservation\|ScreenCallFailure\|ScreenHostFacts` | `ScreenStatus.kt`, `ScreenIdlePolicy.kt` — declarations only |
| `RfbDecoder` (slice 1, #215) | `RfbDecoder.kt` only — 0 callers, as its commit body says |

So nothing in the slice reaches a screen, a view-model or a repository. `ScreenSource` says so
itself: "Nothing here sends: slice 3 owns the transport" (`ScreenSource.kt:15`).

**Iron rule 1 verdict: compliant, narrowly.** The rule is "every feature PR MUST wire its new
classes into the real app composition root … if a user-facing issue has 0 production callers,
the issue MUST stay open" (`docs/team/AGENT-REMEDIATION-PLAN.md:99-103`). #157 is `OPEN`
(`status:doing`, verified this tick), so the slice is a seam, not a dead feature. That holds
only while #157 stays open — it must not be closed when S3 lands a *partial* screen.

Two consequences worth naming:

- **The parity gate now counts five routes nothing sends.** `Endpoint.kt:284-288` declares the
  five `/api/plugins/hermex-screen/*` paths; `ci/endpoint_parity.py:36-38` reads declarations,
  not callers, so "129 Android paths" includes them. If S3 never lands, the gate still reports
  parity for a screen that does not exist.
- The slice's own KDoc carries the S3 obligations (`ScreenSource.kt:79-102`, `:104-115`,
  `:128-137`) — the plugin-404 fallback, the "read the lease and refuse to forget" rule, and
  the two ways a plugin host can go missing. Those are documented, not implemented.

### 1.2 #231 tracks the debt, but two of its statements are wrong (measured)

The debt is real and correctly located: the gate reads only
`HermesMobile/Networking/Endpoints.swift` (`ci/endpoint_parity.py:31-33`), iOS builds the five
routes through `HermesREST.screenRoute` (`HermesREST.swift:494-502`, builder `:885-887`), and
`Endpoints.swift` contains none of them (grep `hermex-screen`: 0 hits). The five baseline
entries carry their own removal condition (`ci/endpoint_parity_baseline.json:5-9`).

Wrong statements, both annotated on #231 rather than re-filed (see the comment there):

| # | claim in #231 | measured |
|---|---|---|
| a | "a future Android removal would only warn as a stale baseline entry instead of failing" | `endpoint_parity.py:71-76`: an `android_only` path its own client no longer sends lands in `unknown` and **fails** (`ok = False`). `stale` (`:77-82`) is the warn path, and it fires only when a baseline path stops being a *difference* |
| b | "Acceptance: gate reports 129 iOS / 129 Android paths" | today 125 iOS / 129 Android; reading `screenRoute` adds five, so the tool prints **130 iOS / 129 Android (1 android-only, 2 iOS pending port)** — 128 vs 128 effective. 129/129 is not producible |

Citation drift, same issue: the builder is `HermesREST.swift:885-887`, not `:884-886`.

## 2. #223 — the diagnosis holds; the answer frame in the sketch does not

**The defect is real (measured).**

- Android drops it: `HermesFrame.kt:63` `if (method != HermesMethod.EventMethod) return null`,
  reached only after the id branch at `:56` finds no **numeric** id.
- iOS forwards it: `HermesGateway.swift:502`
  `if frame["id"].text != nil, frame["method"].text != nil { deliver(frame, generation: owner); return }`.
- Android asks for them: `HermesHandshakePolicy.kt:13` documents `server_requests: true` and
  `:57` `capabilitiesParams()` sends it — so the host sends frames the client then discards.
- `HermesMethod.kt:54 RequestAnswer` still has 0 callers.

The tick's dev slice is aimed at a real defect, and the file it edits is the right one.

**Precondition the dev could miss (filed as a comment on #223):** on a canonical host the answer
is a bare JSON-RPC **response**, not a `request.answer` call.
`HermesGateway.swift:284-288` builds `{jsonrpc, id:<string>, result:{value}}`;
`HermesConversation.swift:379-397` says why — the `request.answer` proxy "reports expired for a
request that still waits", while "a canonical host takes only the response frame".
`request.answer` is the non-canonical branch (`HermesCall.swift:240,569,759`). Android's
transport has no outbound response frame at all: `HermesFrame.kt:12-24` encodes only
`HermesRequest`, whose `id` is a `Long`. So the slice needs a **string-id response encoder**, and
`HermesMethod.RequestAnswer` is the wrong tool for it.

Second precondition, same comment: iOS keys on a **string** id (`frame["id"].text`).
`HermesFrame.kt:56` reads `id` with `longOrNull`, which also accepts a quoted numeric string, so
a server request with id `"12"` would decode as `Response` before the method branch is reached.
The new branch must test `isString`, not `longOrNull`.

## 3. The #160 rows — both ranges exist; neither has a data source on Android

### 3.1 The ranges

| issue row | issue range | actual |
|---|---|---|
| Lost-turn row after a host restart | `ChatTranscriptView.swift:1047-1083` | `ChatLostTurn` struct `:1050-1064`, `ChatLostTurnRow` `:1067-1090` |
| Waiting-for-connection send row | `ChatTranscriptView.swift:1085-1110` | `ChatWaitingSendRow` `:1093-1110` |

Inside the file's 1,352 lines; the drift is a few lines and not worth an edit.

### 3.2 The precondition: a lost turn is a `pending` admission, not an event (filed as #235)

iOS derives both the lost row **and** the queued row from one projection
(`HermesChatTurnCoordinator.swift:1478-1492`):

- `queuedPrompts` = rows with `status == "queued"`, `steering != true`, non-empty `admission_id`;
- `lostTurn` = the first row with `status == "unknown"` carrying `admission_id` **and**
  `execution_generation`.

It is fed from the attach snapshot and from `info["pending"]` (`:1493-1500`), so it survives an
app kill and reports a turn lost while the phone was away. There is no `turn.lost` event — grep
`lost_turn` over the reference: 0 hits. Discard is `prompt.resolve_unknown` with a
`Fence(profile, generation)` (`:1495-1507`).

Android has none of it:

| needed | Android at `e782a06f` |
|---|---|
| a `pending` reader | none — grep `"pending"` in `app/src/main` returns only local fields (`ChatPlan.kt:69`, `ChatRoute.kt:1920`, `BotActivity.kt:64`) |
| a queued row from the host | `queuedDrafts` is a **phone-local** queue: `ChatViewModel.kt:360`, an in-memory `ArrayDeque` at `:494`, restored from `QueuedDraftRegistry`/`PendingStateStore` at `:512`, drained one at a time by the phone at `:3027-3045`. A prompt queued on the dashboard or another client never appears |
| `prompt.resolve_unknown` | declared (`HermesMethod.kt:45`), **0 callers**; `HermesCalls` has no builder and no generation fence for it (fences exist for steer/redirect/interrupt, `HermesCalls.kt:369-381`) |

This is why the slice cannot start at the row: a lost-turn row built on `queuedDrafts` can never
appear, which is the iron-rule-1 failure the plan exists to prevent. Filed as **#235**
(`status:todo, area:chat, role:dev, phase:F8`, milestone F8) with the mapping note that #160's
unchecked row is the UI and #235 is its data source.

Note also that #160's **queued row is already ticked** against the local queue, so the epic's
"4/21 done" understates the gap: the host-driven queued admission surface is unported.

### 3.3 The waiting row has no state either (should-fix for the PR, not filed)

iOS keeps a pending send with its own state, clock and deadline —
`ChatViewModel.swift:205` (`ChatDraft.waitingSend` survives the app), `:3214-3222`
(`waitingSend`, `waitingSendGeneration`, `waitingSendDeadline`, `waitingSendClock`) — and cancel
puts the text back in the composer (`ChatView.swift:3475`). Android's only offline affordance is
that the composer stays editable (`ChatRoute.kt:2399`); there is no pending-send state to draw.
The row needs that state machine, not just a composable.

Two smaller traps in the same port: the lost row's bubble is drawn **only** when the transcript
does not already end on that prompt (`ChatViewModel.swift:643-646`), and the queued area must be
visible when *only* a lost or waiting row exists (`ChatTranscriptView.swift:187`).

## 4. #157's S2 classes — reachable? What S3/S4 still owe

`ScreenLease`, `ScreenHold`, `ScreenHoldStore`, `ScreenIdlePolicy`, `ScreenStatus`,
`ScreenObservation`, `ScreenCallFailure`, `ScreenPlugin`, `ScreenSource` — all reachable from
tests only (§1.1). Fidelity spot-check against iOS (measured, no divergence found):

| Kotlin | iOS | verdict |
|---|---|---|
| `ScreenLease.hash` `:34-39` — first 12 hex of SHA-256 | `ScreenControl.swift:24-26` | matches |
| `ScreenHoldStore` save/forget/removeAll semantics `:67-92` | `ScreenControl.swift:73-94` | matches, including the "only forget if it still names these ids" guard |
| `ScreenIdlePolicy` 14/15 min `:17-20` | `ScreenControl.swift:99-104` | matches |
| `ScreenStatus.from/host` defaults `ScreenStatus.kt:37-61` | `ScreenSession.swift:46-52`, `:83-86` | matches (absent `installed` reads true; a plugin answer is always supported+running) |
| `ScreenPlugin.State.from` `ScreenSource.kt:196-204` | `ScreenSession.swift:240-255` | matches, including `failedToLoad` only for a bare `"Not Found"` |
| `HermesCalls.display*` params `:229-303` | `HermesCall.swift:669-684` | matches (`force: true` always on release, omitted on stop unless forced; `viewer_id` omitted, never blank) |
| `ScreenSource.*Request` shapes `:54-126` | `ScreenSession.swift:114-222` | matches, including the plugin 404 → every-Profile fallback as a *separate* request list |

What S3/S4 still owe, per `ScreenView.swift:39-120` and `ScreenSession.swift:298-505`:

| Slice | Work | iOS evidence |
|---|---|---|
| S3 | the session: `open/suspend/returnToForeground/leave/networkDidChange`, the 18-case `Phase`, `Control`, `Notice` | `ScreenSession.swift:298-352`, `:444-505` |
| S3 | stream socket + decode loop over `RfbDecoder` (written, 0 callers); `streamUpgrade` per source | `ScreenSession.swift:146-152`, `ScreenCanvas.swift` |
| S3 | holds: acquire/release ordering, the host-desktop "await the acquire before releasing" rule, hand-back on close | `ScreenSession.swift:479-497`, `ScreenControl.swift:111-186` |
| S3 | idle hand-back + local notification (the id and the deadline are already ported) | `ScreenControl.swift:191-215` |
| S4 | canvas rendering, keyboard/pointer input, trackpad vs direct touch | `ScreenCanvas.swift` (464), `ScreenInput.swift` (103), `ScreenView.swift:39-120` |
| S4 | Take Over / Hand Back / Stop / remove-plugin / install+restart flows, including the 8 plugin phases | `ScreenSession.swift:774-870`, `:1026` |
| S4 | the three entries (bot screen card, bots inbox, plugins view) | `BotScreenCard.swift:67`, `BotsInboxView.swift:87`, `PluginsView.swift:75` |

## 5. Findings

### Must-fix (filed)

| finding | issue | labels |
|---|---|---|
| No canonical `pending` projection: the lost-turn row and the host's queued admissions have no data source, and #160's ticked queued row is phone-local | **#235** | status:todo, area:chat, role:dev, phase:F8, milestone F8 |
| #223's step 4 names the wrong answer frame (a `request.answer` call vs the bare response), and its id check needs to be a string test | comment on **#223** | — |
| #231's failure-mode sentence is inverted and its acceptance count cannot be produced | comment on **#231** | — |

### Should-fix (no user-visible break; not filed)

| # | finding | evidence |
|---|---|---|
| S1 | `ScreenStatus.parse(body: String?)` is the only String-body reader and returns the **stock** shape; the plugin's `/status` needs the host shape and only the `JsonObject` overload exists. S3 will either misuse it — reporting `supported=false, running=false` for a live plugin desktop — or add a fourth entry point | `ScreenStatus.kt:63-64` vs `:52-61`; iOS `ScreenSession.swift:83-86` |
| S2 | The plugin-404 classification is duplicated a third time instead of shared: `ScreenSource.kt:218-227` re-implements `PushPairingHostApi.routeMissing` (`PushPairingHostApi.kt:56-67`), while iOS reuses one helper (`HermexPushPlugin.missingRoute`, `HermexPushPairing.swift:56-61`). Drift risk on a string contract | as cited |
| S3 | `ScreenHoldStore.revision` is a plain `Int` (`ScreenHoldStore.kt:47`) while iOS's store is `@Observable` (`ScreenControl.swift:52`); the Bots-home "follow a hand-back" has no observable hook, so S3 needs a `Flow`/`StateFlow` or the banner never updates | as cited |
| S4 | `HermesUpgrade.websocketUrl` (`:60-64`) duplicates the scheme/host conversion already inside `gatewayUrl` (`:67-78`) | as cited |

### Notes

- The five `Endpoint.Screen*` constants (`Endpoint.kt:284-288`) put five unsent routes into the
  parity gate's Android set. Worth a line in #231's fix, not a separate issue.
- Citation drift in the S2 KDoc, no code impact: `HermesCall.swift:670` for `display.status`
  (actual `:669`), and the `HermesCalls.kt:225` block opener (actual `:229`).

## 6. Duplicate checks performed

- `gh issue list --state open --limit 100` read in full (#231, #225, #224, #223, #211, #163,
  #162, #161, #160, #157, #152, #113, #63, #62, #53). None owns the canonical `pending`
  projection, the queued-admission source, or the lost-turn data source: #160 owns the *rows*.
  Hence #235 is filed with an explicit mapping note, and the #223/#231 corrections are comments.
- `docs/porting/deviations.md` has no row accepting a phone-local queue or a dropped server
  request. `docs/porting/decisions.md:39` records only that `ChatPendingStateStore` persists
  queued drafts (the #289 draft behaviour), not that the host's queue is replaced.
- #158 is closed, so "the canonical socket is dark" is no longer the blocker:
  `ChatHostSessionPolicy.kt:21` now defaults `ENABLED_BY_DEFAULT = true`.

## 7. What this review does not prove

No Gradle task ran: the S2 tests were not executed, and no Kotlin file was compiled. No host was
reached, so the canonical-`pending` shape is read from the reference client, not from a live
`session.info`. The `#231` arithmetic is a script run plus a five-path addition, not a modified
gate. The `#223` frame shapes are read from `HermesGateway.respond`, not observed on a socket.
