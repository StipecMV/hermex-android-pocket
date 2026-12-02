# Parity audit — iOS 2.2.0 vs Android (2026-12-02)

Method: six independent auditors, one per area. Each read the iOS 2.2.0 source
(`uzairansaruzi/hermex@v2.2.0`, tree at `/tmp/ios-2.2`) and searched the whole Android
tree (`android/`, `core/`, `relay/`) by concept before declaring anything absent.
Every row cites iOS `file:line` and either the Android symbol that implements it or
the searches that returned nothing. No designs are proposed here.

Raw auditor output (full JSON, including rows trimmed from this digest):
`~/.hermes/profiles/personal/cache/delegation/live/deleg_a01d7c36/task-{0..5}.log`

## Totals

| Area | Gaps | Blocker | Parity | UI-only | Uncertain |
|---|---|---|---|---|---|
| Settings / onboarding / server auth | 24 | 2 | 15 | 6 | 1 |
| Chat | 26 | 0 | 12 | 11 | 2 |
| Bots | 19 | 3 | 13 | 1 | 1 |
| Sessions / workspace / tasks / kanban | 22 | 0 | 14 | 8 | 1 |
| Insights / Move / Screen / Skills / Memory / Share | 11 | 2 | 6 | 3 | 0 |
| Push / transport / networking | 16 | 2 | 12 | 1 | 1 |
| **Total** | **118** | **9** | **72** | **30** | **6** |

"Blocker" = a shipped promise or a documented "done" phase that the code does not
keep. It is not a synonym for hard.

## The nine blockers

| # | Area | Gap | iOS evidence | Android state |
|---|---|---|---|---|
| B1 | settings | No server-kind detection (`/api/status` → dashboard vs webui) | `OnboardingViewModel.swift:52-55,395-410`; `BotProtocol.swift:515-525` | `AuthRepository.kt:59-75` only health+authStatus; no `ServerKind`; 0 grep hits for `api/status` |
| B2 | settings | Dashboard username + password sign-in | `AddServerView.swift:198-208`; `OnboardingViewModel.swift:519-553` | Add Server collects URL + password only (`SettingsRoute.kt:2135-2229`) |
| B3 | bots | Opening a bot from the roster and chatting with it | `BotsInboxView.swift:397-401,447-459` | `BotsPreviewScreen.kt:110-112` rows are not clickable; `botChatTarget` has no caller |
| B4 | bots | Edit a bot's persona (identity, description, instructions) | `BotProfileEditorView.swift:92-156`; `BotProfileEditor.swift:336-391` | No `profiles.describe`/`profiles.configure` in the app at all |
| B5 | bots | Per-bot default model and provider | `BotProfileEditorView.swift:124-127,288-301` | Only per-session model switching; profile model write absent |
| B6 | move | Move to Hermes (webui → host migration) absent | `Features/MoveToHermes/` (~4,200 lines, 7 files) | Only a comment and an unused `session.workspace.move` call |
| B7 | screen | Remote Screen (host desktop view + control) absent | `Features/Screen/` + `Networking/Screen/RFBClient.swift` | 0 functional RFB/VNC hits |
| B8 | transport | Chat never opens `/api/ws`; the socket module is dead code | `HermesGateway.swift:36-47,395-430`; `HermesConnection.swift:152-168` | `ChatHostSessionPolicy.ENABLED_BY_DEFAULT = false`; no `hostTransport` injected; chat runs `/api/chat/stream` (SSE) |
| B9 | push | Enrollment cannot install/enable/restart the plugin, while the dialog promises it | `HermexPushProvisioner.swift:12-31,308-395`; `HermesREST.swift:489,520,521` | `HermesPushPairingSession.kt:166-232` stops at `GET /pairing`; copy still promises install+restart |

B8 contradicts `PHASES.md`, which records F3/F4 as done with "socket wired into the
chat repository". B9 contradicts `deviations.md` row 11 *and* the shipping dialog.

## Per-area digests

