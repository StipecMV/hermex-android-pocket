# Tick 41 — implementation briefs: #147 (Move screen), #174 (canonical session), #154/#155 (bot editor)

Reviewed on `arch/tick-41` at `3f25ed6e` (master after #180), against the pinned reference
`.codex-tmp/ios-2.2/HermesMobile` (`UPSTREAM_PARITY_TAG` = `v2.2.0`). Docs only; no app code in
this PR.

Open PRs reviewed here: **#182** (fix #176, `/api/status` classification) and **#183** (fix #177,
journal mutex). Both are **correct**; no must-fix issue was filed from either. § D has the two
should-fix notes and one defect in already-merged #158 that the review turned up.

The three briefs below exist because the four issues are not the same size:

* **#174** is a wrong-contract bug with a precise fix: a roster tap must open the Profile's
  canonical chat by asking the host (`session.list`), never by creating a session.
* **#154/#155** are mostly UI + transport plumbing: the `profiles.describe` / `profiles.configure`
  call shapes already shipped in #166, so nothing about the wire is left to invent.
* **#147** cannot be finished as written. The ported runner writes metadata only — it does not
  copy chats, move drafts, or check notifications — and it is constructed nowhere in the app. A
  Compose screen over it today would show a "Move" that moves titles, pins and folders and leaves
  every conversation on the webui. § A.4 is the blocking evidence; #147 needs re-scoping before a
  dev starts.

## A. #147 — Move to Hermes: screens, states, actions

### A.1 iOS surface

One sheet, `MoveToHermesSheet` (`MoveToHermesView.swift:10`), whose whole body is a switch over
`MoveToHermesModel.Screen` (`MoveToHermesView.swift:86-103`):

| Screen | iOS view | Shows | Actions |
|---|---|---|---|
| `.loading` | `MoveToHermesView.swift:89` | `Color.clear` | — |
| `.chooseHost` | `:131-166` | which Hermes host takes the source's chats; the saved sign-in first, then every signed-in Hermes server, then "Sign in to a Hermes host" | `model.useSaved()` (`:140`), `model.choose(server)` (`:146`), `isSigningIn = true` (`:152` → `AddServerView` at `:36-40`) |
| `.checking` | `:168-194` | host sign-in, Profiles, chats counted, chats located | `Try Again` → `model.scan()` (`:188`) |
| `.refused(_)` | `:196-218` | `.outdated(version)` (`:198`), `.running(count)` (`:211`), `.sourceUnreadable` (`:204`) | `OK` (`:202`), `Try Again` → `model.retryCheckedPass()` (`:208`) |
| `.review` | `:223-300` | destination sign-in + version, counts (`present`, `toCopy`, `overLimit`, `unchecked`), per-Profile mapping, "Also brought over", "Stays behind" | `Move` / `Copy Missing Chats Again` → `model.move()` (`:292`) |
| `.progress(step)` | `:321-345` | five step rows: destination added, notifications checked, copying chats (`settled of total`), applying titles/pins/folders, moving drafts | `Close` (`:341`) |
| `.paused(pause)` | `:348-434` | pause line + counts, Resume, Finish with What's Done… | `model.resume()` (`:423`), `model.finishEarly()` (`:425`), confirm alert (`:41-46`) |
| `.finished(report)` | `MoveToHermesReportView` `:560-700` | per-bucket report; Done; Move &lt;next&gt; Next; Remove &lt;source&gt;… | `model.done()`, `model.moveNext()`, `model.copyMissingChatsAgain()`, remove (`:615-636`) |
| `.couldNotStart(failure)` | `:485-502` | `.moveInProgress`, `.commit(…)`, `.journal` copy | `OK` (`:497`) |

Title and toolbar are per screen (`:60-84`): Cancel on `.chooseHost/.checking/.review/.refused`,
Close on `.paused`, nothing on `.progress/.finished/.couldNotStart`.

