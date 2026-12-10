# Architecture tick-77 — claims vs code audit

Branch `arch/tick-77` off `origin/master` `45c0cd79`. iOS reference: vendored
`HermesMobile/` == `.codex-tmp/ios-2.2/HermesMobile` (`diff -rq` clean, exit 0),
`UPSTREAM_PARITY_TAG=v2.2.0`. Open issues at audit time: 16 (no new duplicates
filed except #295 below). #275 remains open `priority:release-fix` — NOT fixed,
still awaiting the attended `hermes-relay.service` restart; #152/#113 remain
correctly `status:blocked`.

## (a) #53 — remaining localization gap (measured, not claimed)

Method: parsed `AndroidLocalizationCatalog.kt` `resourcesByEnglishText`
(3,382 keys) + `ci/android_localization_aliases.json` (71+5) +
`ci/android_supplemental_localizations.json` (71) — the full resolvable set
is 3,382 (aliases/supplemental are already folded into the generated
catalogue; `MISSING_ALIAS_FROM_CAT = []`). Scanned every
`localizedString(`/`localizedStringFormat(`/`localizedPluralString(` call in
`android/app/src/main/java` with `decode_kotlin_string` from
`ci/android_compose_strings.py`.

Counts (master 45c0cd79):

| Kind | Count |
|---|---|
| Literal-key calls resolving in catalogue | 992 |
| Literal-key calls resolving ONLY via baseline | 5 |
| Literal-key calls **unresolvable** (absent from catalogue+aliases+supplemental+baseline) | **19 calls / 16 distinct keys** |
| Expression calls `localizedString(<non-literal>)` | **160** |
| Interpolated-literal `localizedString("…$…")` calls | **0** |

Unresolvable keys (16 distinct): `%lld providers`, `Key: %@` (baseline-only in
tick-47 count, now also unresolvable), `A bot is working on a turn.`,
`Board Actions`, `Bot Mode is a preview…`, `Bot activity`,
`Could not connect to the server…`, `Download`, `Hermes response complete`,
`No bots yet.`, `Replies from your Hermes bots.`,
`The assistant finished responding.`,
`The record of what was sent can't be trusted…`,
`This device can't read the move's progress…`, `Workspace Path`, `Wrap`,
`You can close this or quit the app…`, `☑`, plus `Path` and
`Showing %lld of %lld models.` (the latter two resolve in the catalogue, so
19 calls ≠ 16) — exact per-file list in the measurement script output
(`measure53b.py`): ChatRoute 3, StreamStatusNotifier 3, MoveToHermesRoute 3,
SettingsRoute 3 (tick-47 said 8 — now 3), AndroidBotTurnNotificationSink 2,
BotsPreviewScreen 2, KanbanCardDetailRoute 2, KanbanLabRoute 2,
AndroidRelayPushNotificationSink 1, MarkdownText 1.

Raw `Text("…")` literals: **33 total** site hits; the UI-copy gate
(`ci/check_android_ui_copy.py`) is **green: 41 literals found, 41 baselined,
0 new unregistered strings in 31 Compose files** (baseline 48 entries, 13
stale). `ci/migrate_android_compose_literals.py --check` → verified. Only
3 non-interpolated raw literals are new-vs-baseline and all are
allowed-unlocalized (`doc`, `#FFD700`, `CF-Access-Client-Id: ...`).
Interpolated `Text` prose that bypasses the gate (`$` interpolation is
excluded by design): **16 sites**, top offenders
`GitRoute.kt:584,593` (two full sentences around `target.displayName`),
`GitDiffContent.kt:108`, `KanbanLabRoute.kt:872,914,1589`,
`PanelsRoute.kt:2225`, `OnboardingRoute.kt:705`.

Verdict vs tick-47 (#53 body): 40 missing keys → **19 now** (the 10-key slices
landed); 138 expression sites → **160 now** (grew); 11 interpolated Move
strings → **0 literal-interpolated `localizedString` calls remain** (the
surviving interpolation is in raw `Text`, above). No new issue filed — #53
already tracks all three buckets.

## (b) #225 — group chats: S1 shipped, S2/S3 remain

PR #291 merged (`6dd5d83e`, verified in PHASES tick-75: "merge #291/#292").
Shipped: `HermesMethod` 12 `groups.*` names, `HermesRoomCalls` params,
`BotGroupRoom.kt` models (`BotRoomCapabilities`, `BotGroupRoom`,
`BotRoomStatus`, `BotRoomEvent`, `BotRoomThread`, `BotRoomLog`,
`BotRoomFailure`), `BotRoomAction`, `BotRooms`/`HermesSocketBotRooms`
(capabilities → paged list). **Wiring gap still open:** `AppContainer.botRooms`
(`HermexApplication.kt:271`) has **0 callers**; `SessionListViewModel`
exposes `botRooms`/`botRoomCapabilities` state (:165,:167) and
`refreshBotRooms()` (:815) but the factory in `SessionListRoute.kt:180-205`
never passes `botRooms =`, so the read is inert — PR #291 body admits this
("parameter defaults to null… inert until S3 wires it"). Remaining per issue
checklist: **S2** room screen (transcript, member strip, composer, 2 s/10 s
poll, send/stop/approve, retry/discard fence) and **S3** roster entry
(room rows/tiles, "New Group Chat" sheet 2–6 seats, rename/disband,
device-local room pin/hide). No `BotRoom*Screen`/`BotRoomRoute` file exists;
`grep 'New Group Chat'` hits only the catalogue key
(`AndroidLocalizationCatalog.kt:1577`). All covered by open #225 — no new issue.

## (c) #157 — remote Screen: stop shipped (#292), input is draft #294

#157 checklist: RFB ✓, take/hand-back ✓, keyboard/pointer input **unchecked**,
stop+remove **unchecked in the issue body but shipped**: PR #292 merged
(`3a5e6675`); `ScreenSession.stopScreen(force)` (`ScreenSession.kt:654`),
`removePlugin()` (:681), `ScreenHostClient.removePlugin()` (:139) are on
master. Input: `ScreenInput.kt`/`ScreenHardwareKeys.kt` exist **only** on
`issue/157-screen-input` (draft PR #294, 862 insertions, `MERGEABLE`, Android
CI **fail** 2m33s — uncompiled rescue commit `1d6ff353`); master has no
`ScreenInput*` file. iOS evidence: `Features/Screen/ScreenInput.swift:1-40`
(`ScreenKey` keysyms, `init?(typing:)`). Remaining after #294 lands to
compile+test: the S5 per-socket re-dial follow-ups named in the body.
Tick the stop checkbox — the code is there; the body is stale. No new issue.

## (d) #224 S3/S4 and #266 S2 — remaining scope verified in code

#224: S1 ✓ (`BotSummary.kt:60-69` pinned/hidden/sectionId/sectionName), S2 ✓
(PR #278; `BotsPreviewScreen.kt:205` `PinnedBotTiles`, :254 "Hide hidden",
:256 `Show hidden (%lld)`). **S3 absent:** long-press is Edit-only
(`BotsPreviewScreen.kt:367-374` `onLongClickLabel = Edit`), no Pin/Hide/
Duplicate/Delete menu or swipes. **S4 absent:** `HermesProfileChanges` is
called from the editor/model only (`BotProfileEditorState.kt:379`,
`BotDefaultModel.kt:96`), never from the roster; **no
`DELETE /api/profiles/{name}` anywhere** (`grep deleteProfile|DELETE` over
`android/` + `Endpoint.kt` → 0); no device-local section order / Reorder
Sections. iOS: `BotInbox.swift:531-556,570-629,640`; `HermesREST.swift:453-456`.
All in open #224.

#266: S1 ✓ (`BotProfileEditorScreen.kt:169-179` Appearance section), S3 ✓
(:224-225 Capabilities). **S2 absent:** `grep profiles.set_asset` over
`android/` (core+app) → 0 hits; no `avatar` asset param in `HermesProfileCalls`;
"Choose Photo"/"Remove Photo" exist only as catalogue keys
(`AndroidLocalizationCatalog.kt:582,2050`). iOS: `HermesCall.swift:520,650-654`
(params), `:896-899` (3,000,000-char cap); `BotProfileEditor.swift:438-455`
(saveAvatar, `{ok, asset:"avatar"}` reply, thumbnail re-key). All in open #266.

## (e) Stale Team-2 worktrees — abandoned, safe to remove

`wt-t2/i18n-sessions`, `wt-t2/kanban-complete`, `wt-t2/loadmore-kanban-bulk`
all sit at `41b9ed4c` (tick-75 job-A docs). Verified: `41b9ed4c` **is an
ancestor of `origin/master`** (0 commits ahead, 1 behind — the tick-76 docs
commit `45c0cd79`); no PR exists for any of the three head branches
(`gh pr list --head` → []); **none of the branches exist on the remote**
(`git ls-remote --heads origin 'wt-t2/*'` → empty). They carry **zero unique
code**. Recommendation: `git worktree remove` all three; nothing to salvage.
(`wt-t2/prlink` at `d1ddc284` with one untracked test file is a different,
live tree — not part of this finding.)

## Must-fix defects (file:line)

1. **#295 filed:** roster never passes avatars — `SessionListRoute.kt:372`
   omits `avatars=` though `BotsPreviewScreen.kt:74` accepts
   `avatars: Map<String, BotAvatarStore.Avatar>` and `BotAvatarStore.kt:49`
   provides `avatars(serverId)`. Desktop faces never render. — filed as #295.
2. **Dead wiring, not a bug:** `HermexApplication.kt:271` `AppContainer.botRooms`
   has 0 callers; `SessionListViewModel.kt:405` defaults `null`. Tracked by #225 S3.
3. **Doc drift:** #157 body still shows stop+remove unchecked though #292
   shipped it (`ScreenSession.kt:654,681`). Integrator to tick the box.

## Issues filed

- #295 `port(bots): roster never passes avatars, so Desktop bot faces never render`
  (`status:todo area:bots role:dev phase:F8`).

Everything else measured is already tracked by #53/#157/#224/#225/#266 —
no duplicates filed.