### Settings / onboarding / server auth — 24 gaps
Centre of gravity: Android has no notion of a Hermes dashboard server. Missing:
kind detection (B1), username (B2), browser sign-in (native PKCE, #708), open-dashboard
warning, saved dashboard credential reuse, replace-webui-at-same-address (#1027),
onboarding switch-to-saved-server (#1331), Cloudflare Access field pair, Connection
Options subpage with "Will connect to" preview, Move-to-Hermes hooks, dashboard setup
prompt, destructive sign-out + advance, session-expired copy, composer keyboard
prefs, App Lock, fold-finished-turns, completion position, 3-state thinking/tools,
About/Diagnostics/Support details, usage reports, and the dashboard-only pages
(API Keys, Plugins, Connected Apps, Profile serving, Bot Screen).
Also wrong semantics: OIDC and trusted-header hosts are reported as "passkeys", and
`logged_in` is ignored when deciding to demand a password.

### Chat — 26 gaps (0 blockers)
The chat core is genuinely ported (streaming, recovery, drafts, dictation, slash
autocomplete, markdown+LaTeX, approvals, edit/regenerate/fork). Missing surfaces:
plan/todo strip + settled plan row, queued-prompt rows, waiting-send row with Cancel,
lost-turn row, turn-outcome retry/billing card, delegated-worker UI, `/btw` panel
(answer is written into the transcript instead), Ask-Hermex quoting, `@file`
autocomplete and composer chips, approval AI summary + scope line, settled-turn
folding, fork-origin row, inline HTML reports, formatted tool results with edit diffs,
diff fences, stop confirmation, per-send Steer/Queue/Interrupt card, `/sessions`
`/resume` `/yolo`, live-vs-settled reasoning labels, image pager, withdrawal note.
Note: the chat audit hit its iteration cap; two rows are marked uncertain.

### Bots — 19 gaps (3 blockers)
Android's Bots tab is a read-only preview: gate (default off), switch, and a list with
title/description/letter avatar. Missing: opening a bot chat (B3), persona editing
(B4), per-bot model (B5), creation, row actions (pin/hide/delete/move/sections),
unread + live status, search, per-send prompt modes, fast mode, group rooms (the
largest missing surface, 8+ iOS files), avatars/appearance, Screen takeover, bot deep
links, and pending-request cards. Three pieces are built but unreachable:
`botChatTarget`, `BotRequestInbox`/`BotPendingRequestCard`, and `BotAvatarStore`
(never given a Source).

### Sessions / workspace / tasks / kanban — 22 gaps
Kanban is closest to parity (board, columns, cards, move/block/complete/archive with
undo, prerequisites, comments, worker log, bulk actions, dispatcher, filters, live
events). Sessions lack unread tracking, attention badges and the "Needs you" section,
search excerpts, archive undo, and Hermes paging. Workspace lacks file search, the
whole ReviewDiff loop (line comments into chat, viewed marks, word diff), a
syntax-highlighted source reader with line numbers, "This Branch" scope, and rich
previews (PDF/audio/video/office). Tasks are a flat panel without filters, agenda,
"Ran Recently", a stalled-scheduler warning, or run history UI despite `cronHistory`
existing; schedules are raw text with no humanizer. `showsInlineCommitButton` is dead
policy. This audit also hit its iteration cap.

### Insights / Move / Screen / Skills / Memory / Share — 11 gaps (2 blockers)
Insights renders a flat metric list where iOS has a chart with scrubbing, a metric
toggle and provider-limit cards, and windows differ (no 90-day or hourly; Android
adds a 365-day window iOS does not have). Move (B6) and Screen (B7) are wholly absent.
Skills are at parity for the webui endpoint, missing only the per-Profile variant.
Memory is at parity on webui, missing host-mode limits/conflict/read-only handling.
Share intake works but is single-slot with no queue, and drops skip reasons.

### Push / transport / networking — 16 gaps (2 blockers)
Push contracts are largely ported well (pairing keys/defaults, AES-GCM preview
decryption, device POST/DELETE, token rotation, 404/409 classification, and the
`/api/ws` frame/handshake/replay/probe policies with real tests). What is missing is
the ends of the chains: the socket is never dialled (B8), enrollment stops at
`GET /pairing` (B9), and notifications read 5 of 10 envelope fields — dropping
`webui`/other sources and `is_subagent`, never enforcing presence suppression,
exposing no preference or test-notification UI, and having no relay activity-token
leg. Also missing: `gateway.ping` heartbeat policy callers, network-path probing, and
canonical snapshot prompt projection into `open_requests`.

## What this changes

The board was not empty because the port was finished. It was empty because five
issues were blocked and nobody had measured the rest. 118 evidenced gaps, 9 of them
blockers, is the real distance to 2.2.0 — and every row is now actionable without
guessing at iOS behaviour.
