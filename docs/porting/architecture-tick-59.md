# Architecture review — tick 59

Scope: the merged #239 slice (`8b47d213`, branch `issue/223-bot-server-requests`), the open screen S3
branch (`issue/157-screen-session`, PR #240 at `3e43103c`), and a dead-code pass over the merges since
tick 55. Reference is iOS v2.2.0 in `.codex-tmp/ios-2.2/HermesMobile`; every claim cites the iOS
`file:line` and the Android symbol or the grep that found nothing. Master at review time: `8b47d213`.

Method: read-only. `git show`/`git diff`, `grep`, `gh issue list`, and the CI log of PR #240 were the
only commands. No Gradle task, no emulator, no host; the tick's tester owns measurement.

---

## 1. #239 — the frame codec and the answer path

### 1.1 Decode order matches iOS (measured, no defect)

`HermesFrameCodec.decode` (`android/core/hermes-transport/.../HermesFrame.kt:93-120`) checks, in
order: `method == "event"` → string `id` **and** a method → numeric `id` as a reply. That is exactly
`HermesGateway.consume` (`Networking/Hermes/HermesGateway.swift:498-504`): events first, then
`if frame["id"].text != nil, frame["method"].text != nil { deliver(…) }`, then `guard let id =
frame["id"].integer`.

The tick-55 warning was handled: the string test is `it.isString` (`HermesFrame.kt:102-106`), not
`longOrNull`, so a server request whose id is `"12"` is no longer read as a reply to call 12. The
empty/blank-id and missing-`session_id` guards match `BotServerRequest.init`
(`Features/Bots/BotPendingRequest.swift:47-51`): both return nil rather than inventing a card.

One cosmetic difference, no behavioural impact: an event with no `type` is dropped by Kotlin
(`:98`) while iOS delivers it and every handler ignores it. A missing `params` object is tolerated
as empty; iOS's `guard let params = frame["params"].fields` would drop the frame, and Android's
`session_id` requirement then drops it too.

### 1.2 Classification vocabulary — three departures (filed as #243)

`BotServerRequest.from` (`ui/bots/BotPendingRequest.kt:75-101`) mirrors the method switch at
`BotPendingRequest.swift:56-70`, but the payload readers behind it do not:

- **`choices` fallback invents an Always allow.** A present `choices` that is not an array (null,
  string, object) falls into the `else` rebuild at `:159` and produces `session` + `always`. iOS
  separates "present but not a list → `[.deny]`" (`BotPendingRequest.swift:129-137`) from "absent →
  rebuild" (`:138-146`). The Kotlin comment at `:160` states the iOS rule the branch violates.
- **Approval scope fields are missing.** Kotlin keeps `requestId/command/consequence/choices`
  (`:109-178`); iOS also parses `cwd`, `pattern_keys`/`pattern_key`, `tool_name` and derives the
  scope line (`BotPendingRequest.swift:88-124`). An approval card built on this model cannot say
  what a session/permanent allow covers.
- **`mcp.setup` is invented.** `BotDesktopTaskRequest.Kind.McpSetup` (`:381`) with
  `needsSomeoneAtTheMac` (`:398`) and its own detail (`:401-407`) has no iOS counterpart: 2.2.0's
  kind is `tour, terminal.read, window.read, preview.read, preview.act` (`:311-346`), and `grep -r
  "mcp.setup"` over the reference returns 0. MCP is a connection operation
  (`BotPendingRequest.swift:349-543`), an event + RPC, not a server request.

These are latent while approvals are dropped (§1.3), and become user-visible the moment that is
fixed, which is why they are filed rather than merely noted.

### 1.3 A legacy approval/clarify request is classified, then dropped (filed as #241)

`ChatViewModel.applyHostServerRequest` (`ui/chat/ChatViewModel.kt:678-697`) keeps credentials and
Desktop tasks and `return`s for approvals and questions, on the premise that
`HostPromptCoordinator` already owns them. That coordinator is fed only by
`HermesEvent.PromptRequest` events (`ChatViewModel.kt:588`, `HostPromptCoordinator.kt:74-96`),
which are `approval.request`/`clarify.request` — the **canonical** path
(`HermesChatTurnCoordinator.swift:1433-1436`). The legacy dashboard path is a server-request
envelope, and iOS sends it to the same list: `conversation(didReceiveRequest:)`
(`HermesChatTurnCoordinator.swift:2282-2284`) → `HermesChatRequests.receive`
(`HermesChatRequests.swift:498-508`). Android classifies the frame and then discards it, so a bot
blocked on a legacy approval shows nothing and stays blocked until the host's deadline.

The same function never applies iOS's session guard. `BotServerRequest` carries `sessionId`
(`BotPendingRequest.kt:65`) and `HostChatSession` documents that "the caller classifies it … which
is where iOS's `session_id` check lives" (`HostChatSession.kt:105-116`), but no caller compares it
to the attached session. `executionGeneration` is parsed (`HermesFrame.kt:113`) and then unused; the
prompt path it would feed sends no fence (`HostPrompts.approvalParams`, `HostPromptCoordinator.kt:113-119`)
although `HermesCalls.approvalRespond` accepts one (`HermesCalls.kt:390-405`).

### 1.4 The answer frame is always the canonical one (filed as #242)

iOS picks the write by dialect (`HermesConversation.swift:385-398`, `:424-427`): canonical →
`HermesGateway.respond` (bare response frame, `HermesGateway.swift:284-295`), non-canonical →
`request.answer` as a normal call and its `status` must be `ok`/`expired`. Android's
`writeServerRequestAnswer` (`ChatViewModel.kt:715-727`) only ever calls
`respondToHostRequest` → `HermesSocketClient.respondToServerRequest` (`HermesSocketClient.kt:128-138`).
`HermesMethod.RequestAnswer` still has 0 callers.

`HostChatSession` knows the dialect (`:86`, `:144` from `Ready.canonicalSessions`), but the chat
never sees it. On a dashboard that supports `server_requests` without the canonical protocol, the
response frame is not the answer the host waits for, while Android clears the card — the exact
failure mode iOS avoids. The missing `request.answer` receipt also means no `alreadyResolved` /
`uncertain`: `resolution = null` is hard-coded at `ChatRoute.kt:1981`, so an already-expired request
looks delivered.

### 1.5 Wiring that is correct

- `HostChatSession` emits server requests on their own `SharedFlow` before event bookkeeping
  (`:232-242`), matching iOS's "forward before call bookkeeping". A request is not put through the
  event replay window; good.
- `HermesSocketHostTransport.respond` / `TicketMintingChatHostTransport.respond` delegate, and the
  stream transport's default is `false` (`ChatHostTransport.kt:49-55`) — an answer that cannot go
  out is reported, not swallowed.
- `ChatRoute` places the card in the transcript's request slot (`:1971-1988`) rather than a second
  screen, and `BotRequestInbox` (424 lines, no construction site) was **deleted** in this merge.
  That resolves the dead-code question from the brief: it was not intended to stay; the card is the
  surviving renderer.
- `BotPendingRequestCard`'s approval and question bodies (`:83-97`) are now unreachable — only
  credential/Desktop-task requests reach it (`ChatViewModel.kt:685-686`). This is not a second
  implementation today, but it is dead UI that §1.3 will either revive or should delete.

---

## 2. #157 S3 (PR #240) — semantics and reachability

Branch `3e43103c`, cut from `e782a06f` (before #237/#239; it will need a rebase). It adds
`ScreenSession.kt` (753), `ScreenStream.kt` (84), `RfbSocket.kt` (112) and three test files.
Android CI is **red**: 7 unit failures (4 in `ScreenStreamTest`, 1 in `ScreenSessionTest`, plus
`:app:testDebugUnitTest` failing), while `:app:dexBuilderDebug` ran, so the slice compiles. Per the
brief, the failing tests are the dev's; this section checks semantics, not test repair.

### 2.1 What matches iOS

| Android | iOS | verdict |
|---|---|---|
| 16 `Phase` cases incl. `Blocked`, `NeedsPackages`, `PluginNeedsRestart(canRestart)` | `ScreenSession.swift:298-328` | matches |
| `Control` bot/mine/other, `Notice` 4 cases | `:331-348` | partial, see below |
| backoff `1,2,4,8,16,30 s` | `:353` | matches |
| `open/suspend/returnToForeground/leave/networkDidChange` | `:444-505` | matches, one ordering gap |
| `status → settledPhase` (blocker → packages → stopped) | `:87-95` | matches |
| plugin state classification and the `notMounted` recheck | `:611-631` | matches except `canRestart` |
| `settleControl` / idle-at-limit release / saved-hold forget | `:695-741` | matches |
| `display.lease` event filtering by `profile_key` | `:1022-1060` | matches |
| stream loop: chunk → decoder → `onFrame` → wait ≥66 ms → update request; `finally` closes | `RFBClient.swift:57-96` | matches |
| close-code map 4000/4001/4002/4401/1003 | `ScreenSession.swift:1162-1180` | matches |

### 2.2 Where it deviates (S4 obligations, not S3 bugs)

- **No keepalive exists.** `RfbStreamEnd.Silent` is declared (`RfbSocket.kt:28`) and mapped
  (`ScreenSession.kt:728`) but **never constructed**; the comments say OkHttp's `pingInterval`
  stands in (`RfbSocket.kt:35-36`, `ScreenStream.kt:21`), and `grep pingInterval` over the branch
  finds only those comments. iOS sends a 25 s protocol ping and fails the stream on a missed pong
  (`RFBClient.swift:98-111`). Unless S4's socket factory builds an `OkHttpClient` with
  `pingInterval = 25 s`, a silent host is noticed only by a read timeout or Cloudflare's ~100 s
  close, and `Silent → Retry` is dead code.
- **`canRestart` is hard-coded `false`** (`ScreenSession.kt:384`), where iOS reads
  `companionRoutes()` and `!servesWebapp` (`ScreenSession.swift:624-628`). S4 owns the restart
  action, so this is acceptable only while S4 is open — the phase value is wrong for hosts that do
  offer it.
- **`leave()` can release ahead of an in-flight acquire.** iOS awaits `acquiring` before releasing
  on a host desktop (`ScreenSession.swift:488-493`); S3 has no `acquiring` because `takeOver` is
  S4's, so S4 must add it when take-over lands or the release can overtake the acquire and pause
  every bot.
- **`Notice` has 4 of iOS's 8 cases**: `takeOverFailed`, `forceFailed`, `stopFailed`,
  `pluginActionFailed` are S4's actions. Fine for a viewing slice, listed so they are not forgotten.
- **No idle notification on suspend**: iOS schedules a local notification at the idle deadline
  (`ScreenSession.swift:456-461`); Android persists `lastInput` and cancels the timer but has no
  scheduled surface. S4.

### 2.3 Is S4 the only missing caller? No — S4 is missing more than the Compose screen

`grep "ScreenSession("` and `grep "ScreenHostCalls"` over `android/app/src/main` find no production
construction; only tests. That is expected while #157 stays open. But "S4 = Compose UI + entry
point" understates it:

1. **`ScreenHostCalls` has no implementation** (`ScreenSession.kt:655-676`): the `display.*` calls
   over the gateway, the `hermex-screen` REST routes, the stock-vs-plugin 404 fallback, the ticket
   URL and the JPEG decoder. None of the transport half exists yet.
2. **No `ScreenHoldStore` instance** — the class has a `SecretStore` constructor parameter
   (`ScreenHoldStore.kt:43`) and zero production construction sites (grep: class + test only).
3. **No `OkHttpClient` with `pingInterval`** (§2.2) and no `socketFactory` wiring.
4. Only then the Compose canvas/route and the three entries iOS has
   (`BotScreenCard.swift:67`, `BotsInboxView.swift:87`, `PluginsView.swift:75`).

So S4's acceptance should name the host-calls implementation, the hold-store wiring and the socket
factory, not just the screen. S3 itself does not add an unowned class: it is a seam for an open
issue, same as S2 was — but **#157 must not be closed when S3 merges**, and the five `Endpoint.Screen*`
constants still count in the parity gate without a sender (`architecture-tick-55.md` §1.1).

---

## 3. Dead-code pass (tick 55 onward)

| symbol | production callers | verdict |
|---|---|---|
| `BotRequestInbox` | deleted in `8b47d213` | intended; the surviving renderer is `BotPendingRequestCard`, now wired at `ChatRoute.kt:1975` |
| `HermesSocketProfileCalls` | `HostProfileSession.kt:33` | wired |
| `HermesSocketMoveCalls` | `OpeningMoveHostCalls.kt:31` | wired |
| `HermesSocketBotModelCalls` | `HermexApplication.kt:266` | wired |
| `HermesSocketBotCanonicalSessions` | `HermexApplication.kt:250` | wired |
| `HermesSocketHostTransport` | factory at `HermesSocketHostTransport.kt:94` | wired |
| `SessionArchiveUndo` / `SessionArchiveUndoWindow` | `SessionListViewModel.kt:333`, `SessionListRoute.kt:1194` | wired |
| `ChatTranscriptPendingRows` (#237) | `ChatRoute.kt:1138`, `:1152`; `ChatViewModel.kt:2125-2142` | wired |
| `BotApprovalBody` / `BotQuestionBody` in the card | unreachable (§1.5) | dead UI, fix or delete with #241 |
| `BotPendingRequest.isAnswerable` | never read | trivial dead property |
| `RfbStreamEnd.Silent` | never constructed (§2.2) | dead until S4 adds a keepalive |
| screen S2/S3 classes | tests only | expected while #157 is open |

No tick-55 class was found with zero production callers. The screen seam remains the only
deliberately unwired surface, and it is owned by an open, `status:doing` issue.

---

## 4. Findings

### Must-fix (filed)

| finding | issue | labels |
|---|---|---|
| A legacy `approval`/`clarify` server request is classified then discarded; `session_id` is never checked; `execution_generation` unused | **#241** | area:chat, role:dev, status:todo, phase:F8, F8 |
| Answers always use the canonical bare response frame; a non-canonical dashboard never sees its answer, and the `ok`/`expired` receipt is missing (`resolution = null`) | **#242** | area:transport, role:dev, status:todo, phase:F8, F8 |
| Present-but-non-array `choices` rebuilds `always`; approval scope fields missing; `mcp.setup` invented | **#243** | area:bots, role:dev, status:todo, phase:F8, F8 |

### Should-fix (not filed)

| # | finding | evidence |
|---|---|---|
| 1 | S3 claims an OkHttp keepalive that nothing configures; `Silent` is unreachable | `RfbSocket.kt:25-36`, `ScreenStream.kt:21`, grep `pingInterval` |
| 2 | S3 hard-codes `canRestart = false` | `ScreenSession.kt:384` vs `ScreenSession.swift:624-628` |
| 3 | S4's scope is larger than "UI + entry": `ScreenHostCalls` impl, hold store, socket factory | §2.3 |
| 4 | S3 `leave()` does not await an in-flight acquire | `ScreenSession.swift:488-493` |
| 5 | Card approval/question bodies and `isAnswerable` are dead until #241 | `BotPendingRequestCard.kt:83-97` |

### Notes

- #239's other plumbing is correct: the server-request flow bypasses the event replay window, the
  stream transport fails closed, and the dead `BotRequestInbox` is gone rather than duplicated.
- PR #240 is a draft based on `e782a06f`, behind master; its 7 red tests are the dev's per the brief
  and were not touched.
- `BotPendingRequest` has no `.connection` case; connection operations remain unported and are not
  claimed by #239 (relevant to #225).

---

## 5. Duplicate checks performed

- `gh issue list --state open` read in full (#235, #233, #225, #224, #223, #211, #163, #162, #161,
  #160, #157, #152, #113, #63, #62, #53). #223 is the parent for server requests and explicitly
  covers only sudo/secret + Desktop tasks; #241–#243 are its unanswered acceptance gaps, each filed
  with `Part of #223`. #235 owns the canonical `pending` projection, #225 rooms, #224 roster
  organisation, #233 unread watermarks — none overlap.
- `docs/porting/architecture-tick-55.md` read; none of its findings is re-filed. Its #235 and the
  #223/#231 comment-only items are unchanged.
- `docs/porting/deviations.md` has no row accepting a dropped approval server request, a
  response-frame-only answer, or an invented `mcp.setup`.

## 6. What this review does not prove

No Gradle task ran, so #239 was not re-tested here and the S3 test failures were read from CI, not
reproduced. No host was reached: the canonical vs non-canonical answer split is read from
`HermesConversation`/`HermesGateway`, not observed on a socket, and whether any real dashboard is
non-canonical while supporting `server_requests` is an inference from the two independent flags
(`canonicalSessions` and the accepted capabilities announcement). The screen semantics were compared
by reading, not by running a stream.
