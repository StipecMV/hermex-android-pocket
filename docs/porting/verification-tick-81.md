# Tick 81 verification — 2026-12-11

Measured on `fd2bd878` (merge #301; newest code merges #291–#301 range below),
worktree `wt-t81-test`, branch `tests/tick-81`. Fresh worktree; SDK resolved by copying
the gitignored `android/local.properties` from the main checkout (never committed).

## Test totals

| Task | Result | Classes | Tests | Failures | Errors | Skipped |
|---|---|---|---|---|---|---|
| `:app:testDebugUnitTest --rerun-tasks` | BUILD SUCCESSFUL 6m02s, 42/42 tasks executed | 250 | 1998 | 0 | 0 | 0 |
| `:core:hermes-transport:test --rerun-tasks` | same run | 22 | 178 | 0 | 0 | 0 |
| **total** | | **272** | **2176** | **0** | **0** | **0** |

Counts read from JUnit XML suite attributes (`build/test-results/**/*.xml`);
`grep -l '<failure\|<error'` → 0 files. No FROM-CACHE (full `--rerun-tasks`).

Lint (`:app:lintDebug`): **0 Error**, 1601 Warning, 3 Hint (1605 issues total in
`lint-results-debug.xml`) — vs tick-71 baseline 0/1600/1; +1 warning / +2 hints is
drift from the #291–#301 merges, no new errors.

## Parity gates (repo root, all exit 0)

- `ci/endpoint_parity.py` → exit 0: 138 iOS paths, 130 Android paths (1 android-only `/api/session/usage`, 9 iOS pending port).
- `ci/generate_android_localization_catalog.py --check` → exit 0: 3384 keys from 3267 iOS entries, 18 locales.
- `ci/migrate_android_compose_literals.py --check` → exit 0: verified.
- `ci/check_android_ui_copy.py` → exit 0: 41 literals, 41 baselined, 0 new unregistered; 13 stale baseline entries.
- Gate self-tests: `endpoint_parity_test.py` 13 OK, `check_android_ui_copy_test.py` 23 OK.

## Caller audit — production (`android/app/src/main`, tests excluded)

### #294 Screen input — **wired end-to-end (yes)**
- `ScreenRoute.kt:701` `screenHardwareKey(event)` (new `ScreenHardwareKeys.kt:23`)
  → `:703 onHardwareKey(key, down)` → `:227 onHardwareKey = viewModel::hardwareKey`
  → `ScreenViewModel.kt:100` → `ScreenSession.hardwareKey` (`:885`) →
  `RfbInputMessage.key` appended to `ScreenInputQueue` (`ScreenSession.kt:888`) →
  `pumpInput()` (`:906`) → `stream.send(batch)` (`:914`) → `ScreenStream.send`
  (`ScreenStream.kt:62`). New decls `ScreenKey`, `RfbButton`, `RfbInputMessage`,
  `ScreenInputQueue`, `screenPixel`, `ScreenWheel` (all in `ScreenInput.kt`) each have
  main-source callers: Route (:669/:670/:842 `RfbButton`, :504 `ScreenWheel.spend`,
  :656 `screenPixel`), Session (:854–855/:865–866/:888/:899/:901 `RfbInputMessage`).
  Tap/long-press pointer paths likewise: `onClick/onClickAtPointer/onMovePointer`
  bound at `ScreenRoute.kt:228-230` into the VM.

### #291 group chats (S1) — **wired to state; rendering not verified in Route**
- `HermesApplication.kt:274` `HermesSocketBotRooms(...)` →
  `SessionListViewModel:748 refreshBotRooms()` → `:815-826` publishes
  `state.botRooms`/`botRoomCapabilities` (fields `:165-167`); `BotGroupRoom` +
  `BotRoomAction.fromJson` constructed in `data/.../BotRooms.kt`/`BotGroupRoom.kt:152`.
- **Not checked as rendered:** no `botRooms`/`BotGroupRoom` reference found in
  `SessionListRoute.kt` by grep — flagged: state is populated but whether the bots
  roster composable consumes `state.botRooms` needs an integrator/owner look (may be
  consumed via a child composable with a different param name — not confirmed).

### #292 screen stop/remove — **wired**
- `ScreenViewModel.kt:73/76` `stopScreen`/`removePlugin` → `ScreenSession.kt:664/691`
  → `:670 calls.stop(...)` / `:702 calls.removePlugin()` (transport `HermesCalls`).
- `ScreenPresentation.kt` helpers all called from `ScreenRoute.kt`:
  `screenNoticeFor` (:203), `screenStatusLabel` (:511), `screenNoticeLine` (:551),
  `screenSubtitle` (:388). Zero-caller: none.

### #293 / #298 / #299 — relay-only (no `:app` classes)
- All three touch only `relay/hermes_relay.py` + `relay/test_relay.py`
  (#293 refuse APNs registrations; #298 `/notify` result word; #299 hashed install-key
  journal). No new `:app` main classes to audit; not zero-caller by construction.

### #297 PR link — **wired**
- `GitViewModel.kt:193-197` `repository.pullRequest(root)` → `state.pullRequest` →
  `GitRoute.kt:112-117` renders branch PR link + Copy Link; `GitPullRequest`/
  `GitPullRequestState` consumed at `GitRoute.kt:236-260`.

### #300 / #301 i18n sweeps — **wired, no new classes**
- #300: expression-only sweep in `SessionListRoute.kt` (no new decls).
- #301: new private helpers `localizedKanbanStatusTitle`,
  `localizedWorkspaceTitle`, `localizedEditorValidationMessage` — all called from
  main (`KanbanCardDetailRoute.kt:309`, `KanbanCardEditorRoute.kt:215/268/270/355/372`).

### SessionListRoute avatars — **not yet (as suspected)**
- `SessionListRoute.kt:433-434` passes the **logged-in account's** initials/color
  (`loggedIn.account.initials`) into the header (`SessionsHeader`/`SessionSearchChrome`,
  :1021-1133). No `avatarUrl`/`avatar_url` anywhere in `android/app/src/main`;
  per-session/bot avatars are not passed to session rows yet. (`BotAvatarFallbackTest`
  exists in tests but there is no production avatar-URL plumbing.)

### Zero-caller verdict
- **No zero-caller class found among classes shipped by #291/#292/#293/#294/#297/#298/#299/#300/#301**
  in `:app` main. One open item: #291 `state.botRooms` population is confirmed but its
  rendering consumption in `SessionListRoute` was not confirmed by grep (flagged above,
  not asserted zero-caller).

## PR #302 / #303 / #304 CI state (report only — no fixes pushed)

All three are **green** at measurement time (nothing red to diagnose):

| PR | Branch | CI Gate | Kotlin, Lint, Build And Parity |
|---|---|---|---|
| #302 cron-humanizer | `wt-t2/cron-humanizer` | pass 2s | pass 8m47s (run 48678110816) |
| #303 roster row actions S3 | `issue/224-row-actions-s3` | pass 3s | pass 6m18s (run 48678547720) |
| #304 word-diff | `wt-t2/word-diff` | pass 4s | pass 9m05s (run 48678811074) |

`Build and Test` shows `skipping` on all three (path-filtered, expected). No product-vs-test
root cause to report; integrator can merge next tick.

## Composition since tick 71

Code merges #291 (groups S1), #292 (screen stop/remove), #293 (relay APNs refuse),
#294 (screen input), #297 (PR link), #298 (relay notify result), #299 (relay key hash),
#300/#301 (i18n sweeps), plus #296/#290/#289/#288/#286 and docs merges. Test totals grew
tick-71 → tick-81: app 1893 → 1998 (+105), transport 152 → 178 (+26).
