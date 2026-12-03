# Architecture review — tick 67

Scope: the bots area audited against the pinned iOS `v2.2.0` tree at
`.codex-tmp/ios-2.2/HermesMobile/` (read-only), and the tick's two PRs reviewed against the
Swift they claim to port — `#253` (merged `91c6e9ed`, issues #241/#242) and `#259` (open,
issue #251). Every "iOS says" below was read in the pinned tree; every "Android does" was read
in this worktree at `origin/master` (`be340807`) plus PR #259's diff where noted.

## Part A — bots audit

| Issue | Verdict | Action |
|---|---|---|
| #224 roster organization | accurate in outline, five rules missing, one wrong claim | **body corrected in place**, sliced into S1–S4 |
| #225 group chats | accurate in outline, three numbers wrong, two rules missing | **body corrected in place**, sliced into S1–S3 |
| #223 Desktop-task copy + remaining answers | **stale premise** — the transport it says is missing is in | left alone, flagged below (PM call) |
| #266 editor Appearance + Capabilities | genuinely unfiled gap | **filed this tick** |

### #224 — corrected, still genuinely missing

The Android "today" half held up completely: `BotSummary` has no `pinned`/`hidden`/`sectionId`/
`sectionName` and carries no look block (`BotSummary.kt:16-56`), the roster is one flat
`LazyColumn` (`BotsPreviewScreen.kt:70-148`), grep over `ui/bots` is 0 hits, and there is no
`DELETE /api/profiles/{name}` route anywhere. The write seam it points at is real and already
used by the title save — `HermesProfileChanges.params()` sends the whole
`ui_meta["hermes-bots"]` block under `ui_meta_expected_revisions`
(`core/hermes-transport/.../HermesProfileCalls.kt:179-203`) — so this is UI work, not a new
contract.

Corrected in the body:

- **`mayDelete` was stated wrong.** It is `id != "default"` **and** `mayEdit` (link live, no
  write in flight), `BotInbox.swift:529-532` — not "refuses only `default`".
- **`hiddenCount` citation** moved to `:292`; it also counts hidden **rooms**, which is where
  #224 and #225 must agree on the toggle label.
- **Rules added, all of which change the design:** a bot with a section id but no name is
  unfiled (`:63`); a section takes the name most of its members carry, ties to the first in
  roster order (`:82-98`); a section only pinned bots sit in has no header and is dropped from
  "Reorder Sections…" (`:100-106`); leaving a section writes explicit **nulls**, because
  Desktop merges keys and a dropped key keeps the stale section alive (`:590-594`); `Duplicate`
  is a create sheet prefilled from the source, not a copy RPC (`BotsInboxView.swift:640`);
  a refused delete says the bot is still on the host, an unreplied one is uncertain and never
  retried, and only a confirmed delete purges local state (`BotInbox.swift:531-568`).
- **Section order is device-local** (`sec-<base36 ms>-<5 chars>`, blank name no-op, exact-name
  match joins), so a slice must carry it; the original body mentioned it only in passing.
- Sliced to four checkboxes (carry the look / split the roster / row actions / writes + delete +
  order), each a single run.

### #225 — corrected, still genuinely missing

Also accurate on Android (no `groups.*` constant, 0 grep hits, no room model, four orphaned
strings). Corrected:

- **`groups.list` does not page by 200.** It pages by `roomPageSize = 500` and continues while
  `next_offset` is present, de-duplicating by `room_id` (`BotInbox.swift:908-919`,
  `HermesCall.swift:21`). The 200 is the **log** cap:
  `pageLimit = min(200, max(1, max_log_limit))` (`BotGroupRoom.swift:11-26`).
- **The capability gate also requires `driver == true`**, not just the three methods.
  `seatable_profiles` is nil on a dashboard and a set on a canonical host.
- **`groups.retry` / `groups.discard` carry a `RoomAttempt` fence** Android's slice would
  otherwise omit: `{member_id, execution_generation}` (`HermesCall.swift:330-338`).
- **Room pin/hide is device-local**, not server state — a per-connection store pruned to rooms
  that still exist (`BotInbox.swift:1030-1050`) — unlike a bot's server-side pin. It feeds the
  same hidden count #224's toggle labels.
- Sliced to three checkboxes; S1 is a pure seam and must not close the issue.

### #266 — filed

The editor audit found a gap no open issue names: Android's editor is title/description/
instructions plus a separate model sheet, while iOS's is six sections including Appearance
(shape, colour, expression, reset, photo) and Capabilities (skills, toolsets, MCP). The Android
screen's own comment calls these "later slices" and nothing tracks them. Notably the capability
**write** params already exist in `HermesProfileChanges`; only `profiles.describe`'s decode and
the pickers are missing, and the photo is `profiles.set_asset` (`{name, asset:"avatar", data}`;
`{clear:true}`), not a look key. Filed as **#266** with three slices.

### #223 — left alone, and it should not stay as written

Its "Android today" section is now false twice over: the frame codec forwards server requests
(landed before tick 64), and `BotPendingRequestCard` has a production caller through
`ChatRoute` since #253. Its remaining substance is #260 (Desktop-task subject copy — filed by
tick 64) and the `request.answer` receipt half that #253 shipped. An agent picking #223 up will
rebuild shipped transport; the PM should close it against #253/#242/#260 or rewrite it to the
one open line (the subject split). It is `status:doing`, so this review does not edit it.

