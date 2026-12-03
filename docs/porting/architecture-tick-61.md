# Architecture review — tick 61

Scope: the five slices in the current merge window — **#239** (bot server requests, `8b47d213`), **#240**
(screen S3, `e31b2932`), **#246** (composer preferences, `ae22c7b7`), **#247** (search excerpts,
`b7399afa`) and **#248** (turn-outcome card, open PR at `5757cc8c`, based on `b7399afa`). Reference is
the vendored iOS v2.2.0 tree in `HermesMobile/`; every claim cites the iOS `file:line` and the Android
`file:line`. Master at review time: `b7399afa`.

Method: read-only. `git show`/`git diff`, `git show FETCH_HEAD:<path>`, `grep`, `gh issue list`, and the
PR #248 head fetched as a ref (no worktree, no checkout). No Gradle task, no emulator, no host.

---

## 1. #246 — composer preferences (no defect)

Both Settings toggles are ported 1:1, and the interesting part — hardware Return — is the hardest rule
in the slice to get right. It is right.

| rule | iOS | Android | verdict |
|---|---|---|---|
| two device-local toggles, both off | `SettingsAppPages.swift:8-9`, `:29-39` | `ComposerPreferences.kt:7-12` | matches |
| the same storage keys | `ChatComposerSendGate.swift:232-234` (`sessionChat.*`) | `LocalSettingsRepository.kt:519-520` | matches |
| Return sends only when the preference is on and the editor accepts commands | `ComposerChipTextView.swift:619-625`, `:710-712` | `ComposerReturnKeyPolicy.kt:22-34` | matches |
| registered even when Send is unavailable, so an empty/blocked draft gains no newline | `ComposerChipTextView.swift:716-722` (`send?.perform()`) | `ComposerReturnKeyPolicy.kt:33` (`Swallow`), `ChatRoute.kt:2509` | matches |
| ⇧↩ and ⌥↩ still type a newline | `ComposerChipTextView.swift:627-637`, `:724-727` | `ComposerReturnKeyPolicy.kt:31` | matches |
| no send while the run is streaming (the button is Stop, so iOS's command is nil) | `ChatComposerView.swift:1763-1770` | `ChatRoute.kt:2502` (`canSend && !state.isStreaming`) | matches |
| dismiss only after a submission, not on a failed one | `ChatView.swift:3070-3085` → `ChatComposerSendGate.swift:255-263` | `ChatRoute.kt:2403-2416` | matches in effect (§4 N1) |
| rows live with Send While Responding and Dictation, on the composer page | `SettingsAppPages.swift:14-54` | `SettingsRoute.kt:384-401` | matches |

`ComposerPreferences` is collected by the chat (`ChatRoute.kt:349-351`) and written by Settings
(`SettingsViewModel.kt:280-283`, `:601-628`); `AppContainer`'s single `localSettingsRepository` reaches
both (`HermexApp.kt:408`, `:457`), so the toggle is not a dead field. No invented state, no second
key-handling path (`grep onPreviewKeyEvent` over `android/app/src/main` → one site).

---

## 2. #247 — search result excerpts

### 2.1 What matches iOS

`SessionSearchExcerpt` is a faithful port: JSON-escape and whitespace normalisation
(`SessionSearchExcerpt.kt:87-98` vs `SessionSearchExcerpt.swift:62-69`), the `>>>`/`<<<` FTS marks
(`:41-86` vs `:26-50`), case-insensitive bolding with the excerpt's own spelling, no re-elision, and no
diacritic folding (`:119-142` vs `:71-106`). The result filter keeps only loaded, unarchived rows whose
`match_type` is `content`, once, in server order, and only a non-blank `match_preview` becomes an
excerpt (`SessionListViewModel.kt:1469-1491` vs `SessionListViewModel.swift:1662-1694`). The row grows by
16 dp and draws one line with a `Matched: %@` accessibility label (`SessionListRoute.kt:1937`,
`:2033-2044` vs `SessionRowView.swift:388`, `:424-426`). The excerpt is under the title, inside the
row's weighted column — not beside it.

### 2.2 The Hermes half has no data source

`fromHermesSnippet` (`SessionSearchExcerpt.kt:41-91`) has **no production caller** — `grep` over
`android/app/src/main` finds the declaration only; its five tests are the only users. iOS calls it from
the `session.hermes != nil` branch of `searchExcerpt` (`SessionListViewModel.swift:636-641`), fed by
`searchHermes` over the socket (`:2460-2481`). Android has one search, the REST route
(`SessionListViewModel.kt:1381-1392`), no `sessions.search` RPC, and no per-Profile row model
(`SessionSummary`, `Dto.kt:169-224`, has no `hermes` marker). So on a Hermes host a matching row shows
no excerpt at all, and #161's "Search result excerpts" row is ticked on the dashboard path only.
Filed as **#252**.

### 2.3 Two entry points, one implementation

`contentMatchSessionIds` (`SessionListViewModel.kt:1458-1461`) is now a wrapper around
`contentMatches`; the ViewModel calls the latter, and the wrapper's only caller is
`SessionListUiStateTest.kt:209`. Not a bug, but the test-only function should go (§4 S4).

---

## 3. #248 — turn-outcome card (open PR)

Parity of the value type and the card is high: every title in `titleKey` (`HermesTurnOutcome.kt:68-97`)
matches `HermesTurnOutcomeRow.swift:41-66` in order and wording (host sentence → `endpoint` layer → code
→ layer → generic), `offersRetry` matches `HermesTurnOutcome.swift:71`, `resetTime` matches
`HermesTurnOutcomeRow.swift:129-135` (short time today, abbreviated date otherwise), the HTTPS-only
billing link matches `HermesTurnOutcome.swift:48-50`, and the card's block/button layout matches
`:19-127` (failure first, warning second, billing from the live notice). The frame plumbing is also
right: `Settled` now carries the payload (`HostTranscriptStream.kt:33-37`, `:124` vs
`HermesChatActivity.swift:245-253`).

### 3.1 The failure is live-frame-only (filed as #251)

iOS reads the retained failure from **two** places: the live `message.complete`
(`HermesChatActivity.swift:249`) and every `session.resume`'s `inflight` (`:268-281` →
`HermesTurnOutcome.swift:36-42`). Android has the first only: `turnOutcome` is written at
`ChatViewModel.kt:856` and cleared at `:802`, the resume reply parses `session_id` and
`subscription_id` and drops the rest (`HostChatSession.kt:291-330`), and `inflight` has zero occurrences
in `android/app/src/main`. The card therefore disappears after a reattach, survives a reload the host
has since cleared, and its Retry is not tied to the prompt the host kept — iOS passes
`offersRetry: activity.retryTarget != nil` (`ChatView.swift:2370`, `HermesChatActivity.swift:189-196`)
and requires a connection (`ChatViewModel.swift:6432-6439`), while Android's `mayRetryTurn`
(`ChatViewModel.kt:417-420`) checks neither.

