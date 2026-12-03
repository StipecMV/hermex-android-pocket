# Architecture review — tick 48

Scope: (1) sizing of **#157** (remote Screen) against the iOS 2.2.0 reference in
`.codex-tmp/ios-2.2/HermesMobile`; (2) a parity audit of the two least-covered F8 areas,
restricted to behaviours **not already on the open board**. Evidence only: every row cites
iOS `file:line` and the Android symbol or the searches that found nothing.

## 1. #157 — remote Screen: sizing

### What iOS 2.2.0 has

| iOS surface | Files | LOC |
|---|---|---|
| RFB wire protocol (3.8, security None, Tight/CopyRect/Raw/DesktopSize/JPEG, zlib streams) | `Networking/Screen/RFBDecoder.swift`, `RFBClient.swift` | 723 |
| Input bytes (X keysyms, PointerEvent/KeyEvent, coalescing queue) | `Features/Screen/ScreenInput.swift` | 103 |
| Lease / hold / idle policy (viewer hash, Keychain hold store, 15-min hand-back, idle notification) | `Features/Screen/ScreenControl.swift` | 215 |
| Session state machine (16 phases, generations, backoff, eviction, plugin install/restart/remove) | `Features/Screen/ScreenSession.swift` | 1,193 |
| UI (15 notice states, canvas zoom/pan/tap/hold/scroll, trackpad, key row, hardware keys) | `Features/Screen/ScreenView.swift`, `ScreenCanvas.swift` | 924 |
| **Total** | | **3,158** |

Entry points: `Features/Bots/BotScreenCard.swift:67`, `Features/Bots/BotsInboxView.swift:87`,
`Features/Settings/PluginsView.swift:75`.

### What Android has today

**Nothing functional.** Verified by search over `android/` (main + test):

| Probe | Hits |
|---|---|
| `RFB`, `rfb` | 0 |
| `api/display`, `display.status`, `display.observe`, `display.lease`, `display.start/stop` | 0 |
| `hermex-screen` routes, `viewer_id`, `profile_key` | 0 |
| `ScreenSession` / screen UI files | 0 (`*Screen.kt` matches are `BotProfileEditorScreen.kt`, `BotsPreviewScreen.kt` — unrelated) |

