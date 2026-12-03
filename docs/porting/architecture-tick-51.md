# Architecture review — tick 51

Scope: (1) a parity audit of the two least-covered F8 areas not yet audited — **Bots** and
**Push/transport** — restricted to behaviour **not already on the open board**; (2) a review of
this tick's PRs against the remediation plan's iron rules. Reference is iOS v2.2.0 in
`.codex-tmp/ios-2.2/HermesMobile`; every row cites iOS `file:line` and the Android symbol or the
searches that found nothing. Master at the start of the tick: `327add8b`.

## 1. Coverage measured before choosing

| Epic | Area | Done | Total | Coverage |
|---|---|---|---|---|
| #160 | chat transcript surfaces | 4 | 22 | 18 % |
| #161 | sessions / workspace / tasks / kanban | 3 | 20 | 15 % |
| #162 | settings / onboarding / server auth | 3 | 19 | 16 % |
| #163 | push / notification / transport | 2 | 12 | 17 % |
| — | **Bots** | **0** | **19** (PARITY-AUDIT, no epic) | **0 %** |

Bots is the only F8 area with no epic and no open issue of its own; its three closed issues
(#36, #153, #154) and #205 cover roster tap and persona editing, not the rest. #160–#162 were
audited in tick 48, so this tick audits **Bots** and **Push/transport**.

## 2. Bots audit

### What iOS 2.2.0 has

| Surface | Files | LOC |
|---|---|---|
| Inbox: roster, pinned/hidden/sections, live status, unread, search hits, room reconcile | `Features/Bots/BotsInboxView.swift`, `BotInbox.swift` | 2,146 |
| Profile model + transport | `Features/Bots/BotConnection.swift`, `Networking/Bots/BotClient.swift`, `BotProtocol.swift` | 1,330 |
| Creation / duplication (3-step chain) | `Features/Bots/BotCreateView.swift`, `BotCreator.swift` | 636 |
| Persona editor, appearance, avatars | `BotProfileEditor*.swift`, `BotProfileAppearance.swift`, `BotAvatarGeneration.swift` | 1,761 |
| Pending requests (approval, clarify, sudo/secret, Desktop task) | `BotPendingRequest.swift`, `BotPendingRequestCard.swift` | 1,165 |
| Group chats (rooms) | `BotGroupRoom.swift`, `BotRoom*.swift` (7 files) | 2,046 |
| **Total (all Bots files)** | | **14,680 incl. networking** |

### What Android has today

The roster is a flat read-only list: `ui/bots/BotsPreviewScreen.kt:70-148` draws `bots` in one
`LazyColumn`; a tap opens the canonical chat and a long press opens the persona editor
(`:174-178`). Supporting code exists for identity (`BotIdentity.kt`), the model sheet
(`BotModelSheet.kt`), the profile editor (`BotProfileEditorState.kt`), activity rendering
(`BotActivity.kt`) and a request-answering slice (`BotRequestInbox.kt`, 424 lines) — the last of
which has no production caller.

### F1 — a bot blocked on `sudo`, `secret` or a Desktop task is invisible (filed as #223)

iOS: `Networking/Hermes/HermesGateway.swift:498-502` forwards every frame that carries a string
`id` **and** a `method` to the screen — the host's server→client requests. `BotPendingRequest.swift:39-73`
classifies them (`approval`, `clarify`, `sudo`/`secret` at `:252-292`, Desktop task at
`:311-400`); `BotPendingRequestCard.swift:1-60` renders them; answers ride `request.answer`
(`HermesCall.swift:461-470`, `HermesGateway.swift:280-297`) with an empty value as skip.

Android: `core/hermes-transport/.../HermesFrame.kt:62-63` returns null for every frame whose
`method` is not `event`, so the requests never reach a screen — while
`HermesHandshakePolicy.kt:12-17` has the app announce `server_requests: true`, which is what
makes the host send them. `HostPromptCoordinator.kt:21` models only `Approval`/`Clarify`.
`BotRequestInbox.kt:61` and `BotPendingRequestCard.kt` are dead (grep in `android/app/src/main`:
only their own files), and their wire contract (`sudo.respond`, `BotPendingRequest.kt:309`) does
not exist in iOS 2.2.0 (grep `sudo.respond`: 0 hits).

The gap is not on #160: the epic's rows are transcript surfaces and none names credentials or
server requests. It is not #162 or #163 either.

### F2 — roster organization, delete and duplicate are absent (filed as #224)

iOS: `BotConnection.swift:196-253` reads `pinned`, `hidden`, `sectionID`, `sectionName` from
`ui_meta["hermes-bots"]`; `BotInbox.swift:13-104` splits pinned/others/hidden and groups sections;
`BotsInboxView.swift:217-256` draws pinned tiles and "Show hidden (N)", `:398-435` offers
Pin/Hide/Delete swipes, `:587-675` the long-press menu (Edit, Pin, Hide, Duplicate, Delete,
Move to Section / New Section… / Remove from Section). Writes go through `profiles.configure`
with the whole look block under its read revision (`BotInbox.swift:609-630`, conflict copy at
`:618-622`) and delete through `DELETE /api/profiles/{name}` (`HermesREST.swift:453-456`).

Android: `BotSummary.kt:16-55` carries no `pinned`/`hidden`/`sectionId`/`sectionName` and no look
block; `BotIdentity.kt:39-50` reads only title and description; `BotsPreviewScreen.kt` has one
action. grep `pinned|hidden|sectionId|sectionName` in `ui/bots`: 0 hits — the only such fields in
`app/src/main` belong to sessions and Move (`HermesApiClient.kt:261-265`). grep `deleteProfile` /
`DELETE /api/profiles`: 0 hits.

### F3 — group chats are wholly absent (filed as #225)

iOS: 7 `BotRoom*` files plus `BotGroupRoom.swift` (2,046 LOC), 11 `groups.*` methods
(`HermesCall.swift:301-316`, names `:585-598`, params `:835-846`), capability gate
`groups.capabilities` (`BotGroupRoom.swift:11-27`, read at `BotInbox.swift:902-912`), entries at
`BotsInboxView.swift:300-315` and room rows at `:365-400`.

Android: `HermesMethod.kt:10-71` has no `groups.*` constant; grep `groups\.` over `android/`:
0 hits; no room model or screen. Four group-chat strings sit in the catalogue with no caller
(`AndroidLocalizationCatalog.kt:1577`, `:234`, `:1080`, `:2456`).

### Findings held back (cap of three issues)

| Finding | iOS | Android | Why held |
|---|---|---|---|
| **F4 — Desktop avatars never render.** `BotAvatarStore` is built and `BotsPreviewScreen` accepts an `avatars` map, but the only call site omits it, so the map is always empty and no avatar is ever fetched. Merged #38 ("show Desktop avatars") is therefore inert in production. | `BotInbox.swift:938-953` (`refreshAvatars` on every reload), `BotAvatarStore.swift` | `ui/sessions/SessionListRoute.kt:365-393` passes no `avatars`; grep `BotAvatarStore` outside `ui/bots`: 0 hits | Small, and best fixed inside #224's roster rewrite |
| **F5 — "New Bot" / duplicate from the roster.** iOS runs a resumable three-step create (`profiles.create` → `profiles.configure` look → `session.create` + `session.title`), slug validation with reserved names, and duplication via `clone_from`. | `BotCreator.swift:31-324`, `BotCreateView.swift`, `BotsInboxView.swift:300-315` | no `profiles.create` anywhere (grep: 0); the only create route is the dashboard's `POST /api/profile/create` (`Endpoint.kt:173`, used by the Settings dialog `SettingsRoute.kt:1971-2000`); "New Bot" is an orphan string (`AndroidLocalizationCatalog.kt:1570`) | #225 (rooms) has zero coverage anywhere; creation is partially covered by the Settings dialog |

## 3. Push / transport audit — no unclaimed gap

Every remaining iOS push surface maps to an unchecked checkbox on **#163**, and every Android
push class has a production caller, so this tick files nothing here.

| iOS surface | Evidence | Board row |
|---|---|---|
| Presence suppression + app-lock interaction | `PushNotificationRouter.swift:206-257` | #163 "Enforce presence suppression…" |
| Preference surface + write path / sync journal | `HermexPushSettingsPage.swift:92-95`, `PushRegistrar.swift:263-309` | #163 "Preference surface + write path…" |
| Send Test Notification through the sealed relay path | `PushRelayClient.swift:97-122,176-195` | #163 "Send Test Notification…" |
| `gateway.ping` cadence + 45 s silence deadline | `HermesGateway.swift:453-495` | #163 "`gateway.ping` heartbeat…" |
| Socket probe on network-path change | `HermesGateway.swift:172-210` | #163 "Probe the socket on network-path change…" |
| Canonical snapshot prompts → `open_requests` | `HermesCanonicalProtocol.swift:152-172` | #163 "Project canonical snapshot prompts…" |
| Relay activity-token leg | `PushRelayClient.swift:11-14,78-90` | #163 "Relay activity-token leg…" |
| First-run notification offer | `Config/NotificationOffer.swift` | #163 "First-run … offer" |
| Host-compatibility gate before credentials leave | `HermesCompatibility.swift:6,46-49` | #163 "Host-compatibility gate…" |
| Banner replacement by collapse, not request-id key | `RelayPushContent.kt:82-97` | #163 "Same-session banner replacement…" |

Caller check (grep over `android/app/src/main`, each class resolved to at least one non-test
caller outside its own file): `PushPreviewCipher` → `RelayPushContent.kt`; `PushDeviceRegistrar`
→ `HermexApplication.kt`, `PushRelayClient.kt`, `RelayMessagingIntake.kt`,
`HermesPushPairingSession.kt`; `PushPairingState` → 5 files; `RelayPushIntake` →
`RelayMessagingIntake.kt`; `RelayPushConversationResolver` → `HermexApp.kt`; `PushHostPreparing`
→ `HttpPushHostPreparing.kt`, `HermesPushPairingSession.kt`. No new dead code in the push slice.

## 4. Issues filed

| Finding | Issue | Labels | Milestone |
|---|---|---|---|
| F1 | **#223** — port(bots): answer sudo/secret and Desktop-task server requests — the socket drops them today | status:todo, area:bots, role:dev, phase:F8 | F8 · Android parity and adaptations |
| F2 | **#224** — port(bots): organize the roster — pin, hide, sections, delete and duplicate | status:todo, area:bots, role:dev, phase:F8 | F8 · Android parity and adaptations |
| F3 | **#225** — port(bots): group chats — rooms, member seating and the shared transcript | status:todo, area:bots, role:dev, phase:F8 | F8 · Android parity and adaptations |

Each body carries the iOS `file:line`, the Android symbol or the empty grep, a fix sketch, and an
iron-rule-1 note. F4 and F5 are recorded above for the next tick rather than filed, to respect the
three-issue cap.

## 5. PR review — tick 51

Snapshot at **2026-12-03 06:46 CET**. The dev worktrees were still being written when this review
started, so the table separates open PRs from branches that had no PR.

| PR / branch | Iron 1 (production caller) | Iron 2 (1:1 iOS) | Commit-early | Verdict |
|---|---|---|---|---|
| **#221** `issue/209-session-duplicate` (draft) | PASS — `Endpoint.DuplicateSession` → `HermesApiClient.duplicateSession` → `SessionRepository.duplicate` → `SessionListViewModel.duplicate`, all in `app/src/main` | PASS — matches `SessionMutator.swift:99-113` + `APIClient+Sessions.swift:127-133`: body `{session_id}`, one request, server names the copy, no client title | PASS — `7d2e95c6` committed and pushed; worktree clean | **PASS** (CI `IN_PROGRESS` at snapshot) |
| **#222** `tests/tick-51` (ready) | N/A — docs only (`docs/porting/verification-tick-51.md`) | N/A — no code | PASS — one commit, `[skip ci]` in the body | **PASS** |
| `fix/220-transport-test-ci` (no PR) | N/A — CI only | PASS — names `:core:hermes-transport:test` in both workflows; no invented rule, matches the issue's claim that `testDebugUnitTest` skips the JVM module | PASS — `1143626d` pushed | **FAIL (process)** — no PR, so no CI evidence |
| `issue/210-move-streaming-503` (no PR) | PASS — `SessionMoveWhileStreaming` is thrown by `SessionRepository.move` and reaches `ChatRoute`'s error line | PASS — exactly `SessionMutator.swift:71-85`: only a 503 with a JSON payload; proxy 503 keeps the generic copy; message is the catalogue key | PASS — `7c572642` pushed; worktree clean | **FAIL (process)** — no PR at snapshot |
| `issue/157-screen-calls` (no PR) | N/A while #157 is open — slice S2 (`ScreenLease`, `ScreenStatus`) has no caller yet, which iron rule 1 permits only because the issue stays open | PASS — `display.status/observe/lease.acquire/lease.release/start/stop` params match `HermesCall.swift:670-684` (release always `force: true`, stop only when forcing, `viewer_id` omitted rather than blank) | **FAIL** — 4 modified + 5 untracked files uncommitted at 06:46 (the untracked set grew from 2 to 5 while this review ran) | **FAIL (commit-early)** |
| `issue/53-i18n-keys-2` | N/A | N/A | no commits yet | nothing to review |

Notes for job A:

- **#221** is still a draft with `Kotlin, Lint, Build And Parity` in progress. Iron rule 5 applies
  once it is green: mark ready and merge.
- **#220** fixed the release gate but has not opened a PR; the branch is pushed, so the fix is one
  `gh pr create` away. Without it the `Android CI` and `Android Named Release` gates still skip
  `:core:hermes-transport:test`.
- **`issue/157-screen-calls`** should `git add` + `git commit` before running Gradle; it is the one
  live violation of iron rule 4 in this tick.

## 6. Duplicate checks performed

- `gh issue list --state open --limit 200` read in full: #220, #211, #210, #209, #163, #162, #161,
  #160, #157, #152, #113, #63, #62, #53. None owns credentials, sections, rooms or roster
  organization.
- `gh issue list --state all --limit 200` scanned for `group chat`, `groups.`, `room`, `sudo`,
  `secret`, `credential`, `organiz`, `section`, `pinned`: only #36 (closed, "answer approvals,
  questions and credential prompts") and unrelated move/settings rows.
- `docs/porting/PARITY-AUDIT.md` §Bots lists the 19 gaps as a list, not as issues; §Push maps to
  #163. `docs/porting/deviations.md` has no row accepting any of these behaviours as a deviation.
- #36 is cited inside #223 as the closed issue whose credential leg is missing, not as a duplicate:
  reopening it would not carry the seed fix.