Model actions (`MoveToHermesModel.swift`): `open(_ entry:)` `:171`, `scan()` `:267`,
`move()` `:410`, `resume()` `:427`, `retryCheckedPass()` `:430`, `finishEarly()` `:436`,
`done()` `:439`, `moveNext()` `:456`, `copyMissingChatsAgain()` `:479`, `close()` `:489`.
Entry points are `MoveToHermesEntry` (`:10-18`): `.start`, `.resume`, `.details`,
`.copyMissingAgain`, `.offer(destinationID:)`, `.next`.

**Settings entry point (iOS):** the *server page*, not the settings index:
`SettingsServerPage.swift:71-73` includes `MoveToHermesSection` only `if account.kind == .webui`;
that section (`:377-396`) draws a header "Move to Hermes", an optional "Hermes host … (saved
sign-in)" row, and the button `Move to Hermes…` at `:391` which sets
`request = MoveToHermesRequest(entry: .start)`; the page presents the sheet at `:105`.

### A.2 Android today — what exists (merged #172, `956ecdca`)

| iOS concept | Android symbol | file:line |
|---|---|---|
| `MoveToHermesRunner.State` | `MoveToHermesState` (`Idle`, `Running(step)`, `Paused(pause)`, `Finished(report)`, `NotStarted(failure)`) | `move/MoveToHermesRunner.kt:30-42` |
| `Runner.Step` (5 cases) | `MoveStep` (**2** cases: `RECONCILING`, `FINISHING`) | `move/MoveToHermesRunner.kt:44-47` |
| `Runner.Pause` (8 cases) | `MovePause` (`Cancelled`, `WorkLeft`, `SaveFailed`, `Damaged`, `Unreadable`, `Streaming(chats)`, `SourceUnreadable`) | `move/MoveToHermesRunner.kt:50-71` |
| `Runner.StartFailure` | `MoveStartFailure` (`ALREADY_STARTED`, `JOURNAL`) | `move/MoveToHermesRunner.kt:74-81` |
| `Runner.Snapshot` | `MoveSnapshot(report, total, changesLeft, unplanned)` — **no `copyLeft`, no `draftsLeft`** | `move/MoveToHermesRunner.kt:84-96` |
| `Runner` methods | `start(review)`, `resume()`, `finishEarly()`, `acknowledge()`, `snapshot()` | `move/MoveToHermesRunner.kt:133`, `:172`, `:191`, `:210`, `:220` |
| frozen Review | `MoveToHermesReview`, `MoveToHermesProfileMapping` | `move/MoveToHermesReview.kt:10-36`, `:46-53` |
| report | `MoveToHermesReport` (no `copied`/`alreadyThere`/`keptOnWebui`/drafts) | `move/MoveToHermesProgress.kt:18-44` |
| scan | `MoveToHermesScan.run(...)` → `Result(entries, onlyProfile, running)` | `move/MoveToHermesScan.kt:54-79` |
| journal | `MoveToHermesJournal`, `RoomMoveJournalStorage` | `move/MoveToHermesJournal.kt:71-136`, `data/db/MoveJournalDatabase.kt:112` |
| reads / writes | `HermesApiMoveReads`, `HermesApiMoveWrites` | `move/HermesApiMoveReads.kt:19`, `move/MoveToHermesWrites.kt:60-62` |
| drafts | `MoveToHermesDrafts` — **no caller** | `move/MoveToHermesDrafts.kt:79` |

Settings on Android is one long page, not a page per server: `SettingsRoute.kt:130`
(`SettingsRoute`), sections `Identity` `:267`, `Preview` `:532`, `Servers` `:545`,
`Active Server` `:600`, `Sessions` `:659`, `Offline Data` `:708`. Server actions are the three
pills in `ServerAccountRow` at `:872-874` (`Edit Identity`, `Clear Cache`, `Forget`).

**There is no `Move` composable, route, string, or navigation action anywhere under
`android/app/src/main/ui/`.** `grep -rn MoveToHermes android/app/src/main --include=*.kt` returns
only the `move/`, `data/db/` and one `core/model/Dto.kt` comment.

