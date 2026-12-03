# Architecture review — tick 64

Scope: the five code merges since tick 61, reviewed against the pinned iOS `v2.2.0`
tree at `.codex-tmp/ios-2.2/HermesMobile/` (read-only). Written after the review
child hit its iteration cap; the per-merge evidence below is the child's verified
reading, completed by the PM.

## Per-merge verdicts

| Merge | Area | Verdict |
|---|---|---|
| `395f48d1` #254 | bots — BotServerRequest classification | **clean, one must-fix** |
| `ee8975b4` #249 | bots — roster seen watermark seeding | **clean** |
| `618e3150` #248 | chat — turn-outcome card | **defect carried as #251/#261** (see below) |
| `b7399afa` #247 | sessions — search excerpts (dashboard path) | **clean**, host path is #252 |
| `ae22c7b7` #246 | settings — composer prefs | **clean** |

**#254** — `ApprovalScope.kt` is a faithful translation of `Approval.swift:158-325`
(one-time keys `:197`, `(1,0)/(0,1)/(1,1)` subject split `:223-236`, `plugin_rule`
tool resolution `:257-263`, all nine sentences verbatim `:266-295`).
Present-but-not-list `choices → Deny` and `pattern_keys else pattern_key` match
`BotPendingRequest.swift:122-146`; `mcp.setup` removal matches `:311-316`; all
templates resolve in the catalogue. `BotConnectionOperation` matches `:357-543`
(seconds→ms deadline, `applying` sequence rule, `minutesLeft` ceil). Must-fix filed
as **#260**: the Desktop-task copy dropped iOS's subject split — Android hardcodes
"This bot is …" / "the bot carries on" (`BotPendingRequest.kt:452-462`, `:358-359`)
while iOS switches `.bot`/`.hermes` (`BotPendingRequest.swift:320-342`), and the card
renders in Hermes chats too (`ChatViewModel.kt:702-724` ← `ChatRoute.kt:2000`).

**#249** — `BotSeen.seed` is line-for-line `BotInbox.swift:669-675`; production caller
`SessionListViewModel.kt:682-711` (`refreshBotChats`, driven by
`SessionListRoute.kt:369`), persisted through the existing `persistBotSeen`. One
documented divergence: `takeUnless { it == returnedFrom }` keeps a newer latch where
iOS clears unconditionally — an improvement, not a defect.

**#248** — the card and its live transition are wired; the reattach half (`session.resume`'s
`inflight` never read) is **#251** (PR #259) and the host Retry route is **#261**. The
tick-64 reviewer did not complete a line-level verdict on this merge; the two filed
defects are the actionable output.

**#247** — parser/normalisation/bolding match `SessionSearchExcerpt.swift:52-106`; the
only real gap is the already-filed **#252** (`fromHermesSnippet` has no caller), and
`contentMatchSessionIds` is still a test-only wrapper (`SessionListViewModel.kt:1480`).

**#246** — keys `sessionChat.dismissKeyboardAfterSend` / `sessionChat.returnSends` match
`ChatComposerSendGate.swift:232-234`; both labels and the footnote are in the
catalogue; the Return policy matches `ComposerChipTextView.swift:619-727`. Dismiss
happens at tap time rather than post-submission (same observable result).

## Queue audit (verified, nothing re-filed)

| Item | State |
|---|---|
| #235 | genuinely missing — no `pending` projection, `prompt.resolve_unknown` 0 callers |
| #224 | genuinely missing — no `pinned/hidden/sectionId/sectionName` in `ui/bots`, no profile DELETE route |
| #225 | genuinely missing — no `groups.*` method anywhere |
| #53 | **135 expression sites** (131 `localizedString(<expr>)`, 4 `localizedStringFormat(<expr>)`), essentially unchanged since 138; 18 literal keys have no catalogue entry (Android-only labels such as "Board Actions", "Session actions", "Bot activity", "Path", "Download", "Wrap", "No bots yet.") plus 5 format literals |
| #157 S5 | still open: no production `ScreenSession(` construction; tick-61 S5 gaps stand |
| #163 | still open: presence suppression, preference surface, Test Notification, `open_requests`, activity token, first-run offer, compat gate, collapse |
| #223 | **stale premise** — transport, classification and answer all landed; narrowed to the subject copy (#260) and the #241 leftovers (PR #253) |

## Filed this tick

- **#260** — Desktop-task card hardcodes the bot subject.
- **#261** — turn-outcome Retry posts the webui retry route instead of rewinding.
- **#262** — turn-outcome reset line never expires (memoised clock).

## Risks for the PM

1. The turn-outcome Retry is a dead end on Hermes hosts (wrong route + duplicate turn)
   — #261 is the fix, #251 gates the card correctly.
2. #223 as written invited a re-implementation over working transport; narrowed.
3. #53 has not moved (135 expression sites): "0 keys missing" hides a real translation
   surface that needs its own sweep slice.