## Part B — the tick's two merges

| Merge | Issue | Verdict |
|---|---|---|
| `91c6e9ed` #253 | #241/#242 | **faithful on the main line; four defects** (F1–F4) |
| #259 (open) | #251 | **clean for the reattach half; one invented source, one missing gate** (F5–F6) |

### #253 — legacy approval/clarify receive + `request.answer` receipts

Faithful, verified line by line: the envelope `session_id` filter is iOS's guard
(`HermesChatRequests.swift:499`; `BotPendingRequest.swift:39-54` also refuses a frame with no
`session_id`, so dropping is exact); a canonical host takes the bare response frame and the
synthetic `{"status":"ok"}` (`HermesConversation.swift:385-398`); `{value}` is the sudo/secret
result and empty is the skip (`:424-427`); the legacy approval verdict is `resolved` as an
integer, negative or missing meaning no verdict (`:417-423`); `request.cancel` matches id **and**
method (`HermesChatRequests.swift:513-522`); `requestAnswer`/`clarifyLock` params match
(`HermesCall.swift:759-761`); the batch guard mirrors `answerQuestion`'s
(`HermesChatRequests.swift:218-228`); a verdict is scoped to its request id.

**F1 — the fenced approval branch is dead and would misfire.** `approveServerRequest` builds a
fence from `execution_generation` and still sends the legacy `request_id`
(`ChatViewModel.kt:771-790`), then reads the legacy `resolved` counter. iOS's fenced path is the
canonical one: `approval.respond` **drops the fence entirely** (`HermesCall.swift:757-758`
ignores it) and reads `status` = `resolved`/`already_resolved` (`HermesConversation.swift:399-411`).
No host reaches it today — canonical prompts arrive as `approval.request` events and are answered
by `HostPromptCoordinator` (`HostPromptCoordinator.kt:109-120`) — so it is a dead branch that
sends invented params *and* mis-reads the receipt if a host ever puts `execution_generation` on a
legacy `approval` frame. Severity: low probability, silent `Uncertain` outcome when hit.

**F2 — a batch lock accepts a non-`ok` status.** iOS requires `status == "ok"` **and** a
`remaining` list, else `unsupported` (`HermesConversation.swift:439-445`); Android only checks
that `remaining` is present (`ChatViewModel.kt:891-917`), so `{"status":"weird","remaining":[]}`
reads as Answered. Severity: low.