### A.3 Where the screen attaches

* Entry point: a new `SettingsSection(title = "Move to Hermes")` inside the `Active Server` block,
  immediately before `SettingsSection(title = "Offline Data")` (`SettingsRoute.kt:600-707`), shown
  only when the active account's `kind` is `ServerKind.Webui` — the same condition iOS uses at
  `SettingsServerPage.swift:71`. That mirrors iOS's placement (the source server's own page) as
  closely as a single-page Settings allows, and matches the "Servers" section where the account
  list already renders.
* Sheet: one `Dialog`/full-screen route over `SettingsRoute` hosting a
  `MoveToHermesScreen(state: ...)` with a `when (state)` over the five `MoveToHermesState` cases
  plus the pre-run phases the Android state machine has no symbol for (`chooseHost`, `checking`,
  `review`, `refused` — see A.4).
* Copy: every string must go through `localizedString(...)`; a raw `Text("…")` fails
  `ci/migrate_android_compose_literals.py --check` (`docs/porting/android-notes.md` § 11).

### A.4 What #147 as written cannot do (blocking)

1. **The runner is never constructed.** `MoveToHermesRunner(` appears once in the whole main
   source set — its own declaration (`move/MoveToHermesRunner.kt:113`). `RoomMoveJournalStorage(`
   and `HermesApiMoveWrites(` likewise have no production caller (only their declarations at
   `data/db/MoveJournalDatabase.kt:112` and `move/MoveToHermesWrites.kt:60`). Everything #172
   merged is reachable from tests only; there is no seam in `HermexApplication` that builds it.
2. **No copy step.** iOS step 2 copies conversations: `MoveToHermesRunner.swift:313-315` (pass
   order), `:564` (`try await copy(journal, on: destination.transport)`), `:615-630`
   (`WebuiSessionTransfer.run`). Android says so itself: `move/MoveToHermesRunner.kt:107-109`
   ("Android has no import (\"copy\") step … writes metadata only") and
   `move/MoveToHermesProgress.kt:15-17`. A Move built on this runner moves titles, pins and
   folders and leaves the chats behind.
3. **No drafts, no notifications, no move record.** iOS reports `draftsMoved`/`draftsKept`
   (`MoveToHermesRunner.swift:46-51`, `:261-266`), a pairing step (`:313`), and persists a
   `MovedWebuiServer` record that the report, the banner and "Move &lt;next&gt; Next" all read
   (`MoveToHermesModel.swift:606-760`). Android has `MoveToHermesDrafts` with no caller
   (`move/MoveToHermesDrafts.kt:79`) and no record type at all — `MoveToHermesReview.kt:6-8`
   states Android keeps the frozen Review only.
4. **The progress screen has nothing to draw.** iOS renders five ordered steps
   (`MoveToHermesView.swift:322`, `MoveToHermesRunner.swift:323-325`); Android's `MoveStep` has
   two (`move/MoveToHermesRunner.kt:44-47`). The four pre-run screens (host choice, checking,
   refusal, review) are model state with no Android counterpart: `MoveToHermesModel.Screen`
   (`MoveToHermesModel.swift:64-75`) has no equivalent, so the reviewer that fills `Review` does
   not exist — `MoveToHermesScan.run` only produces `Result`, and the host-side sign-in, Profile
   list, version gate and running-chat check are `MoveToHermesModel.swift:202-354`.

**Recommended re-scope for #147:** split into (a) a "Move" section + informational sheet that
runs scan → review over *metadata* only, explicitly labelled as such, or (b) blocked until the
copy step lands as its own issue. Do not ship a button labelled "Move" over a runner that does not
move conversations.

## B. #174 — the roster tap must open the bot's canonical chat

### B.1 Which gateway call returns `canonical_session`

**`profiles.list` over `/api/ws`**, and it is the only carrier.

* Request: `HermesCall.profilesList(includeSessions: Bool)` → method `"profiles.list"`
  (`HermesCall.swift:35`, `:517`), params `{"include_sessions": <bool>}`
  (`HermesCall.swift:609`).
