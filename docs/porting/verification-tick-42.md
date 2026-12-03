# Tick 42 — independent verification of `master` `2f001798` (#183, #188, #187, #193)

2026-12-03. `master` at `2f001798` (`docs(phases): tick 42 (job B) — queue empty; #186 probe flake
recurrence repaired [skip ci]`), a docs-only commit on top of `c74a7fc4` (`Merge pull request #188
from StipecMV/issue/154-bot-persona`), which itself sits on `bf7a78be` (`#183`, journal mutex) and
`817e7c3c` (`#193`, `fix/186-probe-after-attach`). Worktree
`/home/hp-z6-workstation/workspace/wt-t42-test`, branch `tests/tick-42`, cut from `origin/master`;
no tracked file touched beyond this report, no product or test code edited, no CI run dispatched or
awaited, nothing merged.

Environment: Linux 7.3.6 (CachyOS), Gradle 9.6.1 (wrapper), Android SDK at
`/home/hp-z6-workstation/Android/Sdk`. The fresh worktree had no `android/local.properties`, so the
first Gradle call died with `SDK location not found` in 0.9 s; the file was created with
`sdk.dir=/home/hp-z6-workstation/Android/Sdk` and every subsequent run is clean. `local.properties`
is untracked, so it is not part of this PR.

## Results

| # | Check | Command | Result |
|---|---|---|---|
| 1 | App unit suite + lint | `cd android && ./gradlew :app:testDebugUnitTest :app:lintDebug --rerun` | **PASS** — exit 0, `BUILD SUCCESSFUL in 3m 59s`, 40 tasks (24 executed, 16 cached) |
| 2 | App suite totals | JUnit XML under `app/build/test-results/testDebugUnitTest/` | **200 classes, 1424 tests, 0 failures, 0 errors, 0 skipped** (0 zero-test classes) |
| 3 | Lint totals | `app/build/reports/lint-results-debug.xml` | **0 errors**, 747 warnings, 1 hint (748 issues) |
| 4 | Transport module suite (not in CI) | `./gradlew :core:hermes-transport:test --rerun` | **PASS** — exit 0, 17 classes, 118 tests, 0 failures, 0 errors, 0 skipped |
| 5 | Relay suite (not in CI) | `python3 -m unittest discover relay` | **PASS** — exit 0, `Ran 46 tests in 17.214s`, `OK` |
| 6 | Endpoint parity | `python3 ci/endpoint_parity.py` | **exit 0** — `Endpoint parity OK: 123 paths` |
| 7 | Localization catalog | `python3 ci/generate_android_localization_catalog.py --check` | **exit 0** — `Verified 1345 Android localization keys from 1223 iOS entries for 18 locales.` |
| 8 | Literal migration | `python3 ci/migrate_android_compose_literals.py --check` | **exit 0** — `Verified that all catalog-backed Compose literals are localized.` |
| 9 | UI copy gate | `python3 ci/check_android_ui_copy.py` | **exit 0** — `50 literals found, 50 baselined, 0 new unregistered strings in 25 Compose files.` |

Row 2 was summed over all 200 `TEST-*.xml` files with a script, not read off the console summary;
every file reports `failures="0" errors="0" skipped="0"` and no file has an empty suite. Row 3 is the
machine-readable lint XML. `lintDebug` is error-clean, so the merged work introduces no new lint
error; the 748 issues are the standing warning set (API-level `InlinedApi`/`UnusedAttribute`,
`OldTargetApi`, `GradleDependency`/`AndroidGradlePluginVersion` version notices), unchanged in kind
from tick-41's 747 warnings + 1 hint.

## Delta against tick-41's baseline (`3f25ed6e`: 196 classes / 1393 tests)

`git grep -h '@Test'` over `android/app/src/test` gives 1393 at `3f25ed6e` and 1424 at `2f001798` —
the same +31 the XML sums to, so no test was silently dropped. The +4 classes / +31 tests reconcile
exactly:

| Commit | Test file | Change | Tests |
|---|---|---|---|
| `59084da1` (#177) | `move/MoveToHermesRunnerTest.kt` | extended | +1 |
| `7dc70885` (#176, merged in this window) | `data/repository/AuthRepositoryTest.kt` | one looping test split into two | +1 |
| `#187` | `data/transport/HermesSocketBotCanonicalSessionsTest.kt` | new | +5 |
| `#187` | `ui/bots/BotRosterCanonicalTest.kt` | new | +4 |
| `#188` | `ui/bots/BotProfileEditorStateTest.kt` | new | +14 |
| `#188` | `data/transport/HostProfileSessionTest.kt` | new | +6 |
| `#193` | `data/repository/ChatRepositoryHostSessionTest.kt` | reordered, net 0 | 0 |

**Tick-41's blocking failure is fixed.** The journal test that was red on `#183`'s branch
(`appends that suspend before they store take contiguous sequences and send each write once`,
`expected:<3> but was:<2>`) now exists and passes: `59084da1` is literally
`fix(tests): register the third chat's read snapshot in the journal race test (#177)` —
the missing `reads.snapshots["default" to C]` line flagged in
`verification-tick-41.md` § PR #183. `TEST-...MoveToHermesRunnerTest.xml` now reads
`tests="14" failures="0" errors="0"`, and the test name is present in the XML, so it ran rather
than being skipped.

## Call-site audit (remediation-plan iron rule 1)

### #183 — journal append mutex: fixed in place, **still seam-only at app level**

- The fix is real and used one level down: `move/MoveJournalAppender.kt:20-51` holds a
  `kotlinx.coroutines.sync.Mutex` across the `written.size + 1` sequence allocation and the
  suspending `insert`, and `data/db/MoveJournalDatabase.kt:201` constructs it
  (`private val lines = MoveJournalAppender(events) { seq, event -> … }`), with `:191` documenting
  that the append path deliberately mirrors iOS's `@MainActor` isolation.
- **But nothing in `:app` ever instantiates the journal.** `MoveJournalDatabase.create(context)`
  (`MoveJournalDatabase.kt:95`) has zero call sites; the only references to `MoveJournalDatabase`
  anywhere in `android/app/src` are inside that file itself. `MoveToHermesRunner(...)` is declared
  at `move/MoveToHermesRunner.kt:113` and **never constructed** in `src/main`; there is no
  `ui/move` package and `grep -rin 'moveToHermes\|Move to Hermes\|MoveScreen'` over
  `android/app/src/main/java/.../ui` returns nothing. The Move stack (`#144`/`#145`/`#146`/`#177`)
  therefore still has no user-facing entry point — consistent with `#147` (Compose screen + Settings
  entry) being unmerged. **Verdict: the concurrency defect is genuinely fixed and regression-tested,
  but the class has no production caller and the checkbox for the user-facing class stays open.**

### #188 — bot persona editor: **wired, PASS**

The editor is reachable from the Bots roster and calls `profiles.configure` on save:

| Seam | Real call site |
|---|---|
| Roster action | `BotsPreviewScreen.kt:143-144` passes `canEdit`/`onEdit` to the row; the row binds `onLongClick = if (canEdit) onEdit else null` (`:176`), labelled iOS's `Edit` |
| Route state | `SessionListRoute.kt:344` `onEditBot = { bot -> … BotProfileSeed::from … editingBotSeed = seed }` |
| Capability gate | `SessionListRoute.kt:207` `container.canEditBotProfiles(...)` → `HermexApplication.kt:217` decides on `ChatHostSessionPolicy.forKind(...) is HostSocket`; a webui offers no Edit |
| Editor session | `SessionListRoute.kt:628` `container.botProfileEditor(loggedIn.server)` → `HermexApplication.kt:229` `HostProfileSession(hostSocketTransport(...))`, closed in `DisposableEffect` (`:630`) |
| Sheet | `SessionListRoute.kt:634` `BotProfileEditorSheet(...)`, state via `rememberBotProfileEditorState` (`:633`, `BotProfileEditorScreen.kt:49`) |
| Describe on open | `BotProfileEditorState.kt:174` `wire.call(HermesProfileCalls.describeRequest(seed.name))` |
| Save → wire | `BotProfileEditorScreen.kt:107` Save → `state.save()`; `BotProfileEditorState.kt:243-256` builds `HermesProfileChanges` from the dirty fields and sends `HermesProfileCalls.configureRequest(changes)` |
| Transport | `data/transport/HermesSocketProfileCalls.kt` (`profiles.describe` / `profiles.configure` over `HostProfileSession`) |
| Post-save refresh | `SessionListRoute.kt:637-641` `if (editorState.savedSomething()) viewModel.refreshProfiles()` |

`grep 'profiles.configure' android/app/src/main` returns the capability comment in
`HermexApplication.kt:214`, the transport KDoc, the route comment, `BotsPreviewScreen.kt:46`, and
the state's save path — i.e. code and comments, with every one of them attached to a live chain.
**Verdict: production caller exists, save reaches the gateway.**

### #187 — canonical bot chat (`include_sessions`): **wired, PASS**

| Seam | Real call site |
|---|---|
| Request | `data/transport/HermesSocketBotCanonicalSessions.kt:88` `INCLUDE_SESSIONS = {"include_sessions": true}` sent via `HermesCall.profilesList` (`:33`) |
| Construction | `HermexApplication.kt:240-248` `botCanonicalSessions(baseUrl)`, null unless the server's chat is host-socket |
| Injection | `SessionListRoute.kt:172` and `:184` — both `ViewModelProvider.Factory` overloads pass `botCanonicalSessions = container.botCanonicalSessions(...)` into `SessionListViewModel` |
| On inbox open | `SessionListRoute.kt:325` `LaunchedEffect(Unit) { viewModel.refreshBotChats() }` when the Bots inbox shows; `SessionListViewModel.kt:517-529` overlays `BotRoster.withCanonicalChats(...)` |
| On tap | `SessionListViewModel.kt:596-620` `openBotChat` re-reads the canonical map on `BotChatTarget.Create` before falling back to creating a chat |
| Model | `core/model/Dto.kt:1774` `@SerialName("canonical_session") canonicalSession`, grouped into `ui/bots/BotSummary.kt` (`:70-97`, `BotRoster.withCanonicalChats`) |

`canonicalSession` also appears in `data/transport/HostChatSession.kt:131,202` for the unrelated
transport-capability flag; that is a separate name space, not this feature. **Verdict: production
caller exists on both the open and the tap path.**

## Residual seams (no user-facing effect yet, unchanged by this window)

1. **The whole Move subsystem** — `MoveJournalDatabase.create()` and `MoveToHermesRunner(...)` have
   no construction site in `:app` (see #183 above); `HermesSocketMoveCalls`
   (`data/transport/HermesSocketMoveCalls.kt:26`) is only mentioned by a KDoc line and a test, so
   Move RPCs still go over HTTP. Blocked behind `#147`.
2. **`HermesSocketHostTransport.forPageToken`** (`HermesSocketHostTransport.kt:87`) still has zero
   call sites; `forTicket` (`:83`) is the one used. Deliberate: a webui keeps SSE.
3. **`HostChatSession.canonicalSessions` capability flag** is read but only reports a transport
   property; nothing consumes it for behaviour.

## Verdict

**`master` is green at `2f001798`.** 200 app classes / 1424 tests, zero failures, errors or skips;
lint 0 errors / 747 warnings / 1 hint; transport 17/118; relay
46/46; all four merge-gate scripts exit 0. `assembleDebug` was not re-run this tick (the two
Gradle-scoped tasks above were the requested measurement), so the APK step is unverified here. The three merges since tick-41 add 4 classes and 31 tests
with no coverage loss, and `#183`'s previously-failing race test is now green after the fixture fix
`59084da1`.

Of the just-merged work, **#188 and #187 are genuinely wired** end to end (long-press → sheet →
`configure`; inbox open/tap → `profiles.list { include_sessions: true }`). **#183 is fixed but its
class is still seam-only**: the mutex protects a journal that no `:app` code ever creates, so under
iron rule 1 the user-facing "Move to Hermes" issue cannot be closed until `#147` lands.

## Scope

Measurement and review only. The single added file is this report, committed on `tests/tick-42`;
`android/local.properties` was created untracked to make Gradle run. No production code, test code
or workflow was modified, and no CI run was dispatched or waited on.