**F3 — a partial batch is forgotten.** When the host still holds questions, iOS returns no
verdict and calls `onNeedsReattach()` to re-read `open_requests` (`HermesChatRequests.swift:404-407`);
Android throws away the host's `remaining` list and leaves the card answerable against its
original payload (`ChatViewModel.kt:841-869`), so the same question can be locked twice with no
visible state change. Android has no `open_requests` reconciliation to re-read yet (the
admissions half is #235). Severity: medium — duplicate writes, no feedback.

**F4 — `approval.respond` names the wrong session.** Android echoes the chat's requested
`sessionId`; iOS answers with `action.runtime`, the `session_id` the resume reply named
(`HermesConversation.swift:410-418`, `:481-488`) — which a canonical chat may have resolved to a
newer compression tip. `HostSessionState.Attached.sessionId` already carries that runtime
(`HostChatSession.kt:333-358`), so the fix is one field, but on a compressed session today the
write targets an id the host may not know. Severity: medium, latent.

### #259 — `session.resume`'s `inflight` for the outcome card

Faithful: the snapshot is keyed by the session **asked for** and filtered again per chat
(`ChatViewModel.kt`, the `snapshot.sessionId != sessionId` guard), cleared on close
(`HostChatSession.kt:179-182`), re-written on every reconnect, and read with an immediate
`StateFlow` value so an attach that already landed is not missed. `HermesTurnOutcome.failure`
requires a non-null `error` — exactly `HermesTurnOutcome(inflight:)`'s guard
(`Networking/Hermes/HermesTurnOutcome.swift:39-42`); a snapshot with no `inflight` clears the row
and the prompt (`HermesChatActivity.swift:275-283`); `turnNotice` is deliberately untouched,
since iOS's notice is not in the snapshot; `mayRetryTurn` adds the attached/idle/cached gates of
`mayRetryHermesTurn` (`ChatViewModel.swift:6430-6436`).

**F5 — the live-path retry prompt is invented.** On a live failure Android fills `retryPrompt`
from the local transcript (`messages.lastOrNull { it.role == "user" }?.displayText`, in
`ChatViewModel`'s completion handler). iOS never derives it: `failedPrompt` is only
`inflight["user"]`, trimmed (`HermesChatActivity.swift:280`). `displayText` is the rendered text
(attachment chips, quoting) and after another client's turn the last local user row is not the
failed prompt. Today the only effect is the Retry button's visibility, because the action still
posts the webui route (#261) and re-derives its own text — but once #261 lands this field becomes
the payload sent to the host, so it must switch to `inflight.user` (a resume read) now.

**F6 — the Retry offer lacks iOS's row gate.** `offersTurnRetry` is `offersRetry && retryPrompt
!= null`; iOS's `retryTarget` also requires `failedPromptRowID != nil` and `!= uncuttableRowID`
(a 4018 refusal) (`HermesChatActivity.swift:188-195`). Android has no row identity for the failed
prompt, so it offers Retry where iOS hides it. #261 already owns the row/cut half — this PR should
not claim the offer is at parity; the doc records it as #261's remainder.

Not defects, recorded so they are not re-filed: `withRetainedFailure` is only the failure half of
`readSnapshot` (iOS also applies `todo_state`, `promptRowID`/`followsTurn` — plan placement, not
#251); the host-session snapshot flow is `null` on the SSE path, where Retry stays hidden, which
is the correct outcome.

## Queue audit (verified, nothing re-filed)

| Item | State |
|---|---|
| #224 | genuine gap, body corrected, sliced S1–S4 |
| #225 | genuine gap, body corrected, sliced S1–S3 |
| #223 | genuine but stale premise; overlaps #253/#260 (see above) |
| #260 | open, still the Desktop-task subject split; not re-filed |
| #235 | open; the `open_requests` reconciliation #253 F3 needs lives here |
| #251 / #261 / #262 | open; #261 owns the row/cut half of F6 |
| #157 S5, #163, #53 | untouched this tick, no new evidence |

No duplicate was filed: #266 is the only new number, and it names a surface (editor Appearance /
Capabilities) that no open issue mentions.

## Risks for the PM

1. **#223 will cause duplicated work.** It still reads as "the frame codec drops server requests"
   and "the answering card has no callers", both false since #253 — an agent picking it up
   rebuilds shipped transport. Close it against #253/#242/#260 or rewrite it to the subject split
   only.
2. **#253 F3 can answer the same batch question twice, silently.** A partial `clarify.lock` batch
   drops the host's `remaining` list and leaves the card live; the user can lock a question the
   host already has. The fix needs `open_requests` (i.e. #235's read) or at minimum a card that
   hides locked questions.
3. **Two silent wrong-target cases in #253.** `approval.respond` echoes the requested session id
   instead of the attached runtime (F4), and the fenced branch both invents params and reads the
   wrong receipt field (F1). Both surface as "no verdict" (`Uncertain`), which reads like a slow
   host, not a bug — cheap to fix now, expensive to debug in the field.