* The roster read is `client.call(.profilesList(includeSessions: true))`
  (`BotInbox.swift:659`), whose reply is read as `roster["profiles"].list` (`:660`).
* Row fields the inbox uses: `name`, `display_name`, `ui_meta["hermes-bots"]`, `model`,
  `has_avatar`, `ui_meta_revisions["hermes-bots"]`, and
  `canonical_session.preview` / `.last_active` / `.id` / `.resolved_id`
  (`BotConnection.swift:243-246`; declarations `:210-214`).

`canonical_session.id` is the **root** and `.resolved_id` the compression tip
(`BotConnection.swift:210-214`).

### B.2 What iOS does with it — and what it does *not* do

The roster tap does **not** open `canonical_session.id`. The row's button only selects the Profile
(`BotsInboxView.swift:398`, `inbox.selection.profile = profile`); the chat it builds is
`.canonicalChat(profile:)` with `linkedRoot: conversation` (nil for a plain tap), never a session
id (`BotDeepLink.swift:190-200`). The host resolves the root on attach:

```swift
// HermesConversation.swift:519-528
case .canonicalChat(let profile):
    let lookup = try await request(.sessionList(profile: profile), attempt: attempt)
    guard let rows = lookup["sessions"].list else { throw BotFailure.unsupported }
    guard rows.count == 1 else { throw BotFailure.missingChat }
    guard let foundRoot = rows[0]["id"].text, !foundRoot.isEmpty,
          let foundTip = rows[0]["resolved_id"].text, !foundTip.isEmpty else { throw BotFailure.unsupported }
    root = foundRoot; storedKey = foundTip
```

So the contract is: **open the one session `session.list{profile}` returns**, resume its
`resolved_id`, and treat its `id` as the root. `canonical_session` on the roster row is used for
unread watermarks and search only (`BotInbox.swift:326`, `:334-342`), never for navigation.

### B.3 Android change points

| Step | Today | file:line |
|---|---|---|
| roster rows come from REST | `panelsRepository.profiles()` → `GET /api/profiles` | `ui/sessions/SessionListViewModel.kt:467-490`, `data/repository/PanelsRepository.kt:40`, `core/network/HermesApiClient.kt:418` |
| row model reads `canonical_session` off that REST row | `ProfileSummary.canonicalSession` | `core/model/Dto.kt:1772-1774`, `ui/bots/BotSummary.kt:76`, `:86-88` |
| tap target | `botChatTarget(bot)` → `Resume(id)` **or `Create`** | `ui/bots/BotSummary.kt:112-117` |
| tap handler | `BotChatTarget.Create -> createSession(profile = bot.id)` | `ui/sessions/SessionListViewModel.kt:558-568` |
| what `Create` does | `POST` session create — a **new** chat | `ui/sessions/SessionListViewModel.kt:585-615` |
| socket method name only | `HermesMethod.SessionList = "session.list"`, **no params builder** | `core/hermes-transport/.../HermesMethod.kt:19`; `HermesCalls.kt:75-318` has no `sessionList(...)` |

`docs/porting/android-notes.md` row 13 already records that the REST row has no
`canonical_session.preview`, `last_active`, `has_avatar` or `ui_meta_revisions`, so `BotSummary`
carries null for all of them today — which is why every tap reaches `BotChatTarget.Create`.

**Fix shape (matches B.2, invents nothing):**

1. Add `HermesCalls.sessionList(profile:)` → `{"profile": <name>}` (iOS `HermesChatRequests` /
   `HermesCall.sessionList`; the same params `session.resume` already sends at
   `HermesCalls.kt:75-87`).
2. On a dashboard host, a roster tap opens a chat whose target is "the Profile's canonical chat":
   resolve it with one `session.list{profile}` reply, require exactly one row, then open
   `OpenSession(row.id)` with `row.resolved_id` as the stored key. When the reply has zero rows,
   that is the only case where a create is correct — iOS throws `.missingChat`
   (`HermesConversation.swift:521`), so prefer the same refusal over silently creating.