The only trace is two orphaned l10n entries with no caller:
`ui/localization/AndroidLocalizationCatalog.kt:1185` and `:1251` ("Hermex couldn't load
hermex-screen…", "Hermex installs the hermex-screen plugin…").

Primitives that already exist and can be reused: `core/hermes-transport` (`HermesSocketClient`
over OkHttp `WebSocket`, `HermesCalls` gateway RPC, `HermesReconnectPolicy`, `HermesUpgrade`
for `ws(s)://` URLs), `data/repository/*` REST access through `HermesApiClient`.

### 4-slice plan (bounded for separate dev ticks)

| Slice | Content | New files (main) | Est. LOC main | Est. LOC test |
|---|---|---|---|---|
| **S1 — codec** | `RfbDecoder` stage machine (version→security→serverInit→messages→rectangles with rollback on short reads), Tight Fill/JPEG/zlib/palette/gradient, CopyRect, Raw, DesktopSize; `IntArray` framebuffer (JVM-testable, no `Bitmap` in the decoder); keysyms; `PointerEvent`/`KeyEvent` bytes; coalescing input queue | `screen/RfbDecoder.kt`, `RfbMessage.kt`, `ScreenKey.kt`, `ScreenInputQueue.kt`, `RfbFramebuffer.kt` | 620 | 320 |
| **S2 — calls and lease** | `display.*` RPCs (`get`/`observe`/`lease.acquire`/`lease.release`/`start`/`stop`) through `HermesCalls`; `hermex-screen` REST (`/capabilities`, `/status`, `/observe`, `/lease/*`) + `/stream` upgrade URL; `ScreenStatus`/`ScreenHostFacts`/`ScreenLease` (SHA-256, first 12 hex); plugin state classification from `/capabilities` (live / notInstalled / notMounted / failedToLoad); `ScreenHoldStore` in encrypted prefs per server; idle policy constants | `screen/ScreenSource.kt`, `ScreenStatus.kt`, `ScreenLease.kt`, `ScreenHoldStore.kt`, `ScreenIdlePolicy.kt` | 560 | 180 |
| **S3 — session** | `ScreenSession` state machine: 16 phases, generation token, backoff ladder 1/2/4/8/16/30 s, stream outcomes (evicted 4000, handed back 4002, reopen 4401, stopped 4001, capture-failed), control settle/acquire/release/force-release, idle timer, lifecycle (suspend/return/leave), RFB socket adapter over OkHttp | `screen/ScreenSession.kt`, `ScreenStream.kt`, `RfbSocket.kt` | 760 | 300 |
| **S4 — UI** | Compose canvas (zoom/pan fit, tap=left click, long-press=right, two-finger wheel, inset viewport), trackpad panel, key row + latched modifiers, 15 notice states with the host's own words, toolbar (Take Over / Hand Back / Force / Stop / Remove plugin), entry from the Bots tab and Settings → Plugins | `ui/screen/ScreenRoute.kt`, `ScreenCanvas.kt`, `ScreenTrackpad.kt`, `ScreenNotices.kt` + 2 nav entries | 880 | 120 |
| | | | **2,820** | **920** |

Sequencing: S1 → S2 → S3 → S4 (S4's notice states can start once S2 lands). Each slice is a
single PR with `Part of #157`; #157 closes only after S4 wires a user-facing entry point
(remediation-plan Iron Rule 1: no dead-code slices).

Risks to carry into the dev briefs:
- The stream is a WebSocket of binary RFB frames — do not reuse `HermesSocketClient`'s JSON
  frame codec; only its socket/upgrade plumbing. Keepalive must be a protocol ping (iOS
  `RFBClient.swift:98-111`), never the gateway JSON heartbeat.
- Frames cannot invalidate Compose state per frame (iOS hands the `CGImage` to a `CALayer`,
  `ScreenSession.swift:262-288`). Android needs an off-composition `ImageBitmap`/`AndroidBitmap`
  writer plus an explicit redraw signal.
- Control is a lease with a hashed viewer id; a hand-back counts only when the host's lease no
  longer names it (`ScreenControl.swift:44-47`, `ScreenSession.swift:188-207`).

## 2. F8 audit — two least-covered areas

Coverage measured as *completed checkboxes / total* on the open epics:

| Epic | Area | Done | Remaining | Coverage |
|---|---|---|---|---|
| #161 | sessions / workspace / tasks / kanban | 2 / 20 | 18 | **10 %** |
| #162 | settings / onboarding / server auth | 3 / 19 | 16 | **16 %** |
| #160 | chat transcript surfaces | 4 / 22 | 18 | 18 % |

Audited: **#161 sessions** and **#162 settings** (the two lowest). Chat was left out because
its remaining rows are all still open checkboxes, whereas the two audited areas turned up
defects the checkboxes do not describe.

### Open board mapped before filing

Open issues at the time of the audit: #205, #204, #163, #162, #161, #160, #157, #152, #113,
#63, #62, #53. Every finding below was checked against all of them, plus the closed set
(`gh issue list --state all`) and `docs/porting/deviations.md` — no hit for `duplicate`,
`hermes/update`, `session/branch`.

### F1 — sessions: "Duplicate" calls `/api/session/branch`, not `/api/session/duplicate`

iOS: `Features/SessionList/SessionMutator.swift:87-113` — Duplicate is
`POST /api/session/duplicate` with `{session_id}` only; the comment at `:89-94` records why
`/api/session/branch` is wrong ("dropped the tool calls and the usage totals, and filed the
result under the original in the lineage tree — three wrong outcomes for a menu item labelled
Duplicate (#25)"). Server names the copy (`title + " (copy)"`). Client:
`Networking/APIClient+Sessions.swift:127-133`, endpoint `.duplicateSession`.

Android: `data/repository/SessionRepository.kt:193-202` — `duplicate()` calls
`client.branchSession(sessionId, title = title)`
(`core/network/HermesApiClient.kt:290-291` → `Endpoint.BranchSession`,
`core/network/Endpoint.kt:88`). There is no `session/duplicate` endpoint anywhere in
`android/` (grep: 0 hits). The title is fabricated client-side
(`ui/sessions/SessionListViewModel.kt:1338-1341`). Reachable from the row menu
(`ui/sessions/SessionListRoute.kt:343`, `:2004`). Consequences are the three iOS names:
the copy loses `tool_calls` and the usage counters, and appears as a child of the original.

Not #161: the epic's session rows are unread/attention/excerpts/undo/paging; session row
actions are not listed.

### F2 — sessions: moving a streaming session shows the generic error, not the host's refusal

iOS: `Features/SessionList/SessionMutator.swift:8-15` defines
`SessionMoveWhileStreamingError` ("This session is still responding, so it can't be moved
yet. Try again when it finishes.") and `:71-85` raises it only for a `503` **carrying the
server's JSON error payload**; a proxy/tunnel 503 keeps the generic connectivity message.

Android: `data/repository/SessionRepository.kt:161-170` returns the raw
`SessionMutationResponse`; `ui/sessions/SessionListViewModel.kt:1151-1158` falls through to
`mutationError("The server could not move the session.")`, so a 503-with-JSON shows the
generic copy. The iOS string is present but dead:
`ui/localization/AndroidLocalizationCatalog.kt:2890` has no caller (grep for
`still responding` outside the catalogue: 0 hits).

### F3 — settings: the host update flow is a different contract; rollback and "held" are absent

iOS: `Networking/Hermes/HermesUpdateClient.swift:57-105` reads
`GET /api/hermes/update/check` into `installMethod`, `behind`, `canApply`,
`updateCommand`, `message` and an `Offer` of `.update | .nothing | .moveBack | .held`
(`rollback_to`, `held`); `:107-120` models `POST /api/hermes/update`'s `started(pid)` vs
`refused(error, message, command)`. `Networking/Hermes/HermesREST.swift:418,423,431` —
check, apply, `GET /api/hermes/update/receipt`. `Features/Settings/HermesUpdateCallout.swift:12-60`
renders "Update available" / "Move Hermes Back?" / "Update failed · Retry" from the host's
own message and command; `Features/Settings/HermesUpdateMachine.swift:300-345` follows the
run by receipt baseline + `/api/health` on the release it installed, and survives Settings
closing. Reachable from the server card: `SettingsServerPage.swift:163`.

Android: no `api/hermes/update` anywhere (grep: 0 hits). It uses the older pair
`/api/updates/check` / `/api/updates/apply` (`core/network/Endpoint.kt:176-177`,
`core/network/HermesApiClient.kt:453-455`, target hard-wired to `"webui"`), whose model
(`core/model/Dto.kt:1819-1837`) has no `rollback_to`, `held`, `can_apply`, `install_method`
or `update_command`. `ui/settings/ServerUpdateModels.kt:6-59` can only express
up-to-date / behind / unavailable; `ui/settings/SettingsRoute.kt:1830-1877` shows
Update / Retry / Up to date. The rollback copy exists but is dead:
`AndroidLocalizationCatalog.kt:1528` ("Move Back"), `:1531` ("Move back…") — no caller.

So on a host that offers an older build, or one whose install cannot be updated in place
(a container: iOS's `managed-runtime` sentence instead of a command), Android shows
"Up to date" or a generic failure and offers no action.

Not #162: the epic's rows cover auth/onboarding/appearance/dashboard pages; no update row.

## 3. Issues filed

| Finding | Issue | Labels | Milestone |
|---|---|---|---|
| F1 | **#209** — fix(sessions): Duplicate must copy through `/api/session/duplicate`, not fork through `/api/session/branch` | status:todo, role:dev, area:sessions, phase:F8 | F8 · Android parity and adaptations |
| F2 | **#210** — fix(sessions): moving a streaming session must show the host's 503 refusal, not the generic error | status:todo, role:dev, area:sessions, phase:F8 | F8 · Android parity and adaptations |
| F3 | **#211** — port(settings): host update flow — `/api/hermes/update` check, apply, receipt, rollback and held builds | status:todo, role:dev, area:platform, phase:F8 | F8 · Android parity and adaptations |

Opened on 2026-12-03 by this review; this document is PR #208 (draft).

## 4. Duplicate checks performed

- `gh issue list --state open --limit 80` read in full before choosing findings.
- `gh issue list --state all --limit 200` scanned for `duplicate`, `update`, `branch`,
  `503`, `move`: no matching open or closed issue.
- `docs/porting/deviations.md`, `docs/porting/PARITY-AUDIT.md`, `docs/porting/buckets.md`
  grepped for the same terms: no row claims these behaviours as accepted deviations.
- Each finding also checked against #160–#163, #204, #205, #157, #152, #63, #113: none owns
  it.
