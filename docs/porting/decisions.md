# Porting decisions

Every non-trivial triage decision, so a later session does not re-litigate it.

| iOS sha | Decision | Reason |
|---|---|---|
| `52326039` | ported | 403 must show the server's reason; 401 owns the password copy (iOS #333) |
| `46a34d6c` | ported | plain HTTP allowed for `.ts.net` MagicDNS and single-label LAN hosts (iOS #783) |
| `ce911562` | ported | terminal content fence: tokens queued after `done` cannot re-enter the transcript |
| `b5900d19` | **skip-platform** | fix targets LDSwiftEventSource swallowing `onError`. OkHttp delivers `IOException` already, and a clean EOF is classified by `ChatStreamRecoveryPolicy` — two existing tests assert that contract |
| `b1d2edfa` | **skip-platform** | OkHttpClient is already shared (`client.newBuilder()` in both clients) |
| `a8cb5b67` | blocked-transport | copy change is for Hermes-host users; revisit with F3/F4 |
| `f56f4df8` | blocked-transport | "replace webui server with dashboard" only exists on the Hermes-host path |
| `11726d7b`, `99c19151` | todo | cache fixes target a different storage engine; inspect the Room DAOs in B3 |
| `f1ab1186` | ported | sign-in uses a no-redirect client and follows only same-origin redirects; a 307/308 never replays the password elsewhere (iOS #1282) |
| `1a9f409b` (attachments) | ported | a staged attachment keeps a durable app-owned copy under `filesDir/composer-drafts`, and a reopen re-uploads that copy against the current session instead of trusting the persisted host path — uploads live in a per-session inbox the server drops with the session. A copy that is gone (or whose name is not a plain file name) is dropped with a banner; an unreadable copy, or a re-upload that fails, keeps its record for the next open. Copies are reclaimed on send, on remove, on clear, and by a 7-day age-gated sweep. `ComposerDraftAttachmentStore`, `DraftAttachmentRestorePolicy`, `PersistedDraftAttachment`; 11 unit tests |
| `1a9f409b` (settings) | **skip-platform** | iOS snapshots model/reasoning/profile/workspace only for a *new-chat* draft context and replays them after the live config loads. Android never holds a new-chat composer: `SessionListViewModel.createSession` asks the host for a session first, then `ChatRoute` opens it, so every composer is an existing session whose configuration comes from the server |
| `75211ad0` | ported | one policy owns both turn-end git decisions (`ChatGitControlsVisibilityPolicy`): the Settings toggle plus the repository, streaming and latest-message-role gates, so no transcript surface can re-derive them. Android never shipped iOS's inline Commit control and its composer has no branch picker — committing lives on `GitRoute`, reached through the toolbar git button the same toggle hides — so `showsInlineCommitButton` encodes the rule for a future inline control while the recap gate is live. The Settings footnote now names the commit controls and the file changes recap |
| `c9b70dc2` | ported | the browsed Board survives relaunch per server. `LocalSettingsRepository` implements `KanbanBoardSelectionStore` under `kanban.selectedBoard::<serverId>` — the same per-server DataStore key shape as `show_cli_sessions::<serverId>`, no new store — and `KanbanBoardRestorePolicy` owns the decision, so `KanbanLabViewModel` only restores a saved slug for the server that saved it and only while the fresh `GET /api/kanban/boards` list still contains it; a stale slug is cleared and the cold load falls back to the server's current Board. Browsing still never calls `POST /api/kanban/boards/{slug}/switch`, so the shared active Board is untouched. 5 policy + 5 ViewModel tests (iOS #339) |

### B2 triage — behaviour already present on Android

The port author solved several iOS issues differently; porting them again would be duplicate work.

| iOS sha | Evidence in `android/` |
|---|---|
| `057c67a3` | `ChatViewModel.handleStreamTransportError` clears `error` when recovery starts; the confirmed-recovery path clears `notice` |
| `6167cc9a` | recovery notice resets to `Idle`/`null` once transport activity is fresh (`ChatViewModel` liveness block) |
| `fb9d6257` | `SseReplayCursor` + `after_seq` replay in `ChatRepository.stream`/`replayAfterSeq` |
| `0264674a` | `StreamRecoveryBackoffPolicy` retries up to `MAXIMUM_STREAM_RECOVERY_ATTEMPTS = 6` |
| `2f20d9bf` | ported | a single-backtick span holding only `MEDIA:<path|url>` is delivered; `MEDIA:` and `MEDIA:<relative>` stay code (`TranscriptMedia.kt`) |
| `ac28f614` | ported | a bare `MEDIA:` token inside inline code stays literal — the parser now excludes inline-code ranges, like the file-URL branch already did |
| `54b1eff3` | ported (message only) | 409 `agent_runtime_stale` explains that Hermes was updated under WebUI and asks for a restart; the "Copy fix prompt" affordance is deferred to the chat UX batch |
| `8f2044c4` | ported | attachment without a caption is sendable: `ComposerSendAvailabilityPolicy` gates the composer and `send()` no longer returns on blank text when attachments are staged |
| `ec08613f` | ported | the composer error banner has a dismiss control (`ChatViewModel.clearError()` + `InlineNotice.onDismiss`); the next draft edit already cleared it. Needs a device smoke test. |
| `3225a890` | ported | reasoning effort is a session setting: `/api/reasoning` now carries `session_id`; a blank session fails locally with the iOS copy instead of a server 400 |
| `c6cb3a95` + `28895f2d` | ported (behaviour, not files) | iOS owns a LaTeX formatter; Android delegates to Markwon/JLatex. `MarkdownMathEscaper` applies the same boundary rules (opener not before space/digit, closer not after space, body must look like maths, unclosed opener never pairs, code spans/fences untouched) and escapes currency `$` before Markwon sees the text. Rendering itself needs a device smoke test. |
| `74d220df` | ported | a refused steer (or a failed steer call) queues the message with `queueDraft` and explains it via `SteerFallbackPolicy`; it never cancels the run. Final `2.2.0` will take a fresh versionCode instead of the originally reserved 43, which this RC used. |
| `b1605f91` | already-present | `ChatPendingStateStore` persists the composer draft (plus queued drafts and attachments) under SHA-256 of server URL + session, `updateDraft` debounces through `ChatDraftPersistencePolicy`, and `load()` restores it — the per-server/per-conversation behaviour iOS added in #289. |
| `d4201689` | ported | mid-run routing is decided by `StreamingSendRouter`: a file-only draft is queued for any configured behaviour (steering empty text was impossible), text still follows Steer/Queue/Interrupt. 4 unit tests. |
| `3d8be3ab` | ported | the composer no longer disables itself while the transcript comes from cache (`isViewingCachedData`); drafting offline works and the draft is persisted, sending stays gated. Needs a device smoke test. |
| `6c96d1dd` | skip-platform | Android has no transcript fold layer and no `delegation_completion` handling — every message is its own row, so the folding bug (#1706) cannot occur. |
| `62aee355` | skip-platform | the empty trailing button is a SwiftUI `ToolbarItem` artefact; Compose composes actions conditionally, so there is no blank cluster to remove. |
### F3 transport

| iOS sha | Decision | Reason |
|---|---|---|
| `7801a098` (#775) | **port-1to1 — transport half** | iOS sends `client.capabilities {server_requests: true}` as the first frame after `gateway.ready` and refuses to let a screen write before the handshake returns; without it the host withdraws approvals, answers clarify empty and skips sudo/secret. `HermesHandshakePolicy` + `HermesSocketClient` now do the same: `send()` returns null until `Ready`/`Attached`, the announcement goes out immediately after ready, and any JSON-RPC refusal is recorded as `HermesCapabilities.Unsupported` without failing the socket (an older host connects as before). The keepalive half already existed as `HermesHeartbeatPolicy`. The commit's Bots half (`thinking.delta` spinner text, `reasoning.available` consumed) stays open for F5 — the row keeps `port-1to1` until then. |
| `e26e4566` (#1430, fixes #1372) | **port-1to1 — transport half** | iOS `HermesGateway.probe()` sends one `gateway.ping` after a network-path change and treats any frame within `probeDeadline` (8 s) as alive; silence ends the socket as `.transport`. Ported as `HermesProbePolicy` (deadline + the literal `"probe"` id frame) and `HermesSocketClient.probe(deadlineMillis)`: a background send thread runs beside the deadline so a blocked write cannot hold it off, concurrent callers share one ping and one answer, `LOST` closes the socket once (`Disconnected` + one `onFailure`) and a stale socket's callbacks are dropped by a generation counter (iOS `generation`). `HermesNetworkPath.publishesChangeFrom` ports `NetworkPathSnapshot.publishesChange` — first path is news only when offline, a flip is news, an interface change is news only while satisfied — so the Android `ConnectivityManager` callback in F4 can debounce before probing. The commit's `BotReconnectSchedule` (offline hold + retry on return) is **not** ported yet: no Android bot screen or socket consumer exists (the module is not an app dependency until F4), so there is nothing to schedule; it attaches in F5 beside the bot screens. Row closes as `done` for the transport behaviour. |
| `e26e4566` (harness) | test-only | `HermesSocketClientTest`'s `MockWebServer.close()` in `@After` can throw "Gave up waiting for queue to shut down" when a graceful WebSocket close is still queued under CPU load (5 s idle wait). The teardown now swallows that artefact; every assertion still gates the test. No production contract changed. |
### ADR — transport ↔ chat boundary after #19 and #20

**Decision: APPROVE the boundary as drawn.** `:core:hermes-transport` stays a pure-JVM library, `android/app/.../data/transport/` is the only layer that knows the JSON-RPC frame shape, and `ui/chat/` speaks `HermesEvent` + `HostSessionState` only. `HostChatSession` is the single owner of attach → resume → detach → close.

**Why** — the three questions asked of #19 and #20 all answer the same way:

1. **No Compose or Android class on either side of the seam.** `android/core/hermes-transport/build.gradle.kts` applies `org.jetbrains.kotlin.jvm` and depends on `kotlinx-serialization-json` + `okhttp` only, so `android.*` and `androidx.compose.*` are not even on its compile classpath; a grep of its `src/` finds zero hits. The four new files #19 adds under `data/transport/` import `kotlinx.*`, `okhttp3.OkHttpClient` and `com.uzairansar.hermex.transport.*` — no framework type. `HermesSocketHostTransport` hands the socket the app's `OkHttpClient` (cookies, Tailscale DNS, headers) and nothing else, which is the right amount of app knowledge for that layer.
2. **The chat layer never sees a socket frame.** `ChatRepository.hostSessionEvents()` is `Flow<HermesEvent>`; `ui/chat/ChatViewModel` gained exactly one core import (`HermesEvent`) in #20 and `HostTranscriptStream` consumes the same type. `HermesServerFrame`, `HermesFrameCodec`, `HermesSocketClient` and `HermesMethod.SessionResume`/`SessionDetach` appear above `data/transport` only in `HostTranscriptStreamTest`, where decoding real host JSON is the point of the test — that is coverage, not coupling.
3. **One place knows the sequence.** In #19, `HostChatSession` is the only production writer of `session.resume` and `session.detach`, the only reader of `subscription_id`, and the only caller of `ChatHostTransport.open`/`close`; `ChatRepository.openHostSession`/`closeHostSession`/`hostSessionEvents` forward and add no protocol of their own. iOS splits this across `HermesGateway` + `BotClient`; merging the two into one app-layer class is a simplification, not a leak, because the transport beneath it is a dumb socket with a send gate. `HostSessionState` keeps the app-facing state free of frame vocabulary.

**What it forbids** —
- No `android.*`, `androidx.compose.*` or `androidx.lifecycle.*` import in `:core:hermes-transport` or in `data/transport/`. The module must stay runnable as a plain JVM library so transport tests need no Robolectric.
- No `HermesServerFrame`, `HermesFrameCodec`, `HermesSocketClient`, `HermesMethod.SessionResume` or `HermesMethod.SessionDetach` in `ui/` or in `data/repository/`. Above `data/transport` the vocabulary is `HermesEvent` and `HostSessionState`.
- No second attach/detach state machine, and no `ChatHostTransport` held by a view-model. A screen that wants a chat socket calls `ChatRepository.openHostSession`; it never calls the transport itself.
- No new `session.*` request written from a repository or a view-model. A new session call is a method on `HostChatSession`, next to the ones already there.

**Reviewer check** — three greps, all of which must come back empty:

```sh
grep -rn '^import android\.\|androidx\.compose\|androidx\.lifecycle' \
  android/core/hermes-transport/src android/app/src/main/java/com/uzairansar/hermex/data/transport
grep -rn 'HermesServerFrame\|HermesFrameCodec\|HermesSocketClient' android/app/src/main/java/com/uzairansar/hermex/ui
grep -rn 'SessionResume\|SessionDetach' android/app/src/main/java | grep -v 'data/transport/HostChatSession.kt'
```

plus one read: if a diff adds a socket call, the call site must be `HostChatSession` — anything else is the boundary moving.

**Accepted escape hatch, recorded so it is not re-litigated.** `HermesEvent.payload` stays a `JsonObject` on purpose (`HermesEvent.Other` must not drop a frame an older build does not model), so a consumer may read a key the sealed type does not carry: `HostTranscriptStream` reads `payload["status"]` to pick `HostTurnOutcome`. That is allowed, with one condition — the key is then part of the chat's contract, so when `status` grows a value the typed field is added in `:core:hermes-transport` and the mapping moves there, rather than a second string comparison appearing in `ui/chat`. `HostTranscriptStream`'s own `HermesReplayWindow` is accepted too: it mirrors iOS, where `deltasInRebuild` sits in `HermesChatTurnCoordinator`, and it keeps the transcript idempotent for a caller that bypasses `HostChatSession`. `HostChatSession`'s window runs first, so the UI copy must never be the only guard — a change that drops `replay.isDuplicate` from `onFrame` is a regression even though the tests would still pass.

**Merge note.** #19 and #20 each add `implementation(project(":core:hermes-transport"))` to `android/app/build.gradle.kts` at different offsets. After both land the line is declared twice; Gradle tolerates it, but one should be dropped on the next touch of that file.

### ADR-12 — the socket ends at `data/transport`; the chat state begins in `ui/chat`

Status: accepted for the F4 wiring (issue #12). This ADR is normative: when it and
the team ROLES doc (removed) disagreed, this section would have won.

**Decision.** `:core:hermes-transport` answers *delivery* questions only — may a write go out, did the
host accept the handshake, is this frame a duplicate, is the socket still alive. The chat layer
answers *meaning* questions — what the frame does to the transcript, whether the turn retries, what
the screen shows. The two meet in exactly one adapter under `data/transport/`, which maps a
`HermesEvent` onto the event feed the chat already consumes. Nothing else imports both sides.

| question | owner | evidence in the tree |
|---|---|---|
| may a write go out yet? | transport | `HermesSocketClient.send` returns null until `Ready`/`Attached` (`HermesHandshakePolicy`) |
| did the host accept `client.capabilities`? | transport | `HermesSocketClient.capabilities` (`HermesCapabilities`) |
| is this frame a repeat around a rebuild? | transport | `HermesReplayWindow.isDuplicate(seq)` / `adopt(seq)` |
| is the socket alive after a network change? | transport | `HermesSocketClient.probe` + `HermesProbePolicy` |
| what does `message.delta` add to the transcript? | chat | `ChatViewModel` stream block, `pendingStreamingAssistantText` |
| may queued content still reach the UI after `done`? | chat | `ChatStreamContentFence` |
| should the turn reconnect, and how often? | chat | `ChatStreamRecoveryPolicy`, `ChatStreamLivenessPolicy` |
| is a draft sent, queued, steered or interrupting? | chat | `StreamingSendRouter`, `ChatViewModel` queue |

**Why.** The F3 module is finished and tested on the JVM (`MockWebServer`, 59 unit tests) but
`android/app` still declares no dependency on it — verified: `android/app/build.gradle.kts` has no
`project(":core:hermes-transport")`. So the F4 wiring PR is the first change that touches both
layers, i.e. exactly the tick in which two agents would otherwise both edit `ChatRepository.kt`
(where `stream()` and the socket must coexist) and `ChatViewModel.kt` (4263 lines, already the
largest file in the app). Fixing the seam before that PR keeps the split testable: transport stays
free of Android types, and the view model gains a feed, not socket bookkeeping.

**What it forbids.**

1. **No socket above `data/`.** `ui/chat/**` must not construct `HermesSocketClient`, hold a
   `WebSocket`, or import `okhttp3` for the socket. `ChatViewModel` receives a `Flow`, never a
   connection. `HermesSocketClient` is instantiated in the repository/adapter layer only.
2. **No transcript in the module.** `:core:hermes-transport` must not gain a message list, a
   transcript row, a screen state or any Android type. Its whole job is frames plus the four
   questions in the table above.
3. **One translator.** `SseEvent` (the chat's event vocabulary, in `core/network`) must not appear in
   `:core:hermes-transport`, and `HermesServerFrame`/`HermesEvent` must not appear in `ui/chat/**`.
   `HermesEvent.Other` stays the fallback path: an unknown host event is delivered with its raw
   payload, never dropped, never a crash on an older build.
4. **One turn-retry loop.** The transport may reconnect a socket (`HermesHeartbeatPolicy`, `probe`)
   but never retries a turn. `ChatStreamRecoveryPolicy` (max 6 attempts) plus
   `ChatStreamLivenessPolicy` stay the only place that decides a turn is stuck. A second backoff in
   the adapter is the bug this rule exists to prevent.
5. **`SseEvent` keeps its name through F4.** The wiring PR maps socket events onto the existing type
   so `ChatViewModel`'s `when (event)` block is untouched; a rename is a separate PR with its own
   diff. Otherwise the wiring cannot be reviewed against the SSE path.
6. **Both dialects stay.** WebUI servers remain SSE-only (`docs/porting/android-notes.md` row 1):
   the adapter chooses a source per host, and neither `SseStreamClient` nor `HermesSocketClient` is
   deleted for the sake of the other.

**File ownership.** One writer per path; a change needed outside your row is a PR comment to the PM.

| path | owner | may not |
|---|---|---|
| `android/core/hermes-transport/**` | dev-transport | hold transcript or screen state |
| `android/app/src/main/java/**/data/transport/**` (new) | dev-transport | decide retries, pacing or fences |
| `android/app/src/main/java/**/core/network/**` (`SseStreamClient`, `SseEvent`, `SseReplayCursor`) | dev-transport | gain a `HermesEvent` import |
| `android/app/src/main/java/**/data/repository/ChatRepository.kt` | dev-chat | open a `WebSocket` directly (go through `data/transport`) |
| `android/app/src/main/java/**/ui/chat/**` | dev-chat | import `okhttp3` or `com.uzairansar.hermex.transport` |
| `docs/porting/decisions.md`, this section | architect | edit feature code |

### B2 batch 1 — logic-or-ui rows (`sprint/chat-9-b2-batch1`)

Six rows from the top of `docs/porting/b2-triage.tsv`, each read in the iOS tree at
`/tmp/ios-2.2` (v2.2.0) before the Android side was judged. `ChatViewModel.kt` and
`ChatRoute.kt` belong to the approvals wiring this tick, so a row that needs either is
`todo`, not ported.

| iOS sha | Status | Mechanism (iOS) | Evidence in `android/` |
|---|---|---|---|
| `b1da6b40` (#1760) | **blocked-transport** | `ChatView` routes `/rollback` to the host's rollback calls so a Webapp host stops answering the literal text with a refusal | no `/rollback` on this side at all: `grep -rn rollback ui/chat/` matches only `ChatGitViewModel`'s staging rollback and the app-icon selector. The transport has no rollback method (`:core:hermes-transport` `HermesMethod`), and the WebUI chat route is the only send path, so there is nothing to route to until a host call exists |
| `8638ab9d` (#1709) | **done** | `HermesConversation.draftKey(server:connectionID:lineageRoot:)` keys a **new session** by its working folder, so New Session in each project keeps its own unsent draft (#1683) | the draft key is `"$serverId\u0000$sessionId"` built in `ChatRoute.kt:256` and consumed by `ChatPendingStateStore` (`ChatViewModel.kt:187`); it has no folder component. Folding the folder in needs those two files, not an isolated one |
| `18529cac` (#1697) | **todo** | `ImageLightboxView` adds the share sheet to the full-screen image viewer | there is no image viewer: `grep -rln Lightbox ui/` is empty, images render inline in `MarkdownText` and as attachment previews. A share affordance needs a new screen first |
| `af09b867` (#1680) | **port-1to1** — policy half | `ChatScrollPolicy.FollowLatch` + `resolveFollow`: an explicit jump (send, Stop & send, arrow tap) sets `ignoresCoastingGesture` so momentum from a fling that was still coasting cannot switch follow off; a settle away from the bottom keeps the latch. The arrow itself is `showsScrollToBottomButton` = `!isNearBottom && (!isStreaming || !isFollowing)` | `TranscriptAutoScrollPolicy.kt` gained `TranscriptFollowLatch`, `TranscriptFollowEvent`, `resolveTranscriptFollow`, `transcriptFollowAfterSend` and `transcriptShowsScrollToBottom`; `transcriptFollowState(Boolean, …)` is now that reducer, so its four existing assertions still hold. The arrow's condition already existed inline at `ChatRoute.kt:1149` and matches iOS. Tests: `TranscriptFollowLatchTest` (8). **Not wired:** `onSend`/`onStreamingSend`/the arrow still set raw booleans at `ChatRoute.kt:1114-1163`, so the coasting case only becomes real when that call site takes the latch — tracked by the ChatRoute owner |
| `b3395ace` (#1628) | **port-1to1** — math-scan half | `MarkdownMathLayoutCache`: an `NSCache` (240 entries) of the segmented layout keyed by the body, `maxCachedCharacterCount = 100_000`, and an `uncachedLayout` for the streaming path | `MarkdownMathEscaper.escapeCurrencyDollars` re-ran the whole `$` scan for every render pass of every reply. It now memoises into an access-ordered `LinkedHashMap` with the same bounds (`MAX_CACHED_ENTRIES = 240`, `MAX_CACHED_CHARACTER_COUNT = 100_000`, thread-safe, oversized bodies take `escapeCurrencyDollarsUncached`). Tests: `MarkdownMathEscaperCacheTest` (5), including an eviction case. The commit's other two halves — reasoning chunking and image decoding — have no Android counterpart (`grep` finds no reasoning-group helper and no decoded-bitmap cache); they belong to the transcript-row batch and this row stays open for them |
| `da70c38d` (#1514) | **todo** | `ChatScrollPolicy.ReflowAnchor` + `reflowAnchor(readingLineY:isAtTop:rowFrames:)` / `reflowReadingLineY`: keep the same *fraction* of the row under the reading line through a rewrap | no reflow code exists (`grep -rn reflow` is empty); `TranscriptAutoScrollPolicy` has only near-bottom, bottom-visible and reading-older rules. Compose anchors a `LazyColumn` by item key, not by a fraction within a row, so the port needs the list-state observer in `ChatRoute` |

### ADR-13 — attachments stay a transport primitive; the chat owns the params
Status: accepted after PR #40 (`file.attach`, #5). Amends ADR-12 rule 3's import line.

**Decision.** `file.attach` is a protocol call, not a chat feature. `:core:hermes-transport` owns the
name (`HermesMethod.FileAttach`) and nothing more; `data/transport/HostChatSession.fileAttach(params)`
is a generic keyed write: caller-built `JsonObject` in, `FileAttachReply` out (`Accepted`,
`Refused(code, message)` verbatim, `Unavailable`). `ui/chat/AttachmentAttachPolicy` alone builds those
params (`path` + `mime`), holds `4001` and turns a reply into copy; upload stays plain REST.

**Why.** The host enforces the key set, so the key set is a semantic contract with one owner and one
test; the socket needs only "write X, settle on the reply to X", which keeps transport JVM-testable
without a composer. #29 took the same shape for `approval.respond` / `clarify.respond`, so socketless
constants and builders — `HermesMethod`, `HermesCalls` — are allowed in `ui/chat`; ADR-12's ban names
that allow-list, not the whole package.

**What it forbids.**
1. **No attachment semantics in transport.** No `path`, `mime`, `4001`, filename or session-id
   knowledge in `:core:hermes-transport` or `data/transport/**`; a reply is a code, never copy.
2. **No second param builder.** Only `AttachmentAttachPolicy.params` builds these params; nothing
   else assembles the map inline, and no third key is ever added to it.
3. **No frame above `data/`.** `ui/chat/**` may not import `HermesSocketClient`, `HermesServerFrame`
   or `okhttp3`; the allowed surface is `HermesMethod`, `HermesCalls` and the event vocabulary.
4. **No unsettled keyed write.** A reply await settles on socket loss or a deadline:
   `HermesSocketClient` drops pending callbacks uninvoked, so `fileAttach` hangs on a mid-attach drop.

### ADR-14 — the durable copy of a staged attachment is a draft artifact, not a transport one

Status: accepted after PR #71 (`1a9f409b`, #31). Extends ADR-13; amends no rule of ADR-12's
transport half, because the change lands entirely above it.

**Decision.** The seam still holds. PR #71 adds one owner — the *durable copy* of a staged
attachment belongs to the draft record in `ui/chat` — and hands transport nothing new.
`:core:hermes-transport` still owns only the protocol words (`HermesMethod.FileAttach`,
`HermesAttachment(path, mime)`, `HermesCalls`' `attachments` array) and is still byte-blind and
file-blind: `core/hermes-transport/src/main/kotlin` has no `java.io` or `java.nio` import, and no
`draft`, `upload`, `attachment`-lifecycle or `filesDir` knowledge. `data/transport/**` was not
touched by the PR; the six files there are the same six. Everything PR #71 adds —
`ComposerDraftAttachmentStore`, `DraftAttachmentRestorePolicy`, `PersistedDraftAttachment`, the
restore pass in `ChatViewModel` — sits above `data/`, plus one wiring line at `ChatRoute:257`.

The three questions asked of it:

1. **Does chat reach into transport internals?** No. `ComposerDraftAttachmentStore.kt` imports
   `java.io.*`, `kotlinx.serialization.*` and `core/model/UploadResponse` only; PR #71 adds no
   `transport` symbol to `ui/chat`. The restore pass re-uploads through the *existing*
   `hostAttachmentUploader(repository, sessionId)` → `ChatRepository.upload` + `attachHostFile` →
   `HostChatSession.fileAttach`, i.e. the same route a first attach already takes, with the same
   `if (repository.canOpenHostSession)` dialect split as `ChatViewModel:1502`. No socket call is
   written from the view model, and no frame type appears.
2. **Does it duplicate persistence that belongs in transport?** No — transport has no persistence
   to duplicate, by ADR-12 rule 2. The draft document is already `ChatPendingStateStore`'s,
   keyed by SHA-256 of server URL + session; PR #71 adds a `draftAttachments` field and lifts the
   class behind `ChatPendingStatePersisting` so a fake can stand in. The copy is not a socket or
   session cache: it exists because the *host's* upload inbox dies with the session, which is a
   fact the chat acts on and transport never needs to model.
3. **Does chat hold bytes where `file.attach` should map a file?** No. The primitive maps a path
   (`path` + `mime`, ADR-13 rule 2); the bytes never approach it. A copy is read only to re-run
   the plain-REST upload, and the persisted `UploadResponse.path` is deliberately never a restore
   source — that refusal *is* the fix, not a leak.

**Why.** The two lifetimes are different, and mixing them is what would break the seam. A host
socket is open → attached → detached per composer open; a draft outlives every one of those, and
outlives the session it was written in. Binding bytes to the socket would make transport stateful
and cost it the JVM-only, no-Robolectric test story ADR-12 buys (`MockWebServer`, no Android
types). Binding bytes to the session inbox is what iOS `1a9f409b` fixed: the server drops the
inbox with the session, so the reference survives while the file does not. Keeping the copy in an
app-private directory that only the draft record names is the smallest thing that makes a reopen
sound, and every failure mode the PR chose — banner, retry-on-next-open, an awaiting-restore
record kept out of the composer strip so a dead path can never be sent — is decidable above the
seam without transport knowing a copy exists. The settings half of the same iOS commit is
`skip-platform` (Android holds no new-chat composer), so it moves nothing either.

**What it forbids.**

1. **No copy knowledge in transport.** No `java.io`/`java.nio`, `File`, `filesDir`, plain-name
   validation, `composer-drafts`, retention window or sweep in `:core:hermes-transport` or
   `data/transport/**`. `HermesAttachment` keeps `path` + `mime` and gains no third key.
2. **No draft state in transport, and no socket state in the record.** A socket drop must not
   delete a copy; a detach must not be what triggers a sweep. `PersistedDraftAttachment` must not
   gain a session id, subscription id, `FileAttachReply` or socket state — its fields stay the
   `UploadResponse`, the copy's `fileName`, and `awaitingRestore`.
3. **No second upload/attach route.** The restore pass goes through
   `HostAttachmentUploader.uploadAndAttach` like every other attach; a restore that POSTs
   `/api/upload` or writes `file.attach` on its own is the boundary moving. `UploadResponse.path`
   is never a restore source, and the composer strip may not show a record whose copy has not
   been re-attached this open.
4. **A sweep may only delete a copy it can prove unreferenced by *every* draft.** The store is
   constructed once for the app (`ChatRoute:257`, `filesDir/composer-drafts`) but both call sites
   pass `referencedDraftAttachmentCopies()` — the opening view model's records only
   (`ChatViewModel:1399`, `1434`, `1484`). Opening chat A therefore deletes chat B's copies once
   they are 7 days old, and B reopens with "no longer available". Until the referenced set is the
   union over all draft documents, or the directory is scoped by the draft key, the age-gated
   sweep must not run with a single draft's references. This is a chat-layer defect, not a
   boundary one; it is recorded here because the copy's ownership is what makes it wrong.

**Reviewer check.** Two greps must stay empty, and one read decides the rest:

```sh
grep -rn 'java\.io\|java\.nio\|filesDir\|composer-drafts' \
  android/core/hermes-transport/src android/app/src/main/java/com/uzairansar/hermex/data/transport
grep -rn 'HermesSocketClient\|HermesServerFrame\|HermesSocketHostTransport' \
  android/app/src/main/java/com/uzairansar/hermex/ui/chat/ComposerDraftAttachmentStore.kt
```

The read: a diff that restores an attachment must route it through `hostAttachmentUploader` and
must not read `record.upload.path` as a file location. A copy referenced by a field other than
`PersistedDraftAttachment.fileName` is the boundary moving.

### ADR-15 — a push preview is opened in the notification layer; transport never sees a key

Status: accepted after PR #77 (`23e00ad5`, #49). Adds a path that never enters ADR-12's tree: a relay
push is not a socket frame.

**Decision.** Decrypting a relay preview belongs to the platform/notification layer,
`android/app/src/main/java/com/uzairansar/hermex/push/`, and to nothing else. `PushPreviewCipher`
opens the sealed blob in memory, `RelayPushContent` decides title/subtitle/body,
`AndroidRelayPushNotificationSink` posts it, `RelayPushTap` turns `install_hash` + `session_id`
into a `hermes-agent://chat` URI. `:core:hermes-transport` and `data/transport/**` gain no line:
the blob arrives on FCM's `data` map, which is not a `HermesServerFrame` and never becomes a
`HermesEvent`.

| layer | may know | may not know |
|---|---|---|
| `push/**` | install hash, preview key (in memory), sealed blob, AAD, session id, banner copy | write `PushPairingStore`, keep or log plaintext, open a socket |
| `ui/` (routing, notification policy) | `serverId` + `sessionId` from the tap URI | keys, sealed blob, preview text |
| `data/**` (`SecretStore`) | it stores an opaque document | which field is a preview key |
| `:core:hermes-transport`, `data/transport/**` | nothing about push | any of the above |

**Why.**

1. *Not a transport fact.* ADR-12's four questions are delivery questions about one gateway socket;
   "what does this blob say" is asked by the relay's push, after that socket is gone.
2. *Not `data/`'s either.* `data/` is where a *frame* meets the app's feed; a push has no frame, only
   a banner, and the copy limits, `previews` toggle and notification id are the notification layer's.
3. *The chat layer never needs the plaintext.* iOS opened the preview before navigating because the
   bot lived inside the ciphertext; the relay sends `session_id` beside `sealed`, so a content-free
   banner still lands on its conversation.

**What it forbids.**

1. **No key material outside `push/`.** No `preview_key`, `install_key` or `install_hash` in `ui/`,
   `core/network/`, `data/` or `:core:hermes-transport`; a `PendingIntent` carries the destination
   URI only — no plaintext, no blob, no key (`AndroidRelayPushNotificationSink:97`).
2. **One decryptor.** `PushPreviewCipher` is the only code that opens a sealed preview and
   `AAD_PREFIX` the only copy of the AAD string. `SecretStore`'s AES-GCM stays a document store,
   not a second preview path.
3. **No plaintext above the banner.** Nothing stores `RelayPushPreview`/`RelayPushContent`, gives it
   a codec, or prints it: both redact `toString`, neither has a writer. A screen state, draft record
   or DataStore entry holding preview text is a regression even when tests pass.
4. **Push reads the pairing document and never writes it.** No received notification may flip
   `preferences.previews`, re-register a token or mint a key; that is `PushPairingState`'s path.
5. **One tap builder.** `RelayPushTap.uri` is the only place a push assembles `hermes-agent://chat`,
   re-parsed through `parse` before it reaches a `PendingIntent`.

**Finding: `PushPreviewCipher.open(sealed, previewKey, installHash)` is public and skips the trust
check** (`PushPreviewCipher.kt:50`; the check that the key belongs to the pairing the payload names is
`:42`). Its doc invites "a future intake" to reuse it, so the rule that stops server A's blob being
opened with server B's key lives only in the overload a caller would bypass. Recommendation: make
that overload `internal` (tests are friends of `main`) or fold the check into the one public entry.

**Finding: the layer has no production caller.** `AndroidRelayPushNotificationSink` appears in no
other file, `android/app/build.gradle.kts` declares no `firebase-messaging`, and `AndroidManifest.xml`
has no `MESSAGING_EVENT` service. Recommendation: the intake PR passes the relay's raw `data` map to
`post` (no pre-decode, no shared model in `data/`) and keeps the service in `push/`.

**Finding: two owners of the chat URI.** `AndroidBotTurnNotificationSink.kt:89-96` builds the same
URI with `Uri.Builder` that `RelayPushTap.kt:24-26` hand-encodes, both of which must match
`HermexApp.kt:726`'s `Uri.encode`. Pre-existing; recommendation: one `chatUri(serverId, sessionId)`.

**Reviewer check.** One grep must come back empty; and a diff that opens a preview calls
`PushPreviewCipher.open(payload, pairing)` with a pairing already selected from `PushPairingStore`,
and leaves `PushPairingStore.save` untouched.

```sh
grep -rn 'preview_key\|install_key\|install_hash\|hermex-preview-v1\|RelayPushContent\|PushPreviewCipher' \
  android/core/hermes-transport/src android/app/src/main/java/com/uzairansar/hermex/{data,ui}
```

## Shared model picker (ios 2739afe3 + b4f1d4b4)

Android keeps one picker implementation in `android/app/src/main/java/com/uzairansar/hermex/ui/shared/SharedModelPicker.kt`:

- `ModelPickerSelection` — pure selection/mapping policy: case-insensitive `(modelID, providerID)` matching, bare model ID = "server default" wildcard, provider-grouped catalog with provider display names, query matching on title/ID/provider.
- `SharedModelPickerSurface` — the single list body (search field, collapsible provider groups, shared row geometry, checkmark pill, empty/error/loading states). The composer injects its custom-model entry and favorite/delete actions; Settings > Default Model injects the custom-model ID field and save action.
- `ProfilePickerSelection` + `SharedPickerRow` — the Default Profile sheet uses the same row geometry and the same selection rule, with the "Server Default" badge kept distinct from the current default.

Deviations from iOS, per the functional-parity rule:

- The composer opens a `ModalBottomSheet` and Settings keeps an `AlertDialog` (iOS uses one `.sheet` preset pair). Sharing is at the surface/policy level, not the container, so existing dialog chrome and test tags stay stable.
- The iOS empty/load-failure `ContentUnavailableView`s become in-list empty states with the same localized copy; there is no `.searchable` nav-bar search, the shared search field stays inline.
- Profile glyphs resolved from `profile.provider` are not drawn on Android; the row keeps the provider in its details line instead.
- Persistence keys, send-time resolution and both save paths are untouched.

### ADR-16 — a bot's face and name are the host's look block, resolved once in `ui/bots`

Status: accepted after PR #85 (`492afe81`, #38). Adds a read path that never enters ADR-12's tree:
a roster row is not a frame, and an avatar asset is not a socket call.

**Decision.** A bot's display identity and face come from the host. `ui/bots` owns the seam end to
end: `BotIdentity.resolve` (`BotIdentity.kt:42-51`) turns a `ProfileSummary` into a title and a
description, `BotRoster.fromProfile` (`BotSummary.kt:52-71`) is the only builder of `BotSummary`,
and `BotAvatarStore` (`BotAvatarStore.kt:18`) is the only cache of avatar bytes — keyed by
`(serverId, profileId)` plus the host's look revision, memory only.
`:core:hermes-transport` and `data/transport/**` gain nothing: not a method name, not a byte, not
a bitmap.

| question | owner | evidence |
|---|---|---|
| what is this bot called? | `BotIdentity` | Desktop `ui_meta["hermes-bots"].title` → `bot_title` → `display_name` → Profile name, `default` reading "Hermes" (`BotIdentity.kt:43-47`) |
| what sits under the name? | `BotIdentity` | look `description` → core `description` → Profile id (`BotIdentity.kt:50`, `BotsPreviewScreen.kt:140`) |
| does the host have a face for it? | the host's `has_avatar` | `BotSummary.kt:68`; the client never infers it |
| what is that face? | `BotAvatarPolicy` | `parseDataUrl` (`BotAvatarStore.kt:153-171`): base64 `data:image/…` only, 3 MB cap |
| may a cached face be reused? | the host's look revision | `mayReuse` (`BotAvatarStore.kt:144-145`) |
| what shows when there is no usable face? | `BotAvatarTile` | hashed-colour initial, 48dp (`BotAvatarTile.kt:48-62`) |
| what fetches the asset? | the transport, by method name only | `profiles.get_asset`; no Android method exists yet (`HermesMethod.kt:14-15`) |

**Why.**

1. *Not a transport fact.* ADR-12's questions are delivery questions about one gateway socket.
   "What is this bot called" is a render question, and the REST roster already carries the answer
   (`Dto.kt:1700-1719`), so it must stay answerable with no socket open. Putting identity behind
   `/api/ws` would blank every name on a WebUI-only host.
2. *Not `data/`'s.* `data/` maps frames and owns persisted app state; a display name is neither,
   and the cache persists nothing — the bytes die with the process, so there is no document to
   own. A `BotSummary` in `data/` would also drag Compose-adjacent types (`Avatar`) downward.
3. *Host-shaped, not invented.* iOS `BotProfile.init` reads the same fields in the same order
   (`BotConnection.swift:237-240`): `look["title"]`, then `display_name`, then the Profile name
   with `default` as "Hermes", and the description follows the title order. Android folds iOS's
   separate `title` and `name` into one `Identity.title`, and `bot_title` is the REST row's
   stand-in for `look["title"]` — no new shape, one fewer field.

**What it forbids.**

1. **One resolver.** `BotIdentity.resolve` / `BotRoster.fromProfile` is the only place a Profile
   becomes a bot title or description. No composable, view model, notification or shortcut runs
   its own `displayName ?: name` cascade, and no surface invents a second "default" label.
2. **No invented identity.** A row the host did not name is dropped (`BotSummary.kt:53`); a row
   with no text field at all shows the Profile id, and `default` shows "Hermes"
   (`BotIdentity.kt:47`). Never a generated person, handle or e-mail, never "Unknown bot", never
   an empty title.
3. **The host is the only source of a face.** No generated image, no initials bitmap, no URL
   guess (`…/avatar/<name>.png`), no Gravatar-style lookup: without a host asset the row keeps its
   letter tile (`BotAvatarTile.kt:48-62`). The tile is decorative (`contentDescription = null`,
   `BotAvatarTile.kt:41`) because the row's text is the accessible content.
4. **Bytes stop at `ui/bots`.** No `data:image`, `Bitmap`, `BitmapFactory`, `BotAvatarStore` or
   `BotIdentity` in `:core:hermes-transport`, `data/transport/**` or `data/repository/**`. The
   transport may own the method name and hand back the payload as a `String` — the ADR-13 shape of
   a protocol primitive — and nothing more.
5. **One cache, memory only.** `BotAvatarStore` is the only cache: no screen-local `remember` of an
   image keyed by name, no disk cache, no DataStore entry. A face must not survive the process;
   the host's look revision is the only invalidation anyone may trust (`MaxEntries = 256` bounds
   the rest, `BotAvatarStore.kt:134`).
6. **The cache key keeps the server.** `Key(serverId, profileId)` (`BotAvatarStore.kt:22`) exists
   so two hosts' `default` Profiles never share an image. A screen drawing one server's roster asks
   for `avatars(serverId)` (`:49`); a map keyed by Profile name alone is forbidden.
7. **A failure is silent and local.** A failed fetch ends the pass (`BotAvatarStore.kt:99-101`); an
   unusable payload drops one entry (`:112-114`). No error banner, no retry loop, no roster
   mutation, no empty state — the roster never depends on an avatar.
8. **The look block is decoration only.** Only `title` and `description` may be read
   (`BotIdentity.kt:42-50`). Pins, hides, sections or ordering in `ui_meta` are not ported and may
   not enter `BotRoster`'s filtering or sorting without their own ADR.
9. **Identity is display-only.** `BotSummary.id` stays the Profile `name` verbatim
   (`BotSummary.kt:53`) — the value the host matches sessions, `profile` fields and
   `profiles.describe` on. A resolved title may never be used as an id, key or request parameter.

**Findings** (reported, not fixed here).

1. **The avatar half has no production caller.** `BotAvatarStore` is constructed only in
   `BotAvatarStoreTest`: `grep -rn 'BotAvatarStore(' android/app/src/main/java` prints the class
   declaration at `BotAvatarStore.kt:18` and nothing else. The transport has no
   `profiles.get_asset` (`HermesMethod.kt:14-15` lists `ProfilesList`/`ProfilesDescribe` only), and
   `BotsPreviewScreen`'s `avatars` parameter (`BotsPreviewScreen.kt:39`) is never supplied at its
   only call site (`SessionListRoute.kt:312-317`), so every row paints the letter tile.
   Recommendation: the wiring PR constructs one store above the screen (app container, never a
   composable, so the cache survives the inbox closing), adds `profiles.get_asset` beside
   `ProfilesList`, and passes `store.avatars(serverId)` at `SessionListRoute:312`.
2. **Four owners of "what is this Profile called", three answers.** `BotIdentity.resolve` says
   `default` → "Hermes" (`BotIdentity.kt:47`); `SessionListRoute.kt:2087-2091` says "Default";
   `SettingsPickerModels.kt:92-95` says "Default"; `ChatRoute.kt:6559-6562` says the raw
   "default"; `ProfileShortcutPublisher.kt:26-27` is a fifth `displayName ?: name`. One bot is
   therefore "Hermes" in the Bots inbox, "Default" in the session header and "default" in the chat
   header. Recommendation: the inbox resolver wins for anything that names a *bot*; the other
   surfaces delegate to it or take an explicit label argument, and no sixth cascade is added. This
   duplicate-mapping path is what rule 1 forbids from now on; it predates #85 and is left as is.
3. **The thumbnail is decoded on the main thread.** `BotAvatarTile.kt:35-37` decodes inside
   `remember(avatar)`, i.e. on the composition thread, and `decodeThumbnail` (`:89-99`) runs
   `inJustDecodeBounds` plus a full `BitmapFactory.decodeByteArray` on a payload the store accepts
   up to `MaxPayloadBytes = 3_000_000` (`BotAvatarStore.kt:131`). iOS does it in
   `Task.detached(priority: .utility)` (`BotAvatarStore.swift:63`). Recommendation:
   `produceState`/`LaunchedEffect` on `Dispatchers.Default`, keyed by `avatar`; the JVM-tested
   store half does not change.
4. **Desktop's default face is painted as a real avatar.** iOS drops a 160×160 PNG as Desktop's
   face copy and lets the row draw its initial (`BotAvatarStore.swift:111-114`);
   `BotAvatarPolicy.parseDataUrl` (`BotAvatarStore.kt:153-171`) accepts any base64 `data:image/…`,
   so the same asset would show a grey square where iOS shows the coloured letter. Recommendation:
   port the rule into `BotAvatarPolicy` (a PNG header probe is JVM-testable) or have the host stop
   sending `has_avatar = true` for the face copy.
5. **A rejected payload is re-fetched forever.** `BotAvatarStore.kt:112-114` removes the entry when
   `parseDataUrl` returns null, so a bot whose asset is not an image — or whose look has no
   revision, which `mayReuse` also refuses — is requested again on every roster refresh. iOS keeps
   a nil-image entry with its revision for exactly this reason (`BotAvatarStore.swift:19-21`,
   `:59`). Recommendation: keep the negative result with its revision, or gate attempts per key;
   do not drop the entry.
6. **The screen's map drops the server dimension the cache keeps.** `BotsPreviewScreen` takes
   `avatars: Map<String, BotAvatarStore.Avatar>` (`BotsPreviewScreen.kt:39`) and reads
   `avatars[bot.id]` (`:111`) while the cache is keyed by `Key(serverId, profileId)`
   (`BotAvatarStore.kt:22`). Today `profileOptions` is one server's roster
   (`SessionListViewModel.kt:464`), so nothing cross-wires; the moment a multi-account roster feeds
   this screen, two `default` Profiles share one face — the collision the key exists to prevent.
   Recommendation: pass `serverId` (or the store) and let the screen call `avatars(serverId)`.

**Reviewer check.** Two greps must come back empty, and one classifies every resolver:

```sh
grep -rn 'data:image\|Bitmap\|BitmapFactory\|BotAvatarStore\|BotIdentity' \
  android/core/hermes-transport/src android/app/src/main/java/com/uzairansar/hermex/data
grep -rn 'BotAvatarStore(' android/app/src/main/java | grep -v 'ui/bots/BotAvatarStore.kt'
grep -rn 'ProfileSummary.displayTitle\|settingsDisplayName\|BotIdentity.resolve' \
  android/app/src/main/java/com/uzairansar/hermex/ui
```

Every hit of the third grep must be one of the sites ruled on in Finding 2. Two reads:
`BotSummary(` may only be constructed in `BotRoster.fromProfile` (`BotSummary.kt:61`), and a new
`avatars` argument must be `store.avatars(serverId)` — a map assembled from bare Profile names is
the boundary moving.

### ADR-17 — the hermes-agent pin lives at the repo root; Android warns in place of holding the connect screen

**Context.** iOS commit `f965bd96` (ledger row `f965bd96`, issue #39) added
`HERMES_AGENT_TESTED_SHA`: line 1 is the tested hermes-agent commit, line 2 the release its
`/api/status` reports. `BotClient.connect()` captures `version`, `BotConnection` stores it, and a
different release shows a one-line note. That screen stays open after a successful connect when
the note is showing, so the note is seen once; Done closes it.

**Decision.** Android keeps the pin and the note, through the connection it actually has:

1. `HERMES_AGENT_TESTED_SHA` sits at the repo root with the same two lines and is mirrored by
   `HermesAgentVersion.TESTED_RELEASE` (`data/connection/`); a unit test reads the file from the
   checkout and fails when the lines drift, matching `BotConnectionVersionTests`.
2. The Android app has one server connection, not a separate direct-Hermes Bot connection, so the
   release is read from the host's public `GET /health`, whose `version` iOS 2.2 reads the same way
   (`HermesUpdateClient.health`). No new endpoint is invented; `/health` is already in
   `Endpoint.kt` and the parity gate.
3. `AuthRepository` captures it during the existing connect probe and stores it on
   `ServerAccount.serverVersion` (optional, so records written before the pin decode unchanged).
   `AuthStatusResponse` keeps its shape; the probe returns `ServerProbe(status, version)`.
4. The note renders through `UntestedHermesVersionNote` on the onboarding Connect page and under
   the server row in Settings. Missing or blank `version` shows nothing.

**Deviation.** Android never holds the screen after a successful connect, as iOS does: the
onboarding flow continues into the app by design, and trapping the user on a screen the platform
treats as finished would be worse than the note landing in Settings. The note therefore appears
on the Connect page as soon as the probe reports an untested release and stays visible under
Settings → Servers afterwards. Login is never blocked either way.

**Advancing the pin.** Edit both lines of `HERMES_AGENT_TESTED_SHA` and `TESTED_RELEASE`
together; the pin test keeps them equal. Later iOS pin bumps (`1ba4db7b`, `88576881`,
`b82cd90f`, `a1d4e5c9`) stay separate ledger rows.

**Reviewer check.**

```sh
grep -rn 'HERMES_AGENT_TESTED_SHA\|HermesAgentVersion' android/app/src docs/porting
```

### ADR-18 — one registrar owns the relay credential; the banner path only reads

**Numbering.** `ADR-17` is the hermes-agent pin (merged in #93, `c4ddb0b`), so this section is
`ADR-18`. No existing ADR is renumbered or rewritten.

Status: accepted before #50 (`a2d27584`, device registration) and #51 (`f4b4f147`,
connection-screen enablement) land, so the two PRs build against one written boundary instead of
each inventing half of it. This ADR adds no code.

**Decision.** Getting an FCM registration token, telling the relay about it, and writing it down is
one unit with one owner inside `android/app/src/main/java/com/uzairansar/hermex/push/`. The
connection screen — `ui/onboarding/OnboardingRoute.kt` and `ui/settings/SettingsRoute.kt`, the two
surfaces ADR-17 already renders the untested-release note on — drives `PushPairingMachine` and draws
`PushPairingState`; it never builds a relay URL, never touches `PushPairingStore` or `SecretStore`,
and never sees a push payload. Decrypting a preview stays where ADR-15 put it: inside `push/`, at
intake, in the app process.

| layer | owns | may not |
|---|---|---|
| `push/` registrar (new, #50) | the FCM token, the relay's two device calls, the only writes to `PushPairingStore` | look at a payload, post a banner |
| `push/` intake (shipped, ADR-15) | the relay's `data` map, `PushPreviewCipher`, the banner | write the pairing document, mint a token |
| `PushPairingMachine` (shipped) | the order of enable/disable and what may be persisted | do I/O |
| `ui/onboarding`, `ui/settings` (#51) | permission request, the switch, the copy for each `PushPairingFailure` | a relay URL, a key, a token, a store |
| `data/secure/SecretStore` (shipped) | an opaque encrypted document | which field is a credential |
| `:core:hermes-transport`, `data/transport/**` | nothing about push (ADR-15) | any of the above |

#### 1. What the app persists, and where

Exactly one document. `PushPairingStore` writes the whole map under `push.pairings` in `SecretStore`
(`PushPairingStore.kt:19`, `:66`), one entry per configured server, with `relay_url`, `install_key`,
`preview_key`, `registered_token`, `prefs` and `preferences_need_sync` (`PushPairing.kt:53-60`).

`SecretStore` is the only Keystore-encrypted store in the app: `AndroidSecretStore` keeps that map as
one AES-256-GCM payload in `hermex_secure_v2` under alias `hermex_secure_v2_key` in `AndroidKeyStore`
(`SecretStore.kt:143-150`), and the old `EncryptedSharedPreferences` file (`hermex_secure`) is only
migrated *from* (`:116-130`). #50's "`EncryptedSharedPreferences` / Keystore" is therefore already
built; a second `EncryptedSharedPreferences` file, a DataStore entry, a Room row or a `ServerAccount`
field is not.

Device identity. The FCM registration token is the only device identity the app holds, and it is
persisted *only* as `PushPairing.registeredToken`, one value per server entry. `applicationId =
sk.stipecmv.hermex.pocket` (`android/app/build.gradle.kts:23`) is a build constant and is never
stored; there is no app-instance UUID, no `ANDROID_ID`, no advertising id in either tree (inference:
nothing in the iOS or Android source reads one). No new persisted field may be invented for the
relay's Android registration — see Open question 2.

One writer, serialized. `PushPairingStore.save` is a read-modify-write of the whole map (`:33-40`)
and `SecretStore`'s `@Synchronized` covers a single call, not a read → network → write sequence
(`SecretStore.kt:35-53`). iOS serializes every device write through one queue for exactly this reason
(`PushRegistrar.swift:80-82`, `:314`). So the registrar owns the store and runs enable, rotation,
disable and forget on one queue.

#### 2. What the relay sees, and must never see

It is addressed by the install key in the path, `{relay}/installs/{install_key}/devices` (push doc's
relay table; iOS `PushRelayClient.swift:152-159`), so no URL built here is ever logged, attached to
an error or shown to the user (`:44-46`): an install key in a log is a capability leak.

Registration body: `device_token`, `bundle_id`, `environment`, and `prefs` with `replies`,
`mute_subagents`, `previews`, `presence_suppression` (`push-pairing-host-api.md`; iOS
`PushRelayClient.swift:58-69`, `:161-172`). Re-registering the same token replaces that device's
preferences, which is what makes the launch refresh and a rotation idempotent.

Notification envelope, cleartext outside `sealed`: `v`, `event_id`, `thread_id`, `session_id`,
`source`, `kind`, `is_subagent`, `sent_at`, `collapse_id`, plus the blob (iOS
`PushRelayClient.swift:176-195`; the receive-side key list is `RelayPushPayload.fromData`,
`RelayPushPayload.kt:50-56`). `install_hash` is `sha256(install_key)` — an index the relay can compute
for itself, so it hides the key from APNs/FCM logs, not from the relay.

Must never see: `preview_key` (the plugin mints it and it reaches only the plugin and the phone —
iOS keeps it solely for the extension, `PushPairing.swift:14-17`; on Android only
`PushPreviewCipher` reads it), any plaintext (title, subtitle, body, `bot_name`, approval text,
transcript), the host's URL, cookie or password, and the app's other credentials. The relay is a
different host and its calls must not ride the app's authenticated client: iOS says so explicitly
("it does not go through `Endpoint`/`APIClient`", `PushRelayClient.swift:41-45`). Inference: the
relay learns the host only from what the plugin posts, never from the phone. No device identifier
beyond the FCM token — no user id, no e-mail.

#### 3. Where a preview is decrypted

In `push/`, at intake, in the app process: `FirebaseMessagingService.onMessageReceived` →
`AndroidRelayPushNotificationSink.post(data)` (`:48`) → `RelayPushContent.of` (`:48-74`) →
`PushPreviewCipher.open(payload, pairing)` (`:38-44`, AAD `hermex-preview-v1:<install_hash>`, `:36`,
`:62`). ADR-15 rules 2 and 3 stand unchanged: one decryptor, nothing above the banner holds
plaintext, and no plaintext travels in the `PendingIntent` (`AndroidRelayPushNotificationSink.kt:97-116`).

Two consequences the two PRs must respect. First, the banner path must not depend on the
registration path: a rotated token, an unregistered device or a `Registering` state changes nothing
about how an arriving push is drawn, and the connection screen never decrypts and never reads
`sealed`. Second, there is exactly one *local* preview gate, `RelayPushContent.of:58`, which refuses
to open when the stored `prefs.previews` is false — the plugin already omits `sealed` when the user
turned previews off (iOS `PushPreview.swift:20-22`), so a second gate would be two answers to one
question. #50 keeps `prefs.previews` in sync because every registration carries `prefs`; #51 adds no
third gate on the screen.

The token does not choose the key: a payload names its pairing by `install_hash` and
`PushPreviewCipher.open(payload, pairing)` refuses a pairing whose `sha256(install_key)` differs
(`:42`). The overload that skips that check is still public (ADR-15 finding); #50 and #51 must not
call it.

#### 4. Reinstall and token rotation

**Reinstall.** `AndroidSecretStore.reset` deletes `hermex_secure_v2` and the Keystore alias
(`SecretStore.kt:155-163`), and an uninstall clears both in any case. After a reinstall the phone
holds no pairing and no install key, so it cannot revoke anything at the relay and must not pretend
otherwise: no "still paired" state, no ghost switch. The relay's device entry dies when FCM
invalidates the uninstalled app's token (inference: that answer is the relay's to act on; nothing on
the phone can send a `DELETE`). Re-enabling reads `GET pairing` again, and because that route "reads
(and on first use mints) the install's keys", `install_key` and `install_hash` come back unchanged:
the relay sees a second device for a known install, which is why the 32-device 409 must surface as
copy and not be swallowed. iOS re-registers every stored pairing at launch because "the relay
revokes a device on its own when Apple reports the token invalid" (`PushRegistrar.swift:50-58`); the
Android launch refresh has the same duty and is idempotent by contract, but it may only run when a
pairing exists — before that there is nowhere to send a token.

**Rotation.** `onNewToken` while paired is `Paired` + `DeviceTokenMinted(other)` → `Registering`
(`PushPairingState.kt:141-147`), and `Paired` requires a `registeredToken` (`:29-35`), so a rotation
can only end in a token the relay accepted. Order, from the doc's invariant and iOS
`reregisterAllPairings` (`PushRegistrar.swift:368-397`): register the new token, keep the old one
stored until the relay answers 200, then `DELETE …/devices/{old}` — idempotent, "unknown token still
200" (push doc). Never delete first. Two entries that reach one install (LAN and tunnel) each keep
their own `registeredToken` (`PushPairing.kt:50-51`, `PushPairingStore.sharesInstall`), and both go
in one pass of one document write: `save` replaces the whole map, so a rotation loop that re-reads
`all()` per entry can resurrect an entry a disable just removed.

#### 5. When the host has no push plugin

Classification is already written (`PushPairingHostApi.readPairing`, `:33-40`) and must not be
re-derived on a screen:

| host answer | reading | what the screen says |
|---|---|---|
| 200 with usable keys | `PushPairingRead.Paired` | pair |
| 409 | `RelayUrlUnset` — plugin loaded, `HERMEX_PUSH_RELAY_URL` unset | the host has no relay yet; the fix is on the host |
| 404 `{"detail":"Plugin not found"}` | `PushRouteMissing.PluginOff` — off or not installed | notifications need the plugin, on the host |
| 404 `"No such API endpoint…"` / `{"error":"Headless backend…"}` | `NotMounted` — on disk, never mounted | the host needs a dashboard restart |
| any other 404 or 5xx | `Refused(status)` | retryable; says nothing about the plugin |
| 200 with unusable keys | `Unusable` | "update the plugin" |

Every one of these is a `PushPairingMachine` `Failed` state, and `persistable` is only `Paired`
(`:184`), so nothing is stored, no token is sent and the switch stays off. No automatic retry loop,
no "done" that is really a 404, no touching another server's pairing, and no `capabilities` read to
decide any of it: "Any 404 reads as 'supports nothing' … only `GET pairing` distinguishes them"
(push doc).

Android could not install or restart the plugin from the phone (#159). The two routes in
`push-pairing-host-api.md` are the plugin's own contract, and neither is
`installPlugin`/`restartGateway`, which iOS has (`HermexPushProvisioner.swift:346-353`). That was
the deviation; `deviations.md` carries every platform deviation in one numbered table, and this is
row 11 of it.

**Amended (#159).** The dashboard's own routes are reachable with the same signed-in client, so
the sequence above is ported rather than deferred: `PUT api/env` with `HERMEX_PUSH_RELAY_URL`,
`POST api/dashboard/agent-plugins/install` (`force`, over any existing copy),
`POST …/hermex-push/enable`, `POST api/gateway/restart`, and only then the pairing read. The
`GET pairing` answer still decides the plan — a 200 pairs as it stands, a 409 writes the relay
address alone, and a 404 is prepared in full. Disable calls `POST …/hermex-push/disable` first
and skips that write while another configured server shares the pairing (iOS #1178), because
the plugin's folder holds the host's key pair and must not be deleted. The one state still out
of reach is a plugin installed after the dashboard started: it is on disk but unmounted, and
only restarting the dashboard process on the host loads it (iOS #1178), which a gateway restart
does not do — the run reports that state instead of writing anything.

**Why.**

1. *The credential is a bearer capability in a URL path, so it can only live behind one writer.*
   The document is read-modify-write, and `all()` drops an entry it cannot parse (`:24-29`) while the
   next `save` persists the pruned map: two writers do not fail loudly, they unpaired a server.
2. *The two PRs then meet in exactly one place, and neither needs the other's internals.* #50 is
   testable with a fake relay and a fake token source, #51 with the state machine alone, and a screen
   that never holds a key cannot leak one.
3. *Decryption stays decoupled because the banner path already works with no registration.*
   `AndroidRelayPushNotificationSink` takes `pairings: () -> Map<String, PushPairing>`; a missing
   pairing yields the content-free banner, not an error. Merging the registrar into the sink would let
   a failed relay call break a notification that already arrived.

**What it forbids.**

1. **No second store.** No `EncryptedSharedPreferences`, DataStore entry, `ServerAccount` field or
   Room table for a token, install key, preview key or relay URL. `push.pairings` in `SecretStore` is
   the only place.
2. **One writer.** `PushPairingStore` is constructed in `AppContainer` and nowhere else;
   `AppContainer.secretStore` is private (`HermexApplication.kt:58-59`), so #50 adds the accessor
   there. A `FirebaseMessagingService`, a view model or a composable that writes the document is the
   boundary moving.
3. **The intake never writes.** A received push may read the document to find its pairing, post a
   banner and route a tap; it may not write `registeredToken`, flip `prefs`, or register anything.
   This is ADR-15 rule 4 read as its subject: *a received notification*.
4. **No relay URL, key or token above `push/`.** `ui/**` gets `PushPairingState`,
   `PushPairingFailure` and the `PushPairingRead` classification, nothing else.
5. **No new persisted field for the relay's Android shape.** The registration body is built from what
   the relay's contract names; `PushPairing` gains a field only when a relay field has to survive a
   restart, and that is its own ADR.
6. **No install key in a log, error, crash report or user-visible string.** `RelayPushPayload` and
   `RelayPushContent` already redact `toString`; the registrar's exceptions must too.
7. **No delete before accept.** Rotation registers then deletes; disable deletes then removes;
   forget removes regardless of the relay, but only when `sharesInstall` is false.
8. **No second preview gate and no second decryptor.** `RelayPushContent.of` is the only local
   `previews` check; `PushPreviewCipher.open(payload, pairing)` the only open.
9. **No automatic retry of the enable run.** A failed enable leaves nothing stored; the user's next
   tap is the retry (`PushPairingMachine` `Failed` + `Retry`, `:164-178`).

**Consequences.**

- *Simplifies:* #50 and #51 review separately (pipe versus switch); no new store and no second crypto
  path; the banner path keeps working with no registration at all, so a relay outage never silences a
  notification that already arrived; one grep answers "is this phone on the relay".
- *Makes hard:* a reinstall cannot be revoked from the phone, so the relay has to age dead tokens out
  itself; rotation and preference writes must serialize against one document, a queue the app does
  not have yet; decryption happens in the app's own process against the app's own Keystore document,
  so anything that can read `SecretStore` can decrypt — iOS narrows that key into a separate
  Notification Service Extension process, which Android has no equivalent of; and a host without the
  plugin cannot be fixed from the phone at all.
- *The one thing a future FCM service must not break:* **it may not write the pairing document.** A
  `FirebaseMessagingService` that saves a token, a `PushPairingStore` constructed per screen, or a
  second `EncryptedSharedPreferences` file each turns one credential with one owner into two, and the
  read-modify-write document loses an entry silently instead of failing. Everything else here can be
  re-litigated in review; this cannot, because its failure mode is a phone that keeps receiving
  pushes it can no longer revoke.

**Findings** (reported, not fixed here).

1. **The store has no production construction.** `grep -rn 'PushPairingStore(' android/app/src/main/java`
   prints only the declaration (`PushPairingStore.kt:19`); every other hit is a test. #50 constructs
   it once, in `AppContainer`.
2. **Nothing serializes a read → relay call → write.** `PushPairingStore.kt:33-40` plus
   `SecretStore`'s per-call `@Synchronized` means a rotation and a disable interleaving today lose one
   of them; rule 2's queue is the only thing that prevents it and the store detects nothing.
3. **A corrupt entry is pruned by the next write.** `all()` skips what it cannot decode (`:24-29`) and
   `save` persists the result, so one bad entry makes that server look unpaired after the next write,
   with no message. Recommendation: keep the entry opaque or surface a read failure.
4. **Two preview gates.** `RelayPushContent.of:58` checks `prefs.previews`; the host already omits
   `sealed`, and iOS checks only `sealed` (`PushPreview.swift:124-132`). Harmless while both agree,
   but nothing keeps them in agreement except the registration call — hence rule 3's "every
   registration carries `prefs`".
5. **No `bot_name` on Android.** iOS titles a banner `"<bot> · Approval needed"` / `"<bot> · Question"`
   from the sealed `bot_name` plus the cleartext `kind` (`PushPreview.swift:143-161`), but
   `RelayPushPreview` decodes title/subtitle/body/profile/request_id only
   (`RelayPushPayload.kt:87-98`), so an Android banner falls back to the plugin's English `title` and
   then to `"Hermex"` (`AndroidRelayPushNotificationSink.kt:82`). Intake scope, not #50/#51.
6. **#51 has no push surface yet.** No `ui/` or `data/` file mentions the pairing vocabulary (grep 2
   below is empty), and #51 adds the row without adding a second push model.

**Open questions.**

1. **ADR-15 rule 4's subject.** Read as "the `push/` package never writes the pairing document" it
   forbids #50's entire job; read as "a received notification never writes" it leaves the registrar
   free. The sentence — "No received notification may flip `preferences.previews`, re-register a token
   or mint a key; that is `PushPairingState`'s path" — supports the second reading and names
   `PushPairingState` as the writer, which is how this ADR reads it (rule 3). ADR-15's owner should
   confirm the subject in a one-line edit rather than let #50 argue it in review.
2. **The relay's Android registration body.** `push-pairing-host-api.md` lists the APNs fields
   (`bundle_id`, `environment`) and states the relay "must accept an Android registration (new field
   or a relaxed `bundle_id`) before FCM work starts". FCM has no sandbox/production split, so no
   `environment` value is correct for an Android device and this ADR does not invent one (inference:
   FCM tokens are environment-free by construction). Until the relay's owner names the shape, #50 may
   land token acquisition and local persistence, and the *registration call* is the only thing gated —
   not the store, not the banner path. A placeholder value is the relay owner's decision, recorded
   here, never a `null` sent quietly.
3. **`capabilities` and the enable run.** The doc says a feature needing a POST route "shows only
   where the list says it is mounted", and also that only `GET pairing` distinguishes plugin state.
   For now the enable run reads `pairing` only and `capabilities` gates nothing #50/#51 ship. A ported
   self-test notification (the relay's `POST …/notify`) reads `capabilities` first, as its own row.

**Reviewer check.**

```sh
# 1. one store, one writer
grep -rn 'PushPairingStore(' android/app/src/main/java            # declaration + AppContainer only
grep -rn 'EncryptedSharedPreferences' android/app/src/main/java    # SecretStore's legacy migration only
# 2. no credential above push/
grep -rn 'installKey\|previewKey\|registeredToken\|relayUrl\|relay_url\|install_key' \
  android/app/src/main/java/com/uzairansar/hermex/ui \
  android/app/src/main/java/com/uzairansar/hermex/data \
  android/core/hermes-transport/src
# 3. the banner path still opens through one entry point
grep -rn 'PushPreviewCipher' android/app/src/main/java | grep -v '/push/'
# 4. ADR-15's own check, still empty
grep -rn 'preview_key\|install_key\|install_hash\|RelayPushContent\|PushPreviewCipher' \
  android/core/hermes-transport/src android/app/src/main/java/com/uzairansar/hermex/{data,ui}
grep -rn 'FirebaseMessaging\|onNewToken\|RemoteMessage' \
  android/app/src/main/java/com/uzairansar/hermex/ui
```

One read: the diff's intake call passes the relay's raw `data` map to
`AndroidRelayPushNotificationSink.post`, and the registration call takes its keys from
`PushPairingStore` through the registrar. A screen that builds `{relay}/installs/…` itself, or a
service that calls `store.save`, is the boundary moving.

### ADR-19 — the screen decides what a tap means, the session decides what runs, the pairing stays in `push/`

Status: recorded after PR #100 (`89c4dc9`, #51). Verdict on that code: **CHANGES** — one line of the
boundary is broken today (Finding 1). ADR-15 and ADR-18 stand unedited. Paths are relative to
`android/app/src/main/java/com/uzairansar/hermex/`.

**Decision.** Enable and disable are decided in two layers that may not merge, and neither is the
screen. *What a tap means* is `ui/push/HermesPushNotificationsPolicy`: `snapshot` (`:156-218`) and
`decide` (`:225-269`), pure, one action in and at most one `Effect` out. *What runs, and what may be
persisted* stays `PushPairingMachine` (`push/PushPairingState.kt:77-83`), reached only through
`HermesPushPairingSession.dispatch`/`provision` (`ui/push/HermesPushPairingSession.kt:21-34`). The
registrar (`push/PushDeviceRegistrar.kt:63`) may be called by that session's implementation and by
nothing else. The screen may read `PushPairingState` and one relay **host** string — never a
`PushPairing`, a key, a token or the store.

| layer | owns | may not |
|---|---|---|
| `ui/push` policy + controller (`:225`, `HermesPushNotificationsController.kt:59`) | which effect one tap produces, the copy for every state and failure | advance the machine, write the pairing, build a relay URL, hold a key or token |
| `push/` session (the port's only implementer) | the events it feeds the machine, the registrar queue, persistence | choose copy, post a banner, rule on a tap |
| `PushPairingMachine` (`PushPairingState.kt:77`) | the order, `persistable`, `isStillPaired` (`:192`) | do I/O |
| `PushDeviceRegistrar` (`PushDeviceRegistrar.kt:63`) | the token, the relay calls, the only store writes | be built above `push/` — `create` is `push/`'s own factory (`:215`) |
| `:core:hermes-transport`, `data/transport/**` | nothing about push (ADR-15) | any of the above |

**Why.**

1. *One copy of the order.* `isStillPaired` is the machine's, called through (`:276`); `decide` gates on
   `snapshot.action.enabled` (`:229`, `:243`, `:250`), so no button offers a transition the machine refuses.
2. *One effect is the whole UI contract.* A stale tap returns `Effect.None` (`:236`, `:252`, `:257`), and
   the section holds no `when` over the state (`HermesPushNotificationsSection.kt:116-129`).
3. *The screen cannot write because it cannot reach a writer.* `run` refuses without a device token
   (`HermesPushNotificationsController.kt:94`), `dispatch` forwards to the session (`:101-104`), and the
   app's only binding is `Unavailable` (`SettingsRoute.kt:187`), inert by design
   (`HermesPushPairingSession.kt:47-50`) — #51 ends in "this build can’t receive push" (`:330-331`).

**What it forbids.**

1. **No `PushPairing` above `push/`.** `ui/` may take a `PushPairingState`, never dereference `.pairing`.
2. **No second legality table.** A new state gets a branch in `decide` *and* a transition in the machine.
3. **No key-bearing event from `ui/`.** The port publishes only the six screen events; `HostKeysRead`,
   `DeviceTokenMinted` and the `Relay*` answers are the session's.
4. **No store, registrar, token or key in `ui/`** — ADR-18's grep, unchanged.
5. **One session per server, built in `push/`** — `SettingsRoute.kt:187`'s unkeyed `remember` is a stub.

**Findings** (reported, not fixed here).

1. **The payload crosses — the CHANGES item.** `:198`/`:212` read `state.pairing.relayUrl` and `:298`
   reads `state.candidate`'s, so the whole `PushPairing` (`installKey`, `previewKey` —
   `push/PushPairing.kt:26-27`) is the argument of a `ui/` function on every publish
   (`HermesPushNotificationsController.kt:111-115`), and `relayHost` (`:453-459`) runs in `ui/`. What must
   move: the host projection into `push/` (e.g. `PushPairing.relayHost`), so `ui/` reads a string — and
   ADR-18's grep 2 is empty again.
2. **The port is wider than the screen, and one doc is stale.** `HermesPushPairingSession.kt:28` admits
   any `PushPairingEvent`, key-bearing ones included; `SettingsRoute.kt:187` remembers `Unavailable()`
   without `activeServerKey`; `PushDeviceRegistrar.kt:43` still claims the screen calls the registrar.
3. **The dialog promises work the phone cannot do.** `ENABLE_DIALOG` (`:136-144`) and `ENABLE_STEPS`
   (`:122-128`) name install/restart steps; ADR-18 §5 and `deviations.md` row 11 allow only `GET pairing`.

**Reviewer check.**

```sh
UI=android/app/src/main/java/com/uzairansar/hermex/ui
# 1. the pairing stops at push/ — empty after Finding 1 is fixed
grep -rn '\.pairing' $UI
grep -rn 'relayUrl\|installKey\|previewKey\|registeredToken\|PushPairingStore\|PushDeviceRegistrar' $UI
# 2. no key-bearing event crosses up — empty
grep -rn 'HostKeysRead\|DeviceTokenMinted\|RelayAccepted\|RelayRefused' $UI
# 3. one legality table — one line, the delegation
grep -rn 'fun isStillPaired' android/app/src/main/java/com/uzairansar/hermex
# 4. no transport contact — empty
grep -rni 'push' android/core/hermes-transport/src
```

One read: a tap reaches `decide` and leaves as one `Effect`; work starts only through the session, and the
session — not the screen — calls the registrar. A `ui/` file naming `PushDeviceRegistrar`, reading
`.pairing`, or answering "still paired" without `PushPairingMachine` is the boundary moving.

### ADR-20 — one relay contract carries both platforms: iOS by bundle_id, Android by applicationId + FCM token

**Numbering.** `ADR-19` is the last section above, so this is `ADR-20`. No existing ADR is renumbered or
rewritten.

Status: recorded before any Android device can register — `PushRelayDeviceApi` and
`PushDeviceRegistrar` exist, but no transport dials a relay (`push-relay.md`, "What is missing").
ADR-18 owns what the registrar persists and who may call it; ADR-15 owns where a preview is opened.
This ADR moves neither: it fixes the one wire contract both platforms register against, so the relay
is extended once instead of per client.

**Decision.** The relay is one service with one device document and one registration body for both
platforms. A device is keyed by `(install_hash, device_token)`: `install_hash` is `sha256(install_key)`
and indexes the install, `device_token` is the APNs or FCM token. `bundle_id`, `environment`,
`platform` and token provenance are attributes of that document, never part of its key — the same
token under two installs is two devices, and revoking one deletes one token.

1. **The body does not grow.** Registration sends exactly what
   `PushRelayDeviceApi.registrationBody` already builds — `device_token`, `bundle_id`, `environment`,
   `prefs` (`replies`, `mute_subagents`, `previews`, `presence_suppression`) — and nothing else: no
   `platform`, no `token_source`, no app instance id. The relay refuses an unknown body key with 400
   (`PushDeviceIdentity.kt:42-44`), so a client that adds a field the relay did not ask for is a
   broken enable, not a richer document. "This is Android" is said by `bundle_id`, not by a new key.

2. **`bundle_id` is the platform discriminator.** Android sends `sk.stipecmv.hermex.pocket`, the
   Gradle `applicationId` (`android/app/build.gradle.kts:23`) — never `com.uzairansar.hermex`, which
   is only the Kotlin `namespace` (`:19`) and names no installable app. iOS sends its own bundle id
   unchanged. The relay derives the stored `platform` (`android` | `ios`) from the bundle id against
   the mapping its operator configures, and records token provenance (`fcm` vs `apns`) from that same
   entry — never guessed: a token presented for a bundle id with no registered provenance is rejected
   (400), not defaulted to APNs. The phone sends neither value.

3. **`environment` is the build's own declaration.** Android sends `sandbox` for a debug build and
   `production` for release (`PushRelayEnvironment.forBuild(BuildConfig.DEBUG)`,
   `PushDeviceIdentity.kt:22`, `:64`); iOS sends the `aps-environment` entitlement's value. The relay
   stores what it is told and may reject a mismatch with the token, but never infers the environment
   from the token, the build type or the platform.

4. **The privacy shape is single and unchanged.** The relay stores `install_hash`, device tokens and
   the cleartext envelope fields, never `preview_key`, a title, body, `bot_name` or approval text.
   `sealed` passes through byte-identical in both directions: the relay neither opens nor re-encodes
   it. `install_hash` stays `sha256(install_key)`; revoke is
   `DELETE …/devices/{device_token}` and deletes the token with the document. Android draws the
   notification in-process (`FirebaseMessagingService` → `AndroidRelayPushNotificationSink`), with no
   notification-service extension, so the app process remains the only decryptor — ADR-15 rule 2,
   now true for both platforms instead of by APNs accident.

5. **One contract, two transports.** The route set is unchanged — `POST …/devices` register/refresh,
   `DELETE …/devices/{token}` revoke, `POST …/notify` self-test. Only dispatch behind an accepted
   device differs, APNs or FCM, chosen by the provenance recorded in rule 2.

**Consequence.** A relay that understands only APNs fields must be extended before an Android device
can register: accept `sk.stipecmv.hermex.pocket`, key by `(install_hash, device_token)`, dispatch FCM.
That is the relay's work, not this client's — and the fork still bundles no default relay: the URL
comes from the host's pairing document and a host without one answers 409, so an Android build that
finds no relay cannot fall back to a public one. What the registrar persists stays ADR-18's; what a
tap does with an arriving push stays ADR-19's.

**Reviewer check.**

```sh
APP=android/app/src/main/java/com/uzairansar/hermex/push
# 1. the wire names applicationId, not the namespace — one hit each, the body and its source
grep -rn 'put("bundle_id"' $APP
grep -rn 'BuildConfig.APPLICATION_ID' $APP
# 2. no platform or provenance field on the wire — empty
grep -rn '"platform"\|"token_source"\|"apns"\|"fcm"' $APP
# 3. the body is still four keys
grep -n 'put("' $APP/PushRelayDeviceApi.kt
```

One read: both platforms post the same four fields to the same route; `bundle_id` says which app and
which provider, and the relay stores that beside `(install_hash, device_token)`. A registration body
carrying `platform`, a `bundle_id` equal to the namespace, or a relay defaulting an unlabelled token
to APNs is this contract broken.

### F8 — `6518fdcf` has no Android surface: the Move to Hermes report is not ported

**Decision: not ported — nothing to port into.** *(Superseded: #144/#146/#147 have since ported the
surface, and `6518fdcf` itself is ported in the entry "the report's missing-folder line counts chats
and reads through the plural resource" below. This section is kept for the record.)* The commit is a two-line copy fix inside
`MoveToHermesReportView` plus the two catalog keys it renames:

| before | after |
|---|---|
| "`%lld` folders not on this host" | "`%lld` chat opens without a folder" / "`%lld` chats open without a folder" |
| "Those chats open without a folder." (always plural) | "This host doesn't have a matching folder." (any count) |

The number is chats because `MoveToHermesReconcile.plan` emits at most one `.folder` op per chat
(`HermesMobile/Features/MoveToHermes/MoveToHermesReconcile.swift:147`), and `MoveToHermesRunner`
appends one `attempted` operation per `folderMissing` outcome
(`MoveToHermesRunner.swift:254`) — so `foldersMissing.count` was never a folder count to begin with.

**Android has no such view.** Grepping the Kotlin tree finds the whole feature absent, not just
the line:

- `MoveToHermes` / `moveToHermes` / `Move to Hermes` — 0 hits under `android/` (all sources, tests,
  and the localization catalog).
- `foldersMissing`, `without a folder`, `not on this host`, `matching folder` — 0 hits. The
  generated catalog has no `%lld chats open without a folder` or `%lld folders not on this host`
  entry, because the extractor only emits keys a Kotlin literal actually uses.
- `grep -i "migrat\|reconcil"` over `app/src/main` + `core` returns only Room/DataStore migrations
  and the kanban/terminal reconcile paths. There is no move/reconcile module.
- `SettingsRoute.kt` sections are Identity, Archived Sessions, Appearance, Interaction, Chat, Main
  Page, Preview, Servers, Active Server, Notifications, Android & Shortcuts, Sessions, Offline Data,
  App, Account — no import or move entry point.
- The RPC the report acts through was missing too: `session.workspace.move` /
  `WorkspaceMove` — 0 hits anywhere in the repo. iOS reaches it at
  `MoveToHermesReconcile.swift:354`; Android's `HermesMethod` had no equivalent.
  (#144 has since added the transport call alone — params, answer and 4017 — with no UI;
  see the next entry. The *surface* is still absent, so this decision stands.)

**Why the string alone is not the port.** Adding `%lld chats open without a folder` to
`localization_catalog.xml` would ship a key with no caller, and any number it showed would be
invented: Android keeps no folder mapping, so it cannot know how many chats would land without one.
The gate `check_android_ui_copy.py` exists precisely to catch literals nothing renders.

**What unblocks it.** The F8 parent (`122adb7a`, "guide users through Move to Hermes") — roughly
4,200 lines of Swift across `MoveToHermesModel`/`Scan`/`Reconcile`/`Runner`/`Journal`/`View` +
`WebuiSessionTransfer`, plus the `session.workspace.move` call. `6518fdcf` lands as a copy fix on top
of that port, not before it; the ledger row stays `port-1to1` until the surface exists, and the row's
final text is the "after" column above.

**Reviewer check.** One read, all empty:

```sh
A=android
grep -rn "MoveToHermes\|Move to Hermes" $A
grep -rn "foldersMissing\|without a folder\|not on this host" $A
grep -rn -i "session.workspace.move\|workspaceMove" $A
```

### F8 — Move to Hermes: scan, reconcile, writes and draft routing are ported; the runner and the screen are not

**Decision: the pure scan and reconcile are ported to `android/app/src/main/java/com/uzairansar/hermex/move/`
(Kotlin, no Android imports, JVM-tested), and the write half now has a production implementation
over the merged transport: the title and the pin are the host's `PATCH /api/sessions/{key}`, the
folder is `session.workspace.move` (#144).** The draft transfer's selection logic is ported
against a store seam; the render state that shows it and the runner that drives it are #146/#147.
Deviations from `MoveToHermesScan.swift` / `MoveToHermesReconcile.swift`, each deliberate:

| iOS | Android | Why |
|---|---|---|
| `BotTransport` (`sessionScanPage`, `sessionRow`, host `PATCH /api/sessions/{id}`, `call(.sessionWorkspaceMove)`) | `MoveToHermesReadTransport` / `MoveToHermesWrites` interfaces; `HermesApiMoveReads` implements the reads over `HermesApiClient`, `HermesApiMoveWrites` the writes (`PATCH` over `HermesApiClient`, the RPC through `MoveHostCalls`) | Android reads the host over REST, so the reads ride `HermesApiClient`; the folder move is a socket RPC, so the writes take a `MoveHostCalls` seam that `HermesSocketMoveCalls` fills from the app's `ChatHostTransport`. The interfaces are unchanged from the core-only commit, so the runner (#146) plugs in without touching callers. |
| `BotTransport.updateSession` reads the session's mutation snapshot first (the write fence) | the PATCH carries its one field and `profile`, no `expected_revision` | Android has no write fence yet; fencing only the Move's title and pin while its folder move goes over the RPC would make one write checked and the other not, which is worse than neither. The fence is a separate port (`session.mutate`), named in `AGENTS`-level follow-up work, not invented here. The reconcile's own re-read before every write already re-checks the field, so the fence's absence costs the host-side revision check, not the local one. |
| `MoveToHermesRequests.map` = `TaskGroup`, 4 at a time | same bound with `Semaphore(MoveToHermesRequests.PER_SERVER)` + `async`/`await` | Kotlin has no structured `TaskGroup` with a per-server cap; the semaphore keeps the same 4-in-flight bound and answers-in-order contract. `MoveToHermesScanTest` asserts the observed maximum. |
| five `catch` clauses (`HermesSessionRefusal`, fence, `BotFailure`, `BotSettingFailure`, everything else) | one `MoveWriteFailure` taxonomy: `Refused(code, reason)`, `Superseded`, `Unavailable`, `Unsupported` | OkHttp/`HermesApiClient` surfaces a status + message, not five exception types. The outcome mapping is unchanged: 4017 → `FolderMissing`, 4007/404 → `Missing`, other 4xx → `Rejected`, 408/429/5xx/network → `settle` → `Uncertain`. |
| `MoveToHermesReconcile.Planned.plan(Plan)` | `Planned.Ready(Plan)` | `plan` is a function name in the same object; `Ready` keeps the case readable. |
| `String.UnicodeScalarView` for the 100-scalar cap and the sanitizer | `String.codePoints` / `offsetByCodePoints` (one code point == one Unicode scalar for the ranges the host strips) | Kotlin/Java have no separate scalar type. Surrogate pairs are never split (`MoveToHermesTitleTest`). |
| `targets(entries:outcomes:firstMove:)` takes `WebuiSessionTransfer.Outcome` | takes `Map<String, MoveToHermesReconcile.ImportOutcome>` (`Imported`/`AlreadyPresent`/`Failed`/`Skipped`) | `WebuiSessionTransfer` is not ported; the two cases the function reads are modelled, so the first-move/second-move rule is tested without the import. |
| `Plan.draftSession` + `moveDrafts` (`ChatDraftStore.transferDraft`, `ChatDraftKey`) | `draftSession` carried on the plan; `MoveToHermesDrafts.move` ports the same six-way decision and transfer over a `MoveDraftStore` seam (`hasDraft`, `transferDraft`) | The decision is pure and is ported as-is; the store is not. Android has no `ChatDraftStore`: a draft is the chat screen's own state (`ChatViewModel`'s `draft`, persisted per session by `ChatDraftPersistencePolicy`), keyed by neither server URL, Hermes connection nor profile, so `ChatDraftKey.session` / `.hermesSession` have nothing to resolve to. Implementing the seam over a store that does not exist would be inventing one, and the seam is what the UI's draft work plugs into. |
| a `BotSettingFailure` code the RPC answers with no number (JSON-RPC `error` without `code`) | `MoveWriteFailure.Refused.NO_CODE`, which the reconcile reports as `Rejected(reason)` | iOS's `BotSettingFailure.rejected(_, message)` never has a null code to handle. Kotlin's `Refused` carries an `Int`, and a host that refuses in words without a number still wrote nothing, so it is the host's words that must reach the user, not `Uncertain`. |

Endpoint shapes are reused, not duplicated: `Endpoint.Sessions` grew the scan's
`all_profiles`/`profile`/`order`/`archived`/`limit`/`offset` parameters, `Endpoint.SessionRow`
builds `GET /api/sessions/{key}?profile=` (the path iOS builds as
`Self.url(base, "api/sessions/\(key)", profile:)`), `Endpoint.SessionPatch` builds the same path
for the write with no query at all, and `SessionsResponse`/`SessionSummary`/`SessionDetail` gained
`total`, `all_profiles`, `active_profile`, `_lineage_root_id`, `cwd` and `hidden` as optional
fields (tolerant decoding, rule 3 of `AGENTS.md`).

**Why the title and the pin are a `PATCH`, not `/api/session/rename`.** Android already writes
session titles and pins, through `Endpoint.RenameSession` / `Endpoint.PinSession`
(`POST /api/session/rename`, `session_id` in the body). Those address the dashboard's *active*
session on the server: no `profile`, and only the row that server has open. A Move writes a chat
that may sit in any destination Profile and was never opened there, which is exactly what iOS's
`updateSession` does with `PATCH /api/sessions/{key}` + `profile` in the body. Reusing the
dashboard call would have written the wrong row or nothing, silently. `Endpoint.SessionPatch`
exists for that one reason, and a test asserts the method is `PATCH`, the path is
`/api/sessions/{key}`, and the body carries the field plus `profile` and no `session_id`.

**What a failed write becomes.** `HermesApiMoveWrites` maps every `ApiError` onto the
`MoveWriteFailure` taxonomy the reconcile already reads: a 400/403/other 4xx is
`Refused(status, detail)` with the host's own `detail` (else `message`/`error`/the status line),
404 is `Refused(404, …)` so the core reports `Missing`, and 401/408/429/5xx, a network failure, an
undecodable reply or a socket that was not ready is `Unavailable` (or `Superseded` for a 409), which
the core settles with a re-read and never resends. The folder RPC's answer goes through
`HermesCalls.workspaceMoveRefusal`, so 4017 is `Refused(4017, …)` → `FolderMissing` and any other
code keeps the host's words.

**Reviewer check.**

```sh
cd android && ./gradlew :app:testDebugUnitTest --rerun --tests 'com.uzairansar.hermex.move.*'
grep -rn "import android" app/src/main/java/com/uzairansar/hermex/move   # empty: no Android imports
grep -c "" app/build/test-results/testDebugUnitTest/TEST-com.uzairansar.hermex.move.*.xml
grep -rn "session.workspace.move\|workspaceMoveRequest" app/src/main/java/com/uzairansar/hermex/move
```

**What this does not prove.** That a host accepts any of the three writes. No server was curled
and no emulator ran; the PATCH shape is the pinned-2.2.0 client's, the RPC shape is #144's, and
MockWebServer pins the HTTP side of the Kotlin to that shape while a fake `MoveHostCalls` pins the
RPC side. No production caller constructs `HermesApiMoveWrites` yet — the runner that would
(#146) is not in this PR — so nothing in the app can send a Move write today.

### F8 — `session.workspace.move` lands as a transport call first, with no UI

**Decision: #144 adds only the RPC — method constant, params builder, validity guard, tolerant
answer and the 4017 mapping in `core/hermes-transport`. Nothing in `:app` calls it yet; the
Move-to-Hermes / Move-to-Project surface (`122adb7a`, `#1052`) is what consumes it.** (The Move to
Hermes writes above now do; the entry is kept as #144 landed it.)

**The contract is copied, not invented** from the pinned v2.2.0 client
(`.codex-tmp/ios-2.2/HermesMobile/Networking/Hermes/HermesCall.swift`): the case at `:170`, the
method string at `:538`, the params at `:693` and the validity rule at `:917`.

| piece | shape |
|---|---|
| method | `session.workspace.move` |
| params | `{"session_key": <stored key>, "cwd": <folder>, "profile": <profile>}` |
| answer | `{cwd, branch, git_repo_root}`, every field optional |
| missing folder | error code `4017` |

**Why `session_key` and not `session_id`.** `session.resume` answers a *runtime* id, and the
dashboard's `session.delete` takes a `session_id`; this call moves the stored row, so the runtime
id is the wrong handle and the host keys it by `session_key`. Sending `session_id` here would be a
silently different call, which is why a test asserts the params carry no `session_id` at all.

**Why the answer is all-optional and its own refusal type.** iOS ignores the result (`_ = try await
call(...)`), so the Kotlin side is the first code to read it; every field is a nullable with a
default so a `{}`, an added field or a renamed one still decodes (AGENTS.md rule 3), and
`decodeWorkspaceMoveAnswer` answers null only for a result that is not an object. The 4017 mapping
lives in `HermesCalls.workspaceMoveRefusal` rather than `HermesSessionWrites.refusal` so no
existing session-refusal code moves; a test pins that `HermesSessionWrites.refusal(4017)` is still
null.

**What this does not prove.** That a host accepts the call. No server was curled and no emulator
ran; the wire shape is the pinned-2.2.0 client's, and the tests pin the Kotlin to that shape
(`HermesWorkspaceMoveTest`, 12 tests). The ledger row for `122adb7a` stays `port-topic` until the
F8 surface exists.

### F8 — Add Server has no Connection Options, browser sign-in or open-dashboard sign-in: #152 owns all three

**Decision: not ported.** `AddServerView`'s Connection Options disclosure, its `Password | Browser`
picker (iOS #708) and the open dashboard's page-token sign-in (iOS #1314) stay iOS-only. What
`#1539`'s Android port lands is the credential-free probe, the kind and method offer, the
dashboard password sign-in, and the sheet's reading of them. A host whose only sign-in is the
browser's, or one with none, shows iOS's own warning sentence and the Add row stays disabled
instead of offering a tap that cannot work.

| iOS piece | what it needs | `android/` today |
|---|---|---|
| browser sign-in (`HermesBrowserSignIn`, `ASWebAuthenticationSession`) | a PKCE verifier, a redirect the app receives back (loopback listener), bearer storage after it | no PKCE, no loopback listener, no `androidx.browser` — a new dependency, approval required |
| open dashboard (`#1314`) | read the session token the dashboard's page carries, then store it | no page fetch, no page-token store |
| Connection Options (`#1540`) | Cloudflare Access rows, per-connection header reuse, "Use <server>'s Headers" | the sheet keeps one custom-headers text field; it sends the same transport headers, without the disclosure, the reuse or the CF Access pair |

**Why the sheet still says something.** `HermesSignInMethod.openWarning` and
`BotFailure.browserSignIn` are iOS's copy, reused word for word (`core/model/HostSignIn.kt`,
`SignInCopy`). Saying "not supported yet, here is what to do on the host" is the honest version of
a sign-in this build cannot complete; inventing a mechanism would be worse than the missing
feature.

**Why the strings are supplemental.** The pinned `Localizable.xcstrings` has no `Username`,
`Dashboard username`, `Dashboard password`, `Browser`, `Sign In with Browser` or `Connection
Options`, and the vendored tree is read-only. `ci/android_supplemental_localizations.json`
therefore carries the three labels the sheet renders plus the two warning sentences above, and the
catalogue is regenerated from it (1345 keys across 18 locales). `Browser` and `Sign In with
Browser` are deliberately absent: they belong to #152's picker and submit title, and a catalog key
with no caller is the same defect this file criticises one entry above.

**What this does not prove.** No emulator and no live dashboard ran. The probe and the sign-in are
tested against MockWebServer shapes copied from the 2026-12-02 curl of the dashboard
(`auth_required`, `auth_providers`, `auth_flows`, `{ok:true,next}` plus a session cookie), and the
`/api/auth/me` provider check is pinned by a test that also asserts nothing is registered and the
attempt's cookie is dropped.

### F8 — Move to Hermes runner + journal: a dedicated Room database, and the journal is the only state

**Decision: the journal is stored in Room — a dedicated `hermex-move.db` with one plan row and one
number-per-line row per event — rather than in DataStore.** The runner
(`move/MoveToHermesRunner.kt`) writes through a pure-Kotlin `MoveToHermesJournalStorage` seam, so
#147's screen and every test take the same path; `data/db/MoveJournalDatabase.kt` is the only
Android implementation, and the codec that turns events into stored JSON is JVM-tested.

**Why Room, and not DataStore.** A journal is an append-only log with a sequence and a
"stored before it is acted on" contract. Room appends one row per event and commits it, which is
exactly that contract: the row is either there (the event survives a process death) or it is not
(the write failed and the runner pauses instead of acting on it). It also gives ordered reads,
per-journal deletion and a primary key that makes a duplicate sequence an error rather than an
overwrite. DataStore replaces a whole preferences file on every write: there is no append, no
per-event durability boundary, no ordering or duplicate detection, and writing a Move's ~5 events
per chat through it would rewrite the entire log each time. The history is not a setting.

**Why its own database.** `hermex.db` is the offline cache, and a cache prune, a cache migration or
a `clearCache` must never discard a resume journal. A second `@Database` at version 1 also keeps
this feature out of the cache's migration chain: no `MIGRATION_2_3` that a future cache change
would have to preserve, and no schema-identity coupling for a table this ephemeral. Room enables
foreign keys, and the lines cascade from their plan, so a deleted journal cannot leave history
behind; the storage deletes both rows explicitly anyway.

| iOS (`MoveToHermesJournal.swift`, `MoveToHermesRunner.swift`) | Android | Why |
|---|---|---|
| `plan.json` + `log.jsonl` in a hashed folder, `plan.json` written with `completeUntilFirstUserAuthentication`, a torn last line truncated on open | plan row + numbered line rows; a sequence that isn't `1..n` is damage | Room's commit is the durability boundary. There is no torn line to cut: a row's write completed or it did not. The same reasoning (`seq` must be contiguous, a line may only name chats/Profiles the plan holds) is enforced by `MoveJournalCodec.decodeEvents`. |
| `append(_:durable:)`, flushed for intents and not for outcomes | one `append(event)`, every line committed | Room has one durability: the insert. The iOS distinction existed to avoid an fsync per outcome line; there is no cheaper write here that is still safe, so the runner journals every outcome the same way. |
| journal folder claimed by a process-local `Set<URL>` | same claim over `MoveJournalKey.id` (`MoveJournalClaims`) | Unchanged: a second runner over the same journal would replay what the first is still writing. |
| `MoveToHermesProgress` folds `[MoveToHermesEvent]` into plans, in-flight writes, outcomes and the report | same fold, same last-wins rules, `ChangeKey(id, profile, field)` so a suffixed title retry replaces the title it tried | The runner recomputes it on every pass, so the journal is the only state — that is what makes a resume after a process death correct. |
| `MoveToHermesReport` counts `foldersMissing` as a list of the attempted `.folder` operations, one per chat (`Runner.swift:254`, the `6518fdcf` fix) | `foldersMissing` stays one entry per chat, and `chatsMissingFolder` makes that explicit; the test plans two chats with the *same* folder and asserts `2`, not `1` | The report's unit is a chat. A folder-level count would need a host-side listing the move doesn't have. |
| `MoveToHermesRunner` runs pairing → copy → reconcile → drafts, gated on the webui's streaming chats | reconcile only; the streaming gate is `MoveRunningProbe` (null = the list couldn't be read, so the pass pauses rather than assuming nothing is running) | Android has no import step (`WebuiSessionTransfer`), no push-pairing carry and no `ChatDraftStore`; `MoveToHermesDrafts` already ports the draft *decision* over a seam with no store behind it. Inventing those on the way to a runner would put untested chat-moving code in the app. #147's screen and the import/draft tickets plug into the same runner. |
| `start` commits the move record (`AuthManager.commitMove`), then runs | `start` writes the frozen Review as the journal's plan, then runs; there is no move record yet | Android has no `ServerAccount.movedWebuiServers` equivalent. The journal is the record: `MoveToHermesState.Finished(report)` plus the journal's `finished` line, kept until `acknowledge`. |
| a failed pass sets `paused(.saveFailed / .damaged / .unreadable / .needsRescan)` | `MovePause` carries `SaveFailed`, `Damaged`, `Unreadable` plus `WorkLeft`, `Cancelled`, `Streaming(chats)`, `SourceUnreadable` | `needsRescan` needs the move record that says a move is incomplete; without it a missing journal is `Idle`. |
| cancellation ends the pass at the next request; a logged intent with no result is settled by reading | the same: `send` checks `isActive` before every dispatch, and a pass interrupted mid-write leaves `Changing` with no `Changed`, which the next pass settles by reading — never resends | `MoveToHermesRunnerTest` cancels during the first write and asserts the write that landed is read back, not sent again, and that only the second chat's write goes out on resume. |

**What the resume test actually proves.** One runner is started against a journal whose append fails
while the second chat's intent is being written: the first chat is `Applied`, the second is
`NotSent`, the move pauses `SaveFailed`. A *new* runner over the same storage then performs exactly
the second chat's write and finishes with `changesApplied = 2` — no write is repeated, and the
first chat's result is never re-derived from a fresh snapshot.

**Reviewer check.**

```sh
cd android && ./gradlew :app:testDebugUnitTest --rerun --tests 'com.uzairansar.hermex.move.*'
grep -rn "import android" app/src/main/java/com/uzairansar/hermex/move   # empty: no Android imports
grep -rn "MoveToHermesRunner\|RoomMoveJournalStorage" app/src/main/java   # runner + one storage
```

**What this does not prove.** That the Room database opens on a device: no emulator and no
instrumentation test ran, and the DAO is the one part with no JVM test. The codec (decode, damage
rules, sequence, report round-trip) and the runner (resume, refusal, folder counting, streaming,
cancellation) are JVM-tested with fakes; the storage's SQL is Room's own generated schema. Nothing
in the app calls the runner yet — #147 owns the screen — so no Move write can be sent from the UI
today.

### F8 — the report's missing-folder line counts chats and reads through the plural resource (`6518fdcf`)

**Decision: the Android report row carries the chat count beside the catalogue key, and the
composable resolves it with `localizedPluralString`, instead of the screen baking the number into an
English sentence.** iOS's `String(localized: "\(report.foldersMissing.count) chats open without a
folder")` picks the `one`/`other` variant from the string catalogue; Android has the same key in
`values/localization_catalog.xml` as a `<plurals>` (`one` = "%d chat opens without a folder"), so the
count must reach `pluralStringResource` rather than a concatenated literal.

| iOS 2.2.0 (`MoveToHermesView.swift:601-603`) | Android |
|---|---|
| title `"\(report.foldersMissing.count) chats open without a folder"` | title key `"%lld chats open without a folder"` + `quantity = report.chatsMissingFolder` |
| detail `"This host doesn’t have a matching folder."` | the same key, typographic apostrophe included |

**The count is chats, and already was.** `MoveToHermesReconcile.plan` emits at most one `.folder`
operation per chat, and `MoveToHermesProgress` appends one `foldersMissing` entry per `folderMissing`
outcome, so `foldersMissing.size` is a chat count exactly as on iOS. `chatsMissingFolder` (distinct
chat ids) says so in the model's own vocabulary and is what the row now passes. The parity bug on
this side was the copy: the pre-`6518fdcf` wording ("`N` chats open without a folder" built from a
rounded count, `doesn't` with a typewriter apostrophe) meant a single chat read "1 chats open without
a folder", never matched the catalogue key, and so was never translated.

**Platform idiom (recorded per the porting rules).** `MoveStepRow` gained `quantity: Int?`;
`MoveStepLine` renders the title through `localizedPluralString` when it is set, and both title and
detail through `localizedString`. A row without a count keeps its current key look-up, which returns
the English text unchanged when the catalogue has no entry — no existing row's copy moves.

**Reviewer check.**

```sh
grep -n "chats open without a folder" android/app/src/main/java/com/uzairansar/hermex/ui/move/MoveToHermesUi.kt
grep -n "l10n_3b2da5119d7f7763" android/app/src/main/res/values/localization_catalog.xml  # one/other
cd android && ./gradlew :app:testDebugUnitTest --rerun --tests 'com.uzairansar.hermex.ui.move.MoveToHermesStateTest'
```

**What this does not prove.** No emulator ran, so the rendered plural is asserted at the row level
(`quantity = 1`/`2` plus the key) and by the catalogue's own `one`/`other` items, not by a screenshot.

### F7 — the messaging dependency is unconditional; only the Firebase config stays per-machine

**Decision: `firebase-bom` + `firebase-messaging` are plain `implementation` dependencies in
`android/app/build.gradle.kts`; the `com.google.gms.google-services` plugin is still applied only
when `android/app/google-services.json` exists. The receive path is a real
`RelayMessagingService : FirebaseMessagingService`, and a build without the config is a no-op at
runtime rather than a compile failure.**

**Why the dependency cannot be conditional.** `RelayMessagingService` names
`com.google.firebase.messaging.FirebaseMessagingService` in its supertype, so the vendor class has
to be on the compile classpath of *every* clone. Gating the dependency on the json made the
compile classpath a per-machine fact: every contributor without the CI secret (and every CI job
before the config step ran) could not compile the app at all, so the issue's own acceptance test
could not run anywhere but a maintainer's machine. The json is configuration, not code; it
belongs on the plugin, which only generates resources and fails when it is applied without a
file.

**Why a config-less build is safe.** No json means no `FirebaseApp` is initialised, so both
callbacks must return before they touch anything. That guard lives in `RelayMessagingCallbacks`
(no Firebase import, so it is JVM-tested), not in the service: `ready = { FirebaseApp.getApps(...)
.isNotEmpty() }` is checked first, and an unready transport answers `TransportUnavailable` without
reading the container, the secure store or the network. A throw from either path becomes
`Failed`; nothing reaches the process. Such a build installs and runs normally, simply never
receiving a push — what it must not do is crash on a callback the user never triggered.

**Consequences worth knowing.** The Firebase SDK (~1–2 MB of transitive `firebase-*` artifacts) is
now in every APK, including one built without config; it stays inert. The manifest service is
merged in every build for the same reason, and `com.google.firebase.MESSAGING_EVENT` with
`exported=false` means only the app's own Firebase SDK can bind it. `onNewToken` runs the
registration to completion (`runBlocking`) instead of launching an orphan coroutine: FCM calls it
on a background thread while the service holds a wakelock, and the token is the only registration
path the app has.

**What this does not prove.** That a payload arrives on a phone. No JVM test and no Robolectric
test was run; the receive path is exercised only through `RelayMessagingCallbacks` and the intake
it delegates to. The on-device pass in `docs/porting/push-relay.md` stays an open step of #110.

## Tick 37 architecture review

**Scope.** The two slices merged on master this tick: Move to Hermes scan + reconcile core
(`0ef09d37`, PR #150, issue #145) and Add Server dashboard detection + sign-in (`0d608ab0`,
PR #165, issue #148). This is a read-only review: no Gradle task, no emulator, no live host. Every
claim is a citation or a grep of `0d608ab0`, plus one run of `python3 ci/endpoint_parity.py`
(123 paths, exit 0) because it needs no build.

### Iron rules

| rule | verdict | evidence |
|---|---|---|
| tolerant decoding: every field optional | **holds**, with one deviation (D5) | `HostStatusResponse` is five nullable fields (`HostSignIn.kt:12-19`) and `AuthIdentityResponse` reads two of the host's many (`HostSignIn.kt:77-80`); `SessionRowResponse` is all-nullable with `FlagBooleanSerializer` accepting SQLite `0`/`1` as well as `true`/`false` (`Dto.kt:2412-2447`); `total` rides `LossyNullableIntSerializer` and `all_profiles`/`active_profile` are optional (`Dto.kt:56-62`); the decoder is `ignoreUnknownKeys + coerceInputValues + isLenient` (`JsonSupport.kt:7-13`) |
| no invented endpoints | **holds** | `/api/status` = `HermesREST.swift:412`; `POST /auth/password-login` with `{provider: "basic", username, password}` = `HermesREST.swift:433-436` vs `Requests.kt:37-46` + `HermesApiClient.kt:75-90`; `/api/auth/me` = `HermesREST.swift:444`; `PATCH /api/sessions/{key}` with `profile` in the **body** = `HermesREST.swift:567-570` vs `Endpoint.kt:49-57` (no `?profile=`) + `HermesApiClient.kt:193-210`; scan listing `all_profiles=1&include_archived=1` = `APIClient+SessionExport.swift:151` vs `HermesApiClient.kt:166-171`; `session.workspace.move` params `{session_key, cwd, profile}` = `HermesCall.swift:693-694` vs `HermesCalls.kt:177-181`. The three new paths are constants, not `Endpoint`s, exactly so `ci/endpoint_parity.py`'s path-set equality still holds (`HermesApiClient.kt:795-800`), and it passes |
| credentials never logged or persisted | **holds** | no `Log.`/`Timber`/`println` in `AuthRepository.kt`, `AddServerProbe.kt`, `SettingsViewModel.kt`, `HostSignIn.kt`; the only interceptor is `SameOriginCustomHeaderInterceptor` (`HermesApiClient.kt:53`), not a body logger; `addServerPassword` is absent from `SettingsSavedState` (`SettingsViewModel.kt:158-172`), so it never reaches the saved-state bundle; an address or header edit clears it (`SettingsViewModel.kt:1049-1081`); a failed add clears the cookie jar for that origin (`AuthRepository.kt:192-197`) |
| redirects are not header- or body-based | **holds** | a no-redirect client (`HermesApiClient.kt:93-97`) plus a manual follow that compares the *resolved URL* to the configured origin and refuses off-origin with `ApiError.InvalidResponse` (`HermesApiClient.kt:106-140`), after checking the transport rule for a plain-HTTP target; the same path now carries the dashboard login, so a 307/308 cannot replay the password elsewhere |

### Deviations from iOS

Verdicts: **acceptable** = recorded, no code change forced by this slice; **must fix** = the
behaviour is wrong or missing in a way this tick's users can hit, and the note carries the issue
title to file.

| # | area | iOS | `android/` at `0d608ab0` | verdict |
|---|---|---|---|---|
| D1 | settings | a JSON-object 401 from `/api/status` is `notDashboard` → the webui path runs; a non-JSON 401 is `blocked` (`BotProtocol.swift:38-49`) | `probeHost` rethrows `ApiError.Unauthorized` and `Http(403)` (`AuthRepository.kt:107-114`), so `SettingsViewModel.detectOrAddServer` fails and `addServer` never runs. Before this PR the Add path started at `/health` (`AuthRepository.kt:87`) and could add an auth-gated webui. The 401 branch of `catch (ApiError.Http)` is unreachable: a 401 is thrown as `ApiError.Unauthorized` (`HermesApiClient.kt:711,740`), a separate class (`ApiError.kt:8-9`) | **must fix** — *port(settings): a 401 from `/api/status` must fall through to the webui path, not block Add Server* |
| D2 | settings | signs in only a release ≥ `HermesCompatibility.minimumVersion` = `0.21.3` (`HermesCompatibility.swift:8`), before any password (`HermesConnection.swift:255-256`, `BotProtocol.swift:61-63`) | the release is read and stored (`AuthRepository.kt:127,187`) and never compared; 0 grep hits for `isSupported`/minimum-version in `android/app` | **must fix** — *port(settings): refuse a dashboard release below the supported minimum before sign-in* |
| D3 | settings | `requireSameInstall` pins the connection to the `install_id` `/api/status` reports (`HermesConnection.swift:256,302`; `BotConnection.swift:32`) | `installId` is parsed into `DetectedHost` (`AuthRepository.kt:128`) and has no other reader — 3 hits, all declaration/parse (`HostSignIn.kt:17`, `AuthRepository.kt:55,128`); `ServerRegistry` has no install field | acceptable for this slice (it only adds new servers, where iOS's check is a trust-on-first-use no-op); it must be kept when a dashboard re-sign-in path lands |
| D4 | settings | adding a dashboard at an address already saved as a webui offers to replace it (`OnboardingViewModel.swift:531-538`, `:569` `replaceWebuiServer`) | `AuthRepository.kt:152-154` throws `IllegalArgumentException("This server is already configured.")`; 0 hits for `replaceWebuiServer` in `android/app` | **must fix** — *port(settings): replace a saved webui server at the same address when a dashboard is added (iOS #1027)* |
| D5 | move | a row that fails to decode is skipped and the page still reads (`MoveToHermesScan.swift:65-77`) | the page is decoded whole, so one malformed row aborts the listing (`HermesApiMoveReads.kt:23-24,46-48`); the failure is reported as a fatal scan error, as iOS's own "a reply without `sessions` is a failed read" (`APIClient+SessionExport.swift:153`) | acceptable — the run fails loudly, never silently; a per-row skip is a robustness improvement, not a parity break |
| D6 | move | the session PATCH carries `request_id` + `expected_revision` whenever the host offers `mutation-snapshot` (`HermesREST.swift:88-93`, `:1002-1010`, `:567-583`), and omits them only on a host whose snapshot route 404s (`BotClient.swift:240-259`) | `patchHostSession` sends `{title|pinned, profile}` only (`HermesApiClient.kt:193-210`); on a host past the 0.21.5 pin that is 409 `client_upgrade_required`, mapped to `Superseded` (`MoveToHermesWrites.kt:137-142`) and then to `Outcome.NotSent` (`MoveToHermesReconcile.kt:252-253`), i.e. every title and pin write silently reports "not sent". `HermesCalls.sessionMutate` already carries the fence (`HermesCalls.kt:224-231`) | **must fix** before the reference leaves the 0.21.5 pin (at the pin this is exactly iOS's no-identity branch) — *port(move): send `request_id` + `expected_revision` with the Move session PATCH, or use `session.mutate`* |
| D7 | settings | stores the `user_id` `/api/auth/me` returns with `provider` (`HermesConnection.swift:296-301`) | only `provider` is checked (`AuthRepository.kt:173-176`); `AuthIdentityResponse.userId` is unread | acceptable — nothing in the app keys an account by it yet |
| D8 | move | the folder write is `session.workspace.move` parsed into `MoveToHermesReconcile.Outcome` (`MoveToHermesReconcile.swift:352-355`) | same call, same three params, same 4017→`FolderMissing` and 4007/404→`Missing` mapping (`MoveToHermesWrites.kt:70-89,117-142`; `HermesCalls.kt:177-221`) | holds — no deviation |

Two stale comments, code unaffected: `MoveToHermesTransport.kt:9-11` still says the write half has
"no production implementation yet" while `HermesApiMoveWrites` exists (`MoveToHermesWrites.kt:59`),
and `AuthRepository.kt:110-114`'s 401 branch is dead (D1).

### What is not wired, and must not be described as wired

* `HermesApiMoveReads`, `HermesApiMoveWrites` and `HermesSocketMoveCalls` have **no production
  constructor** and `MoveToHermesScan.run` / `MoveToHermesReconcile.apply` have **no caller** —
  grep over `android/app/src/main/java` returns only their own declarations. `MoveDraftStore` has
  no implementation at all (`MoveToHermesDrafts.kt:56-67`). The F8 slice is tested logic plus a
  seam, which is what #145 asked for, and #146/#55 own the runner and the surface.
* The host socket is dark: `ChatHostSessionPolicy.ENABLED_BY_DEFAULT = false`
  (`ChatHostSessionPolicy.kt:12`), `ChatRepository` defaults `hostTransport = null` and
  `hostSocketsEnabled` to that flag (`ChatRepository.kt:114-115`), nothing injects either, and
  `openHostSession` has no caller outside its definition — its own KDoc says "only one of them is
  on" (`ChatRepository.kt:104-108`). Issue #158 is open on exactly this.

### PHASES.md corrections made with this review

| row | claim before | evidence it was wrong |
|---|---|---|
| F4 | "Socket wired into the chat repository (#2/#3)" | `ChatHostSessionPolicy.kt:12`, `ChatRepository.kt:114-115`, 0 callers of `openHostSession` |
| F4 | "`ConnectivityManager` callback through `HermesNetworkPath` probe is live" | 0 `ConnectivityManager`/`NetworkCallback` hits in `android/` except a test comment (`HermesSocketClientNetworkChangeTest.kt:27`); `HermesNetworkPath` has no production caller |
| F3 | "Next: F4 wires the socket into the chat repository and adds the Android `ConnectivityManager` callback" — read against F4's `done` this asserted a wiring that never happened | same evidence; repointed at #158 |
| F8 | "#55 blocked — … the `session.workspace.move` call it edits are not ported" | `session.workspace.move` is ported (`HermesCalls.kt:177-193`, `0ef09d37`); only the report surface is missing, so #55 stays blocked for that reason alone |
| F9 | "#140 … the flake is *not* fixed on master until #140 lands" | `gh pr view 140` → `MERGED` 2026-12-02T12:36Z |

F7 was audited too and needed no change: its tick-21 line about `SettingsRoute.kt:187` building
`HermesPushPairingSession.Unavailable()` is a dated snapshot that the same row's tick-22 entry
corrects (`#128`), and the live composition root injects the real registrar. The remaining
`Unavailable()` at `SettingsRoute.kt:144` is a default parameter, not the production value.

**What this review does not prove.** That any of it builds. No Gradle task ran and no test was
executed — the tester's `docs/porting/verification-tick-37.md` owns that measurement. Nothing was
sent to a live dashboard, and D6's 409 claim comes from the iOS client's own comment
(`HermesREST.swift:88-93`, "read at hermes-agent main, past the pin"), not from a host.

## Reference re-baseline — v2.2.0 (issue #181, 2026-12-03)

**What changed.** The vendored tree was replaced with the clean `v2.2.0` checkout
(`.codex-tmp/ios-2.2` = `9b55fa34dee40ab8dd2759101ad70379b50eb757`, `git describe` = `v2.2.0`).
`HermesMobile/` went from 267 to 787 files via `rsync -a --delete`, and `diff -r` against the
checkout shows it byte-identical. The other upstream trees the issue names — `HermesMobileTests`
(92 → 275 files), `HermesShareExtension`, `HermesLiveActivityWidget`, `HermesMobile.xcodeproj`,
`Config` — were **not on disk** in `.codex-tmp` (it is a sparse checkout limited to
`HermesMobile`), so they were materialised with `git archive v2.2.0` and copied the same way,
together with the tag's new `HermesNotificationService`; every copied tree was `diff -r`-ed
against the archive. Nothing under `.codex-tmp` was written or reconfigured.
`UPSTREAM_PARITY_TAG` already read `v2.2.0` and is unchanged.

**Measured before → after.** Reference files 267 → 787; `Localizable.xcstrings` keys 1,223 →
3,267 (`AppShortcuts.xcstrings` 9 → 11); endpoint paths the gate counts 123 → 125; generated
Android catalogue keys 1,345 → 3,357 across 18 locales (the plan's estimate was 3,357).

| Gate (as CI runs it) | Before | After the tree landed | After this PR |
|---|---|---|---|
| `python3 ci/endpoint_parity.py` | exit 0 — `OK: 123 paths` | exit 1 — Android missing `/api/crons/recent`, `/api/provider/quota`, `/api/session/duplicate`; extra `/api/session/usage` | exit 0 — `125 iOS paths, 123 Android paths (1 android-only, 3 iOS pending port)` |
| `python3 ci/generate_android_localization_catalog.py --check` | exit 0 — `Verified 1345 … from 1223` | exit 1 — `Localization aliases reference missing iOS keys: […]` (3 entries) | exit 0 — `Verified 3357 Android localization keys from 3267 iOS entries for 18 locales.` |
| `python3 ci/migrate_android_compose_literals.py --check` | exit 0 | exit 0 | exit 0 |
| `python3 ci/check_android_ui_copy.py` | exit 0 — `50 literals found, 50 baselined, 0 new` | exit 1 — `41 found, 39 baselined, 2 new` (`Tailscale ready`; the `Fades words in as a response streams…` footnote) | exit 0 — `41 literals found, 41 baselined, 0 new unregistered strings in 24 Compose files` |
| `python3 ci/check_android_ui_copy_test.py` | exit 0 — 23 tests | exit 0 | exit 0 — 23 tests |

**Decisions, one per gate and per baseline file.**

| decision | why |
|---|---|
| Drop the three orphan entries from `ci/android_localization_aliases.json` (`Wrap` → `Wrap Code Block Lines`, and the two platform aliases onto the old iPhone onboarding copy) | v2.2.0 no longer has those keys: iOS rewrote the onboarding feature page and the settings label. An alias may only point at an entry that exists, and inventing a translation source (or 18 hand-written translations) would be worse than the fallback. `localizedString()` returns the English key when a key is unregistered, so the three Android strings still render — in English — and their translations return with #53. |
| Regenerate the catalogue (19 generated files: 18 `values-*/localization_catalog.xml` + `AndroidLocalizationCatalog.kt`) | The gate's contract is exactly "the committed generated files match what the reference produces". Regeneration *is* the re-baseline; nothing hand-written changed. Verified: `:app:processDebugResources`, `:app:compileDebugKotlin`, `:app:testDebugUnitTest` (196 classes / 1,393 tests / 0 failures) and `:app:lintDebug` all BUILD SUCCESSFUL offline. |
| Emit `xmlns:tools` + `tools:ignore="ImpliedQuantity"` on generated `<plurals>` | At 3,267 keys the new catalogue produced two lint **errors** (`values-fr`, `values-pt-rBR`): iOS's plural for "asked a question" has a `one` form without a number ("A posé une question"), and in those locales `one` also covers 0. The copy is upstream's and the Android plural is only consulted with an explicit quantity, so the generated element carries the suppression instead of the app carrying a `lint.xml` exception. |
| Add `ci/endpoint_parity_baseline.json` and teach the gate to subtract it, instead of editing `Endpoint.kt` | The old contract was strict set equality. At v2.2.0 it cannot hold without app changes: it would mean adding three `Endpoint` objects with no caller and retiring `/api/session/usage`, which `SessionRepository.usage` still calls (dead in the UI, alive in the repository and its tests). #181 is reference-only, so the gate now names that debt explicitly instead of pretending the sets match. The gate still fails on **any** unlisted delta in both directions, fails when a baseline path is not sent by its own client, and prints (does not fail on) entries that are no longer a difference; each entry carries its reason and belongs to the P1 wire-shape phase. This is the same shape as the UI-copy baseline, not a new gate philosophy. |
| Rewrite `ci/android_ui_copy_baseline.json` (44 → 35 entries) | All 11 dropped entries are real v2.2.0 catalogue keys now, so those literals resolve and no longer need a baseline; the two literals that lost their key (`Tailscale ready`, the `Fades words…` footnote) are pre-existing Android copy — the gate's own documented escape hatch. Net: 41 findings, 35 unique baselined. |
| Leave `UPSTREAM_TESTED_SHA` (`f1d399b4`) alone | It records the upstream commit whose behaviour was tested against a host, not the vendored tag. Nothing here ran against a live 2.2.0 host, so moving it would be a false claim. |

**Scope that is deliberately not here.** No hand-written Kotlin changed: the only `.kt` file in
the diff is the generated catalogue. Endpoint parity records debt rather than closing it; the
three unported paths and `/api/session/usage` are app work for #161/#162, not reference work.

**What this does not prove.** No emulator, no live host. Locally `:app:processDebugResources`,
`:app:compileDebugKotlin`, `:app:testDebugUnitTest` (196 classes / 1,393 tests / 0 failures) and
`:app:lintDebug` (0 errors) all pass offline; Android CI repeats them. And 2,116 of the new keys
have no Android translation yet: they fall back to English until #53 is re-scoped and run.

### F8 — Move to Hermes applies metadata only, so the screen says so (issue #204)

**Decision: do not port the copy; the Review card and the report name what stays on the source.**

| iOS | Android | Why |
|---|---|---|
| `WebuiSessionTransfer.swift:307` `hermes.importSessions(body:)` sends converted webui exports in batches (`WebuiSessionTransfer.swift:190-235`) | no import step: `MoveToHermesRunner.kt:110-111` writes titles, pins and folders on chats Hermes already holds | Android's transport implements `PATCH /api/sessions/{key}` and `session.workspace.move` only. There is no webui export client and no import caller (`grep -rn "importSessions\|/api/sessions/import" android/app/src` is empty), so porting the copy would mean inventing a transport the port does not have, not translating one it does. |
| `MoveToHermesView.swift:252-255` Review shows "`counts.toCopy` to copy"; `:292` its button says "Move" | Review shows "`%lld not copied`" under a "Titles, pins and folders" header (`MoveToHermesRoute.kt:310-316`); its button says "Apply" (`:370`) | The count is the same chats (Missing in every destination Profile, mapped), but Android never copies them, so "to copy" promised work the runner cannot do. Both strings are existing iOS catalogue keys (`MoveToHermesView.swift:657`, `:401`), so no new copy is invented and all 18 locales resolve. |
| `MoveToHermesView.swift:281-290` "Also brought over" (titles/pins/archives, drafts, notifications) / "Stays behind" | not rendered: the port has no copy, draft or push-pairing pass | The sections would promise drafts and notifications the port does not carry; Review already says what the move does. |
| `MoveToHermesView.swift:581-583` the report lists the chats that stay on `source`; `MoveToHermesModel.swift:802` words them "`%lld not copied`" | `MoveToHermesReport.notCopied` and a "`%lld not copied`" report row (`MoveToHermesProgress.kt:195-199`, `MoveToHermesUi.kt:246-255`) | A chat the scan reports `Missing` used to be dropped by `MoveToHermesReconcile.targets` (`MoveToHermesReconcile.kt:121-132`), and the report then said "No chats were changed." Now every such chat is named and counted, matching iOS's "staying" row instead of silently omitting it. |
| entry point: "Move %@ to Hermes" / "Bring your chats to Hermes." / "Move" (Android copy; iOS `MoveToHermesView.swift:292` says "Move") | "Move %@ to Hermes" / "Titles, pins and folders" / "Apply" (`SettingsRoute.kt:2720-2737`) | The entry is where the promise starts; it now names the metadata the screen applies. |

**Scope that is deliberately not here.** The copy, the draft pass, the push-pairing pass, "Copy
Missing Chats Again" and "Also brought over" stay unported (see the entries above); the report's
counts are metadata writes plus `notCopied`, never imported chats.

**Test.** `MoveToHermesStateTest.a chat the host reports Missing is reported as not copied` folds a
Review holding one `Missing` and one `Present` chat and pins the report's first row (`%lld not
copied`, quantity 1); `MoveToHermesJournalTest.every kind of line round-trips` pins that the list
survives the journal.

### F8: Bot widget on the home screen (issue #405)

**Decision: port iOS's Bot widget (#1643) as Android's own RemoteViews provider, with no Glance dependency.**

| iOS (`BotWidget.swift`, `BotWidgetSnapshot.swift`, `BotWidgetPublisher.swift`, `BotWidgetIntent.swift`) | Android | Why |
|---|---|---|
| WidgetKit `AppIntentConfiguration` with a per-widget `Bot` picker (`BotWidgetConfigurationIntent`; 1/4/8 slots by family) | `BotWidgetProvider` + `BotWidgetConfigActivity` (Compose, launched at placement and from the launcher's Edit), config stored per widget id in `BotWidgetConfigStore`; slot count from the widget's dp size (`BotWidgetSlots.count`) | Android has no WidgetKit families or AppIntents; the config activity is the platform's widget-picker idiom, and RemoteViews keeps `deviations.md` row 17's no-new-dependency rule |
| Snapshot `bot-chats.json` in the app group; server digest = `SHA-256(server.absoluteString)` | Same JSON shape (`BotWidgetSnapshot`, version 1, caps 16 servers x 200 bots, 1 MiB) at `<filesDir>/widgets/bot-chats.json`; the digest is identical (`BotWidgetDestination.serverKey`) | Android has one app process, so no app group; keeping the iOS shape and digest means the links and the reasoning carry over |
| `BotWidgetPublisher.publish/renderAvatars/remove`; roster from `BotInbox.reload`, removal from `AuthManager.removeServer` | `BotWidgetPublisher.publish` from `SessionListRoute`'s clean roster state, `remove` through `AuthRepository.forget`'s `onServerForgotten`; same merge rules (empty roster drops the server, title sort, caps, write only when changed, reload only after a write) | Same rules, wired where Android's roster read and server removal actually happen |
| Avatars rendered to PNG files (`renderAvatars`) | Not rendered: a bot's face is its initial on a letter tile (`BotWidgetProvider.initial`); the snapshot's `avatar` field stays empty | Rendering the Compose avatar off-screen is a follow-up; the letter tile is the roster's own fallback |
| `hermes-agent://bot-widget?server=<digest>&profile=<name>`; `PendingLinks` switches to the server and holds the tap while signed out | `HermexApp.hermexRoute` maps `bot-widget` to `sessions?botWidgetEntity=<digest>|<profile>&botWidgetNonce=...`; the intent collector resolves the digest against the registry and activates that server (or opens nothing); `SessionListRoute` calls `openBotChat` once the roster has the Profile | Android's existing `pendingAuthenticatedRoute` holds the route across onboarding, so the deep-link path reuses it |
| Webui server with bot mode off: the link opens nothing | The link still routes; a host without the canonical chat answers the roster's existing "missing chat" refusal instead | Android is multi-server and the bot-mode gate lives in the UI (`BotModeGate`); recorded as a deviation |

**Scope that is deliberately not here.** Avatar PNG rendering, the Provider limits widget (#1515, separate follow-up) and iOS's held-tap reset when switching to another server are not in this slice.

**Test.** `BotWidgetTest` (12): digest, url round-trip and unreadable links, equal Profile names on two servers, removal drops only that server, empty roster drops the server, sort/cap/no-reload, 16-server cap, slot counts, slot resolution (chosen/unavailable/empty), snapshot read fallbacks, neutral server title.

### F8: user-installed CAs are trusted (private-CA dashboards) (issue #435)

iOS's `URLSession` trusts a root CA the user installed and enabled for full trust; the Android port names user
anchors in `res/xml/network_security_config.xml` so a dashboard behind a private CA (Caddy Local Authority,
`dashboard.richtar.bratislava`) connects the same way, instead of failing with `CertPathValidatorException: Trust
anchor for certification path not found`. `base-config cleartextTrafficPermitted="true"` keeps the manifest's
`usesCleartextTraffic` (a network security config overrides that attribute on API 24+); the app's own
`requireAllowedServerTransport` still limits plain HTTP to private-network and Tailscale hosts.

**Test.** `PrivateCaTrustConfigTest` (unit): the manifest names the config, the config trusts `system`
and `user`, cleartext stays allowed; `PrivateCaTrustTest` (androidTest) parses the packaged resource
on a device for the same anchors and the cleartext setting.

### F8: onboarding Connect signs in to a Hermes dashboard (issue #434)

iOS's onboarding signs a Hermes dashboard in from Connect (`OnboardingViewModel.username`,
`showsHermesCredentials`, `canSubmit`, `signInHermes`); the Android Connect page was the WebUI form only, so a fresh
install could reach a dashboard only after adding a WebUI server and using Settings -> Add Server (#434). The port
reuses the Add Server probe types: `testConnection` asks `/api/status` first (a `DetectedHost` sets
`AddServerDetection`, the `Hermes <release>` line, and the open-dashboard warning or browser-only copy), the Connect
page renders the Username and Dashboard password fields for the password sign-in, `OnboardingConnectPolicy.canSubmit`
is the pure submit rule, and `connect` probes a dashboard address once and then signs in through
`addDashboardServer`. Editing the address forgets the probe and clears the username and password typed for it
(`AddServerProbe.afterEdit`).

**Test.** `OnboardingConnectPolicyTest` (6): blank address, WebUI path unchanged, dashboard needs username +
password (and shows its fields and version line), browser-only and open dashboards cannot submit, editing the
address returns the webui rule.

### F8: session-expired copy on Connect + the dashboard 401 guard (issue #368)

iOS `AuthManager.handleAPIError` (`AuthManager.swift:726-747`) sets `lastErrorMessage` to "Your session expired. Sign
in again." on a runtime 401, clears this server's cookies and returns to Connect with the URL and headers kept (#16,
#255); a 401 while the active server is a Hermes dashboard is ignored, so a late webui reply cannot sign the
dashboard out (#899). Android's `AuthRepository.handleUnauthorized` had neither. The port adds
`AuthRepository.sessionExpired` (in memory, like iOS's `lastErrorMessage`): set when a 401 logged a webui server out,
cleared by any sign-in (`configure`, `addServer`, `addDashboardServer`), restoring a signed-in server through
`activate`, and an explicit `logout`; the dashboard-kind guard returns before invalidating the session;
`OnboardingViewModel.initialState` opens with the banner through `message`/`messageIsError` (the existing catalog
string, cleared by the first edit as before).

**Test.** `AuthRepositoryTest` +2: a runtime 401 on a webui sets `sessionExpired` and `configure` clears it; a 401 on
a dashboard leaves the session logged in and `sessionExpired` false.

### F8: diff and patch fences render as a tinted diff (issue #343)

iOS `7bd1c796` (#793) renders a settled ```diff or ```patch fence as a tinted row document instead of plain code
(`MarkdownDiffFormatter`, `MarkdownDiffCodeBlock.swift`): an `@@ -a[,b] +c[,d] @@` header opens a counted hunk whose
old/new line counts bound it (so a counted `--- x` / `+++ y` line is a change, and the next file's `---`/`+++` lines
are headers once the counts run out), git metadata lines (`diff `, `index `, `new file mode`, …) read as file headers,
bare `@@` and hunk-less diffs fall back to prefix rules, a `\ No newline at end of file` note counts toward neither
side, the header shows `+N` / `−M`, rows are tinted (add/remove 14 %, hunk accent 10 %) with headers and notes muted,
and a block longer than 80 lines collapses behind a Show all row that keeps the whole source for Copy. Android's
`ChatCodeBlock` (`MarkdownText.kt`) drew every fence as monospace (#343). The port adds `MarkdownDiffFormatter`,
`MarkdownDiffDocument`/`MarkdownDiffLine` and the Compose body (`ChatDiffBody`, `DiffCountsLabel`, `DiffLineRow`) in
`ui/chat/MarkdownDiffCodeBlock.kt`; `StructuredMarkdownText` passes `isStreaming` to `ChatCodeBlock`, which asks
`MarkdownDiffFormatter.document(content, language, isStreaming)` and falls back to plain code for a streaming fence,
another language, an empty body or one past the guards (80 000 chars, 2 000 lines, 4 000 per line). Platform deltas
are recorded in `android-notes.md` row 26 (remembered document instead of NSCache, one Text per row instead of
500-char segments, UTF-16 guard counting, tint width in the non-wrapped layout).

**Test.** `MarkdownDiffCodeBlockTest` (12): the 11 `MarkdownDiffFormatterTests` cases from iOS ported 1:1 (two-file git
diff, diff -u without git lines, counted `--- x` / `+++ y`, omitted counts, maximal counts, bare `@@`, the no-newline
note, hunk-less prefix rules, CRLF input, the settled-fence gate and the 80-line collapse) plus the fence-language
gate.

### F8: elapsed-time run pill while the transcript is scrolled away (issue #349)

iOS `fcafd000` (#904) puts a run-status pill above the composer whenever the transcript is scrolled away from its
bottom: a static dot, a kind label (`Starting response`, `Hermes is working`, `Checking stream`, `Reconnecting
stream`, `Waiting for network`, `Stopping response`, `Waiting for you`) and, for an active run with a known start, its
elapsed time ticking once a second (`Hermes is working · 2m 13s`, spoken `Hermes has been working for 2 minutes, 13
seconds`). Priority order is cancellation, starting, recovery states, waiting-for-user, then an active stream;
everything hides at the bottom. The start is the stream coordinator's `activeRunStartedAt`, seeded from the server's
`pending_started_at`, else the latest user turn's timestamp, else the moment the stream was seen, and kept keyed to
the stream. The port adds `ChatActiveRunStatusKind`/`Presentation`/`Policy` and `ChatWorkingElapsedFormatter` in
`ui/chat/ChatActiveRunStatus.kt`; `ChatUiState` gains `activeRunStartedAtMillis` (seeded by `runStartSeedMillis` on
the `isStreaming` false -> true edge, cleared when it ends) and `isCancellingStream` (spans the `repository.cancel`
call, like iOS's `defer`); `ChatActiveRunStatusPill` lives in `ChatRoute.kt` above the jump-to-latest button and
ticks its label in a one-second loop. Platform deltas are in `android-notes.md` row 27 (optimistic Android streaming
makes Starting policy-only, no waitingForNetwork recovery state, no `pending_started_at` yet, the units formatted in
code instead of Foundation's `Duration`).

**Test.** `ChatActiveRunStatusTest` (12): the 9 `ChatActiveRunStatusPolicyTests` cases from iOS (`statusHides…`,
active run, starting, recovery over active, cancellation over all, idle, elapsed since run start, recovery kinds drop
the start, waiting for user), the label keys of every kind, `testWorkingElapsedLabelUsesCompactUnits` ported 1:1
(`0s`, `5s`, `1m 4s`, `1h 2m 3s`, clamped negative, spoken `1 minute, 4 seconds`) and the spoken pluralisation.

### F8: /sessions, /resume and /yolo in a Hermes chat (issue #346)

iOS `#1053`/`#1036` (`SlashCommandCatalog.swift` 224-251, `hermesSessionList(searching:)`,
`resumeHermesSession(named:)`, `toggleHermesApprovalBypassFromSlashCommand`) gives a Hermes chat three more slash
commands. Android knew none: `/yolo` was in the refused set ("YOLO mode is not available in the mobile app."), and
`/sessions`/`/resume` fell through as plain prompts. The port adds the three entries to
`SlashAutocompletePolicy.builtInCommands`, `BUILTIN_SLASH_COMMAND_NAMES` and the `/help` text, and routes them in
`ChatViewModel.handleSlashCommand`: `/sessions` sets `ChatUiState.openSessionsList`, which `ChatRoute` consumes and
turns into `onBack` (the Sessions list is the screen under the chat); `/resume <name>` searches the chat's Profile
with `ChatRepository.searchHostSessions` (`/api/sessions/search`), opens `openSessionId` for the one session whose
title equals the name ignoring case, and otherwise (no title, several, an empty name, a failed search, no Profile)
falls to the Sessions list so it never opens the wrong chat; `/yolo` flips the session's approval bypass through
`repository.setSessionYolo` (the REST call the approval UI's Skip already uses) and shows iOS's notices
("Approvals are skipped in this chat. Run /yolo again to turn them back on." / "Approvals are back on in this
chat."). Both commands answer iOS's unsupported-command message on a chat with no attached host session (a webui
chat). Platform deltas are in `android-notes.md` row 28.

**Test.** `SlashSessionsResumeYoloTest` (3): `/yolo` toggles off->on->off over MockWebServer and asserts both POST
bodies and notices; `/sessions` and `/resume` in a canonical host chat route to the list, open the single title
match (the search carries the typed name), and fall to the list for two matches, none, and an empty name; `/sessions`
on a webui chat answers the unsupported message.

### F8: choose Queue, Steer or Stop & send per message (issue #345)

iOS `c9561057` (#916) puts the Send While Responding default on the Send control and offers a per-message
choice on a hold: `ChatComposerSendButton.choices` rows (Steer, Queue, Interrupt in the settings order; a Hermes
session's staged files drop Steer (#1012) and staged files alone queue under every default so no card; a webui
session keeps Steer because its Steer attaches the files, #856). Android already routed the mid-run default through
`StreamingSendRouter`/`submitStreamingDraft` but had no per-send choice. The port adds `ChatSendChoicePolicy`
(`stagedFilesDropSteer`, `choices`), an `onLongClick` on `HermexPillButton` (the filled pill draws its own capsule
when it takes a hold) and `SendChoiceSheet` in `ChatRoute` — a `PickerSheet` of `SelectorRow`s whose pick calls
`onStreamingSendBehavior(behavior)` (wired to `viewModel.submitStreamingDraft(behavior)`); it closes through a
`LaunchedEffect(sendChoices)` when the run ends or the draft stops offering rows. Platform deltas are in
`android-notes.md` row 29 (bottom sheet instead of the card, Compose long-press without the hold-timer/release-drop
state, no keyboard alternate chord).

**Test.** `ChatSendChoicePolicyTest` (6): the three-rows text draft, staged files on a Hermes session dropping
Steer, webui keeping Steer, staged files alone offering no card, an empty draft offering none, and
`stagedFilesDropSteer` only for a canonical session with attachments.

### F8: the setup prompt page offers the dashboard prompt with a switch link (issue #366)

iOS `OnboardingFlowPolicy` (#1540) gives the agent prompt page two prompts: `hermesSetupPrompt` (the dashboard, opening
the page) and `webUISetupPrompt`, one switch link away (`OnboardingSetupPrompt.switchTitle`, `alternative`), with the
copy reminder keyed per prompt so swapping asks for the other prompt's copy again. Android showed only the Web UI
prompt, with a single copied/bypassed boolean. The port adds `OnboardingFlowPolicy.HermesSetupPrompt` (iOS wording
with Android's "Android phone"), the `OnboardingSetupPrompt` enum carrying the catalog keys for the titles,
descriptions, switch titles and copy reminders, `OnboardingRoute` state opening on `Hermes` with per-prompt
copied/bypassed flags, the step-1 page rendering the shown prompt and a `TextButton` switch link, and the reminder
dialog keyed to the shown prompt. `shouldShowCopyReminder` and `shouldInterceptForwardNavigationFromAgentPrompt` now
take `shownPrompt` plus `copiedPrompts`/`bypassedPrompts`; a copy or a bypass applies only to the prompt it was for.

**Test.** `OnboardingFlowPolicyTest`: the rewritten reminder/intercept cases, `swappingPromptAsksForTheOtherPromptsCopy`
(Web UI copied does not excuse the dashboard prompt and vice versa) and
`thePromptPageOpensOnTheDashboardPromptAndSwapsToTheWebUiOne` (initial prompt, `alternative` both ways, the Hermes
prompt text says Android phone and names the dashboard, `dashboard.public_url` and the 400 Invalid Host header line).

### F8: group-chat roster entry — New Group Chat, rename, disband (issue #390, closes #225)

iOS `0c3b27c0` (#539) and `08fa1766` (#953) finish the group-chat roster: `BotsInboxView.swift:300-315` offers
“New Group Chat” beside the room capabilities, `BotRoomCreator`/`BotRoomCreateView` run an idempotent create
(`groups.capabilities` → `groups.create` + authority gate, latest `seatable_profiles` re-checked at create, one
immutable `RoomCreation` reused on retry, a lost/refused reply reconciled through `groups.list`), and
`BotRoomProfileView` offers Rename (`groups.rename`) and Disband (`groups.disband`, blocked while a stop lands,
tombstone confirmed, uncertain disband reconciled on reopen). Android's `HermesRoomCalls` already built the
`create`/`rename`/`disband` requests and the reader already carried `uncertainDisband`, but nothing called them. The
port adds `BotRoomCreator` (State + `create()` + `suspend()`), `BotRoomCreateSheet` (members step: chips + query +
2–6 footer + remaining list; name step: avatars + name + Create/Try Again), `BotRoomReader.rename`/`disband` with
the `showsRename`/`showsDisband`/`mayRename`/`mayDisband`/`finishingStop` gates and a `disbanded` State flag (the
route leaves the room on it), the roster's “New Group Chat” header button (shown when
`botRoomCapabilities.enabled` and `groups.create` is offered, wired through `SessionListRoute`'s `botRoomHost`
factory, with `SessionListViewModel.reconcileBotRooms` for the reconciled read), and the room header's “Group
options” dialog with the `Disband this group?` confirmation. Platform deltas are in `android-notes.md` row 31
(full-screen dialog + AlertDialog instead of navigation-stack sheet/menu, avatars drawn from the selection instead
of a `preview` room, a refusal fallback sentence, `State.disbanded` instead of the `onDisbanded` callback).

**Test.** `BotRoomCreatorTest` (6): capabilities → one `groups.create` → accepts its room; a refused reply keeps the
attempt and a retry reuses the room id (and the name is frozen); a bot the host no longer seats is dropped before
sending; a 4110 refusal reconciles against `groups.list` and lands the room; `suspend()` after dispatch reports the
unknown outcome; the reader's rename/disband gates follow the host's methods, foreign authority and busy/stopping
state.

### ADR: androidx.browser (Custom Tabs) for browser sign-in (issue #395, part of #152)

**Status.** Accepted — approved by Miroslav 2026-12-16 ("152 áno"). Implemented in #152 with
`androidx.browser:browser` 1.10.0: Custom Tabs presenter + a `127.0.0.1` loopback listener + PKCE S256
(the decision below is kept as written; the shipped flow follows it).

**Context.** iOS `HermesBrowserSignIn.swift` signs in to a host that only offers browser sign-in
(`BotProtocol.swift:515-525`, `.browserSignIn`: "This Hermes host only offers sign-in with a browser"): it opens
`ASWebAuthenticationSession`, the host's browser sign-in redirects back to the app's scheme, and the app finishes
the PKCE exchange itself. Android's `HostSignIn.kt` says "today only Password can complete here" — it has no
browser surface, so a browser-only host cannot be added (#152). Android already has the deep-link scheme
(`hermex-agent://`) and an intent filter for it; what is missing is an in-app browser that reports when the tab
closes and hands the `hermex-agent://` redirect back to the sign-in flow.

**Decision (recommended).** Approve `androidx.browser:browser` (Chrome Custom Tabs):
- `CustomTabsIntent` + `CustomTabsServiceConnection`/`CustomTabsCallback` is the platform-standard equivalent of
  `ASWebAuthenticationSession`: the app learns when the tab closed or left, so a cancelled sign-in ends at once
  instead of hanging until a timeout, and the existing `hermex-agent://` intent filter carries the redirect with the
  `state`/`code` the flow verifies exactly like iOS.
- AndroidX library, same vendor and versioning as the rest of the app, no heavy transitive dependencies.
- The user's cookies and passwords stay in the browser they already trust; an embedded `WebView` login would not
  get that.

**Alternatives considered.**
1. Plain `Intent(ACTION_VIEW, https://…)` — no callback when the user closes the tab; only the deep-link redirect
   tells the app anything, so a cancelled sign-in can only time out.
2. `WebView` — many OIDC providers refuse embedded webviews, Play policy discourages app-controlled logins, and it
   needs a JS bridge for the redirect.
3. Loopback `http://127.0.0.1:<port>` listener without Custom Tabs — still needs a browser surface to show the
   page; the listener alone solves only half the flow.

**Consequences.** #152 adds `androidx.browser` to `gradle/libs.versions.toml` + `app/build.gradle.kts`; no REST
path is added, so the endpoint-parity gate is unaffected. Rejecting this ADR leaves #152 blocked and browser-only
hosts unreachable from the app.

### i18n: localise the 24 literal localizedString keys missing from the catalogue (issue #391)

`check_localized_string_keys.py` baselined 24 literal `localizedString("…")` keys whose English text is not in the
iOS String Catalog (Android-only copy: session/move/bot labels such as "Download", "Path", "Wrap", "Board Actions",
the "…" prose sentences with trailing spaces, "☑"). They were added to `ci/android_supplemental_localizations.json`
with all 17 non-English locales, the generator regenerated the catalogue (3 411 keys, 18 locales) and the baseline
was pruned to 0. Format strings keep the placeholder order of the English key (arg 1 before arg 2) because
`localizedString`'s substitution walks placeholders in order, not by index — the two multi-placeholder keys
("Page %1$lld of %2$lld", "Showing %lld of %lld models.") use %1$lld / %2$lld in that order in every locale rather
than reordering the sentence. "☑" is the same glyph in every locale. The trailing spaces the source strings carry
(deliberate clause joins) are preserved in every translation.

**Test.** The gates: `check_localized_string_keys.py` reports 1 303 literal keys, 0 baselined; catalogue generator
`--check` is clean (3 411 keys / 18 locales); the UI copy gate drops from 41 to 36 literals (five literals now
resolve through the catalogue).

### F8: refuse a Hermes host older than the minimum before credentials leave (issue #380)

iOS `44f552b7` (#961/#626, `HermesCompatibility.swift:6,46-49`) gates sign-in on the release a host reports at
`/api/status`: `minimumVersion` is `0.21.3`, `isSupported` compares the leading `MAJOR.MINOR.PATCH` numbers (a canary
`0.21.4+canary…` reads as its base, `0.21.3.1` as `0.21.3`) and treats a missing or unreadable version as supported
(so a proxy or fork is not refused on a guess). Android read `host.version` at probe time and stored it, but signed
in whatever release answered. The port adds `core/model/HermesCompatibility.kt` (`minimumVersion`, `isSupported`,
`release`) and checks it in `AuthRepository.addDashboardServer` right after `probeHost` — before `POST
/auth/password-login` — throwing the iOS sentence with the reported version. Platform deltas are in
`android-notes.md` row 32 (`testedVersion`/`title_preview` gating not ported; REST-only gate).

**Test.** `HermesCompatibilityTest` (3): the 13-row `BotConnectionVersionTests` table ported 1:1 (0.21.2/0.9.99/
0.20.10 and canary/minimum-adjacent cases), `release()` reading only the leading three numbers, and the minimum
itself supported. `AuthRepositoryTest.addDashboardServerRefusesAHostOlderThanTheMinimumBeforeSigningIn`: a
`version: 0.21.2` status throws the sentence, the server sees exactly the `/api/status` request and the registry
stays empty.

### F8: project canonical snapshot prompts into open_requests (issue #379)

iOS `HermesCanonicalPrompts` (`HermesCanonicalProtocol.swift:152-172`) turns a canonical snapshot's `prompts`
(`{prompt_id, kind, execution_generation, …}` with kind `approval` or `clarify`) into server-request envelopes and
adds them to `open_requests`, which the snapshot keeps for server requests only; the chat coordinator projects
before handing the snapshot to its requests object (`HermesChatTurnCoordinator.swift:1610`). Android's attach
snapshot path read `pending` and the theme rows of `open_requests` only, so a canonical prompt waiting in `prompts`
was never shown. The port adds `ui/chat/HermesCanonicalPrompts.kt` (`envelope`: id = prompt_id, method = kind,
params = prompt keys minus `kind`/`prompt_id` plus `session_id` and, for an approval, `request_id`; `projecting`:
appends the envelopes to `open_requests` and returns the snapshot untouched when it holds no prompt; `frame` builds
the `ServerRequest` with its `executionGeneration`) and `ChatViewModel.applyOpenRequests`, which answers theme rows
through `answersTheme` and raises approval/clarify envelopes through `applyHostServerRequest` once per envelope id;
the attach snapshot collector projects with `activeHostSessionId` before `applyHostPending`/`applyOpenRequests`.
Platform deltas are in `android-notes.md` row 33.

**Test.** `HermesCanonicalPromptsTest` (6): the approval envelope (id/method/params/request_id/generation, lifted
`kind`/`prompt_id`), a clarify envelope without `request_id`, the skipped shapes (no/empty prompt_id, unknown kind,
missing or string generation), `projecting` keeping existing `open_requests` and dropping invalid prompts, the
untouched snapshot without prompts, and `frame` carrying the generation.

### F8: destructive WebUI sign-out advances to the next server (issue #367)

iOS `AuthManager.signOut` (`AuthManager.swift:513-556`) treats the two server kinds differently: a Hermes dashboard
stays configured after sign-out (its record and data kept, the sign-in form shows with its address, #899), while a
WebUI server is removed destructively — best-effort server logout, then caches, drafts, unread marks, push pairing
and Bot caches go, the active server advances to the next remaining one, and onboarding shows only when none remain.
Android's `AuthRepository.logout()` only ran the non-destructive `markLoggedOut` for either kind, so a signed-out
WebUI server stayed in the registry and stayed active. The port checks `registry.kindOf(active.account.id) ==
ServerKind.Webui` first: best-effort `client.logout(timeoutMillis = logoutTimeoutMillis)` (a cancellation is
rethrown, other failures swallowed as before), `_sessionExpired` cleared, then the existing `forget(id)` path —
cached data cleared, cookies cleared under the origin lock, registry row removed, `restoreState()` resolves the next
remaining server (or `Unconfigured`), and `onServerForgotten` removes the Bot widget snapshot. The dashboard branch
is unchanged (`markLoggedOut`). Platform deltas are in `android-notes.md` row 34.

**Test.** `AuthRepositoryTest.signingOutOfAWebuiServerRemovesItsRecordAndReturnsToOnboarding` (the best-effort
logout request goes out, state `Unconfigured`, registry empty, active server null, cache cleared, widget hook
called) and `signingOutOfAHermesDashboardKeepsItsRecordForItsSignInForm` (state `LoggedOut`, record and active
server kept, widget hook untouched).

### F8: Move copy as catalogue keys with values resolved in the composable (issue #393)

iOS writes Move copy as `String(localized: "\(count) … \(destination)")`, so the string catalog key is the
template and the interpolated values are substituted after lookup; `shortList` joins up to three items with
`ListFormatter.localizedString(byJoining:)` and four or more as `"%lld more"` (`"%@ and %lld more"`)
(`MoveToHermesView.swift:174,331,405,479,487,588-599,692-695`). Android's `MoveToHermesPresentation` interpolated
English before the lookup (`"Signed in to $destination"`), so those literals asked the catalogue for keys it does not
carry and stayed English. The port introduces `MoveCopy` — a `Key` carrying the catalogue template, its ordered
`arguments` and an optional leading plural `quantity`, `Joined` (pieces with a separator) and `ListJoin` (locale list
join) — and returns it from every composed presentation function (`checkingRows`, `progressRows`, `reportRows`,
`pausedRows`, `couldNotStartReason` as one copy, `finishMessage` as its list of sentences, `changeList`/`shortList`);
`MoveStepRow` carries `MoveCopy` title/detail and `MoveCheckingUi.hostError` is a `MoveCopy`. The route resolves
through `MoveCopy.resolved()`: a plural key goes through `localizedPluralString(template, quantity, vararg
arguments)` (new overload: plural resource for the count, then ordered substitution of the other values), plain keys
through `localizedString(template, vararg arguments)`, `ListJoin` through `android.icu.text.ListFormatter` in the
active configuration's locale (minSdk 26). Copy decisions: the recovered row uses the iOS catalogue sentence (the
supplemental `The record of what was sent can’t be trusted…` key) instead of the Android-only wording; the saved-move
wording comes from the iOS keys (`This iPhone couldn’t save…`) because those are the translated ones — #438 does the
Android wording pass before 2.2.0; `Finishing` (Android's third progress step, absent from iOS) is a new 18-locale
supplemental key.

**Test.** `MoveToHermesStateTest` (26) and `MoveToHermesViewModelTest` (21) assert the template + argument structure of
every row, the list join form of `shortList`/`changeList`, the sentence list of `finishMessage`, and the host error
as `MoveCopy`; the previous tests read interpolated English and fail against the new code.

### F8: Add Server reachable from the home avatar's server switcher (issue #377)

iOS `AddServerView.swift:4-6` is the sheet titled "Add Server", and the home avatar's held menu
(`AvatarServerSwitcherMenu`, ported context #283) carries a shortcut into it beside the saved-server list and
"Manage Servers". Android's home avatar was tap-only (Settings), with no switcher, so Add Server was reachable from
Settings alone. The port adds an optional `onLongClick` to `HermexIconButton` (when set, the circle draws itself and
takes click + hold through `combinedClickable`, same content and haptics) and a `HomeServerSwitcherMenu` composable
with a pure `HomeServerSwitcherModel.from(servers, activeServerId)` (display name = server name or host fallback,
active row recorded). The menu shows a `Servers` header, each entry as a `DropdownMenuItem` (active disabled with the
check icon, `%@, active server` / `Switch to %@` accessibility labels), a divider, `Add Server…` and `Manage
Servers`; switching calls `AuthRepository.activate(id)` inside `runSuspendCatching` from the route's scope. `Add
Server…` navigates to the new `settings?addServer=true` route (Bool nav argument, `settingsRoute(openAddServer)`), and
`SettingsRoute(startWithAddServer)` fires `SettingsViewModel.openAddServer()` once (rememberSaveable guard) so the
existing Add Server sheet opens — no duplicate Add Server UI. Delta: iOS presents the sheet over home, Android lands
on Settings with the sheet open; everything uses existing catalogue keys.

**Test.** `HomeServerSwitcherModelTest` (4): display names/active marking, host fallback, empty list, unknown active
id. `SettingsAddServerRouteTest` (2): `settingsRoute()` shapes (`settings`, `settings?addServer=true`). Full suite
2275 / 0 failures; lint + androidTest compile + parity/parity_test/catalog/literals/UI copy/keys green.

### F8: per-server Bot Screen switch and hold hand-back (issue #376)

iOS `SettingsServerPage.swift:455-478` (`BotScreenToggleSection`) is a per-server "Bot Screen (beta)" switch, off by
default, shown only on a Hermes dashboard server page; turning it off hands back every hold via
`ScreenHolds.handBackAll(server:)` (`ScreenControl.swift:108-185` — each held Profile released through its host
client, forgotten only when the host answers, unreachable holds kept, 4 s deadline), and forgetting a server removes
its Bot Screen settings and holds (`AuthManager.swift:687-689`). Android kept the screen trackpad flag in an inline
`hermex_screen` preference key and had no switch or outside hand-back. The port adds `data/screen/BotScreenSettings.kt`
(`botScreen.enabled|` and `botScreen.usesTrackpad|` under `ServerRegistry.normalizedId`, `remove`), points
`ScreenRoute`'s trackpad reads/writes at it, and adds `data/screen/ScreenHolds.kt.handBackAll` built on
`ScreenHostCalls` with `withTimeoutOrNull(DEADLINE_MILLIS)`; `AppContainer.handBackScreens(serverKey)` builds one
client per Profile through the shared `screenHostClient`, and `onServerForgotten` removes the prefs and holds.
`SettingsRoute` gains `onBotScreenDisabled: suspend (String) -> Unit` (wired in `HermexApp` to
`container.handBackScreens`) and renders the `Bot Screen (beta)` toggle + footnote for the active Dashboard account's
server, flipping the stored value and handing back on off. Deltas are in `android-notes.md` row 37.

**Test.** `ScreenHoldsTest` (5): handing back releases every hold and forgets what the host answered; a hold the
host cannot reach stays saved; no holds means no client is built; a hold on another server is untouched; a hand-back
past the deadline stops and keeps the hold. `BotScreenSettingsTest` (2): the enabled and trackpad keys match the iOS
per-server keys (`botScreen.enabled|…`, `botScreen.usesTrackpad|…`). Targeted 7/7; full suite 2282 / 0 failures;
lint + androidTest compile + parity/parity_test/catalog/literals/UI copy/keys green.

### F8: paginated Load more for host session lists (issue #351)

iOS pages Hermes host session lists (`SessionListViewModel.swift:1883,1905`) through `HermesREST.sessionList`
(`GET /api/sessions` with `profile`, `order=recent`, `archived=exclude|only`, `limit=100`, `offset`, `min_messages=1`
for ordinary lists, and `sources=cron` or `exclude_sources=cron,kanban,oneshot,subagent,tool` depending on the list —
`HermesREST.swift:565-576`): a page appends with pinned/back-fill dedupe and the list ends on a short page or a page
that adds no new row, with a Load more row that auto-loads near the end or on tap. Android fetched the host list in one
request. The port adds `core/model/HermesSessionPage.kt` (`HermesSessionRow`, `HermesSessionPage`, `HermesSessionPages`,
`HermesProfilePages`), `Endpoint.HermesSessionList` + `HermesApiClient.sessionList`, `SessionRepository` paging, and
`SessionListViewModel`/`SessionListRoute` Load more rows for the ordinary and scheduled host lists, merged into the
production refresh. Platform delta (row 38): Android has no All Profiles UI, so pages use the active profile unless
`showsAllProfiles` is set.

**Test.** `HermesSessionPageTest` (7) + `HermesApiClientSessionPageTest` (3): endpoint query shapes for ordinary,
archived and scheduled lists, page decoding, dedupe/end conditions, pinned back-fill. Full suite 2292 / 0 failures;
lint + androidTest compile + parity/parity_test/catalog/literals/UI copy/keys green.

### F8: transcript image pager (issue #348)

iOS `ImageLightboxPager.swift` (`df6bca1f` #1518) shows a reply's images as one full-screen gallery: opening at the
tapped image, `HorizontalPager` swiping across that reply's raster images in order (deduped), an `n of N` counter, a
shared chrome toggle on tap, paging locked while the displayed image is zoomed, a ±1 admission window around the
current page, per-page loading/retry/detail and pinch/double-tap zoom; the Share action comes from `18529cac` (#1697).
Android could only open one transcript image in `TranscriptMediaPreviewSheet` (with Share since #414). The port adds
`ui/chat/ImageLightboxPager.kt` (`ImageLightboxGallery`, `TranscriptImageLightboxPager`) and pure
`ImageLightboxPagerPolicy.kt` (gallery composition from the tapped reference plus the reply's media, admission window,
zoom-lock rule, counter text) with 6 unit tests, and wires `ChatRoute`'s transcript MEDIA tap: a reference whose kind
opens in the image lightbox sets the gallery state (the tap passes the reply's `replyMedia` list alongside the
reference), others keep `previewTranscriptMedia`; the pager renders over the chat with the transcript media loader and
reuses the existing download/save helpers (`TranscriptMediaDownloadButton` and the save-to-gallery function are now
`internal`). Delta (row 39): flick-down dismiss is not ported.

**Test.** `ImageLightboxPagerPolicyTest` (6). Full suite 2288 / 0 failures; lint + androidTest compile +
parity/parity_test/catalog/literals/UI copy/keys green.

### F8: About page — support details, troubleshooting and diagnostics (issue #372)

iOS `SettingsAboutPage.swift` + `SupportReport.swift` give the About page a Support Details preview (selectable
report text, Copy → Copied, state reset when the active server changes), a Troubleshoot with Hermes action for
dashboard servers that queues a triage prompt as a new chat, a Diagnostics count opening a Diagnostics page, and the
About links folded under a Troubleshooting section. Android's About page only listed app/version rows. The port adds
`data/diagnostics/DiagnosticReport.kt` (report model + serialization), `DiagnosticsRows.kt` (pure row text),
`DiagnosticsStore.kt` (local JSON files: retention 10 reports / 14 days / 2 MB, content-hash dedupe, delete,
delete-all, in-flight delete guard) and `AndroidDiagnosticsLog.kt` (crash reports from an uncaught-exception handler
wired in `HermexApplication`), plus `ui/settings/DiagnosticsRoute.kt`, `AndroidSupportReport.kt`, `SettingsAppInfo.kt`
and the reworked About section in `SettingsRoute` (Support Details `AlertDialog` with selectable text and Copy/Done,
Troubleshoot with Hermes through the shared-draft/new-chat path with a failure alert, Diagnostics row and screen,
links under Troubleshooting), routed from `HermexApp`. Deltas are in `android-notes.md` row 40 (unported Usage
Reports/Acknowledgements/supporter links; single-slot `SharedDraftStore` instead of a 10-slot queue; no
`HermesAttemptRecord` last-attempt data; JVM uncaught exceptions only; AlertDialog instead of a navigation sheet; iOS
worded keys pending #438).

**Test.** `DiagnosticsStoreTest` (9), `DiagnosticsRowsTest` (4), `AndroidSupportReportTest` (9), `SettingsAppInfoTest`
(2): 24/24. Full suite 2296 / 0 failures; lint + androidTest compile + parity/parity_test/catalog/literals/UI copy/keys
green.

### F8: offer to replace a saved WebUI server with a Hermes dashboard at the same address (issues #365, #412)

iOS `f56f4df8` (#1032, issue #1027) stops the add flow when the detected dashboard's address already has a saved
WebUI server: the state carries "A webui server is saved at this address." and a Replace… action in both onboarding's
Connect and Settings → Add Server, with the iOS confirmation copy. Confirming signs in to the dashboard **first** — a
refused sign-in or missing credentials leaves the WebUI record, cookie and cache untouched — then removes the WebUI
record with its custom headers, cached data and Bot hooks and adds the dashboard carrying the WebUI server's display
name, initials and colour. A saved Hermes dashboard still answers "This server is already configured." and is never
replaced (refused with no network call); the plain WebUI add/configure paths are unchanged. The port adds
`AuthRepository.replaceWebuiServer` (repository-level guards + sign-in-first ordering), the pure shared
`ui/WebuiReplacePolicy.kt` (when the offer shows, the copy keys, the identity carry-over rule), and wires the offer,
confirmation dialog and confirmed replace into `OnboardingViewModel`/`OnboardingRoute` and
`SettingsViewModel`/`SettingsRoute` (Settings keeps the WebUI identity unless new identity fields were entered, as iOS
does). Both issues are closed by this slice: #412 is the offer, #365 the replacement. Deltas are in `android-notes.md`
row 41 (shared cookie jar cleared just before the dashboard sign-in and restored on failure; no best-effort WebUI
logout request after the switch because it would hit the same host and could end the new session;
`SettingsViewModel`'s decision logic lives in the tested `WebuiReplacePolicy`).

**Test.** `AuthRepositoryTest` (+3: sign-in-first replace keeps identity/headers/cookie cleanup; saved Hermes refusal
with zero requests; missing credentials leaves the WebUI server), `OnboardingViewModelWebuiReplaceTest` (1: offer with
no sign-in, refused sign-in keeps the WebUI server, confirmed replace swaps with the WebUI identity),
`WebuiReplacePolicyTest` (4). Full suite 2306 / 0 failures; lint + androidTest compile + parity/parity_test/catalog/
literals/UI copy/keys green.

### F8: enforce presence suppression with the attention-kind escape (issue #378)

iOS `PushPresence` (`PushNotificationRouter.swift:206-257`) records the conversation on screen: chat screens enter a
`Viewer(server, sessionID)` — a webui session's own ID, or a Hermes session's current stored key — and only the
entering owner can clear it; the app lock hides the viewer while locked so its chat's banners still show (#885); and
`presentation` returns no options when a relay push is about that viewer's conversation on the server that sent it,
that pairing's `presenceSuppression` is on, and the payload's `kind` is not one of the attention kinds (`approval`,
`clarify`, `input`, `turn_error`). Android carried `presence_suppression` in `PushPreferences` but never enforced it.
The port adds `push/PushPresence.kt` — viewer record with owner-scoped `leave`, a lock hook, `attentionKinds`,
`suppressesBanner(payload, viewer, match)` (same server key, same session id, suppression on, kind not attention),
and the app-wide `shared` instance — and `RelayPushIntake.receive` returns the new
`RelayPushDropReason.PresenceSuppressed` before posting; `RelayPushIntake.of` / `RelayMessagingIntake.create` wire the
production viewer (`PushPresence.shared.viewer`), and `ChatRoute` enters/leaves the viewer from
`hostSessionId ?: sessionId` and the chat's normalized server key (`ServerRegistry.normalizedId`). Deltas are in
`android-notes.md` row 42 (lock hook defaults to unlocked until #370 App Lock; the intake check is where Android
enforces the foreground rule).

**Test.** `PushPresenceTest` (6): owner-scoped enter/leave, the locked hook hiding the viewer, a reply to the on-screen
conversation suppressed (and the intake returning `PresenceSuppressed` with nothing posted), every attention kind
showing, another session / another server / suppression off showing, and no viewer making no suppression decision.
Full suite 2326 / 0 failures; lint + androidTest compile + parity/parity_test/catalog/literals/UI copy/keys green.

### F8: tool-result formatting, edit diffs and group summary (issue #342)

iOS formats tool activity through `ToolCallDisplayFormatter` (JSON envelope unwrapping, terminal output, escaped and
double-encoded previews), `ToolCallDiff` (edit diff resolution from the result, args, old/new or content shapes; diff
counts; truncation), `ToolCallSummaryFormatter` (one-line verb + detail per call, row status heuristics) and
`ToolCallGroupSummary` (a grouped fan-out's summary sentence). Android previously drew raw tool output and raw args.
The port adds `ui/chat/ToolCallDisplayFormatter.kt`, `ToolCallDiff.kt`, `ToolCallSummaryFormatter.kt` and
`ToolCallGroupSummary.kt` as pure Kotlin (34 unit tests: `ToolCallDiffTest` 15, `ToolCallGroupSummaryTest` 6,
`ToolCallSummaryFormatterTest` 13) and wires them into the production `ToolActivityCard`/`ToolCallCard`/
`ToolCallDetails` composables: summary verb + detail, diff counts, the +/- diff body, a partial-diff caption, and the
group summary title; `MarkdownDiffCodeBlock` gains the shared caption row. Deltas are in `android-notes.md` row 43
(no `isCompleted`/duration on Android's `ToolCall`, so the row takes an explicit `isCompleted`; the group sentence is
localized in the composable with the existing plural keys; no `ClarifyResult` model, so iOS's ClarifyResult row body
is not ported).

**Test.** `ToolCallDiffTest` (15), `ToolCallGroupSummaryTest` (6), `ToolCallSummaryFormatterTest` (13). Full suite
2360 / 0 failures; lint + androidTest compile + parity/parity_test/catalog/literals/UI copy/keys green.

### F8: @file autocomplete and composer chips (issue #338)

iOS composes `@file` mentions through `ComposerFileTrigger.swift` (trigger + query parsing), `ComposerChipToken.swift`
(token grammar + catalog), `FilePathSearch.swift` and `BotFilePathSearch.swift` (search over the workspace: Hermes
`complete.path`, webui `/api/list`), with the chips drawn as attachments in the composer while the prompt is
serialized from the exact draft source text. Android's composer was plain text. The port adds
`ui/chat/ComposerFileTrigger.kt`, `ComposerChipToken.kt`, `ComposerFilePathSearch.kt` and
`ComposerChipVisualTransformation.kt` as pure Kotlin (38 tests across `ComposerFileTriggerTest` 11,
`ComposerChipTokenTest` 18, `ComposerFilePathSearchTest` 7, `ComposerFileAutocompleteWiringTest` 2), adds
`HermesCalls.completePath` and `ChatRepository.directoryList`, extends `Dto.kt`'s `WorkspaceEntry` with `is_dir` and
`target_outside_workspace`, wires the search/confirmation/recording for both hosts in `ChatViewModel`, and tracks
`TextFieldValue` selection, the autocomplete surface and the chips in `ChatRoute`. Deltas are in `android-notes.md`
row 44 (chips as styled spans in `BasicTextField` — no `NSTextAttachment`; the bot-mention chip variant is out of
scope with no Android bot composer mention path).

**Test.** `ComposerFileTriggerTest` (11), `ComposerChipTokenTest` (18), `ComposerFilePathSearchTest` (7),
`ComposerFileAutocompleteWiringTest` (2); `SlashAutocompletePolicyTest` still green. Full suite 2398 / 0 failures;
lint + androidTest compile + parity/parity_test/catalog/literals/UI copy/keys green.

### F8: first-run notification-when-done offer (issue #384)

iOS `NotificationOffer` asks once per install — after a user's first normal send or voice note actually starts a run —
whether Hermex should notify when a reply is done: a per-install `notificationOffer.hasOffered` flag claimed before
the offer shows, a pure decision that skips the offer when notifications are already paired or alerts are on, when
permission was denied, or once claimed; accepting local alerts runs the notification permission / response-complete
enable flow, accepting push opens the notifications settings, and declining changes no setting with the claim
suppressing the offer forever. The port adds `ui/push/NotificationOffer.kt` (pure `decide`/`claim` plus the
`SharedPreferences`-backed `hasOffered`), extends `AndroidNotificationPermissionPolicy` with the iOS authorization
status mapping (2 more test cases), persists the flag through `LocalSettingsRepository`, claims it in `ChatViewModel`
when a send or voice note starts a run, and offers from `ChatRoute` (both `HermexApp` chat call sites): local alerts
reuse the existing permission/response-complete flow, push opens Settings scrolled to Notifications through the new
`settingsRoute(openNotifications = true)` (`SettingsRoute` gains the same one-shot handling as #377's Add Server).
Deltas are in `android-notes.md` row 45.

**Test.** `NotificationOfferTest` (8), `AndroidNotificationPermissionPolicyTest` (4), `SettingsAddServerRouteTest` (3):
15/15. Full suite 2409 / 0 failures; lint + androidTest compile + parity/parity_test/catalog/literals/UI copy/keys
green.

### F8: per-file viewed marks and collapse persistence for git review (issue #355)

iOS `ReviewProgressStore.swift` keeps a review's progress as scope → file → `FileProgress(isCollapsed, viewedPatch)`:
a collapsed file stays collapsed across reopening, "Mark as viewed" records the patch fingerprint of the loaded
diff and shows again only while that patch is unchanged (a mismatch clears the mark and opens the file), diff files
default folded for lockfiles, generated files and files over 400 lines, and pruning happens on complete status
reads; the scope key is `webui|sessionId`, `branch` or `since` depending on the git scope. Android's review had
neither viewed marks nor persisted folds. The port adds `ui/git/ReviewProgressStore.kt` (scope/file/progress model,
`ReviewDiffProgress` toggle/reveal/toggleViewed/apply, prune rules) with `ReviewProgressStoreTest` (12) and
`GitViewModelReviewProgressTest` (3), wires collapse and Mark as viewed into `GitViewModel`/`GitRoute` through the
app-container instance in `HermexApplication`, threads the store through `HermexApp`, and has
`ChatGitViewModel`/`ChatRoute` prune the shared store on a complete status read. Deltas are in `android-notes.md`
row 46 (production scope `webui|sessionId` until #357 wires `branch`/`since`; the store is app-container scoped —
process lifetime, keyed by session scope — rather than strictly per ChatView).

**Test.** New: `ReviewProgressStoreTest` (12), `GitViewModelReviewProgressTest` (3); existing `GitViewModelPullRequestTest`
(7) and `ReviewWordDiffTest` (7) still green. Full suite 2424 / 0 failures; lint + androidTest compile +
parity/parity_test/catalog/literals/UI copy/keys green.

### F8: OIDC / trusted-header / already-signed-in sign-in semantics (issue #363)

iOS `AuthManager.swift:24-55,238-242` distinguishes the sign-in modes a host reports at `/api/status`:
`oidc_enabled`, `trusted_auth_enabled`, and an already `logged_in` session. A trusted-header host that already has a
session is treated as signed in — no password is posted — and a host with password auth off yields the specific iOS
message for OIDC-only, trusted-header-without-session, or passkey-only sign-in rather than one generic refusal.
Android read only `auth_required`/`auth_providers` and treated every password-off host as passkey-only, and its
onboarding asked for a password even when the host said it was already signed in. The port extends
`AuthStatusResponse` with `oidc_enabled`, `trusted_auth_enabled` and the derived `isAlreadySignedIn`, adds the shared
`AuthRepository.unsupportedSignInMessage` with the three iOS messages, makes `configure` and `addServer` skip the
login when the status reports `logged_in` and otherwise raise the matching message, and points onboarding's
`reportWebui` at the same helper.

**Test.** `AuthRepositoryTest` (+4: trusted-header already-signed-in `addServer`/`configure` with no login request;
OIDC-only and trusted-header-without-session error copy; passkey-only and missing `password_auth_enabled` fallthrough)
and new `OnboardingViewModelWebuiSignInTest` (3: status messages and when the password is required). Full suite 2431 /
0 failures; lint + androidTest compile + parity/parity_test/catalog/literals/UI copy/keys green.

### F8: syntax-highlighted source reader with line numbers and wrap toggle (issue #353)

iOS `SourceViewer` (`SourceFileRows`, `SourceHighlightLanguage`, `SourceHighlighter`, `SourceFileSurface`/ViewModel,
v2.2.0) shows a workspace text file as a line-numbered source reader: a monospace gutter with line numbers, syntax
colours, windowed highlighting (40 rows of overscan, re-requested 20 rows from the end), lines over 1000 characters
left plain, tabs expanded to four spaces, trailing CR/final newline handled, a `Plain Text` chip when no language
applies and a `Wrap Lines` pill sharing the `chatDisplaySettings.wrapsCodeBlockLines` setting; Markdown previews
honour the wrap setting too. Android's workspace preview showed the file as one plain blob. The port adds
`ui/workspace/SourceFileRows.kt` (rows, language resolution, run splitting, windowing), `SourceHighlightLanguage.kt`,
`SourceHighlighter.kt` (existing Prism4j with `HermexGrammarLocator`, no new dependency) and `SourceFileReader.kt`,
wires them into `WorkspaceRoute`'s preview and threads the settings into `HermexApp`. Deltas are in
`android-notes.md` row 48 (grammar coverage, plain-text languages, no tap-to-select copy/comment affordances, no
Markdown Preview/Source toggle, approximate Highlightr palettes).

**Test.** `SourceFileModelTest` (7): rows, language resolution, run splitting, JSON highlighting and long-line
blanking, unsupported language, light/dark colours. Full suite 2431 / 0 failures; lint + androidTest compile +
parity/parity_test/catalog/literals/UI copy/keys green.

### F8: approval AI summary, scope line and command block (issue #339)

iOS `ApprovalSummary` and `ApprovalRequestInset.swift:210-231` (v2.2.0) render an approval ask as: what the host
flagged (description), the raised monospace selectable command block, a scope line naming where the pending ask comes
from, and — behind the opt-in `chat.explainApprovalsInPlainWords` setting — a short plain-words summary fetched with
`llm.oneshot` while the approval is pending, cleared on answer, withdrawal or the toggle going off; the actions read
Allow session / Always allow. Android showed the raw payload without a summary, scope line or command block. The port
adds `ui/chat/ApprovalSummaryPolicy.kt` (llm.oneshot input formatting, English language name, reply-to-state policy,
visibility policy), extends `ui/bots/ApprovalScope.kt` (webui server-sentence host, PendingApproval/HostPrompt scope
derivation), adds `HermesMethod`/`HermesCalls` for `llm.oneshot`, the opt-in Settings toggle persisted under the iOS
key, and wires `ChatViewModel` to load one summary per host approval (20 s timeout, cancelled and cleared on
answer/withdraw/off; the request names the runtime session id) while `ChatRoute` renders the description, raised
command block, AI summary, scope line and the iOS action labels.

**Test.** New `ApprovalSummaryPolicyTest` (7) and `ApprovalSummaryFlowTest` (2); extended `ApprovalScopeTest` (13),
`HostPromptCoordinatorTest` (14), `ChatDisplaySettingsTest` (6), transport `HermesCallsTest` (11). Full suite 2443 /
0 failures; lint + androidTest compile + parity/parity_test/catalog/literals/UI copy/keys green.

### F8: /btw as a side panel instead of a transcript message (issue #336)

iOS `HermesBtwPanel` / `HermesChatSideTasks` (v2.2.0) treat `/btw <question>` in a Hermes host session as a side
question: it sends `prompt.btw` over the host socket, opens a side panel (waiting → answered / unavailable) fed by
`btw.complete` keyed by `task_id` — a completion that arrives before the task is recorded still lands — closing the
panel ignores later answers, the panel collapses to a one-line bar while a host request owns the slot, and toggles to
a full-screen presentation. Android sent `/btw` as an ordinary prompt and appended the answer to the transcript. The
port adds `ui/chat/HermesBtwPanel.kt` + pure `HermesBtwPanelPolicy.kt`, `HermesCalls.promptBtw`, and wires the
`prompt.btw` send, `btw.complete` handling by `task_id`, the `ChatUiState` panel state, close/ignore, the collapsed
bar and the full-screen toggle into `ChatViewModel`/`ChatRoute`; the legacy non-host WebUI `/btw` path stays, as it
does on iOS.

**Test.** `HermesBtwPanelPolicyTest` (9), `HermesBtwPanelTest` (1): panel transitions, early completion, close/late
answer, collapsed bar, full-screen toggle, prompt.btw send shape. Full suite 2448 / 0 failures; lint + androidTest
compile + parity/parity_test/catalog/literals/UI copy/keys green.

### F8: push preference surface with a write journal (issue #381)

iOS `HermexPushSettingsPage.swift:92-95` + `PushRegistrar.swift:263-309` (v2.2.0): the push settings surface exposes
Reply Notifications, Subagent Notifications (stored inverted as `muteSubagents`), Show Previews (with the "Previews
include message text." note) and Quiet the Open Chat (`presenceSuppression`, on by default, enforced by the app). A
change goes through a journal: the previous preferences plus a `preferencesNeedSync` marker are written before the
relay is asked, the new preferences are registered through the existing registration route, the marker clears only
once relay and stored pairing agree, a failed write rolls back by re-registering the original preferences (Unconfirmed
when that rollback cannot be confirmed), and a pending marker is retried on the next launch refresh/resume. Android
stored `PushPreferences` (with `presenceSuppression`, #378) but had no settings surface and no journal on writes. The
port adds `push/PushPreferencesJournal.kt` (pending/accepted/restored/confirmed pure model),
`PushDeviceRegistrar.updatePreferences` with that transaction (registered prefs shape from iOS `DeviceRegistration`),
the paired surface plus PendingSync ("Not synced with the relay yet." + Try again → retry) and failure rows in
`HermesPushNotificationsSection`/`Policy`/`Controller`/`PairingSession`, and switches `SettingsRoute` to
`controller.onResume()` (clears a prior failure like iOS `reload()`); `saveAfterAccepting` clears a pending marker on a
launch refresh/register. Deltas are in `android-notes.md` row 51 (registrar takes the server key and reads the stored
pairing; marker is a boolean `preferences_need_sync` in the pairing document; no activity registrar to refresh).

**Test.** 11 new tests: `PushDeviceRegistrarTest` (+5 journal/write-path), `HermesPushNotificationsPolicyTest` (+3
surface), `HermesPushNotificationsSessionTest` (+3 controller/session end-to-end incl. refusal + Try again and resume
retry). Full suite 2471 / 0 failures; lint + androidTest compile + parity/parity_test/catalog/literals/UI copy/keys
green.

### F8: PDF/audio/video previews and the Quick Look office fallback (issue #359)

iOS `FilePreviewViewModel.swift:103` + `QuickLookFilePreview` (v2.2.0) preview a workspace binary through Quick Look
when its extension has a Quick Look type (`pdf`, audio `aiff flac m4a mp3 wav`, video `avi mov mp4`, office/iWork
`doc docx xls xlsx ppt pptx key numbers pages`, `rtf`, `svg`, `usdz`) after downloading at most 25 MiB
(`BotArtifactBuffer.maximumBytes`); listed binaries (`zip 7z tar gz xz bz2 rar exe jar class dmg pkg sqlite db …`) are
never downloaded to preview and the rest takes the text preview. Android had text/image previews only. The port adds
`WorkspacePreviewKind` and the classification policy to `WorkspaceFilePreviewPolicy.kt` (extension sets,
`QUICK_LOOK_MAX_BYTES = 25 MiB`, `previewKind`, `loadsTextPreview`, `shouldLoadRawPreview`, `exceedsPreviewLimit`) and
`ui/workspace/WorkspaceMediaPreview.kt`: PDF pages rendered with Android's `PdfRenderer`, audio and video with
`MediaPlayer`/`VideoView` inside an `AndroidView` with a media controller, bytes written to `cacheDir/workspace-preview`
for the platform renderer; `WorkspaceRoute`/`WorkspaceViewModel` drive the download (≤ 25 MiB), loading/error states
and the download-only fallback. Deltas are in `android-notes.md` row 52 (office/iWork types resolve as `DownloadOnly`
— no native office viewer, no new dependency; `MediaPlayer`/`VideoView` instead of AVPlayer; cache directory).

**Test.** `WorkspaceFilePreviewPolicyTest` (12): preview kinds for every extension table, unavailable binaries, the
25 MiB cap, raw-byte load rules, mime types, display name/line count, empty text content, badges, readable sizes.
Full suite 2474 / 0 failures; lint + androidTest compile + parity/parity_test/catalog/literals/UI copy/keys green.

### F8: delegated-work list, inline strip and toolbar button (issue #335)

iOS `ChatView.swift:2264-2351` (v2.2.0) surfaces a reply's delegated subagent workers: a toolbar button opens the
roster and an inline strip sits in the transcript while workers are active. The roster comes from `subagent.list`
(the subagent calls carry the exact iOS params from `HermesCall.swift:295-297`), ordered as a hierarchy with bounded
rows; one worker's output tail is fetched on demand with `subagent.tail` (client-bounded for unexpectedly large text);
lifecycle events coalesce into a single list read; a late reply cannot populate a disconnected generation; and the
destructive `subagent.interrupt` sits behind a confirmation — one call per tap, safe when a worker id is reused,
`not_found` keeps the inactive message after refreshing the roster, an ownership rejection asks for a reconnect, and
an unsupported method degrades without inventing workers. The strip hides while the chat shows cached data. The port
adds `ui/chat/HermesDelegatedWorkUi.kt` (roster sheet, inline strip, toolbar button, interrupt confirmation),
`HermesMethod.SubagentList`/`SubagentTail`/`SubagentInterrupt` + `HermesCalls`, `ChatViewModel` state and event
handling, `ChatRoute` wiring and three icons.

**Test.** `HermesDelegatedWorkTest` (10): exact iOS params, tolerant decoding with hierarchy ordering and row bounds,
tail loaded only on demand and client-bounded, late list reply rejected, lifecycle coalescing, completion/id reuse
during confirmation, duplicate interrupt tap, not_found keeps the inactive message, ownership rejection asks for a
reconnect, unsupported method degrades. Full suite 2484 / 0 failures; lint + androidTest compile + parity/parity_test/
catalog/literals/UI copy/keys green.

### F8: dashboard-only Settings pages — API Keys, Plugins, Connected Apps, Profile serving (issues #374, #375)

iOS `SettingsServerPage.swift:142-223,455-478` opens four dashboard-only pages (v2.2.0): **API Keys**
(`APIKeysView.swift:5-138` — the keys one Profile's `.env` sets, grouped by category, each opening to replace or remove,
plus **+** to add one); **Plugins** (`PluginsView.swift:7-324` — a Profile's plugins with search and filters, a row
switch applying at once unless Hermex or sign-in relies on it, **+** install after a review, user installs removable,
the two Hermex-managed plugins open their own page); **Connected Apps** (`ConnectedAppsView.swift:8-341` — the apps a
Profile's Nous account can connect, connected first then by category, sign-in through Nous Portal in a browser, each
connected app opening to its accounts with Disconnect); and **Serve Every Profile**
(`ServeEveryProfileView.swift:176-328`, #1611 — the guided fix for a Webapp serving one Profile: preflight, remove
the duplicate bot credential for the Profile that should not keep it, start the migration after one confirmation,
wait for the restarted gateway, check the Profile's chats open). The port adds `APIKeysRoute.kt`, `PluginsRoute.kt`,
`ConnectedAppsRoute.kt`, `ServeEveryProfileRoute.kt` + `ServeEveryProfileModel.kt`, the shared `SettingsHostUi.kt`
(`SettingText` key/raw/joined resolution) and `SettingsJson.kt`, the `HermesMethod` connector calls
(`connectors.catalog`, `connectors.list`, `connectors.connect`, `connectors.operation.wake`, `connectors.accounts`,
`connectors.accounts.remove`), and wires the pages from a Hermes server's Settings page through
`SettingsRoute`/`SettingsViewModel`/`HermexApp`/`HermexApplication`. Both issues are closed by this slice: #374 =
API Keys + Plugins, #375 = Connected Apps + Profile serving.

**Test.** `SettingsControllersTest` (11) + `SettingsModelsTest` (15). Full suite 2510 / 0 failures; lint +
androidTest compile + parity/parity_test/catalog/literals/UI copy/keys green.

### F8: settled-turn folding (issue #340)

iOS `ChatTranscriptView.swift:852-900` with `TranscriptTurnFolds.derive` (v2.2.0) folds a finished turn's thinking,
tool calls and interim replies behind a single row that shows the turn's duration; tapping the row expands it again.
The derivation classifies the messages of a turn, the activity anchors that fold, how grouped tool runs count, and
decodes the duration. The port adds `ui/chat/TranscriptTurnFolding.kt` (pure classifier, `transcriptMessages` builder,
duration decoding, `derive`; 15 tests in `TranscriptTurnFoldingTest`), the fold row and expand/collapse state in
`ChatRoute`, turn-outcome tracking in `ChatViewModel`, and the `Dto.kt` fields the derivation reads. Deltas are in
`android-notes.md` row 55 (no `ClarifyResult.foldedQuestionLines` / separate reasoning-group model — anchors come from
inline reasoning/tool calls plus `completedToolCallGroups`; content-based steer detection).

**Test.** `TranscriptTurnFoldingTest` (15). Full suite 2525 / 0 failures; lint + androidTest compile +
parity/parity_test/catalog/literals/UI copy/keys green.

### F8: workspace-wide file search (issue #352)

iOS `FileBrowserViewModel.swift:291-325` (v2.2.0) searches the whole workspace on a Hermes host: `complete.path` (with
cwd + profile) returns path hits shown in a Workspace section above the open folder's list, each with its name and
parent path; the search has searching / found / unavailable states (Try Again), hides hits already listed in the open
folder, reuses the panel word, and is absent on a webui host. The port adds `HermesCalls.completeWorkspacePath(word,
cwd, profile)` (`complete.path` `{word, cwd, profile}`, iOS `HermesCall.swift:269,805-806`), pure
`ui/workspace/WorkspaceFileSearchPolicy.kt`, `data/transport/HostWorkspaceFileSearch.kt` +
`AppContainer.workspaceFileSearch(baseUrl, sessionId)` (a fresh host socket; cwd/profile resolved via `/api/session`),
`WorkspaceViewModel` search (250 ms debounce, generation cancellation, retry, scope-keyed settlement, opening a hit
previews the file without listing folders), the `WorkspaceRoute` Workspace section (Searching…, unavailable + Try
Again, hit rows, Open Folders header, clear search) and wiring from `HermexApp`/`HermexApplication`. Deltas are in
`android-notes.md` row 56 (session-id-keyed scope; flat folder browser; no `local` backend gate; null on webui).

**Test.** `WorkspaceFileSearchPolicyTest` (6), `WorkspaceViewModelSearchTest` (5), `HostWorkspaceFileSearchTest` (3),
transport `HermesCallsTest` (12). Full suite 2524 / 0 failures; lint + androidTest compile + parity/parity_test/catalog/
literals/UI copy/keys green.

### F8: relay activity-token leg behind the foreground-service card (issue #383)

iOS `PushRelayClient.swift:11-14,78-90,128-137` with `PushActivityRegistrar` (`PushRegistrar.swift:520-614`, v2.2.0)
registers a running reply's foreground-service card with the relay:
`PUT {relay}/installs/{install_key}/devices/{device_token}/activities/{session}` (URL-encoded session segment, strict
`{"activity_token": …}` body) and `DELETE`s it when the run finishes, stops, clears, expires or times out. The
registrar keeps the desired and the relay-confirmed route per server/session (equality over relay, install, device and
session), retires a route (cleaning a persisted route first), forgets routes on server removal, republishes on
refresh, and a failed retirement blocks a replacement for the same route. Android had the card black (`StreamRecoveryService`)
but never told the relay. The port adds `push/PushActivityRegistrar.kt` (pure: desired/registered routes, retire,
forget, refresh), the relay client's activity PUT/DELETE calls, `PushDeviceRegistrar` hooks (refresh republishes the
card routes, preference updates refresh, revoke/forget forget them), `AppContainer.pushActivities` as the single shared
registrar, and `StreamRecoveryService` registering on stream start/resume and retiring on finish/stop/clear/expiry/
timeout. Delta (row 57): Android has no ActivityKit push token, so the card's activity token is the pairing's FCM
registration token (`registeredToken`), resolved at PUT time.

**Test.** `PushActivityRegistrarTest` (11) plus extended `PushDeviceRegistrarTest`, `PushRelayClientTest`,
`PushTestSupport`. Full suite 2528 / 0 failures; lint + androidTest compile + parity/parity_test/catalog/literals/UI
copy/keys green.

### F8: usage reports consent, preview and weekly send (issue #373)

iOS `SettingsUsageReportsPage.swift` + `Config/UsageReports.swift` (v2.2.0) implement a device-wide, opt-in weekly
usage report: consent stored under `usageReports.acceptedVersion`/`declinedVersion`, a preview page showing every wire
field (an example with sample counts before consent, this week so far after consent), per-week tallies (days active,
completed responses, features used, cards, settings, servers by kind and version), and a weekly rollover that sends
the finished week to the collector (`first_report_of_month`; the attempt is recorded before the POST). The port adds
`data/usage/UsageReports.kt` (pure wire model with sorted-key JSON, `UsageWeekID`, `UsageTallies`, `UsageFeature`,
consent and rollover/send; 17 tests) and `data/usage/AndroidUsageReports.kt` (SharedPreferences store under the iOS
keys, device facts, OkHttp POST, debug builds never send), `ui/settings/UsageReportsRoute.kt` (consent page + preview
page) with a `Usage Reports` row under Settings › App, the foreground send on app visibility
(`AppVisibilityTracker`/`HermexApplication`), the completed-response tally from `ChatViewModel`,
`home_widget`/`share_extension` tallies, and the route in `HermexApp`. Deltas are in `android-notes.md` row 58
(`appstore` channel fallback; `app_lock` false until #370; push_enabled from stored pairings; Settings-only consent;
only two features observed; English App Store/TestFlight labels).

**Test.** `UsageReportsTest` (17 new) inside the 23-test targeted run (`ComposeLocalizedStringCatalogTest`,
`SettingsAppInfoTest`). Full suite 2574 / 0 failures; lint + androidTest compile + parity/parity_test/catalog/literals/
UI copy/keys green.

### F8: Ask Hermex quote-to-composer (issue #337)

iOS `ResponseSelectionInput.swift:264` + `ComposerQuote` (v2.2.0): selecting text in a reply offers an "Ask Hermex"
action; the passage attaches to the composer as a quote chip (with a "Quoted passage" detail sheet and Remove Quote),
the outgoing prompt carries the quote as a Markdown blockquote, the quote persists across relaunch (tolerant codec),
send is gated while the quote is pending, and the quote clears when the send is consumed and returns if it fails. The
port adds `ui/chat/ComposerQuote.kt` (pure model, preview, persisted codec, message formatter),
`ResponseSelectionAction.kt` (selection extraction + `TextView` ActionMode callback for reply Markdown/quoted text
and the Select Text sheet), the quote chip + detail sheet UI, `ComposerSendAvailabilityPolicy` gating,
`ChatViewModel`/`ChatRoute`/`ChatTranscriptPendingRows` persistence/serialization/clear-and-restore wiring, and a
`MarkdownText` selection hook.

**Test.** `ComposerQuoteTest` (9), `ComposerQuoteWiringTest` (2). Full suite 2585 / 0 failures; lint + androidTest
compile + parity/parity_test/catalog/literals/UI copy/keys green.

### F8: inline HTML reports (issue #341)

iOS `HTMLReport.swift` + `TranscriptHTMLReportView.swift` (v2.2.0): an HTML file a reply refers to (`.html`/`.htm`;
remote URLs classified by path, not query) renders inline in the transcript — 5 MiB inline limit, Hermes host loader
only, settled replies only — with Waiting/Loading/Ready/Oversized/Failed phases (stale wait, Retry, renderFailed,
SHA-256 content tag), a top-frame navigation policy (external links open, anchors scroll/expand, scripted/data/file
navigation cancelled, subframes allowed), a `:where()` theme sheet, a measurement cache keyed by
namespace/ref/width/font scale, a strip (filename, size, Download disabled until loaded, Expand), a capped height with a
fade mask, an oversized file-card fallback, and a full-height sheet with Done. Android only showed the file card. The
port adds `ui/chat/HTMLReport.kt` (pure detection, phases, navigation policy, content tag), `ui/chat/HTMLReportUi.kt`
(WebView inline row, strip, measured/capped area, failure + Retry, sheet), a 5 MiB-bounded media loader in
`HermesApiClient`/`ChatRepository` (host paths; cookie-less public client for remote URLs; `ResponseTooLarge` →
oversized) wired in `ChatRoute` only when `canOpenHostSession`, the `TranscriptMedia` report model, and
`ChatViewModel`/`ChatRoute` wiring. WebView sandbox: no file/content access, no cookies/dom storage/database, no JS
bridge, no new windows/downloads/permissions/geolocation, mixed content blocked, opaque origin via
`loadDataWithBaseURL(null)`, navigation policy enforced, renderer crash recreates the page once then fails. Deltas
(row 60): system font stack (no app font picker), theme/head injected into the HTML (no WKUserScript), no off-screen
bitmap snapshot cache, and a renderer crash recreates the WebView instead of reloading it.

**Test.** `HTMLReportTest` (9), `TranscriptMediaParserTest` (13). Full suite 2594 / 0 failures; lint + androidTest
compile + parity/parity_test/catalog/literals/UI copy/keys green.

### F8: comment on diff and source lines into the chat draft (issue #354)

iOS `ReviewCommentSheet.swift` + `GitDiffView.swift:15` (v2.2.0): selecting lines on a Git diff or a source view
attaches a review comment to the chat draft — tap/long-press selects a line range, a selection bar shows the count with
Clear / Copy / Comment…, the Comment… sheet names the file with `Lx-Ly` and an optional note (Cancel / Add), a status
bar confirms "N comments added" with Back to Chat, and the comment lands in the draft as its own paragraph, persisted
immediately and never sent. The port adds `ui/review/ReviewComment.kt` (pure selection/context/composer policy, stable
diff and source rows) + `ReviewCommentSheet.kt`, line selection on `GitDiffContent`/`GitRoute` (diff) and
`SourceFileReader`/`SourceFileRows`/`WorkspaceRoute` (source), draft append via
`ChatViewModel.appendReviewCommentMarkdown` (chat turn-diff sheet) and `SharedDraftStore.appendReviewCommentDraft` +
`ChatRoute` resume/effect consumption (separate Git and Workspace routes), and `HermexApp` navigation wiring. Deltas
(row 61): a dedicated `SharedDraftStore` slot instead of iOS's in-memory hook; bars above the code surface instead of
the bottom safe area; `AlertDialog` sheet; no read-only session gate (Android has no such state); source comments use
normal back navigation.

**Test.** `ReviewCommentSelectionTest` (9), `SharedDraftPolicyTest` (10), `SourceFileModelTest` (7),
`ReviewProgressStoreTest` (12). Full suite 2604 / 0 failures; lint + androidTest compile + parity/parity_test/catalog/
literals/UI copy/keys green.

### F8: chat display preferences — thinking/tools three-state, fold finished turns, completion position (issue #371)

iOS `SettingsAppPages.swift:71-105` (v2.2.0) exposes three chat display preferences: "Thinking & Tools" becomes a
three-state picker (Hidden / Collapsed / Expanded, `chatTranscript.thinkingAndToolCards`, default Collapsed, one-time
migration from the legacy boolean keys); "Fold Finished Turns" (`chatTranscript.foldsSettledTurns`, default on) turns
the settled-turn folding from #340 on or off; "Completion Position" (`sessionChat.completionPosition`, Latest /
Beginning) scrolls once per successful run to the completed reply's top when set to Beginning and the reader stayed
passive. The port adds `data/preferences/ChatTranscriptDisplayPreferences.kt` (keys, three-state model, legacy
migration), `ui/chat/ChatCompletionScrollPolicy.kt` (pure policy), extends `ComposerPreferences.kt` and
`LocalSettingsRepository.kt`, adds the Settings rows in `SettingsRoute.kt`/`SettingsViewModel.kt`, wires `ChatRoute.kt`
(fold off skips `TranscriptTurnFolding`; completion scroll policy applied) and `HermexApplication.kt` (one-time
migration on launch), and updates `HermexUiFlowTest`.

**Test.** `ChatDisplaySettingsTest`, `ChatCompletionScrollPolicyTest`, `ComposerPreferencesTest`,
`TranscriptTurnFoldingTest` (33 tests targeted). Full suite 2614 / 0 failures; lint + androidTest compile +
parity/parity_test/catalog/literals/UI copy/keys green.

### F8: literal catalog keys instead of expression call sites (issue #392, part of #53)

Android-only i18n hygiene slice over the iOS `Localizable.xcstrings` keys. `localizedString(<expression>)` can never
match a literal catalog key, so expression sites were re-measured (180 at this base; 138 at tick 47) and every
inline-literal-expression site (if/when/elvis/concat — 38 sites across 15 files) was converted to a literal
`localizedString("…")` call or a literal branch: 32 via existing catalog keys, 6 branches with English text absent from
the catalog ("Something went wrong.", "Download complete", "Response Timestamps", "One header per line…",
"TestFlight", "App Store") keep the same runtime fallback without the expression wrapper — no keys invented. New
`LocalizedStringExpressionSitesTest` scans main sources and fails on any `localizedString(...)` first argument
containing an inline literal expression. The 145 remaining non-literal first-arg sites are dynamic runtime key lookups
(`failure.titleKey`, `localizedString(template, args)`) and need key-level refactors like #393 `MoveCopy`; they stay
out of scope and were noted for a follow-up.

**Test.** `LocalizedStringExpressionSitesTest` (1 new; verified failing on a reverted file). Full suite 2615 / 0
failures; lint + androidTest compile + parity/parity_test/catalog/literals/UI copy/keys green.

### F8: Android wording pass for iOS/iPhone copy (issue #438)

Before the 2.2.0 release every user-visible string that named Apple platforms was re-worded for Android: 66 keys
mentioning iOS/iPhone/Siri plus two Apple-mention push keys. `ci/generate_android_localization_catalog.py` gained an
opt-in `platform_aliases` `replaceByLocale` pass (unknown-locale validation); `ci/android_localization_aliases.json`
holds 59 Android platform aliases (iPhone→device, iOS→Android, Apple→Google, App Store→Google Play per locale);
`ci/android_supplemental_localizations.json` gained 6 hand-written 18-locale keys ("Launcher shortcuts", the App Intents
rewording, screen lock ×2, secure-storage pairing, "Google Play"); the catalog and 18 `res/values*/localization_catalog.xml`
were regenerated; 12 main Kotlin call sites moved to the Android keys (`HermesPlugin`, `UsageReports`, `PushRelayClient`,
`ChatRoute`, `MoveToHermesUi`, `OnboardingRoute`, `HermesPushNotificationsPolicy`/`Section`, `DiagnosticsRoute`,
`SettingsRoute`, `UsageReportsRoute`), `MoveToHermesStateTest` updated, new `AndroidWordingPassTest`. Decision: the 72
iOS source keys stay in the catalog as lookup mapping only (5 pre-existing platform_alias sources, 2 plural-substitution
keys unused on Android, 1 superseded, 64 superseded by the new Android keys) — they are no longer rendered by any
main-source literal. Alpha-quality note: the 18-locale wording was derived by per-locale grammar rules from the iOS
translations (validated zero Apple tokens), not a native review.

**Test.** `AndroidWordingPassTest` (3 new), `ComposeLocalizedStringCatalogTest` (4), `MoveToHermesStateTest` (26),
plus push/usage/diagnostics suites; `ci/preflight.py` 9/9. Full suite 2618 / 0 failures; lint + androidTest compile +
parity/parity_test/catalog/literals/UI copy/keys green.

### F8: This Branch diff scope in the Git workspace (issue #357)

iOS `GitWorkspaceView.swift:89-91` with `GitWorkspaceViewModel.loadBranch` and the Hermes git client (`#1386`): the Git
workspace has a scope picker — Uncommitted vs This Branch — and This Branch loads the branch review through the Hermes
review endpoints (`GET /api/git/status?path=<root>`, `GET /api/git/review/list?path=<root>&scope=branch`,
`GET /api/git/review/diff?path=<root>&file=<file>&scope=branch`), with branch rows showing path and counts only,
base/no-base and clean-branch empty states, and binary/too-large diff mapping; scope exists only on Hermes repositories.
The port adds `ui/git/GitBranchReviewPolicy.kt` (pure), the endpoints in `Dto.kt`/`Endpoint.kt`/`HermesApiClient.kt`/
`GitRepository.kt`, `GitViewModel` branch scope support (load/cache/refresh, stale answers dropped on failure, reads
cancelled on scope switch, branch progress pruned under its own `progressScope` key, branch diffs via the branch
endpoint), `GitRoute` rendering (picker, summary additions/deletions, detached, base note, empty/failure/loading/
non-repo states, branch file rows, read-only branch diff), and `HermexApp` `isHermes = container.isHermesHost(server)`.
The endpoint-parity baseline entries for the pruned `review/list` and `review/diff` rows were removed.

**Test.** `GitBranchReviewPolicyTest` (3), `GitViewModelBranchScopeTest` (5). Full suite 2626 / 0 failures; lint +
androidTest compile + parity/parity_test/catalog/literals/UI copy/keys green.

### F8: Provider limits home-screen widget (issue #433, ledger 5b2255e6)

iOS `ProviderLimitsWidget` (`ProviderLimitsCard.swift` + `InsightsModels.swift` provider-limit helpers + snapshot/publisher,
v2.2.0) draws provider usage limits (quota windows left, reset countdown, updated footer) on the Home Screen and Lock
Screen from a snapshot the app publishes after `GET /api/provider/quota?provider=&refresh=1`; a tap opens usage.
Android had no provider limits at all. The port adds the vertical slice: `core/model/ProviderQuota.kt` (tolerant DTOs)
+ `providerlimits/ProviderLimitsClient.kt` (`GET /api/provider/quota?provider=&refresh=1`, baseline debt removed),
pure `providerlimits/ProviderLimits.kt` (card/row/tint models, tint tiers, percent/amount-left and reset formatters,
ISO-8601 parsing, provider selection, probe classification, USD cost formatting), `widget/ProviderLimitsSnapshot.kt`
(version 1, epoch-second timestamps, 64 KiB / 6 providers / 4 windows caps, expiry/deadline helpers,
`hermes-agent://usage` destination), `widget/ProviderLimitsPublisher.kt` (ticket generation, deduplicated writes,
server/profile invalidation, sign-out/forget hooks in `AuthRepository`), `widget/ProviderLimitsWidgetProvider.kt`
(RemoteViews small/medium layouts, widget info XML, manifest receiver, usage deep link), and the producer
`ui/panels/ProviderLimitsLoader.kt` called from `PanelsViewModel`/`PanelsRoute` on Insights load; `HermexApp` routes
widget taps to `panels?section=insights`. Deltas are in `android-notes.md` row 66 (no iOS connectionID/usage connection
query; profile from `/api/profiles.active`; no accessory-rectangular Lock Screen drawing; Bot-widget size mapping; no
in-screen provider-limits card UI; usage deep link activates the matching server like the Bot widget; existing catalog
keys only).

**Test.** `ProviderLimitsTest` (16), `ProviderLimitsWidgetTest` (13), `ProviderLimitsLoaderTest` (6),
`ProviderQuotaClientTest` (2). Full suite 2663 / 0 failures; lint + androidTest compile + parity/parity_test/catalog/
literals/UI copy/keys green. Ledger `5b2255e6` → done.

### F8: browser sign-in (PKCE + loopback) and open-dashboard token sign-in (issue #152)

iOS #708 + #1314 (v2.2.0): `HermesBrowserSignIn` signs in to a host that offers browser sign-in —
`ASWebAuthenticationSession` against the dashboard's `native_pkce` flow, loopback callback, the PKCE exchange done
by the app, bearer/session stored and refreshed, submit title "Sign In with Browser" — and a dashboard with
`auth_required:false` offers `.open`: the server is added without credentials and its page token is used for `/api/*`.
`BotProtocol.swift:515-525` (`offered(by:)`) drives method offer and `AddServerView.swift:186-221` the submit gate;
the Password|Browser picker (#1539) appears when both are offered. The port adds `androidx.browser:browser` 1.10.0
(ADR #395 accepted 2026-12-16), `core/auth/Pkce.kt` (S256 verifier/challenge + authorize URL),
`core/auth/LoopbackListener.kt` (127.0.0.1 redirect listener), `core/auth/HermesBrowserSignIn.kt`,
`ui/BrowserSignInPresenter.kt` (Custom Tabs + lifecycle resume), `/auth/native/token` exchange with bearer storage,
refresh/rotation and identity check in `AuthRepository`, `core/model/HostSignIn.kt` + `SignInMethodPicker.kt`,
open-dashboard page-token read/verification (`DashboardPageToken`) with `X-Hermes-Session-Token` attachment for
same-origin `/api/*` calls and the page-token gateway upgrade in `ServerCredential.kt`/`TicketMintingChatHostTransport.kt`,
and onboarding + Settings add-server/replace wiring. Deltas (row 67): Custom Tabs + lifecycle resume instead of
`ASWebAuthenticationSession`; a 401 refreshes/re-reads credentials for subsequent calls rather than transparently
resending the failed request once. Live dashboard probe at `:9119`: `auth_required=true`, `auth_flows=[cookie,
native_pkce]`, version 0.23.5.

**Test.** `BrowserAndOpenDashboardSignInTest` (4), `ServerCredentialAttachmentTest` (4), `PkceTest` (3),
`LoopbackListenerTest` (2), `DashboardPageTokenTest` (3), `TicketMintingChatHostTransportTest` (8),
`AddServerProbeTest`, `OnboardingConnectPolicyTest`. Full suite 2683 / 0 failures; lint + androidTest compile +
parity/parity_test/catalog/literals/UI copy/keys green.

### F8: saved sign-in reuse + per-server bot-connection store and Connect form (issues #364, #486)

iOS `AuthManager.swift:425-444` (v2.2.0) with its prerequisite #486: a webui server keeps its Hermes sign-in per server
(`BotConnectionStore` keychain; `BotConnection`/`BotConnectionSetup` models; `BotConnection.address(_:)` parsing); the
Bots inbox has the "Connect to your dashboard" form (`BotConnectionView.swift`: address + sign-in, the stored password
is kept so Connect alone retries, runs the sign-in once saved, saved state, errors); adding a server at an address with
a saved sign-in offers it by server name — matched by parsed address equality, never by `install_id` — and picking it
fills username, password and headers (`OnboardingViewModel.useSavedSignIn`). The port adds
`data/connection/BotConnection.kt` (`BotConnection`, `HermesOAuth`, address parsing), `data/secure/BotConnectionStore.kt`
(existing encrypted `SecretStore` keyed by parsed address), `SavedHermesSignIns` (webui servers only, address
equality, Settings-style names), `BotConnectionSetup`, `ui/bots/BotConnectionRoute.kt` (Compose form wired into the
Bots inbox as "Bot connection"), offers in Add Server and Onboarding flows + `SettingsViewModel.useAddServerSavedSignIn`,
and `AuthRepository` changes (persist on add/replace, remove on forget, `savedHermesSignInsAt`, form sign-in
verification without registering). Deltas (row 68): `HttpUrl` canonicalization drops a typed default port (e.g.
`:443`); browser/open-dashboard sign-in covered by #152; iOS `BotConnectionView` live status/gateway rows not rendered.

**Test.** `BotConnectionAddressTest`, `BotConnectionStoreTest`, `SavedHermesSignInsTest`, `BotConnectionSetupTest`,
`OnboardingViewModelSavedSignInTest` (17 new). Full suite 2700 / 0 failures; lint + androidTest compile +
parity/parity_test/catalog/literals/UI copy/keys green.

### ADR: androidx.biometric for App Lock (issue #370)

**Status.** Accepted — approved by the maintainer 2026-12-16 (androidx.biometric is a new third-party dependency and
needed approval per AGENTS.android.md).

**Context.** iOS `SettingsAppPages.swift:143-206` (v2.2.0) gates the app behind Face ID/Touch ID (App Lock) and runs a
haptic streaming pulse; Android had neither. Android's platform answer to `LocalAuthentication` is `BiometricPrompt`.

**Decision.** Add `androidx.biometric:biometric:1.1.0` (AndroidX, same vendor as the rest of the app):
`BiometricPrompt` with `BIOMETRIC_STRONG or DEVICE_CREDENTIAL` on API 30+ and `setDeviceCredentialAllowed(true)` below,
hosted by `MainActivity` (extended to `FragmentActivity`), isolated behind `AndroidAppLockAuthenticator` so the pure
`AppLock` state machine stays JVM-testable.

**Alternatives considered.** (1) `KeyguardManager.createConfirmDeviceCredentialIntent` — no biometric-specific prompt,
no error classes; (2) raw `BiometricPrompt` platform API — API 28+ only with no compat shim for 26/27; (3) no
biometric at all — diverges from iOS and leaves the lock to a plain confirm dialog.

**Consequences.** One small AndroidX dependency; `MainActivity` becomes a `FragmentActivity`; the lock cover is a
Compose overlay above the `NavHost`; the Settings copy uses Android's "Require Biometrics" / "Require Screen Lock"
idiom (two supplemental catalog keys); the streaming pulse and the voice-dictation hold ship with the slice.

### F8: App Lock (biometric) and streaming pulse (issue #370)

iOS `SettingsAppPages.swift:143-206` (v2.2.0): App Lock is a settings toggle requiring biometric authentication to open
the app, a lock screen cover when it returns from the background, a haptic streaming pulse while a reply streams
(`appHaptics.streamingPulse.isEnabled`) and voice dictation held behind App Lock (`ChatComposerView`). The port adds
`androidx.biometric:biometric:1.1.0` (ADR above), `data/security/AppLock.kt`,
`data/security/AndroidAppLockAuthenticator.kt`, `ui/AppLockScreen.kt`, `ui/chat/StreamingPulsePolicy.kt` with
`ChatViewModel`/`ChatRoute` wiring, the flags under the iOS keys (`appLockEnabled`,
`appHaptics.streamingPulse.isEnabled`) in `LocalSettingsRepository`, the Settings rows in
`SettingsRoute`/`SettingsViewModel`, lifecycle wiring in `HermexApplication`/`MainActivity`/`AppVisibilityTracker` and
the `HermexApp` overlay, the `PushPresence` lock hook, and `UsageReports` reporting the real `app_lock` flag; two
Android-idiom strings ("Require Biometrics"/"Require Screen Lock") added to the catalog (3 479 keys / 18 locales).
Deltas are in `android-notes.md` row 69 (BiometricPrompt compat split at API 30, Android settings labels, async
DataStore gate on `appLockState.isLoaded`, Compose overlay lock cover, `AppVisibilityTracker` lifecycle, 320 ms pulse
throttle with per-connection re-arm and `CLOCK_TICK` haptic).

**Test.** `AppLockTest` (11), `StreamingPulsePolicyTest` (2), `LocalSettingsKeysTest` (1) = 14 new. Full suite 2714 / 0
failures; lint + androidTest compile + parity/parity_test/catalog/literals/UI copy/keys green; `ci/preflight.py` 9/9.

### F8: 2.2.0 fixes — browser sign-in main-thread bind and the pinned-session pin icon (issues #492, #493)

Issue #492: `HermesBrowserSignIn.authorize` bound the loopback `ServerSocket` on the calling thread; the ViewModel
callers run on `Dispatchers.Main`, so Android threw `NetworkOnMainThreadException` inside the `catch (_: Throwable)`
and raised `BrowserSignInFailedException` before `presenter.present(url)` — the browser tab never opened (JVM tests
cannot see the BlockGuard check; written reason instead of a new unit test). Fix: the bind runs in
`withContext(Dispatchers.IO)`; an intent filter for the `hermexsignin` scheme on `.MainActivity` lets the loopback
listener's `302 hermexsignin://done` bounce bring Hermex back to the foreground (iOS's `ASWebAuthenticationSession`
watched that scheme itself). Issue #493: the session row draws a real pin icon (`ic_lucide_pin.xml`) at 12 dp, tinted
primary, where iOS draws `pin.fill` (`SessionRowView.swift:262`); the previous `●` text bullet is gone. Full suite 2714
/ 0 failures; lint + androidTest compile + parity/parity_test/catalog/literals/UI copy/keys green.

### F10: re-vendor HermesMobile to v2.5.0 and recapture the parity baselines (issue #496, epic #495)

First slice of the v2.2.0 → v2.5.0 port wave (120 commits, 934 files upstream). The vendored `HermesMobile/` tree is
replaced by upstream tag `v2.5.0` byte-for-byte (upstream #1789 deleted every Swift comment — the diff is large;
read-only reference), `UPSTREAM_PARITY_TAG` → `v2.5.0`, `HERMES_AGENT_TESTED_SHA` → `2e0157dd…` / `1.0.0`
(`HermesAgentVersion.TESTED_RELEASE` 1.0.0). Generated state recaptured: catalogue 3 370 iOS entries → 3 578 Android
keys / 18 locales; `localizedString`-key baseline pins 13 keys v2.5.0 dropped or reworded (no invented translations);
UI-copy baseline `--update-baseline` (41/41/0; the 5 `localizedStringFormat` literals added, 17 stale entries pruned);
endpoint-parity baseline re-captured (142 iOS / 135 Android, 1 android-only, 8 iOS-pending); two `SettingsRoute` keys now
absent from v2.5.0 pinned in `ComposeLocalizedStringCatalogTest`; `AndroidSupportReportTest` follows. No behaviour port
here; slices #497–#507 port the 2.3–2.5 changes against the new tree. Full suite 2714 / 0 failures; lint + androidTest
compile + parity/parity_test/catalog/literals/UI copy/keys green; `ci/preflight.py` 9/9.

### F10: Hermes agent 1.0 host support — batched socket tickets, per-Profile sockets, hidden queued admissions, URL-path hosts (issue #497)

Ports upstream v2.5.0 #1906, #1907, #1905, #1890 (the #1913 pin arrived with #496). #1906: gateway ticket is
`POST /api/webapp/socket-ticket?socket=gateway&profile=` with no body (Hermes 1.0.0 refuses `{}`); a 400 detail maps to
`HostSocketTicketRefused`, surfaced unrecoverably as "The server rejected the request: <detail>". #1907:
`/api/status` `session_relay` → `DetectedHost.relaysSessions`, persisted and re-probed per server; per-Profile sockets
via `ProfileScopedChatHostTransport`/`HostChatSession.bind(profile)`; `HermesUpgrade` profile query + 45 s/75 s ready
deadlines; relay closes 4513/4514 mapped; unrecoverable failures not retried. #1905: `display_kind=hidden` queued rows
hidden but their admission ids tracked, cleared on turn start and cancelled on Stop. #1890: URL-path hosts keep the
prefix in `BotConnection.address`/`canonical`/`normalizedId`, probes and stored records; invalid prefixes rejected with
"… isn't a Hermes dashboard. Check the path."; names/redaction use host/path. Deltas (row 72): no `profileNotServed`
card (surfaced as `gatewayUnavailable`, SSE fallback); no `servesWebapp` flag (404/405 falls back to the shared
ws-ticket socket); copy in existing English constants.

**Test.** Full suite 2731 / 0 failures; core transport 195 / 0; lint + androidTest compile + parity/parity_test/catalog/
literals/UI copy/keys green.

### F10: sessions working state, Working/Unread/Draft filters, mark all read, auto-updating lists (issue #498)

Ports upstream v2.5.0 #1766, #1767, #1885, #1719. #1766: `subagent.roster` background-work state matched by lineage
root. #1767: Working / Unread / Draft filters + Mark All as Read (host `PATCH` unread writes; phone-local
`SessionDraftIndex` for drafts). #1885: Hermes host change feed (`sessions.changed`, `projects.changed`, `cron.changed`,
`skills.changed`) refreshes Tasks/Skills quietly and reloads session-list project lanes. #1719: pull-to-refresh keeps
rows while connecting. Wired into `SessionListViewModel`/`SessionListRoute`, `PanelsViewModel`/`PanelsRoute`,
`HermexApp`/`HermexApplication`, transport `HermesMethod`.

**Test.** `SessionListUiStateTest`, `HermesRosterReplyTest`, `HermesSocketSessionRosterTest`,
`HermesSocketChangeFeedTest`. Full suite 2743 / 0 failures; lint + androidTest compile + parity/parity_test/catalog/
literals/UI copy/keys green.

### F10: chat behaviour group — per-model presets, host notices, Compacting context, round-ordered activity, pending-state protection (issue #499)

Ports upstream v2.5.0 #1770/#1775, #1769, #1761, #1877, #1835/#1833, #1881, #1796, #1798, #1869, #1880; #1759/#1760 were
already on master. `ModelPresetStore` (Thinking/Fast per model, deferred mid-run pick, Fast via `HermesCalls.configSetFast`,
chip only when `session.info` reports it); host notices (`notification.show`/`clear`, TTL/dismiss/clear, `HostNoticeRow`);
"Compacting context" row/pill; `TranscriptActivity` round-ordered segments; mid-turn reopen from the attach snapshot
(running tool cards, unsaved inflight reply stripped); foreign-prompt turns from the saved-row snapshot; `session.updated`
`execution_generation` adoption; `/resume <id>` exact-id lookup first; legacy compression-chain tip draft adoption;
`ChatPendingStateStore` storage seam + edit reconciliation + legacy draft move (an unreadable record is never overwritten).
Deltas: #1881 lookup uses the REST session snapshot; #1869 adopts via the attached tip session id; no Fast capability
catalog on Android.

**Test.** 24 new tests (`HermesHostNoticesTest`, `ChatCompactionPolicyTest`, `ChatPendingStateStoreTest`,
`TranscriptActivityTest`, `ChatBehaviourWiringTest` + assertions). Full suite 2767 / 0 failures; lint + androidTest
compile + parity/parity_test/catalog/literals/UI copy/keys green.

### F10: Stop holds queued prompts + Resume, Prompt Cache Timer, dictation and Listen fixes (issue #500)

Ports upstream v2.5.0 #1909, #1919, #1812, #1799, #1820. #1909: `queue_held` from attach snapshot/`session.info`; Stop
sends `session.interrupt {hold_queue, fence}` (`HermesCalls.sessionInterrupt`), conditional dialog copy
(`stopDiscardsQueuedPrompts`), paused-queue row + Resume → `prompt.resume_queue`, held queue treated as queued
follow-up on send. #1919: `sessionChat.showsPromptCacheTimer` + Settings toggle, `prompt_cache_warm_until`/
`cache_warm_until` parse, `PromptCacheClock`, model-pill badge + Prompt Cache row. #1812: `ComposerVoiceDraftUpdateSession`
(first transcript lands after a draft change / into an empty draft; later edits end dictation). #1799: `returnSends`
drives IME Send action. #1820: `ServerTTSPolicy` 4 000-char limit + on-device TTS chunking; final utterance ends
playback. Deltas (row 75): dictation inserts at the draft end; numeric duration units, no new catalog keys; new
flame/snowflake drawables; one stale key-baseline entry pruned. Rebase kept #498 hidden admissions in Stop and #499
Fast in the `session.info` handler.

**Test.** `PromptCachePolicyTest`, `ComposerVoiceDraftSessionTest`, `QueueHoldAndPromptCacheFlowTest`,
`StopConfirmationTest`, `ComposerReturnKeyPolicyTest`, `ListenPlaybackPolicyTest`, `ComposerPreferencesTest`,
`HermesCallsTest`. Full suite 2783 / 0 failures; lint + androidTest compile + parity/parity_test/catalog/literals/
UI copy/keys green.

### F10: chat media/HTML group — HTML View, rendered HTML/report pages, ::preview, MEDIA and staged-file fixes (issue #501)

Ports upstream v2.5.0 #1768, #1714, #1836, #1831, #1720, #1889, #1822, #1829, #1830. HTML fence View button → report sheet;
workspace HTML files render as sandboxed report pages (Preview/Source toggle; `sandbox:` links → report sheet);
`::preview{file=…}` directives resolved against the workspace; spaced/quoted MEDIA paths; zero-byte MEDIA whole-file
read for download/share; staged previews read the durable draft copy (256 KB text cap, "Preview truncated"); video
reply cards show a 512 px 0.5 s frame; transcript thumbnails retry through the in-flight cache; video posters load only
while visible. Deltas (row 76): all HTML links open the report sheet (no in-chat workspace file viewer); SVG/Mermaid
fence View deferred; staged preview text/PDF/audio. One Android-only catalog key `HTML` added via
`ci/android_supplemental_localizations.json`; catalog 3 579 keys / 18 locales.

**Test.** `TranscriptMediaParserTest`, `FileReferenceTest`, `TranscriptImageCacheTest`, `StagedPasteTextTest`,
`ChatTranscriptLinkPolicyTest`, `WorkspaceFilePreviewPolicyTest`, `TranscriptMediaDataTest`, `HTMLReportTest` (+66
targeted). Full suite 2815 / 0 failures; lint + androidTest compile + parity/parity_test/catalog/literals/UI copy/keys
green.
### F10: approvals/security group — sandbox approvals, vault sign-in prompts, needs-you banner, cross-origin header rule (issue #502)

Ports upstream v2.5.0 #1911, #1874, #1787. Approvals decode sandbox folder/website targets (`kind`, `path`, `access`,
`host`, `label`, `risk`), drop the `session` choice and render target cards with Allow / Always / Deny (rooms stay
once/deny). Vault prompts (`vault.unlock_prompt`, `vault.save_login`, `vault.code`) answerable with one-time-code
field and save-login JSON (`saveLoginValue`); cross-chat "<chat> needs you" banner from `session.active_list` over
`/api/ws` excluding the open chat. Custom headers snapshotted per request; redirect guard strips exactly the sent
header names across origins and refuses cross-origin non-GET/HEAD redirects. Deltas (row 77): Compose Material
cards/AlertDialog; activity-scoped shared `SessionListViewModel` for the banner; fresh `/api/ws` `session.active_list`
read.

**Test.** `BotPendingRequestTest`, `BotServerRequestTest`, `HostPromptCoordinatorTest`, `CustomHeaderTest`,
`HermesSessionActivityTest`, `HermesSocketSessionActivityTest`, `SessionAttentionTest`. Full suite 2793 / 0 failures;
lint + androidTest compile + parity/parity_test/catalog/literals/UI copy/keys green.

### F10: Tasks/Kanban/notifications group — stop Task, missed runs, Kanban Reclaim/Terminate, notification prefs, plugin updates (issue #503)

Ports upstream v2.5.0 #1872, #1779, #1888, #1837, #1807/#1850/#1853/#1848, #1855. Task stop in flight via
`POST /api/cron/jobs/{id}/cancel` with confirmation, `live_execution` tracking, stop/finished-before-stop banner, last-run
stopped reason, cancelled/missed/failed/completed outcomes, `catch_up` missed-run field; Ran Recently shows Stopped;
Kanban Card Reclaim / Terminate Run with confirmations and lost-reply verification (hidden for Webui); notification
prefs Off/Failures/All (hermex-push 0.8+); hermex-push update offers via a shared hourly release manifest, Settings
Notifications callout, Tasks-and-Kanban plugin settings page, session-list update card + dismissal persistence;
hermex-screen update offer and restart prompt persistence after hand-back. Rebase merged the supplemental key
"Set on the host, for every paired device." with #501's `HTML` and regenerated the catalog (3 580 keys / 18 locales).

**Test.** `TaskStopAndRunOutcomeTest`, `TaskRecentRunsTest`, `KanbanWorkflowControllerTest`, `HermexPluginUpdateTest`,
`ScreenPluginStateTest` (+ existing wording/expression tests). Full suite 2840 / 0 failures; lint + androidTest compile
+ parity/parity_test/catalog/literals/UI copy/keys green.

### F10: git/delegated/bot-rooms group — PR from Git menu, steer a delegated worker, Group Bot Rooms flat timeline, recap/markdown fixes (issue #504)

Ports upstream v2.5.0 #1873, #1871, #1870, #1865/#1868, #1864. Create Pull Request from the Git menu via
`POST /api/git/review/create-pr` (`GitShipInfo`/`ghReady`/detached state, eligibility, confirmation, already-exists
recovery); steer a delegated worker via `subagent.steer` with attach-serial guard and "Steer sent" badge; Group Bot
Rooms as one flat timeline with inline Reply (`@handle` insertion, single draft, thread continuation); recap file
errors + resolved-path/row anchoring; inline code spans in reasoning headings. Endpoint-parity baseline: 143 iOS / 136
Android paths.

**Test.** `GitCreatePullRequestTest`, `BotRoomReplyTest`, `HermesDelegatedWorkTest`, `TurnFileChangeAggregatorTest`,
`GitBranchReviewPolicyTest`, `GitViewModelPullRequestTest`, `ReasoningSummaryFormatterTest`, `ToolCallGroupSummaryTest`,
`BotGroupRoomTest`, `HermesCallsTest`. Full suite 2854 / 0 failures; lint + androidTest compile + parity/parity_test/
catalog (3 580 keys / 18 locales)/literals/UI copy/keys green.

### F10: settings/usage-reports group — Hermes update Cancel/Force, no-provider warning, Webapp/dashboard usage reports, weekly send, New Chat taps (issue #505)

Ports upstream v2.5.0 #1910, #1893, #1725, #1895, #1894. Hermes update shows the work it waits for, Cancel Update /
Force Update (`HermesUpdateClient`, machine states Waiting/Cancelling/Cancelled, follow-until-settled loop, waiting
card/notice/work sheet); `setup.status` RPC + `HermesHostSetup` drive the no-provider warning banner and Add API Key
sheet on the list Profile; `HermesGatewayKind` recorded at sign-in feeds the usage report format 2 `gateway` field
(Webapp vs dashboard) with preview row/footer and re-ask list; weekly rollover preserves any earlier week and sends
it under its own week; widget New Chat/Voice links carry `source=control` and count as `HomeWidget`.

**Test.** `HermesUpdateWaitTest`, `HermesUpdateWaitClientTest`, `HermesSocketHostSetupTest`, `UsageReportsTest`,
`AuthRepositoryTest`, `BrowserAndOpenDashboardSignInTest`, `SessionListUiStateTest`, `ShortcutDestinationTest`.
Full suite 2869 / 0 failures; core transport 198 / 0; lint + androidTest compile + parity/parity_test/catalog
(3 580 keys / 18 locales)/literals/UI copy/keys green.
### F10: share-intake/camera group — share into a session/Bot Chat/group room, launcher shortcuts, camera controls, Photos picker fixes (issue #506)

Ports upstream v2.5.0 #1918, #1887, #1897, #1811/#1914/#1896 with Android idioms. Share sheet over Sessions (New Session,
eligible recent/searchable sessions, Bot Chats via canonical resolve, text-only group rooms with draft handoff; room
initial draft navigation wired). New Chat / New Chat with Voice as Android launcher shortcuts (`res/xml/shortcuts.xml`)
in place of iOS system shortcuts. In-app Camera2 capture composable (continuous focus + logical multi-lens preference,
pinch zoom, flash Auto/On/Off, flip, capture rotation) replacing the external camera intent. Photo Picker without
permission prompt, keyboard/focus dropped, `maxItems` fixed.

**Test.** `ShareDestinationPolicyTest` (5), `CameraCapturePolicyTest` (5) + `ShortcutDestinationTest`/`ProfileShortcutPolicyTest`
(18 targeted). Full suite 2864 / 0 failures; lint + androidTest compile + parity/parity_test/catalog/literals/UI copy/
keys green.

### F10: i18n/cleanup group — Ukrainian, calmer screens, small fixes; iOS-only items N/A (issue #507)

Ports upstream v2.5.0 #1818, #1838–#1841, #1780, #1721/#1722, #1791, #1718, #1817. Ukrainian becomes the 19th locale
(catalog generator + `values-uk` + supplementary `uk`, Android-only keys use the English text as `uk` — #507's
convention). Calmer screens remove helper/meta copy across Settings, Notifications, Sessions, Chat, Bots, Tasks,
Skills, Kanban, Git, Workspace, Move to Hermes, Screen, Onboarding. Files names keep spaces (#1780); deleted Profile
and archived Bot Chat leave the offline cache (#1721/#1722); legacy custom-header fallback when the migration write
fails (#1791); no empty chat toolbar cluster (#1718); picture reply renders after reopen (#1817). Recorded N/A on
Android: #1813 (iPad composer), #1800/#1802/#1866/#1867/#1882 (Live Activity / APNs). Rebase with #505/#506:
catalog 3 586 keys / 19 locales; 6 stale UI-copy baseline and 6 stale key-baseline entries pruned.

**Test.** Targeted tests across Settings/Notifications/Sessions/Chat/Bots/Tasks/Skills/Kanban/Git/Workspace/Move/
Screen/Onboarding + path/offline-cache/header/toolbar/picture-reply tests. Full suite 2890 / 0 failures; lint +
androidTest compile + parity/parity_test/catalog/literals/UI copy/keys green.

### F10: dashboard sign-in parity — credential keyboards off, 401 copy (post-2.5.0 login report)

A 2.5.0 login report (desktop.richtar.bratislava, password + browser) matched `login_failure invalid_credentials` in
the host's `dashboard-auth.log` (a 401 on `/auth/password-login`), and no `/auth/native/authorize` request arrived from
the phone. Fixes that keep the sign-in path honest: username/password/Client ID/Client Secret fields in Onboarding and
Settings Add Server now set `KeyboardCapitalization.None` + `autoCorrectEnabled = false` (iOS
`SettingsTextFieldRow(... autocapitalization: .never)` — Hermes compares the username exactly, so a Gboard-capitalised
`Admin` is a 401), and a 401 password login surfaces iOS `APIError.unauthorized`'s copy through
`SignInCopy.PasswordRejected` instead of a bare `Unauthorized.`. (Row 83.)

**Test.** `addDashboardServerSaysThePasswordWasRejectedOnA401` (+ updated `replaceWebuiServer` refused-sign-in
expectation). Full suite 2891 / 0 failures; lint + androidTest compile + parity/parity_test/catalog/literals/UI copy/keys
green.

### F10: fragment bump for the ActivityResult request-code crash (post-2.5.1 device report)

A 2.5.1 crash report (`java.lang.IllegalArgumentException` in
`FragmentActivity.checkForValidRequestCode` ← `ActivityCompat.requestPermissions` ←
`ManagedActivityResultLauncher.launch` ← `CameraCapture.kt:639`) showed the classpath mixed
`androidx.activity 1.12.2` (request codes ≥ 0x10000) with the `androidx.fragment 1.2.5` that
`androidx.biometric 1.1.0` pulled in. `androidx.fragment:fragment` 1.9.2 is now pinned explicitly
(its `validateRequestPermissionsRequestCode` is a no-op). Dependency graph after the change:
`fragment 1.1.0/1.2.5 -> 1.9.2`; full suite 2891 / 0 failures, lint + androidTest compile green. (Row 84.)
\n
### F10: Hermes-host session paths on the gateway wire (2.5.2 device report)

On a Hermes host (desktop.richtar.bratislava / dashboard.richtar.bratislava, Hermes 1.0.6) the Sessions screen still called
hermes-webui-only REST: `POST /api/profile/switch` (profile picker stuck at 404) and `POST /api/session/new` (new chat
404), and the rename/delete/branch writes too — hermes-agent 1.0.6 has no `/api/profile/switch` and no `/api/session/*`.
The Hermes host is driven by `GET /api/sessions?profile=` + the `/api/ws` JSON-RPC gateway, and iOS switches its profile
scope client-side (`selectHermesProfile` / `showAllHermesProfiles`).

Implemented: `HermesSocketSessionWrites` (a `ChatHostTransport` adapter like `HermesSocketProfileCalls`, container
`sessionWrites()` HostSocket-only) + `SessionListViewModel` Hermes branches: local profile scope (per-server DataStore
prefs, `refreshProfiles` never overwrites a chosen scope), `showAllHermesProfiles` + "All Profiles" row (Hermes only),
`createSession` → `session.create` (`stored_session_id`, fallbacks `session_id`/`session_key`), rename/delete/branch →
`session.title`/`session.delete`/`session.branch` with `HermesSessionWrites.refusal` copy. Webui paths unchanged.
Tests: `HermesHostSessionsTest`, `HermesSocketSessionWritesTest`; suite 2902 / 0, transport 198 / 0, lint + gates green. (Row 85.)

### F10: onboarding signs a detected dashboard in again over its saved record (2.5.3 device report)

Connect and "Sign In with Browser" on `dashboard.richtar.bratislava` silently did nothing: the registry holds a saved
dashboard at that address from an earlier sign-in, so `connect()` activated it instead of signing in (stale session →
onboarding again; no request, no Custom Tab), and the second guard returned "This server is already configured."
(`replaceWebuiServer` also rejected a saved Dashboard). Now a detected dashboard always signs in with the typed
credentials: the saved shortcut is skipped for `detection.isDashboard`, the saved check only stops for a saved webui
(Replace… offer), and `replaceWebuiServer` re-signs a saved dashboard (guard only for a missing record).
Device repro via ADB (Test Connection → admin+password → Connect: no `/auth/password-login`, no crash). Tests
`OnboardingViewModelSavedDashboardConnectTest`, rewritten `replaceWebuiServerSignsInASavedHermesDashboardAgain`. (Row 86.)

### F10: Hermes-host chat transcript + composer (2.5.4 device report, row 87)

On hermes-agent 1.0.6 the chat opened from a REST `GET /api/session` (webui-only) and the composer config `/api/models`+`/api/workspaces` blocked the WS host attach. Now: transcript via `GET /api/sessions/{key}/messages` (profile, order, limit, offset, include_compacted, before_cursor) with cursor paging; `session.resume` decoupled from composer config and its messages applied; composer reads over WS (`profiles.list`, `projects.tree`, `commands.catalog`, `model.options`); create/branch/model/workspace writes over `/api/ws`. Tests HermesHostChatTest.

### F10: Hermes-host panels (2.5.4 device report, row 88)

Tasks/Skills/Memory/Usage called webui contracts (bare-array mismatch, 404s, zero fallback). Now Hermes routes: `/api/cron/jobs` CRUD + delivery-targets (running derived from latestExecution/liveExecution), `/api/skills` array + toggle/content, memory via config + files + soul, `/api/analytics/usage` + `/models` (+ WS insights.get) mapped to InsightsResponse. Tests HermesPanelsRepositoryTest + HermesPanelsViewModelTest.

### F10: Hermes-host Kanban over the plugin API (2.5.4 device report, row 89)

The Kanban screen called webui `/api/kanban/*` regardless of `KanbanBackend.Hermes` -> 404 -> 'Incompatible Kanban response'. Now `/api/plugins/kanban` with iOS adapted semantics, capability-unavailable state when the plugin is absent, WS events (ws-ticket) with polling fallback. Tests KanbanHermesHostTest, HermesKanbanEventStreamClientTest, KanbanHermesAvailabilityTest.

### F10: Hermes-host Settings update + providers (2.5.4 device report, row 90)

Update check/apply now route through the existing Hermes update flow (`/api/hermes/update*`), providers/models through WS `model.options`, settings through `/api/config`. No webui 404 rows on Hermes. Tests HermesSettingsHostEndpointsTest.

### F10: push settings controller state (2.5.7 report, row 92)

`HermesPushNotificationsController.onAction()` did not clear `_dialog` after confirm actions; the disable->enable round-trip got stuck and a cached pairing (old relay_url/install_key) was reused on retry. Now dialogs close on confirm/cancel, the round-trip is clean, and enable/Try again fetch a fresh pairing when the host pairing changed. PR #547.

### F10: desktop webapp photo staging (2.5.7 report, row 93)

On the gateway webapp host attachments staged via `POST /api/upload` (not in hermes-agent 1.0.6). Hermes hosts stage photos via `/api/chat/image-upload` (iOS `BotAttachmentUpload.image`). PR #548.

### F10: serverVersion refresh (2.5.7 report, row 94)

Settings Version row read `state.serverSettings`; serverVersion is now taken from `/health` and refreshed on load and activation. PR #549.

### F10: pin on a Hermes host (row 95)

`togglePin` now PATCHes `/api/sessions/{key}` `{pinned, profile}` on Hermes hosts via `setHostSessionPinned` and flips the held page row; icon and pinned-first order follow `SessionSummary.pinned`. Sibling gap found: archive still calls webui `/api/session/archive` (no Hermes PATCH routing) — left for a follow-up.

### F10: new-chat profile and model (row 96)

Profiles list from `profiles.list` has no `active`; the app no longer promotes `is_default`. The active profile is resolved via `/api/profiles/active`; the composer defaults to the Profile's own model (`model.options` top-level), and `session.create` sends the active profile without a model override.

### F10: Hermes session status polling (row 97)

iOS `startHermesStatusRead` parity: poll `session.active_list` after each Hermes list read even without a covering chat while states are live; the webui REST attention probe no longer clears Hermes states.

### F10: HTTP session PATCH fence (row 98)

`PATCH /api/sessions/{id}` on hermes-agent 1.0.6 is fenced: `request_id` + `expected_revision` (the row's `runtime_revision`) + optional `expected_generation`; without them it answers 409 `client_upgrade_required`. All flag writes go through one `patchHostSession(profile, key, payload, revision)`; refusals map through `HermesSessionWrites.httpRefusal`, `revision_conflict` retries once with a new request_id.

### F10: backport 2.5.0 → 2.6.0 batch (rows 99–114)

- #561: iOS plural substitutions `%N$#@argN@` are resolved by the catalog generator into positional Android formats (`%1$d`, `%2$s`…); `LocalizedText` honours positional indices; gate rejects any `#@`.
- #562: unlike iOS (which pins only `target.copied`), pins are written for already-present chats too (never unpin); profile mapping adds KeepOnWebui and sole-Profile fallback so Apply is never a dead end.
- #563: model pick is the fenced `session.mutate` (`operation:"model"`); `config.set {key:"model"}` kept only for non-canonical hosts.
- #564: unknown behind (-1/null) shows „Update available” without count.
- #569/580: parity tag now v2.6.0; socket shape re-read follows iOS #1931.
- #576 Android a11y adaptation: headings are 1dp transparent `clearAndSetSemantics { heading(); contentDescription }` nodes; VoiceOver-running ↔ `AccessibilityManager.isEnabled && isTouchExplorationEnabled`; announce via `announceForAccessibility`; agent heading „Assistant” (no Bot Chat profile name in ChatViewModel).
- #571 uses MediaPlayer + MediaDataSource (Android counterpart of AVAssetResourceLoader).
- #590: test-fixture-only barrier modelling real reconnect backoff.

### F10: 2.6.0.1 fixes (rows 115–117)

- #596: never call WebUI-only `GET /api/reasoning` on a Hermes host; an optional reasoning-refresh 404 never touches chat error/notice; model pill label falls back blank-safe (label→name→id→"Model").
- #597: input pump guard is a boolean set before `scope.launch` (Job ref was clobbered by inline-completing launch on Main.immediate).
- #566 (partial): bot live statuses from `session.active_list` + attention ordering; duplicate uses `profiles.create {clone_from}` + look configure.

### F10: 2.6.0.2 Bot Mode slices (row 118)

- #566 continued: inbox link/reconnect state machine + backoff; search scopes with host message search; shared New Bot/Duplicate creator doing `profiles.create` + look configure + canonical `session.list`/`session.create` only when none exists.

### F10: 2.6.0.3 Bot Mode slices (row 119)

- #566 continued: bot mentions resolver/autocomplete/chips + resolved note; delegated-work completion card and results sheet; computer_use screen entry card (takeover from card route).

### F10: 2.6.0.4 Bot Mode slices (row 120)

- #566 continued: room message actions (Copy, Reply first), bot slash catalog + host skills, model confirmation dialog (canonical confirm / legacy confirm_expensive_model), BotDeepLink router + intent handling; S3/S5/S6 verified.

### F10: 2.6.0.5 saved room-history search (row 121)

- #566 S2 residual: phone-local BotHistoryCache records room reads and feeds the Messages search scope beside host bot-chat search; room open still restores from the host window (iOS restore(cached) replay tracked separately).

### F10: 2.6.0.6 room snapshot replay (row 122)

- #566: room open replays the saved snapshot into the room log before dialing and continues from its cursor; resolved bot-mentions note stripped from queued/lost prompt bubbles.

### F10: 2.6.0.7 composer pills, touch drag, Bot Mode gate removal (rows 123–125)

- #612: capability-gated Fast/Reasoning pills + model pill min-width layout + host Fast error copy + `session.title` handling.
- #613: touch drag sends absolute pointer-move (`movePointerTo`); wheel scroll moves to two fingers (iOS parity).
- #614 (#566 S8): Bot Mode gate default-on, dashboard toggle visible, preview notice removed; label keeps iOS parity „Bot Mode (beta)" (no plain key exists upstream).

### F10: 2.6.0.8 session.title live (row 126)

- #612 follow-up: resume reply's `session_key` is the stored key the `session.title` event names; accept `stored_session_id ?: session_key` for `hostStoredSessionId`.

### F10: 2.6.0.9 chat feedback fixes (rows 127–130)

- #621: `session.title` session_key matches by row-id tail (`agent:<profile>:local:dm:<id>`).
- #622: persistent compact running line above the composer at transcript bottom + `ChatWorkingRow`.
- #623: single ongoing turn notification (StreamStatusNotifier owns it; BotTurn relay suppressed while active; release clears).
- #624: Saved Custom entries resolved against host model.options (`@provider:model`), unresolvable hidden on Hermes hosts.

### F10: 2.6.0.10 reattach running state + Saved Custom rework (rows 131–132)

- #630: `hostTurnRunning` keeps the stop state/running tool row/working clock across the REST refresh after attach; queued prompt deduped to one bubble (optimistic rollback).
- #624: Saved Custom = pinned models; `custom:` provider prefix stripped (`custom:omniroute` → `omniroute`); all pinned rows stay visible, unresolved ones disabled with reason.

### F10: 2.6.0.11 Hermes host send never uses webui REST (row 133)

- #634: on a Hermes host `submitMessage` awaits `attachHostSession` (Mutex, joins in-flight attach, dials `openHostSession` if needed) then `prompt.submit`; never `chatStart` (405 from the dashboard StaticFiles); retries use canonical rewind; `ChatRepository.send` guarded.

### F10: 2.6.0.12 title from session.info, omit_messages reattach, host steer, bot chat gates, chip composition (rows 134–135)

- #637: the canonical host title rides in `session.info` (`title`), not `session.title`; `applyHostInfoTitle` reads `SessionInfo` and the attach snapshot `info`.
- #638: `withInflightTurn` restores the running turn when `messages_omitted` is true and seeds `activeRunStartedAtMillis` from the transcript's last user prompt.
- #639: `steer()` on a canonical host calls `session.steer` (`HermesCalls.sessionSteer`) with the host fence; REST `/api/chat/steer` only for webui.
- #641: `showsProfileControl` and the message action rows are gated by `HermesChatPolicy` (`MessageActionPolicy`).
- #642: `composerFieldForReplacedDraft` drops the IME composition on a replaced draft; `ComposerChipOffsetMapping` maps inside-chip offsets proportionally so `addCharacterBounds` never gets an empty range.

### F10: 2.6.0.13 one working pill + turn notifications after leaving the chat (rows 136–137)

- #647: the status pill above the composer uses `chatActiveRunStatusLabelKey` — `Working for %@` / `Compacting context · %@` (other kinds keep `labelKey`); `ChatWorkingRow`, `AssistantTypingIndicator`, `ChatActiveRunStatusInline` and the floating pill overlay are removed; one in-flow `ChatActiveRunStatusPill` sits in the composer column for `persistentPresentation`.
- #648: `TurnNotificationWatch` (app-level) takes a running turn over when its chat closes, polls `session.active_list`, keeps the card (`Working for Xs` / `Waiting for you`), posts `showResponseComplete` under `ResponseCompletionNotificationPolicy` when the session goes quiet, clears the card, times out after 30 min; `StreamStatusNotifier.release(clear)`/`show(contentOverride)` support it.

### F11: 2.6.0.14 workspace switch, picker and Files on a Hermes host (row 138)

- #651: workspace move on a canonical Hermes session = fenced `session.mutate {operation: "workspace", payload: {cwd}}` (`HermesWorkspaceMove`, one retry on `revision_conflict`/`stale_generation`/`admission_conflict`), legacy `session.workspace.move` only as fallback — the gateway answers it `-32601 unknown_method`.
- #651: picker suggestions on a Hermes host = `complete.path {word, session_id, profile}` for a typed `/…`/`~/…` folder (`HermesFolderCompletion`) else current folder + `projects.tree` folders; never `/api/workspaces/suggest`.
- #651: Files = `WorkspaceFiles` interface; `HermesWorkspaceFiles` over `/api/fs/list`, `/api/fs/read-text`, `/api/fs/download` rooted at the chat's cwd (`GET /api/sessions/{key}` → `cwd`, `profile`), `hermesWorkspaceHostPath` (relative entries, trailing-whitespace refusal), no Manage Workspaces on a Hermes host; `HostWorkspaceFileSearch` sends `complete.path` with the `session_id` and reads the host session row.
- #653: host store repair (no app change) — `agent:personal:` rows/receipts migrated into the default store re-keyed to `agent:main:`; pin/unpin and `session.resume` verified.

### F12: 2.6.0.15 notification tap opens the chat (row 139)

- #655: a notification link's `serverId` is resolved against the saved accounts as an address (`account.id`, `account.urlString`, `BotConnectionAddress.sameAddress`) — never exact string equality with `account.id`; another saved account switches (as before), an unmatched chat link opens on the signed-in account instead of `navigateSingleTop("sessions")`.
- #655: pending-auth route carries the resolved account id or `null` ("any") and the `LaunchedEffect(activeServerKey)` matches a `null` id too; logout keeps a pending route while one waits.

### F13: 2.6.0.16 home chrome, utility tiles, Bots row preview (rows 140–142)

- #658: the upstream home chrome on a Hermes host only — shared `HomeHeader` (HERMEX + search capsule + avatar) on Sessions and Bots; `HomeBottomBar` = filter menu (Profile picker + Working/Unread/Draft + Mark N Chats as Read on Sessions; Show hidden / Reorder Sections… / Bot connection on Bots) · `HomeTabSwitch` Bots|Sessions · compose (New Session; New Bot / New Group Chat); inline switch, inline status chips and the white "Chat" pill removed there; webui keeps the old chrome.
- #659: Hermes-host utility shortcuts = the upstream compact icon tiles (Tasks, Kanban, Skills, Memory, Usage); Active Profile section webui-only.
- #660: Bots row subtitle = `canonical_session.preview` (description only as fallback), row avatar 56dp.

### F14: 2.6.0.17 model pick fence, Favorites group, mid-run attach + steer with files, edit/regenerate rewind (row 143)

- #663: a model/provider pick on a Hermes host never falls back to the legacy `config.set {key: model}` when the chat has no fence: `attachForHostModelPick` attaches the chat, adopts the resume reply's `revision` + `execution_generation` (`withHostFences`), then sends the fenced `session.mutate {operation: "model"}`; a non-canonical attach keeps `config.set`; a canonical host whose attach failed shows "Reconnect to the server to change models.".
- #664: the composer picker lists a **Favorites** group first (expanded by default), every starred model resolved against the host catalog (`SavedCustomModelResolver`), unresolvable rows visible + disabled with "Not available"; Saved Custom holds the pinned custom recents that are not favorites (OmniRoute personal/memory models); `Current Custom` skips favorites.
- #665: Attach (`+`) is enabled while a response runs; a Steer with staged files on a canonical host queues the prompt with its attachments (`StreamingSendRouter.route` `stagedFilesDropSteer`, iOS `submitHermesStreamingMessage`), and the pill names Queue for that send.
- #666: Edit and Regenerate on a Hermes host are the iOS rewind — fenced `session.mutate {operation: "rewind", payload: {target_message_id}}` at the nearest user prompt row (`HermesTranscriptRewind.promptRowId`, steer rows skipped) + `prompt.submit` (`HermesTurnRewind`); refused cut = no change + reason (4018 → "This message can’t be changed any more."), cut-but-not-sent = text stays in the composer; webui keeps `truncateSessionSnapshot`.

### F15: 2.6.0.18 Saved Custom = custom-provider combos only (row 144)

- #669: Saved Custom on a Hermes host lists only models of a `model.options` provider with `is_user_defined: true` (OmniRoute) — stored `custom:<slug>` or the catalog slug both qualify, and a custom-provider model stays pinned even when the host catalog lists it; pinned catalog-provider recents stay in their provider group (or Favorites when starred). No user-defined provider named → fall back to the webui `custom:` spelling. Favorites and webui unchanged.

### F16: 2.6.0.19 Custom Model block hidden on a Hermes host (row 145)

- #672: Choose Model's "Custom Model" block (exact model id + provider, "Use Custom", favorite star) is a webui-only affordance — `showsCustomModelEntry(isHermesHost)` shows it only when `!isHermesHost`; a Hermes host's `header` is null since `model.options` is authoritative and the typed pick could only resolve onto a catalog row. Webui untouched (Miroslav: iba host verzia sa mení).

### F17: 2.6.0.20 picker catalog retry, clarify answer, input-needed clears (row 146)

- #675: `model.options` gets `MODEL_OPTIONS_TIMEOUT_MILLIS = 15 s` (outer read 30 s); Choose Model re-reads the composer config when the Hermes catalog is empty and shows `Loading models...`.
- #678: the clarify question card's Send row shows once free text is typed (`questionCardShowsSendRow`); IME Send wired; `Recommended` inline via `weight(1f)`.
- #679: `clearServerRequest` matches on method (projected prompt id vs wire request id); `HostPromptSlot.withdraw` returns `Withdrawal(cleared, note)`.

### F18: 2.6.0.21 one picker checkmark, chat model from session.info (row 147)

- #676: `applyHostSessionModelInfo` applies `session.info`'s `model`/`provider`; `selectedRowKey` resolves a selection to exactly one row (a provider-less target no longer checks every same-named provider row, and no longer resolves to an arbitrary catalog candidate).

### F19: 2.6.0.22 canonical approval answer, rewind refusal copy (row 148)

- #684: canonical approvals answer `approval.respond` with `prompt_id` + `execution_generation` and read the `status` verdict; `HostPrompt` carries the event's `execution_generation`.
- #685: `TurnRetryRewind.failureMessage` uses the iOS `hermesHistoryFailure` mapping instead of the host detail for structured 4001/4009/4033 refusals.

### F20: 2.6.0.23 answered approval card, gateway notices, provider aliases (row 149)

- #688: the server-request card leaves on an `Answered` verdict (no cancel arrives in the canonical approval flow).
- #689: gateway machinery `display_kind`s (`hidden`, `process_complete`, `internal_notification`) are not transcript rows.
- #690: host provider aliases resolve to catalog slugs (`opencode` → `opencode-zen`); a provider that names no row still marks one row in the picker.

### F21: 2.6.0.24 needs-you banner inset (row 150)

- #693: the cross-chat banner is an overlay in the full-screen chat Box; it needs `statusBarsPadding()` or it draws under the status bar (iOS draws it inside the safe area with `bell.badge.fill`).

### F22: 2.6.0.25 clarify Skip always, banner swipe dismiss (row 151)

- #696: iOS keeps Skip on the question card always; a tap-to-answer clarify had no exit without answering — `showSkip = true` while Send follows #678.
- #697: swipe-to-dismiss is tied to the need episode (new prompt / other chat), not permanent.

### F23: 2.6.0.26 one update card on a Hermes host (row 152)

- #700: the webui-style update row and its forced-check dialog belong to a webui server; a Hermes host's HermesUpdateSection is the only control (user chose iOS parity).

### F24: 2.6.0.27 Stop withdraws the pending prompt (row 153)

- #703: a Hermes host's Stop leaves a pending clarify open; the app settles it on Stop — approval deny, question/credential skip (empty answer) — so the card leaves and the session list drops "Input" (user approved option 1).

### F25: 2.6.0.28 canonical clarify.respond (row 154)

- #706: a projected canonical clarify prompt must be answered by `clarify.respond` with prompt_id + execution_generation (iOS parity); the bare response frame silently settled nothing on the host.

### F26: 2.6.0.29 settled prompt clears every viewer (row 155)

- #709: `clarify.settled`/`approval.settled` must clear the projected `pendingServerRequest` too (iOS parity); only `hostPrompt` was cleared, so Waydroid kept the card after the phone answered.

### F27: 2.6.0.30 Skip on the live clarify card (row 156)

- #712: live clarify prompts (hostPrompt → ClarificationCard) get Skip (canonical clarify.respond with empty answer); before, Skip came only from the reattach projection (BotPendingRequestCard).

### F28: 2.6.0.31 Bot Mode device fixes (row 157)

- #715: a Hermes host scopes `/api/sessions/{key}` to a Profile; a bot chat must carry the bot's Profile from the roster tap through the route to `ChatViewModel`, never the active Profile (404 otherwise).
- #716/#717: the gateway `profiles.list` row is authoritative for `ui_meta_revisions`, `has_avatar` and the look block; the REST roster only adds identity. A `found:false` asset skips one row; only a failed call ends the avatar pass.
- #718: the editor opens with the roster's stored photo (unchanged until picked/removed) and renders a stored non-palette color as a selected swatch.