3. Leave `BotSummary.canonicalChatRoot` populated from whatever the roster carries (it is still the
   unread watermark), but never let it decide the tap: `ui/bots/BotSummary.kt:112-117` must stop
   returning `Create` for a REST row with no `canonical_session`.
4. Test: a row with no `canonical_session` still opens the existing chat when `session.list` answers
   one row, and `createSession` is not called. `ui/bots/BotChatTargetTest.kt` already pins the old
   rule and has to change with it.

Dependency: `session.list` needs the socket, which is `#158`'s (merged). Note it is per-chat today —
see § C.3 for why that matters here too.

## C. #154 / #155 — bot profile editor

### C.1 iOS controls

`BotProfileEditorView` (`Features/Bots/BotProfileEditorView.swift`), opened from the roster
(`BotsInboxView.swift:466-472`, `editProfile`), one scroll page with fixed sections
(`:91-160`):

| Section | Control | Writes |
|---|---|---|
| Identity | `Display Name` text field (`:103`) — the look's `title` | `profiles.configure` `ui_meta` |
| Appearance | face/colour/shape pickers, photo menu (`:167-232`), `Reset to default` (`:230`) | `ui_meta` (look) |
| Description | `Description` field (`:109`), `Instructions` editor (`:117`) | `description`, `soul` |
| Model | `Default Model` navigation row (`:124-127`) → `modelPicker` (`:288-301`, `ModelPickerSheet`) | `model` + `provider`, `confirm_expensive_model` |
| Capabilities | three rows → `capabilityPicker` (`:268-283`): skills / toolsets / MCP servers | `disabled_skills`, `enabled_toolsets`, `enabled_mcp_servers` |
| Server | read-only connection line (`:135-146`) | — |
| Save | toolbar Save, enabled only when `editor.canSave` (`:49`, `BotProfileEditor.swift:137`) | — |
| Model confirmation | alert "Confirm this model change?" (`:82-88`) | resends with `confirmExpensiveModel: true` |

### C.2 Shapes (already ported — do not re-derive)

`profiles.describe` → params `{"name": <profile>}` (`HermesCall.swift:610`); reply read as
`name`, `description`, `soul` (= **Instructions**), plus the model pair
(`BotProfileDetails`, `BotProfileEditor.swift:52-120`). `profiles.configure` → only the changed
keys (`HermesCall.ProfileChanges.params`, `HermesCall.swift:435-512`): `description`, `soul`,
`model` + `provider` + `confirm_expensive_model`, `disabled_skills`, `enabled_toolsets`,
`enabled_mcp_servers`, and `ui_meta` + `ui_meta_expected_revisions` for the look. The answer's
`applied.<key>` flags, `applied.ui_meta_conflicts` and `confirm_required`/`confirm_message` are
read per field (`BotProfileEditor.swift:336-391`, `:395-418`).

**All of this is already implemented and tested on Android**, merged in #166:

* `HermesProfileCalls.describe(name)` / `describeRequest(name)` — `HermesProfileCalls.kt:34-45`
* `HermesProfileCalls.configureRequest(changes)` — `:48-51`
* `decodeDetails(result, expectedName)` → `HermesProfileDetails` — `:59-71`, `:98-104`
* `decodeApplied(result)` → `HermesProfileApplied(fields, lookConflict, confirmRequired, confirmMessage, lookRevision)` — `:78-92`, `:206-218`
* `HermesProfileChanges` with `isAdmissible` / `params()` (look CAS included) — `:151-203`
* `HermesProfileLook.withTitle` / `revisionOf` — `:110-139`

So #154 and #155 are **UI + one transport seam**, not protocol work.

### C.3 The missing seam: no inbox-scoped socket

`profiles.describe` / `profiles.configure` are `/api/ws` calls; on Android the only
`ChatHostTransport` a screen can hold is built per chat:

