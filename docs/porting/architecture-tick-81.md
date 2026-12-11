# Architecture tick-81 — claims vs code audit

Branch `arch/tick-81` off `origin/master` `fd2bd878`. iOS reference:
`.codex-tmp/ios-2.2/HermesMobile` (vendored `HermesMobile/` in this worktree
matches). Open issues at audit start: 15; filed during this audit: #305, #306,
#307 (below). #275 stays open `priority:release-fix` — NOT fixed, still
awaiting the attended sealed-push acceptance.

## Verdicts per PR

| PR | Claim | Verdict |
|---|---|---|
| #294 | Screen keyboard+pointer input, production chain | **TRUE with two gaps** — chain compiles and is wired end-to-end; hardware-key focus is unowned (#307) and the slice has **zero unit tests** (#306); pinch-zoom viewport absent (#305) |
| #297 | Branch PR link + Copy Link | **TRUE** — mapper, VM freshness/generation/branch-guard, route row all production-called; tests exercise the mapper through the VM suite |
| #300 | 7 expression sites in SessionListRoute | **TRUE** — 0 `if/when` expression sites remain in that file; the 3 surviving non-literals are the documented dynamic ones (`state.error`, attention title/label) |
| #301 | Kanban editor/detail sweep | **TRUE** — helpers present (`KanbanCardEditorRoute.kt:454,471,478`); grep proof in body holds. `kanbanStatusTitleKey` untouched in KanbanLabRoute, as stated |
| #302 (draft) | Humanised cron | **TRUE, scoped** — production callers at `PanelsRoute.kt:1017,1150`; countdown correctly out of scope |
| #303 (draft) | #224 S3 row actions | **Boundary HONEST** — delete unreachable (`deleteAvailable=false`, SessionListRoute.kt:481 on branch), duplicate rides active-profile clone (`cloneConfig=true`, :294) — both exactly as the body admits |
| #304 (draft) | Word-diff highlighting | **TRUE** — gates 1000/4/0.45 match iOS ReviewWordDiff.swift:8-13; wired in GitDiffContent.kt:56-58,111 |

## (a) #294 / #157 — input chain and parity

Production chain verified on master: `ScreenInput.kt` (ScreenKey keysyms,
RfbInputMessage framing, ScreenInputQueue, screenPixel, ScreenWheel) →
`ScreenSession` input methods (`movePointer:828`, `clickAtPointer:841`,
`click:848`, `press:861`, `type:872`, `hardwareKey:885`,
`toggleModifier:892`, `pumpInput:906`) → `ScreenViewModel` passthroughs
(:87-105) → `ScreenRoute` (tap=left/long-press=right :667-675, drag scroll
:678-690, wheel spend :504, text field :774-800, trackpad :840-851,
hardware `onKeyEvent` :701-706). Byte-level parity with
`ScreenInput.swift` confirmed line-by-line (keysyms :11-29 vs Swift :7-23;
typing ranges :33-38 vs Swift :27-35; queue coalescing :100-104 vs
Swift :84-87; message framing :62-80 vs Swift :53-65). Session semantics
match `ScreenSession.swift:1047-1130` (`canSendInput`, latched modifiers,
one-send pump). CI green on the merge (Kotlin/Lint/Build pass 7m7s).

Gaps (all filed, see below):

1. **Hardware keys have no focus owner.** `ScreenPicture`'s `.onKeyEvent`
   (ScreenRoute.kt:701) sits on a Box with no `focusable()`/
   `FocusRequester`/`requestFocus` anywhere in the file. iOS's
   `ScreenKeyField` is first responder by construction. Until focus is
   requested, physical-keyboard input plausibly never fires. → **#307**.
2. **Zero input tests.** `grep -rln ScreenInputQueue|ScreenWheel|
   screenHardwareKey android/app/src/test` → 0 files. iOS covers this in
   `HermesMobileTests/ScreenSessionTests.swift`
   (`testInputOnlyGoesOutWhileHoldingAndModifiersWrapTheNextKey:1222`,
   `testPointerMovesCoalesceButClicksKeepTheirPlace:1255`,
   `testTypedScalarsBecomeKeysyms:1266`,
   `testAPicturePointMapsToAFramebufferPixelKeptOnThePicture:1276`). → **#306**.