### 3.2 Where else the slice departs

- **The reset line never expires.** `val now = remember(failure?.surface?.resetsAt) { Instant.now() }`
  (`ChatRoute.kt:5100`) captures the clock once per `resetsAt` value, so a reset that passes while the
  card sits there keeps its line; iOS evaluates `resetsAt > Date()` on every redraw
  (`HermesTurnOutcomeRow.swift:90`). The comment two lines up claims the opposite of what the code does.
- **A failed turn left `state.error`.** The PR sets `error` only when there is no outcome
  (`ChatViewModel.kt:854`), which is what iOS does for the row — but this app also reads
  `it.error != null` as `hasError` for the completion haptic (`ChatRoute.kt:907-919`,
  `ChatHapticPolicy.eventForTransition`), so a failed turn now plays the success haptic. Not an iOS
  deviation; a local regression from moving the failure into the card.
- **Retry goes through a different writer.** `retryLastTurn` (`ChatViewModel.kt:2243`) posts
  `/api/session/retry` and re-sends `last_user_text`; iOS routes a Hermes chat's retry to
  `retryHermesTurn` (`ChatViewModel.swift:5680`) and the REST retry only for webui sessions (`:5703`).
  Functionally close, but the card is Hermes-only and the endpoint it uses is not the one iOS uses for
  that host kind.

---

## 4. Findings

### Must-fix (filed)

| # | finding | iOS | Android | issue |
|---|---|---|---|---|
| M1 | The outcome card is lost on every reattach and its Retry is not gated by a retained prompt | `HermesChatActivity.swift:268-281`, `HermesTurnOutcome.swift:36-42`, `ChatView.swift:2370` | `ChatViewModel.kt:399-404`, `:856`, `HostChatSession.kt:291-330` | **#251** |
| M2 | `fromHermesSnippet` has no production caller; the Hermes-host search it formats is not ported | `SessionListViewModel.swift:636-651`, `:2460-2481` | `SessionSearchExcerpt.kt:41-91`, `SessionListViewModel.kt:231-243` | **#252** |

### Should-fix (not filed)