* `HermexApplication.chatRepository(baseUrl)` builds `TicketMintingChatHostTransport` and hands it
  to `ChatRepository` (`HermexApplication.kt:172-207`), which wraps it in `HostChatSession`
  (`data/repository/ChatRepository.kt:132-134`) — and `HostChatSession`'s whole contract is
  attach (`session.resume`) / stream / detach (`HostChatSession.kt:63-73`, `:194`). Opening one to
  call `profiles.describe` would attach a session as a side effect.
* `docs/porting/android-notes.md` row 14 already records that the inbox has no inbox-wide socket
  and that `BotAvatarStore` therefore ships with no source.

Two honest options, neither inventing a call:

1. **A bot gateway client** — open a `ChatHostTransport`, wait for `gateway.ready`, send
   `profiles.describe` / `profiles.configure`, close, with no `session.resume`. This is exactly
   what iOS's `BotClient` is (`BotProfileEditor.swift:142-166`: `client.connect()` then
   `client.call(.profilesDescribe(...))`), and the transport already refuses writes before
   `Ready` (`HostChatSession.kt:44-48` states the same rule).
2. **REST soul write** — `PUT /api/profiles/{name}/soul` exists at the pin
   (`HermesREST.swift:726-729`) but is used by the Memory screen, not by this editor, and it
   cannot write the look, model or capabilities. Do not use it as a stand-in for `configure`.

Option 1 is the only one that can carry #155's model write and the look CAS.

### C.4 Where the controls attach

`BotsPreviewScreen` (`ui/bots/BotsPreviewScreen.kt:44`) is a `LazyColumn` (`:60`) with a header
item and one `BotRow` per bot (`:128`, `:145`). The row is `clickable` and opens the chat
(`onOpenBot`, `:44-52`; wired at `ui/sessions/SessionListRoute.kt:312-319`); there is no second
affordance and no detail sheet.

Attachment in the existing tree, in iOS's order:

* `BotRow` (`BotsPreviewScreen.kt:145`) gains an `onEdit: (() -> Unit)?` trailing affordance (a
  `HermexIconButton(symbol = "…")` — never a literal `Text`, per notes § 11), rendered only when
  the host can describe the Profile.
* `BotsPreviewScreen` gains `onEditBot: (BotSummary) -> Unit`, threaded from
  `SessionListRoute.kt:312-319` to a new editor sheet in the sessions route module, keyed by
  `bot.id`.
* The editor sheet renders, in this order: Display Name (look `title`), Description,
  Instructions (`soul`), Default Model row, Capabilities (skills/toolsets/MCP), then Save. This is
  `BotProfileEditorView.swift:91-160` minus Appearance (the look's colours/faces are a separate
  port; `HermesProfileLook.withTitle` covers the title alone).