3. **Pinch-zoom viewport absent**, admitted in the ScreenRoute doc comment
   (ScreenRoute.kt:630-633); iOS has pinch zoom + pan + typing-zoom
   (ScreenCanvas.swift:5,31-34,165-196,235-246). → **#305**.

**#157 body still stale:** "Stop + remove-from-host" and "Keyboard and
pointer input work" are both unchecked, but stop/remove shipped in #292
(`ScreenSession.kt:664` stopScreen, `:691` removePlugin) and input shipped
in #294. Integrator: tick both boxes; remaining #157 scope is the
S5 per-socket re-dial follow-ups (#305/#306/#307 now track the input-adjacent
gaps; no other open issue covers them).

## (b) #303 — #224 S3 honest boundary

Verified on branch `issue/224-row-actions-s3` (6f8f6fc9):

- **Delete unreachable — TRUE.** `SessionListRoute.kt:481` passes
  `deleteAvailable = false`; the only `DELETE /api/profiles` hits in the
  branch are comments (`BotRosterActions.kt:26`, `BotsPreviewScreen.kt:128`).
  No endpoint, no transport. Confirmation/Hide-Instead ship complete, as
  claimed.
- **Duplicate partial — TRUE, and honestly handled.** The confirm
  (`SessionListRoute.kt:294`, branch) calls
  `PanelsRepository.createProfile(cloneConfig = true)` which clones the
  *active* profile (`HermesApiClient.kt:452` has no `clone_from` param);
  iOS sends `clone_from` (`HermesCall.swift:1043`). The code does not lie
  about copying — on a non-ok response it shows the did-not-save notice
  (:305-310 branch). No `ProfilesCreate`/`clone_from` transport exists on
  master either. This is exactly the S4 plumbing #224 already tracks —
  no new issue.
- Menu/swipes/pending-set/gating claims match the diff (BotRosterActions.kt,
  BotsPreviewScreen.kt swipe extension); 21 BotRosterActionsTest cases.
  CI pending at audit time (Kotlin job running).

## (c) #297 / #300 / #301; #302 / #304

**#297 (merged):** `gitPullRequest` mapper (`core/model/GitPullRequest.kt:29`)
enforces number>0 + http/https + host and maps unknown states to null —
matches iOS `HermesGitClient.pullRequest` + `InAppBrowserPolicy`. VM:
60 s freshness (`GitViewModel.kt:661`), generation guard (:194), branch
guard via `pullRequestBranch` + `visiblePullRequest` (:80-81), force after
switch/push (:163-165,207-216). Route row with open+copy at
`GitRoute.kt:112-117,236-270`. Tests: `GitViewModelPullRequestTest` (mapper
cases inlined, :38-65 — no separate mapper test file, body claim of
"GitPullRequestMapperTest 4/0" is satisfied via this suite). Production
caller confirmed.

**#300 (merged):** SessionListRoute expression sites gone; surviving
non-literals are exactly the three documented dynamic ones
(`SessionListRoute.kt:1870,2018,2019`). `SwipeAction`/`SessionStateBadge`
now take pre-localized strings (:2055-2057, :2208, :2261) — callers pass
literals. Body's "full suite not run" caveat is moot: merge CI passed.

**#301 (merged):** helpers at `KanbanCardEditorRoute.kt:454`
(`localizedKanbanStatusTitle`, dynamic else falls through to
`localizedString(trimmed)` — documented, correct: no catalogue key can
exist for arbitrary server strings), `:471`, `:478`. 0 expression sites
remain in editor/detail. `kanbanStatusTitleKey` in KanbanLabRoute
untouched, as stated — still 12 expression sites there (:543,723,862,872,
1025,1119,1240,1254,1294,1571,1969,2046), tracked by #53.

**#302 (draft, CI green):** `CronScheduleHumanizer.kt` mirrors iOS
`CronScheduleHumanizer.swift` (5-field + `month=="*"` guards :23-38,
interval/calendar recurrence); production callers `PanelsRoute.kt:1017,1150`
via `describeForUi` with iOS precedence (`sentence ?? scheduleText`).
Body's localisation follow-up (templates through `localizedString` at the
UI boundary) is real but small; not filed — #161 checkboxes cover it and
the body states it plainly. Countdown remains `#161` scope.