| # | finding | iOS | Android |
|---|---|---|---|
| S1 | The reset line never drops while the card sits: `now` is memoised per `resetsAt` | `HermesTurnOutcomeRow.swift:90` | `ChatRoute.kt:5100` (PR #248) |
| S2 | Retry is enabled offline and with no prompt the host kept; and it writes through the webui retry route | `ChatViewModel.swift:6432-6439`, `ChatView.swift:2370`, `:5680` | `ChatViewModel.kt:417-420` (PR #248), `:2243` |
| S3 | A failure no longer sits in `state.error`, so `hasError` reports success to the haptic policy | — (no iOS counterpart; the row is the whole surface) | `ChatRoute.kt:907-919`, `ChatViewModel.kt:854` (PR #248) |
| S4 | `contentMatchSessionIds` is a test-only wrapper around `contentMatches` | `SessionListViewModel.swift:1662-1694` (one function) | `SessionListViewModel.kt:1458-1461`; caller `SessionListUiStateTest.kt:209` |
| S5 | S3 still ships the tick-59 gaps: `canRestart` hard-coded false, `RfbStreamEnd.Silent` never constructed, no `OkHttpClient` keepalive, `ScreenHostCalls`/`ScreenHoldStore` unconstructed | `ScreenSession.swift:628`, `RFBClient.swift:98-111` | `ScreenSession.kt:385`, `:655-676`, `:728`, `RfbSocket.kt:28`, `:35-36`, `ScreenHoldStore.kt:43` |

S5 is #157's S4 work and was named in `docs/porting/architecture-tick-59.md` §2.2-2.3; it is repeated
here only so S4 is not read as "Compose screen + entry point".

### Notes

- **N1 — #246 dismisses at tap time.** iOS applies `ChatSendFocusPolicy` after the send resolves, with
  `submittedRevision == currentRevision && !hasNewDraft` guards (`ChatComposerSendGate.swift:255-263`).
  Android dismisses before the send leaves (`ChatRoute.kt:2409-2416`), so those guards cannot fire — the
  observable result is the same ("keyboard goes when you send"), and there is no in-flight window in
  which the user could be typing a new draft yet.
- **N2 — `"Composer updated."`** (`SettingsViewModel.kt:608`, `:624`) is not in the catalogue. It matches
  the repo's convention for ViewModel notices (54 English literals, e.g. `ChatViewModel.kt:1288`,
  `:2721`), so it is not treated as a defect; the Settings *labels* and footnote are localized.
- **N3 — `SessionSearchExcerpt.query`** is stored and never read after construction
  (`SessionSearchExcerpt.kt:24`); iOS's `query` is only used by `highlighted` too (`:12`, `:81-88`).
- **N4 — wire JSON in the transcript API.** `HostTranscriptChange.Settled.payload: JsonObject`
  (`HostTranscriptStream.kt:33-37`) hands the raw frame to the UI layer; `HermesTurnOutcome` lives in
  `ui/chat` where iOS keeps it in `Networking/Hermes`. The next reference sync will want that model
  beside the stream, not in the screen package — it has no Compose imports today, so the move stays
  cheap.
- **N5 — #239 and #240 unchanged since tick 59.** #241/#242/#243 remain open and still cover the legacy
  approval drop, the response-frame-only answer and the classification departures; `BotApprovalBody` /
  `BotQuestionBody` (`BotPendingRequestCard.kt:83-97`) stay unreachable until #241, and
  `BotPendingRequest.isAnswerable` (`BotPendingRequest.kt:30`, `:46`) still has no reader. #240's two red
  test classes were fixtures, fixed in `91f40d55`; the S3 classes still have no production construction
  (`grep ScreenSession(` → tests only), which is #157's open scope.

---

## 5. Duplicate checks performed

`gh issue list --state open` read in full before filing (19 issues: #53, #62, #63, #113, #152, #157,
#160-#163, #211, #223-#225, #233, #235, #241-#243). Mapping:

- M1 → no home. #235 owns the canonical `pending` projection (queued/lost rows), not `inflight`; #160 is
  the epic and its row is the card itself. Filed **#251**.
- M2 → no home. #161 lists "Search result excerpts" as an unchecked row; #252 is the precise gap inside
  it, so the row is not ticked blind. Filed **#252**.
- S1-S3 belong to #248's own review window, not to a filed issue (the PR is open; they are cheaper to fix
  there than to track).
- S4 is a one-line cleanup inside #161/#247's slice.
- S5 is #157's S4 acceptance, already recorded in tick-59 §2.2-2.3 and in the issue body.

`docs/porting/architecture-tick-59.md`, `-tick-55.md`, `deviations.md` and `decisions.md` were read; no
row in `deviations.md` accepts a live-only turn outcome or a half-ported search excerpt.

## 6. What this review does not prove

No Gradle task ran; #248's local suite result (`1709/0`) is the PR's claim, not a measurement here. The
missing `inflight` restore is proven by reading (zero occurrences, one writer), not by killing and
reopening a chat on a host; whether a real dashboard keeps `inflight` across a resume is iOS's contract,
not observed here. The Retry-route difference is read from both codebases; no retry was executed.