* #155 is the Model row only: `HermesProfileChanges(model = HermesProfileModel(id, provider),
  confirmExpensiveModel = …)` already exists (`HermesProfileCalls.kt:142-145`, `:184-188`); the
  sheet needs the catalog iOS reads from `configuredModelOptions` (`BotProfileEditor.swift:166`)
  — on Android that is the composer's existing model catalog, not a new endpoint.
* `confirm_required` → alert with `confirmMessage`, resend with `confirmExpensiveModel = true`;
  `decodeApplied` already returns both (`:88-91`).
* Dirty-field set: write only what changed, as iOS does (`BotProfileEditor.swift:120-135`), so a
  description edit never blanks a soul this build did not read (`HermesProfileChanges.kt` doc,
  `:147-150`).

## D. Review — #182 and #183

### D.1 #182 (fix #176, `/api/status` classification) — correct

Diff: `HermesApiClient.kt:107-121` and `AuthRepository.kt:105-146`, plus `AuthRepositoryTest`.

* `refused = response.code == 401 && response.request.url.isSameOriginAs(baseUrl)`
  (`HermesApiClient.kt:112`) matches iOS exactly: `case 401: throw body?.fields != nil ?
  .notDashboard : .blocked` is the **only** body-classified status
  (`HermesConnection.swift:662`).
* 403 / 5xx now fall to `throw ApiError.Http(...)` (`HermesApiClient.kt:115-117`), which is
  `case let code: throw BotFailure.rejected(code)` (`HermesConnection.swift:665`). The old
  401-or-403 body test is gone.
* `probeHost` maps 404 → "not a dashboard" (`AuthRepository.kt:124-128`) as
  `case 404: throw BotFailure.notDashboard` does (`:663`), and rethrows every other status
  (`:128`). A 403 the sheet shows: `detectOrAddServer` → `.onFailure { addServerError = … }`
  (`SettingsViewModel.kt:1198-1203`), with the server's own words via `httpErrorMessage`
  (`ApiError.kt:16-30`). Never reaches `addServer`/`addDashboardServer`.
* Tests split the old 401+403 loop into a 401 webui case and a 403/500 refusal loop that also
  asserts only one request was made (`AuthRepositoryTest.kt:575-668`). The assertion is the right
  one: no `/health`, no `/api/auth/status` follow-up.
* No endpoint, path or shape was invented; `HOST_STATUS_PATH` is unchanged.

Should-fix (not filed): the 200 path still returns `null` (webui) when the body decodes but
`SignInMethods.offeredBy(status)` is null (`AuthRepository.kt:143-144`) — i.e. a dashboard whose
`/api/status` omits `auth_required` is treated as a webui, where iOS returns the 200 body as a
dashboard (`HermesConnection.swift:659-661`). Pre-existing, outside #176's scope, but it is the
same class of error.

### D.2 #183 (fix #177, journal mutex) — correct

Diff: new `move/MoveJournalAppender.kt`, `RoomMoveJournal` delegating to it
(`MoveJournalDatabase.kt:194-230`), and a new runner test.

* Sequence and insert are one critical section: `mutex.withLock { insert(written.size + 1, event);
  written += event; snapshot = written.toList() }` (`MoveJournalAppender.kt:36-42`). A failed
  insert throws before `written += event`, so the number is reused rather than skipped — which is
  what the Room primary key `(journalKey, seq)` needs (`MoveJournalDatabase.kt:46-62`).
* Cancellation while `insert` suspends unwinds out of `withLock`, so the mutex is released and
  `written` is untouched; the event is then not in `events`, as the interface promises
  (`MoveToHermesJournal.kt:84-91`).
* `events` is a published immutable snapshot taken inside the lock, so a reader never sees a
  half-applied append (`MoveJournalAppender.kt:29-34`).
* This is the Android equivalent of iOS's `@MainActor final class MoveToHermesJournal`
  (`MoveToHermesJournal.swift:97`), whose `append` cannot interleave. The concurrency that
  motivated it is real: `MoveToHermesReconcile.apply` fans out per session
  (`MoveToHermesReconcile.kt:127`, `:212`, `PER_SERVER = 4`).
* The new test suspends inside the fake's insert (`MoveToHermesRunnerTest.kt:325-337`) and asserts
  contiguous sequences, three writes each sent once, and zero duplicate-seq aborts — it fails if
  the mutex is removed from `MoveJournalAppender`.

Should-fix (not filed): the regression test drives the **fake** journal, which now contains the
appender. The production `RoomMoveJournal` is not exercised by any JVM test, so deleting the
delegation at `MoveJournalDatabase.kt:215` would leave every test green. The previous tick's
finding was about the production DAO's `written.size + 1`; the guard should name it. A JVM test
over a `RoomMoveJournal`-shaped fake, or an instrumentation test, closes this. Also: `discard()`
deletes the rows before `lines.clear()` (`:217-228`), so an append already waiting on the mutex can
re-insert line 1 into a journal whose plan row is gone; iOS has the same window under `@MainActor`,
so this is parity, not a regression — but a `discard` flag inside the appender would remove it.

### D.3 Defect in merged #158 (filed: no — recorded here for the owner of #158)

`HostPromptSender` is `fun interface { fun send(method: String, params: JsonObject) }` — **Unit**
(`ui/chat/HostPromptCoordinator.kt:17-19`), but the production lambda returns a Boolean:
`HostPromptSender { method, params -> repository.sendOnHostSocket(method, params) }`
(`ui/chat/ChatRoute.kt:275-277`). `sendOnHostSocket` answers `false` when no session is attached
(`data/repository/ChatRepository.kt:258-259`). `answerHostPrompt` ignores the outcome, then clears
the card and the pending prompt (`ChatViewModel.kt:541-551`): on a socket that dropped, an
approval or clarify answer is discarded and the UI says it was sent. iOS makes the same send
return an outcome and only clears the card on `.answered` (`HermesChatRequests.swift:218-229`).
The fix is one line — give the fun interface a `Boolean` return and leave the prompt up on
`false` — but it is an app-code change, so it does not belong in this docs PR. Owner: #158 /
area:chat.

## E. Dead-code and no-op risk in the merged #158 / #159 wiring

1. **The socket path is unreachable for every server added before #158.** `ServerRegistry.kind` is
   null for records saved before the field existed (`data/secure/ServerRegistry.kt:24-27`, `:55-56`)
   and `activate` only writes a kind when it is given one (`:83`). `ChatHostSessionPolicy.forKind(null)`
   returns `Sse` (`data/transport/ChatHostSessionPolicy.kt:38-42`), so `HermexApplication.kt:177-194`
   builds no transport and `ChatRepository.canOpenHostSession` is false (`ChatRepository.kt:221`) —
   the whole `/api/ws` chat path is dead for an existing install until the server is added or
   signed in again. Either backfill `kind` on first successful dashboard sign-in or classify in
   `forKind` from the presence of `wsTicket`.
2. **`HermesSocketHostTransport.forPageToken` has no caller** (`data/transport/HermesSocketHostTransport.kt:87`)
   — only `forTicket` is used (`HermexApplication.kt:204-207`). Either wire it (webui page-token
   upgrades) or mark it for removal; an unused constructor is exactly what the porting gate should
   not accumulate.
3. **`openHostSessionIfSupported` has one call site, after the composer config loads**
   (`ChatViewModel.kt:879-900`, called at `:990`). If the config read fails (`:991-995`), no socket
   is ever attempted and the chat silently stays on SSE with `hostSessionFailed` false — so nothing
   can tell the user why. Related: the function returns early when no profile resolves (`:882-886`)
   without setting `hostSessionAttempted`, and nothing calls it again.
4. **#159 is reachable** — `HermesPushNotificationsController` is built at
   `ui/settings/SettingsRoute.kt:195` and `pushSession(serverKey)` supplies
   `HttpPushHostPreparing` (`HermexApplication.kt:263-285`) — but `host` is null for a server key
   that is not a URL (`:272-273`), and the enable run then reports "no run" rather than a failure
   (`HermesPushPairingSession.kt:198`). No dead code found here; the `null` branch is intentional
   and tested.
5. **Not a defect, but worth knowing before #147:** the whole F8 move backend — runner, journal
   storage, reads and writes — is instantiated nowhere in `main` (see A.4.1). It is tested code,
   not shipping code.

## F. Filed issues

None. Both #182 and #183 implement the iOS contract at the cited lines; their two gaps are test
coverage and a pre-existing 200-path divergence, recorded in D.1 and D.2 for the next reviewer
rather than filed as defects.

## G. Next tick's three facts

1. A "Move" screen behind #147 would move titles, pins and folders only: no copy step, no drafts,
   no notifications, and the runner/journal it would drive are constructed nowhere in `main`.
2. A roster tap must ask `session.list{profile}` for the one canonical session and resume its
   `resolved_id`; `canonical_session` on the REST row is absent, and `createSession(profile)`
   forges a new chat.
3. `profiles.describe` / `profiles.configure` are already ported (§ C.2) — #154/#155 need an
   inbox-scoped gateway client, because the only `ChatHostTransport` on Android today is the
   per-chat one that attaches a session as a side effect.