**#304 (draft, CI pending):** gates identical to iOS; `ReviewWordDiff.annotate`
is called per-hunk in `GitDiffContent.kt:56` on `Dispatchers.Default`
(produceState), ranges rendered as 0.45-alpha spans (:186-205), empty
ranges keep plain rendering. 7 tests mirror the Swift table. Sound.

## (d) #53 recount (master fd2bd878)

Tick-77 measured 160 expression sites; #300 removed 7, #301 removed 7 →
expected ~146. Recount: **146 non-literal-arg `localizedString(` calls**
(1,162 total calls, 1,016 literal-arg). Top files: SettingsRoute 23,
ChatRoute 19, PanelsRoute 16, ScreenRoute 13, KanbanLabRoute 13,
BotPendingRequestCard 12, MoveToHermesRoute 11. The `if/when` subset is
**26** (the rest are helper-call args returning English bases that the
catalogue resolves — by-design dynamic sites, same class #300 kept).
No new issue: #53 already tracks all buckets; body numbers (138/320) are
stale but the issue is the right home — integrator may refresh the
tick-47 paragraph, not required.

## (e) Remaining unchecked scope

- **#266 S2 (photo asset):** still absent on master — `grep set_asset`
  over app+core → 0; `HermesProfileCalls.kt` has no avatar asset param
  (photo noted as "written by the avatar slice" :234). Tracked by #266.
- **#295 (avatars):** still open and still broken — SessionListRoute has
  0 `avatars=` hits; BotsPreviewScreen.kt:76 accepts the map and renders
  it (:193,234,295). One-line wiring fix, still the cheapest must-fix.
- **#225 S2:** branch `issue/225-room-screen` at 2a98ced9 (7 files,
  +1,632 — BotRoomScreen 809, BotRoomReader 627, uncompiled integrator
  rescue). **No PR exists** (`gh pr list --head` → []). Mergeable unknown
  until someone compiles it; that's the next tick's job, not a new issue.
  Note #225 body still shows S1 unchecked though tick-77 verified S1
  shipped (#291) — body stale, code fine.
- **#224 S4:** verified absent on master (no DELETE endpoint, no
  device-local section order/Reorder Sections); #303's boundary keeps it
  honest. Tracked by #224.
- **#113 hardware E2E:** body says blocked on #275 (relay 400/404, no
  device ever registered). #275's real-201 work is done; sealed-push
  acceptance remains open. #113 stays correctly blocked — do not report
  fixed.
- **#275:** unchanged. Not this audit's to close.

## Must-fix list

1. **#307 filed** — Screen hardware keys: no focus owner
   (`ScreenRoute.kt:701` onKeyEvent, no focusable/requestFocus in file).
   Hardware keyboard likely dead in production despite a correct mapper.
2. **#306 filed** — #157 input slice ships with 0 tests
   (`ScreenInput.kt`, `ScreenHardwareKeys.kt` unreferenced from
   `android/app/src/test`). Port the four iOS cases.
3. **#305 filed** — Screen pinch-zoom/pan viewport missing
   (`ScreenRoute.kt:630-633` admits fitted-only; iOS ScreenCanvas.swift:5).
4. **#295 (pre-existing, still open)** — roster avatars never passed
   (`SessionListRoute.kt:372` omits `avatars=`; `BotsPreviewScreen.kt:76`).
5. **#157 body stale** — tick "Keyboard and pointer input work" (#294)
   and "Stop + remove-from-host paths exist" (#292,
   `ScreenSession.kt:664,691`). Integrator action, no code.
6. **#225 body stale** — S1 shipped (#291); tick it. S2 branch 2a98ced9
   needs a compile+PR, not a new issue.

## Issues filed

- #305 `port(platform): Screen pinch-zoom + pan viewport missing on Android [ios ScreenCanvas]`
  (`status:todo area:platform role:dev phase:F8`, milestone F8)
- #306 `port(platform): #157 input slice has no unit tests — port iOS ScreenSessionTests input cases [ios ScreenSessionTests]`
  (same labels/milestone)
- #307 `port(platform): Screen hardware-key events have no focus owner — dead without a focused node [ios ScreenCanvas pressesBegan]`
  (same labels/milestone)

Everything else measured is already tracked by #53/#157/#161/#224/#225/
#266/#275/#295 — no duplicates filed.
