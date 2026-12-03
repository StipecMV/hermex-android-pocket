# Tick 42 — architecture audit: #185 (re-vendor to iOS v2.2.0) and the wiring claims of #191 / #192

Reviewed on `arch/tick-42` at `2f001798` (master), against the worktrees
`wt-t42-arch` (master) and `wt-t42-185` (detached at `84fed328`, PR #185 head). Draft wiring was
read straight off `origin/issue/147-move-screen` (`f5454cdb`) and `origin/issue/155-bot-model`
(`f746cfec`) — read-only, nothing on those branches was touched.

The remediation plan's two iron rules are the test applied here: **a class with zero production
callers in `android/app/src/main` is not a shipped feature**, and **behaviour must match the iOS
v2.2.0 source, never an invented mechanism**. The re-vendor decision itself is not under review:
the user approved it and it is tracked as #181/#185. What follows is whether the execution is
correct.

## Verdict

**#185 is correct and is safe as the v2.2.0 reference — with two bookkeeping defects.** The
vendored tree is byte-identical to the tag, the parity gates were re-baselined rather than
loosened or skipped, and every measured number in the PR body reproduces here. The two defects
are a file the copy missed (`Package.resolved`) and a baseline mechanism that can now hold a
difference open forever.

**#191 and #192 are not seam-only.** Unlike #166 (persona) or #144–#146 (move core), both drafts
put their feature on a real navigation path, behind the real composition root, calling the real
transport. #191's Move screen is reachable from Settings and gets real reads and writes from
`AppContainer`; #192's model sheet is reachable from the roster's Edit path and writes through
`profiles.configure` over a ticket-minted socket. What is missing is tests, not callers, plus one
deliberate iOS divergence (#191) that the docs have not recorded.

| PR | merged? | gate | verdict |
|---|---|---|---|
| #185 `chore/revendor-ios-2.2.0` | **merged this tick** (platform gate) | Android CI green, 8m8s | **safe as the v2.2.0 reference**; 2 must-fix bookkeeping items |
| #191 `issue/147-move-screen` (draft) | no | Android CI green, 6m27s | **wired**; must-fix before ready: parity gap + test |
| #192 `issue/155-bot-model` (draft) | no | Android CI green, 8m59s | **wired**; must-fix before ready: no tests |

---

## #185 — re-vendor: evidence

### The tree is the tag

* `git archive origin/chore/revendor-ios-2.2.0 HermesMobile` → **787 files**;
  `diff -rq` against `.codex-tmp/ios-2.2/HermesMobile` → **0 lines, exit 0**. Master carried
  **267**. `UPSTREAM_PARITY_TAG` reads `v2.2.0` on both master and the branch (unchanged).
* The other trees are not in `.codex-tmp` (sparse checkout), so I diffed them against the tag
  itself. `v2.2.0` is present locally as `9b55fa34dee40ab8dd2759101ad70379b50eb757` — the same
  commit the PR body names. `git archive v2.2.0` vs the branch: `HermesMobile` 787/787,
  `HermesMobileTests` 275/275, `HermesShareExtension` 5/5, `HermesLiveActivityWidget` 5/5,
  `Config` 3/3, `HermesNotificationService` 3/3 — all identical.

### MF1 — one file the copy missed, and the PR says it did not

* **severity:** must-fix (bookkeeping; no runtime effect)
* `HermesMobile.xcodeproj/project.xcworkspace/xcshareddata/swiftpm/Package.resolved` exists at
  tag `v2.2.0` and **does not exist on the branch**. The branch's `HermesMobile.xcodeproj` holds
  exactly two files (`project.pbxproj`, `xcshareddata/xcschemes/HermesMobile.xcscheme`), against
  three at the tag. `git log --all -- <path>` shows it was never added, so this is an omission,
  not a later deletion, and `.gitignore` does not exclude it (only `*.xcodeproj/xcuserdata/`).
* **why it matters:** the PR body and `docs/porting/decisions.md` § *Reference re-baseline* both
  state "every copied tree was `diff -r`-ed against the archive". That is true for six of the
  seven trees and false for this path, so the one claim a future reader will trust to decide
  "the reference is complete" is already wrong once. It also breaks the obvious verification
  recipe — re-running the stated `diff -r` today reports a difference on a tree the PR says is
  clean.
* **acceptance:** add the file, or name the omission in the PR body/decisions entry with the
  reason (SwiftPM pin, not needed to read the source). Either is fine; silence is not.

### Re-baselined, not weakened — the endpoint gate

* Branch: `python3 ci/endpoint_parity.py` → `Endpoint parity OK: 125 iOS paths, 123 Android paths
  (1 android-only, 3 iOS pending port)`, exit 0. Master: `OK: 123 paths`. So the re-vendor added
  two iOS paths net and dropped one.
* I recomputed the sets independently from `HermesMobile/Networking/Endpoints.swift` and
  `android/.../core/network/Endpoint.kt`: the delta is exactly the four baselined paths —
  iOS-only `/api/crons/recent`, `/api/provider/quota`, `/api/session/duplicate`; Android-only
  `/api/session/usage`. `ci/endpoint_parity_baseline.json` names those four and nothing else, and
  carries a per-path reason.
* The checker was **not** disabled: `report_delta` still fails on any unlisted difference in
  **both** directions (`ci/endpoint_parity.py` `main()`), and the new
  `load_baseline()`/`unknown` branch fails if a baselined path is not actually sent by its own
  client, which stops someone baselining a typo or a path that no longer exists. Entries are
  subtracted, not skipped: `report_delta("iOS", ios - ios_pending, "Android", android -
  android_only)`.
* **This is a real tightening of honesty and a real loosening of the gate.** The old contract was
  "the sets are equal". The new one is "the sets are equal after subtracting a reviewed list".
  For a reference-only PR that is the only way to land without inventing three Android `Endpoint`
  objects with no caller (iron rule 1), so the trade is right — but see MF2.

### The localization gate

* `python3 ci/generate_android_localization_catalog.py --check` →
  `Verified 3357 Android localization keys from 3267 iOS entries for 18 locales.`, exit 0. The
  ~3267 target holds exactly.
* The generator diff is not a re-baseline at all: `<resources xmlns:tools=…>` plus
  `tools:ignore="ImpliedQuantity"` on generated `<plurals>`
  (`ci/generate_android_localization_catalog.py:144-165`). That suppresses two lint **errors**
  that 3,267 keys introduced in `values-fr` and `values-pt-rBR`, where upstream's `one` string
  has no number and also covers zero. It is a lint workaround on generated files, not a weakened
  content check — `--check` still compares every key.
* `ci/android_localization_aliases.json` lost three entries whose target keys v2.2.0 removed
  (`Wrap` → `Wrap Code Block Lines`, and two iPhone→Android onboarding aliases). That is the
  correct behaviour: an alias may not point at a missing key, and `localizedString()` falls back
  to the English key, so the three Android strings still render. It does mean three translations
  are now English until #53 is re-scoped.

### MF2 — the baseline allowlist has no expiry

* **severity:** should-fix (gate design; file an issue)
* `ci/endpoint_parity.py` prints stale entries ("no longer a difference; prune them") but does
  **not** fail on them, and nothing else expires an entry. So a path can sit in
  `ios_pending_port` or `android_only` indefinitely while the gate reports OK.
* The `android_only` entry is the one that costs something: `/api/session/usage` is documented in
  the baseline itself as called only by `SessionRepository.usage` with **no UI caller** — i.e. by
  iron rule 1 it is not a shipped feature, and the baseline now grants it a permanent waiver.
  The three `ios_pending_port` entries are legitimate debt for #161/#162, but they are debt with
  no ticket of their own.
* **why it matters:** a baseline file is the standard way a strict gate quietly becomes advisory.
  `ci/android_ui_copy_baseline.json` already has this shape, which is the argument the PR makes —
  true, but the copy baseline is bounded by the literal set the gate re-derives each run, while
  the endpoint baseline is bounded by nothing.
* **acceptance:** each entry names an owning issue in the JSON, and stale entries fail (not warn)
  once the port catches up; or a scheduled check that opens an issue when an entry is older than N
  weeks.

### CI on the merged head

* `Kotlin, Lint, Build And Parity`: **pass, 8m8s** on `84fed328`
  (run `47012227010`, job `143932696518`). That job is the merge gate — it runs
  `./gradlew testDebugUnitTest lintDebug assembleDebug` plus all four parity scripts, so the
  re-vendor's 1,393 tests / 0 failures claim is CI-verified, not just local.
* `Build and Test` (macOS, `macos-26`): attempt 1 job `143932794710` is `cancelled` with **zero
  steps recorded** and an empty `runner_name` — it never left the queue (01:31:25 → 01:46:26);
  the `CI Gate` failure 90 s later is downstream of that, not a test result. Attempt 2 was queued.
  Nothing in attempt 1 says the Kotlin changed anything; on the re-run this job went red on
  reference-only Swift (below), which is the more interesting fact.

## #185 was merged on the platform gate, with the macOS job red

Recorded here because the merge is the decision this audit signs off on:

* The Android gate above was the one that screened the merge. `Build and Test` on the macOS
  runner went red at `HermesMobile/Features/Hermes/HermesHome.swift:167` under Xcode 26.6.
* **That is vendored reference code, not Android product code.** `HermesMobile/` is a read-only
  copy of the iOS app used by `ci/endpoint_parity.py` and by every dev/tester agent reading "the
  iOS source". Nothing under `android/` compiles it, and no Android artefact depends on it. A red
  macOS job on a tree-copy PR measures the development container's Xcode against iOS's own
  source — a fact about the reference, not about the port.
* **master is not branch-protected**, so `CI Gate` is advisory: it reports, it does not block.
  That is why a red required-looking check did not stop the merge. It is worth saying plainly
  that this merge was therefore **a human/platform decision taken with the macOS job red**, not a
  green-CI merge — the PR body's "Android only" framing was right, but the check list was not
  all-green at merge time.
* **Should-fix — classifier follow-up.** The PR CI classifier counts any change under
  `HermesMobile/**` as needing the macOS build. For a reference-only re-vendor that check can
  never be satisfied by the change itself (the Swift is upstream's, unmodified, and fails or
  passes with the toolchain), so it will be red-or-green noise on every future tree refresh, and
  people learn to ignore it. The right classifier is "reference-only diff (all paths under
  `HermesMobile/`, `HermesMobileTests/`, `HermesMobile.xcodeproj/`, `Config/`) → run the parity
  scripts, skip the macOS build", mirroring the inversion already done in #143 for the PR CI
  classifier. File as an issue against the CI classifier, not against #185.

## #191 — Move to Hermes screen: wired

**Verdict: reachable, real I/O, one unrecorded divergence, no test.**

Reachability, end to end:

* `ui/settings/SettingsRoute.kt:139-140` adds `onOpenMoveToHermes: (String) -> Unit`, rendered at
  `:604` by `SettingsMoveToHermes(servers = state.serverSnapshot.servers, onOpen = …)`, defined at
  `:2479-2520`; it filters `ServerKind.Webui` first (`:2481`) and says so in a comment, matching
  iOS's per-webui-server entry.
* `ui/HermexApp.kt:544-545` turns that into `navController.navigateSingleTop("move/${Uri.encode(sourceId)}")`;
  the route is declared at `:555-566`, resolves `servers` from
  `container.authRepository.servers`, and builds the screen with
  `environment = remember(sourceId) { container.moveToHermes() }`.
* `HermexApplication.kt:240-247` — `AppContainer.moveToHermes()` returns
  `ProductionMoveToHermesEnvironment(apiFor = { apiClient(moveServerUrl(it)) }, journal =
  moveJournalStorage, hostCallsFor = { OpeningMoveHostCalls(hostSocketTransport(apiClient(url), url)) })`,
  with the journal DB at `:253-255` (`MoveJournalDatabase.create` → `RoomMoveJournalStorage`) —
  its own database, so a cache prune cannot eat a resume journal.

Real reads and writes (no fakes in `src/main`):

* `data/move/ProductionMoveToHermesEnvironment.kt` — `reads()` pairs
  `MoveToHermesPairedReads(HermesApiMoveReads(source), HermesApiMoveReads(destination))`; `runner()`
  builds a `MoveToHermesRunner` with `HermesApiMoveWrites(apiFor(destination), hostCalls(destination))`
  and `WebuiMoveRunningProbe(HermesApiMoveReads(apiFor(source)))`; `release()` closes the sockets
  the pass opened.
* `data/transport/OpeningMoveHostCalls.kt` — dials on first call and awaits `gateway.ready`
  (8 s), reporting `MoveHostReply.Unsent` for a socket that never readies, so a move cannot settle
  a folder write it did not send. `close()` closes the transport.
* `ui/move/MoveToHermesViewModel.kt` — `open()` restores a held journal or offers the host
  choice; `scan()` reads destination Profiles + the source listing (`MoveToHermesScan.run`) and
  changes nothing; `move()` freezes the Review and calls `runner.start`; `resume()`/`finishEarly()`
  go through the same `runPass`; `close()`/`onCleared()` cancel the task and call
  `environment.release()`. Every state the route draws is the runner's own state — the seam is not
  a facade over a second implementation.

### MF3 — `firstMove` is a constant, and iOS's repeat move is therefore absent

* **severity:** must-fix before the draft goes ready (behaviour parity + record)
* `ui/move/MoveToHermesViewModel.kt:267` builds the frozen review with `firstMove = true`,
  unconditionally. `MoveToHermesRunner.start` trusts the review it is handed
  (`MoveToHermesRunner.kt:133-162`: claim → open → `review.copy(recovering = …)` → create → pass),
  so nothing recomputes it.
* **iOS:** `MoveToHermesRunner.swift:410-437` derives it —
  `MoveToHermesReview(firstMove: existing == nil, …)` where `existing = record` is the persistent
  move record, and `MoveToHermesReconcile.targets(…, firstMove:)`
  (`MoveToHermesReconcile.swift:104-116`) uses the flag to decide whether a chat the destination
  already has is a target. A user whose move finished can press **"Copy Missing Chats Again…"**
  (`SettingsServerPage.swift:439`) and reconcile only what was imported.
* **why it matters:** this is the tick-39 SF1 prediction landing exactly as predicted. Android has
  no move record (`decisions.md` § F8: "the journal is the record"), so a repeat move cannot be
  expressed; the screen does not offer the action, `SettingsServerPage`'s Resume / Details / See
  Report / Copy Missing affordances have no counterpart, and `firstMove` is a flag that can only
  ever be `true`. That is defensible — it is the documented "no record" decision — but the
  consequence is a user-visible missing feature, not an internal simplification, and no doc says
  it. A screen that hard-codes a parameter is also the exact shape iron rule 1 warns about.
* **acceptance:** (a) `decisions.md` § F8 (or a #147 section) states that "Copy Missing Chats
  Again" and the per-server Resume/Details/See Report rows are not ported, why, and what closes
  it; (b) `firstMove` is derived from the journal where it can be (`MoveJournalOpened.Ready` with
  a finished report ⇒ a repeat pass) or the parameter is removed from the Review until a producer
  exists, so the code does not carry a constant that reads like state.

### MF4 — the added test environment has no test

* **severity:** must-fix before ready (small)
* `android/app/src/test/java/com/uzairansar/hermex/ui/move/TestMoveEnvironment.kt` (190 lines) is
  added by `318a38c2` and referenced **nowhere**: `git grep TestMoveEnvironment` on the branch
  returns only its own class declaration (`:28`). Its commit message ("test environment for the
  Move to Hermes screen") claims a test that was never written.
* Consequence: the ViewModel — the one piece #191 actually adds (journal restore, ChooseHost,
  Review mapping, `unchosenProfile` gating, pause→screen mapping in `afterPass`) — has **no test**.
  Route and ViewModel compile and the whole app's unit suite passes, but nothing asserts that a
  held journal opens in `Paused`, that Move is blocked on an unmapped Profile, or that a
  `Cancelled` pause renders as `WorkLeft`.
* **acceptance:** a `MoveToHermesViewModelTest` driving `open()`/`scan()`/`move()` against
  `TestMoveEnvironment`, at minimum: journal held ⇒ Paused; no journal ⇒ ChooseHost; unmapped
  Profile ⇒ `move()` sends nothing; a pass's `Finished` ⇒ report screen keeping the journal until
  `done()`.

### SF1 — placement differs from iOS and is not in `decisions.md`

* **severity:** should-fix (record the deviation)
* iOS puts Move inside the **webui server's own settings page**
  (`SettingsServerPage.swift:374-444`, `MoveToHermesSection`), with live status and four actions.
  Android puts a `"Move to Hermes"` section in the global Settings list with one row per webui
  server (`SettingsRoute.kt:2479-2520`), and the screen itself decides where the move stands from
  the journal. Same destination, different front door.
* The ViewModel's class docstring names the deliberate differences (no saved Hermes sign-in, no
  move record, no import) and defers to `decisions.md` § F8 for them; that section predates the
  screen and does not mention placement, the missing status rows, or the missing repeat move.
  A reader following the docstring lands on a section that does not answer the question.

## #192 — bot Default Model: wired

**Verdict: reachable from the roster's Edit path, writes through `profiles.configure` over a real
ticket-minted socket, zero tests.**

Reachability:

* `ui/bots/BotsPreviewScreen.kt` — row long-press opens the roster's context menu with the one
  item this build ports, **Edit** (`onEditBot`), which is the counterpart of iOS's
  `.contextMenu { organizeMenu(profile) }` (`BotsInboxView.swift:397-401`, menu at `:616-629`,
  Edit button at `:622-627`). Tap still opens the bot chat, as on iOS.
* `ui/sessions/SessionListRoute.kt:332-355` — `editingBotId` (saveable) selects
  `BotProfileScreen` instead of `BotsPreviewScreen`; `onSaved = viewModel::refreshProfiles`
  refreshes the roster (`SessionListViewModel.kt:478`), and `DisposableEffect(botModelGateway) {
  onDispose { botModelGateway.close() } }` closes the socket when the detail leaves.
* `ui/bots/BotProfileScreen.kt` — the Model section's one row (`testTag("bot_default_model_row")`)
  sets `showsModelSheet = true`; the sheet is `BotModelSheet(bot, editor, models, providers, …)`.
  This is the narrow slice iOS draws at `BotProfileEditorView.swift:124-127`.
* `ui/bots/BotModelSheet.kt:72` — `LaunchedEffect(editor) { editor.load() }`; `:110` —
  Save → `editor.save()`; `:73-77` — closes when `state.isSaved`.

The write goes over the opened socket:

* `HermexApplication.kt:229-252` — `botModelRepository(baseUrl)` builds
  `BotModelRepository(HermesSocketBotModelCalls(TicketMintingChatHostTransport(scope =
  applicationScope, mintTicket = { client.wsTicket().ticket… }, build = {
  HermesSocketHostTransport.forTicket(baseUrl.toString(), okHttpClient, ticket) })))`. One socket
  per sheet, minted the same way the chat's is — not a REST write, not a cached value.
* `data/transport/HermesSocketBotModelCalls.kt` — `open()` is idempotent and refuses to dial while
  a handshake is live; `call()` awaits `gateway.ready` (`HermesHandshakePolicy.maySend` or the
  deferred settled by `Ready`/`Attached`), sends one request, settles on the matching
  `HermesServerFrame.Response`/`Failure`, and returns `Unsent` when `send` returns null or the
  socket drops mid-wait. A non-ready socket therefore reads as "could not reach the host", never
  as a refusal that did not happen.
* `data/repository/BotModelRepository.kt` — `describe()` → `HermesProfileCalls.describeRequest`,
  decoding through `decodeDetails(expectedName = profileName)` so a host that answers for another
  Profile yields `Refused`, not a draft on the wrong bot; `configure()` refuses a non-admissible
  `HermesProfileChanges` before sending, then `configureRequest`/`decodeApplied`.
* `ui/bots/BotModelEditor.kt` + `BotDefaultModel.kt` — `BotDefaultModelPolicy.changes()` sends
  only `name` + `model{id,provider}` (+ `confirm_expensive_model` on the resend), so saving a
  model cannot blank a persona; `outcome()` reads `applied.model` **before** `confirm_required`,
  which is the order `BotProfileEditor.swift:395-411` uses. `isWritable` requires both halves,
  matching `ProfileChanges` admissibility in `HermesCall.swift:900`.
* `bot.id` is the Profile **name** (`BotRoster.fromProfile` sets `id = row.name`), which is what
  `profiles.describe`/`configure` key on — not a UUID. Checked, because it would have been a
  silent wrong-bot write.

### MF5 — four new classes, zero tests

* **severity:** must-fix before ready
* `git diff a1acbee8 origin/issue/155-bot-model --name-only | grep -i test` → **empty**. New,
  untested: `BotDefaultModelPolicy` (`initial`/`changes`/`outcome`), `BotModelEditor`
  (`load`/`select`/`save`/`confirm`/`declineConfirmation`, the `isDirty`-wins-over-in-flight-read
  branch), `BotModelRepository` (all three reply shapes), `HermesSocketBotModelCalls` (handshake,
  one-shot settle, `Unsent`).
* These are exactly the decisions that must be right: which model the sheet shows when
  `describe` fails, whether a declined expensive-model confirmation writes, and whether a
  half pair can be sent. All are pure-Kotlin/testable by the pattern already in the tree
  (`MoveToHermesRunnerTest` + a scripted `BotModelHost`), and none is covered.
* **acceptance:** a `BotModelEditorTest` with a scripted `BotModelGateway` (saved / confirmation /
  refusal / unavailable, plus "a pick during an in-flight read is not overwritten") and a
  `BotDefaultModelPolicyTest` asserting the exact `HermesProfileChanges` body — the same body the
  iOS `changes(for: [.model])` builds.

### SF2 — the catalog is read over REST, iOS reads it over the socket

* **severity:** should-fix (record it)
* `SessionListRoute.kt:206-217` builds `BotModelCatalog` from `panels.models()` +
  `panels.providers()` (`/api/models`, `/api/providers`), swallowing failure into an empty
  catalog. iOS calls the gateway RPC `.configuredModelOptions` on the editor's own client
  (`BotProfileEditor.swift:165`, `try?`), i.e. the same socket that carries the write.
* Result is the same list for a healthy host; the divergence is that Android's read succeeds
  without a socket and can disagree with the host the write goes to (stale catalog, wrong provider
  id accepted by the picker, refusal at save). The docstring already admits the `try?` shape, so
  one line in `decisions.md` closes the record. Longer term the socket call is the 1:1 answer.

### SF3 — Edit is long-press only

* **severity:** should-fix (discoverability, and an a11y note)
* iOS offers Edit in the row context menu **and** the same writes as swipe actions; Android's row
  offers it only through long-press (`BotsPreviewScreen.kt` `BotRow`), with no visible affordance
  and no content description on the row's long-press. A user cannot find the model sheet without
  knowing it exists.
* Not an invented mechanism (the context menu is in the Swift), but the discoverability gap is
  real and the row's long-press has no `onLongClick` label, which TalkBack cannot announce.

## #191 / #192 interaction

Both drafts add a method to `AppContainer` in `HermexApplication.kt` (adjacent lines) and touch
`SessionListRoute.kt`/boilerplate around the Bots screen. Textual conflicts are likely and
trivial. Neither draft depends on the other; #192 does not need #191's `BotProfileScreen` changes
and #191 does not need #192's roster hook. Merge order is free, but re-run the Android gate on
whichever lands second.

Both drafts also show `Build and Test` as **skipping** — that macOS job is not what proves them;
the ubuntu `Kotlin, Lint, Build And Parity` job is, and it runs `testDebugUnitTest lintDebug
assembleDebug`. "Green" for these two means "compiles, lints, and the existing suite passes",
which is precisely why MF4/MF5 matter: the new behaviour is outside that suite.

## Iron-rule check

| rule | #185 | #191 | #192 |
|---|---|---|---|
| **1 — no dead code** | n/a (reference tree); the *baseline* now shelters one dead endpoint (MF2) | **holds** — Settings entry → nav route → `container.moveToHermes()` → real reads/writes; the screen is the only caller and it exists | **holds** — roster Edit → `BotProfileScreen` → sheet → `container.botModelRepository()` over a real socket |
| **2 — 1:1 iOS, no invented mechanism** | **holds** — tree is the tag; gate deltas are the tag's | **one gap** — `firstMove = true` vs `existing == nil` (MF3); placement differs (SF1) | **holds with a note** — catalog over REST instead of `.configuredModelOptions` (SF2); apply order and admissibility match Swift |
| **6 — ledger** | holds for the reference (`UPSTREAM_PARITY_TAG` unchanged, `UPSTREAM_TESTED_SHA` deliberately not moved) | no ledger row needed (feature, not a port replay) | same |
| **11 — pinned source read before coding** | **improved** — see below | cites `MoveToHermesSheet`, `MoveToHermesModel`, `MoveToHermesRunner`, `MoveToHermesReconcile` and behaves like them | cites `BotProfileEditorView.swift:124-127,288-301`, `BotProfileEditor.swift:336-391,380-383,406-411`, and matches them |

**The re-vendor repaired the evidence chain.** On master, **106 of 110** `*.swift:NNN` citations
across `docs/` pointed at files that were not in the vendored tree at all
(`MoveToHermesJournal.swift`, `HermesCall.swift`, `BotProfileEditor.swift` were absent). On the
branch, 3 of 70 miss, and all three are doc shorthand (`Runner.swift`, `SessionExport.swift` — no
such file in v2.2.0). The docs had been written against `.codex-tmp/ios-2.2`, which is what the
branch now vendors; before this PR, "read the iOS source" led to a 1.4 tree that did not contain
the files the tickets cite.

## Must-fix

1. **#185 / MF1** — `Package.resolved` is missing from the vendored `HermesMobile.xcodeproj`;
   add it or state the omission, so "each tree was diffed against the archive" is true.
2. **#185 / MF2** — `ci/endpoint_parity_baseline.json` entries need an owning issue each, and
   stale entries must fail rather than warn; `/api/session/usage` is dead in the UI and now
   permanently waived.
3. **#191 / MF3** — `MoveToHermesViewModel.kt:267` `firstMove = true`: record in `decisions.md`
   § F8 that "Copy Missing Chats Again" and the per-server Resume/Details/See Report rows are not
   ported, and derive or delete the flag.
4. **#191 / MF4** — `TestMoveEnvironment.kt` is unreferenced; add `MoveToHermesViewModelTest`
   (journal held ⇒ Paused, unmapped Profile ⇒ no write, Finished keeps the journal until `done()`).
5. **#192 / MF5** — add JVM tests for `BotDefaultModelPolicy`, `BotModelEditor`,
   `BotModelRepository`, `HermesSocketBotModelCalls`.

## Should-fix

1. **Classifier follow-up** — "reference-only diff" (all paths under `HermesMobile/`,
   `HermesMobileTests/`, `HermesMobile.xcodeproj/`, `Config/`) should run the parity scripts and
   skip the macOS build, so a tree refresh is not permanently red at
   `HermesMobile/Features/Hermes/HermesHome.swift:167` under Xcode 26.6. File against the CI
   classifier (the #143 inversion is the precedent).
2. **#191 / SF1** — record the Settings placement and the missing status rows.
3. **#192 / SF2** — record the REST-vs-socket catalog read; move to `.configuredModelOptions` when
   the socket path is next touched.
4. **#192 / SF3** — a visible Edit affordance on the roster row (or a long-press content
   description), since long-press is the only door to the model sheet.

## Notes

* **N1 — what "green" means for #185.** The Android gate ran the full suite (1,393 tests) and all
  four parity scripts on `84fed328`; the macOS job never executed a step in attempt 1 and went red
  on Swift in the re-run. The merge was correct on the platform gate; the check list was not
  all-green, and master being unprotected is why that did not matter.
* **N2 — no device was involved.** No emulator, no live host: `RoomMoveJournalStorage`,
  `OpeningMoveHostCalls` and `HermesSocketBotModelCalls` have still never run against a real
  `hermes-agent` 2.2.0 socket. #191's socket-open path and #192's handshake are the two places a
  device test would be worth more than a JVM test.
* **N3 — my own measurements.** Reproduced here: file counts (787 / 267 / tag counts), `diff -rq`,
  both parity scripts on master and on the branch, the baseline set delta, and the CI check runs
  via the API. Not run here: `./gradlew` (relied on the CI job's result), an emulator, or a live
  host.
* **N4 — #185's docs entry is unusually good.** `decisions.md` § *Reference re-baseline — v2.2.0*
  carries per-gate before/after numbers and the reason for each re-baseline, and `UPSTREAM_TESTED_SHA`
  was deliberately left alone because nothing ran against a 2.2.0 host. That is the standard the
  rest of the backlog should meet.

## What this review does not prove

That these are the only defects. #191 is the first PR in this tree to drive the move runner from
a Compose screen, and #192 is the first screen to open its own host socket with ticket minting —
both are places where a JVM test can pass and a phone can still fail. No Gradle task, emulator or
host ran for this audit; every claim above is either a script result, a CI job result, or a line
of Swift/Kotlin. Nothing was merged, closed, relabelled or pushed to any branch other than
`arch/tick-42` by this review.
