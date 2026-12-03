# Architecture review — tick 47 (2026-12-03)

Scope: the remediation merges of ticks 42–46, read from their diffs (not PR prose) against
the iOS 2.2.0 reference in `.codex-tmp/ios-2.2/HermesMobile`. Written up by the
orchestrator from the architect agent's evidence after it hit its iteration cap.

## Verdicts

### #147 Move to Hermes screen (`56872f38`) — DEFECT (must-fix, filed #204)

The screen promises a chat copy the runner cannot perform: `MoveToHermesRoute.kt:307`
prints "%lld to copy", `:361` a "Move" button, and `SettingsRoute.kt` the subtitle "Bring
your chats to Hermes." iOS performs the copy through `WebuiSessionTransfer.swift:307`
(`importSessions`). Android's runner explicitly has no copy step
(`MoveToHermesRunner.kt:107-109`) and `MoveToHermesProgress.kt:137` passes `emptyMap()`
outcomes, so `Missing` chats are dropped and the report then says "No chats were
changed". iOS's "Also brought over" / "Stays behind" sections
(`MoveToHermesView.swift:281-290`) are also absent. This is exactly the caveat the
tick-41 brief said must be labelled.

### #174 canonical bot chat (`a2871ac4`) — mostly verified, one defect (filed #205)

The socket read (`HermesSocketBotCanonicalSessions`,
`profiles.list{include_sessions:true}`), the roster overlay and the live wiring
(`SessionListRoute.kt:165/177/311`) are correct and production-reachable. Divergence:
when a Profile has no canonical chat, Android calls `createSession(profile)`
(`SessionListViewModel.openBotChat` → `Create`) while iOS refuses with
`BotFailure.missingChat` ("Open this bot's chat in Hermes Desktop, then refresh." —
`BotProtocol.swift:82`, `HermesConversation.swift:525`). Android therefore fabricates a
non-canonical session, repeating it on an SSE-only host. Secondary: iOS opens through
`session.list{profile}` and verifies the `resolved_id` tip; Android opens the roster root
and leaves `canonicalChatTip` unused (no main-source reader).

### #154/#155 persona editor + per-bot model (`4cd495b6`) — verified

The "never reload over unsaved edits" rule cites `BotProfileEditorView.swift:61-64` and
matches it. Dirty-field writes, `applied`-gated baseline advance and conflict messaging
track `BotProfileEditor.swift:336-418`. Small divergences only: `declineConfirmation()`
(`BotModelEditor.kt:127`) drops iOS's "Model confirmation was declined…" message
(`BotProfileEditor.swift:302`), and a dirty editor shows a stale model row after a
model-sheet save. Both are cosmetic; not filed.

### #197 fork-origin row (`a2871ac4`) — verified with a cosmetic gap

`ForkOrigin.kt` matches `ForkOrigin.swift:23-31` exactly; row placement and tap are wired
in `ChatRoute.kt:963`, `cachedSession` mirrors `CacheStore.cachedSession`. Gap:
`ForkOriginRow` falls back straight to "Untitled Session", skipping iOS's
`hermes?.preview` fallback (`SessionRowView.swift:51-56`). Unverified: whether the host's
`GET /api/sessions/{id}` detail carries `session_source`/`parent_session_id` — Android
reads the detail, iOS the list summary. If it does not, the row is dead on the real path.

### #195/#196 settings warning + unread indicator — not fully reviewed

No verdict reached inside the agent's budget; the tester's dead-code pass found the only
dead seam, `SessionArchiveUndo` (`SessionListViewModel.kt:103`).

## Risks carried to the next tick

1. Confirm the session-detail payload carries the fork fields (#197).
2. `botCanonicalSessions` returns null when `ServerRegistry.kind` is null (servers saved
   before #158, or a headers-only Add Server) — same class as tick-41 §E.1.
3. #195/#196 need a full review pass.
