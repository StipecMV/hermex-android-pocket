# Tick 41 — independent verification of `master` `3f25ed6e` (#158, #159) and the two open fix PRs (#182, #183)

2026-12-03. `master` at `3f25ed6e` (`Merge pull request #180 from StipecMV/issue/158-ws-gateway`),
which carries the two production-wiring slices merged since tick-39: `b125178d` (`#159`,
port(push): host preparing + enrollment) and `3f25ed6e` (`#158`, port(chat): `/api/ws` gateway
wiring). Worktree `/home/hp-z6-workstation/workspace/wt-t40-test`, branch `tests/tick-41` cut clean
from `origin/master`; no tracked file edited beyond this report, no product or test code touched,
no CI run dispatched or awaited.

Environment: Linux, JDK 17 (system `java-17-openjdk`), Gradle 9.6.1 (wrapper), Python 3. `android/local.properties` was already present in this worktree; the two PR worktrees below had
none, so they were given `sdk.dir=/home/hp-z6-workstation/Android/Sdk` and
`ANDROID_HOME=/home/hp-z6-workstation/Android/Sdk` was exported for every Gradle command. App
suite wall time is shell-timed around the wrapper (`329s`), not the Gradle-reported line.

## Results

| # | Check | Command | Result |
|---|---|---|---|
| 1 | App unit suite + lint | `cd android && ./gradlew :app:testDebugUnitTest --rerun-tasks :app:lintDebug` | **PASS** — exit 0, `BUILD SUCCESSFUL in 5m 28s`, 329s wall, 40 tasks (40 executed, 0 cached) |
| 2 | App suite totals | JUnit XML under `app/build/test-results/testDebugUnitTest/` | **196 classes, 1393 tests, 0 failures, 0 errors, 0 skipped** |
| 3 | Lint totals | `app/build/reports/lint-results-debug.xml` | **0 errors**, 747 warnings, 1 hint (748 issues) |
| 4 | APK build (CI step) | `./gradlew :app:assembleDebug` | **PASS** — exit 0, `BUILD SUCCESSFUL in 1m 33s`, `app/build/outputs/apk/debug/app-debug.apk` written |
| 5 | Transport module suite (not in CI) | `./gradlew :core:hermes-transport:test --rerun-tasks` | **PASS** — exit 0, 17 classes, 118 tests, 0 failures, 0 errors |
| 6 | Endpoint parity | `python3 ci/endpoint_parity.py` | **exit 0** — `Endpoint parity OK: 123 paths` |
| 7 | Localization catalog | `python3 ci/generate_android_localization_catalog.py --check` | **exit 0** — 1345 Android keys from 1223 iOS entries, 18 locales |
| 8 | Literal migration | `python3 ci/migrate_android_compose_literals.py --check` | **exit 0** — all catalog-backed Compose literals localized |
| 9 | UI copy gate | `python3 ci/check_android_ui_copy.py` | **exit 0** — 50 literals, 50 baselined, 0 new in 24 Compose files |
| 10 | UI copy gate's own tests | `python3 ci/check_android_ui_copy_test.py` | **exit 0** — `Ran 23 tests in 0.607s` / `OK` |

Rows 6–10 are every non-Gradle step of the merge gate (`.github/workflows/android-ci.yml:84-98`);
row 1 plus row 4 are the Gradle step (`:101-103`, `./gradlew testDebugUnitTest lintDebug assembleDebug`),
split into two invocations so the `--rerun-tasks` cost stayed on the test and lint tasks. Row 2 was
summed from all 196 `TEST-*.xml` files, each reporting `failures="0" errors="0" skipped="0"`; the
console summary was not used. Row 3 is the machine-readable lint report. Row 5 is hand-run: the
transport module is a plain JVM project (`:core:hermes-transport:test`) and no CI step invokes it.

Against the tick-39 baseline (`3985d1e7`: 187 classes, 1329 tests) the app suite is now
**196 classes / 1393 tests (+9 classes, +64 tests)**, and the delta reconciles exactly:

| Test file | Change | Tests |
|---|---|---|
| `push/PushHostApiTest.kt` | new in `#159`, declares **two** classes (`PushHostApiTest`, `PushHostStateTest`) | +12 |
| `push/HttpPushHostPreparingTest.kt` | new in `#159` | +10 |
| `data/transport/TicketMintingChatHostTransportTest.kt` | new in `#158` | +7 |
| `data/transport/ChatHostSessionPolicyTest.kt` | new in `#158` | +7 |
| `data/transport/ChatHostLivenessTest.kt` | new in `#158` | +7 |
| `ui/push/HermesPushHostPrepareTest.kt` | new in `#159` | +6 |
| `push/PushPairingStateTest.kt` | extended in `#159` | +6 |
| `data/secure/ServerRegistryKindTest.kt` | new in `#158` | +4 |
| `core/network/HermesApiClientWsTicketTest.kt` | new in `#158` | +3 |
| `ui/push/HermesPushNotificationsSessionTest.kt` | extended in `#159` | +1 |
| `data/repository/ChatRepositoryHostSessionTest.kt` | extended in `#158` | +1 |

`git grep -c "@Test"` over `android/app/src/test` gives 1329 at `3985d1e7` and 1393 at `3f25ed6e`
— the same +64 the XML reports, so no test was silently dropped (a class would have to lose an
`@Test` for the two counts to disagree). Eight test files were added and nine classes appeared:
`PushHostApiTest.kt` declares a second class, `PushHostStateTest`, in the same file. The only test
declarations without a `TEST-*.xml` remain the shared fakes/rules (`FakeChatHostTransport`,
`PushTestSupport`, `FakeChatHostTransport.kt`, `MoveToHermesRunnerTest`'s private fixtures).

## #158 (ws gateway, PR #180) — wired, PASS

The tick-39 gap "`openHostSession` has zero production call sites" is closed; the path is
constructed, decided and driven from production code:

| Seam | Real call site |
|---|---|
| Build switch | `data/transport/ChatHostSessionPolicy.kt:21` — `ENABLED_BY_DEFAULT = true` |
| Per-server decision | `HermexApplication.kt:177` — `ChatHostSessionPolicy.forKind(registry.kindOf(ServerRegistry.normalizedId(baseUrl)))`; `ServerRegistry.kt:55` `kindOf` |
| Transport construction | `HermexApplication.kt:193-194` passes `hostTransport`/`hostSocketsEnabled`; `:203-208` builds `TicketMintingChatHostTransport(mintTicket = { client.wsTicket()… }, build = { ticket -> HermesSocketHostTransport.forTicket(…) })` (`HermesApiClient.kt:147` `wsTicket`) |
| Repository | `data/repository/ChatRepository.kt:132-135` constructs `HostChatSession`; `:221` `canOpenHostSession`, `:236` `openHostSession`, `:266` `hostSessionEvents` |
| ViewModel | `ui/chat/ChatViewModel.kt:990` calls `openHostSessionIfSupported()` after composer config; `:879-904` collects events then opens, falls back to SSE on error; `:646` `closeHostSession()` |
| Handover probe | `data/transport/HostChatSession.kt:80` constructs `ChatHostLiveness(transport, scope)` — used, not seam-only |

Two residual seams ship with this slice; neither is a regression of a previously-working path, both
are code with no production caller:

1. **`HermesSocketMoveCalls` has no construction site.** `data/transport/HermesSocketMoveCalls.kt:26`
   is the only declaration; the only other mention is a KDoc line (`move/MoveToHermesWrites.kt:21`)
   and the test (`data/transport/HermesSocketMoveCallsTest.kt`). Move RPCs therefore still go over
   HTTP (`MoveToHermesWrites.kt:61-65` takes an HTTP client). New in `#180`.
2. **`HermesSocketHostTransport.forPageToken` has zero call sites** (`HermesSocketHostTransport.kt:87`;
   `forTicket` at `:83` is the one used). Consistent with the policy: a webui keeps SSE, so no
   page-token upgrade is ever dialled.

## #159 (push enrollment, PR #179) — wired, PASS

| Seam | Real call site |
|---|---|
| Registrar (single per process) | `HermexApplication.kt:120` `pushRegistrar` (`PushDeviceRegistrar.create(secretStore)`), `:269`/`:318` handed to the screen and the messaging callback |
| Store | `HermexApplication.kt:237` `pushStore = PushPairingStore(secretStore)` — one instance, per ADR-18 |
| Host preparing | `HermexApplication.kt:264-283` `pushSession(serverKey)` → `HermesPushPairingSession.forServer(…, host = HttpPushHostPreparing(baseUrl, okHttpClient, registry.customHeaders(…)))` (`:274`), token from `fcmDeviceToken()` (`:270`, `:293-304`) |
| Screen | `ui/HermexApp.kt:103-104` `pushSessionFor = { serverKey -> container.pushSession(serverKey) }`, passed at `:394`, `:443`, `:540`; consumed by `ui/settings/SettingsRoute.kt:144,193-196` (push row) and `:643` (`onAction`) |
| Turn notifications | `ui/chat/ChatRoute.kt:377-384` builds the same session for bot-turn notifications |
| Enrollment order | `ui/push/HermesPushPairingSession.kt:130` `host: PushHostPreparing?`, `:140` enable offered only when token **and** host exist, `:176-183` host read before anything is written, `:229` `registrar.register(serverKey, pairing, token)` |
| Registrar write | `push/PushDeviceRegistrar.kt:81` `register`, `:217` `PushPairingStore(secrets)` |
| Messaging delivery | `push/RelayMessagingService.kt:37-38` `(application as? HermexApplication)?.relayMessagingIntake()`; `HermexApplication.kt:314-320` |

Stale copy, not a defect: `HermesPushPairingSession.kt:80` still reads "Stands in for the registrar
until #50 lands it", and `SettingsRoute.kt:144` still defaults `pushSessionFor` to
`HermesPushPairingSession.Unavailable()`. `Unavailable` is now only that default and a test
stand-in — every production route (`ui/HermexApp.kt:394,443,540`) passes the real session.

## PR #182 (#176 — `/api/status` refusal classification) — PASS

Diff `3f25ed6e..7dc70885` (3 files, +76/−26), checked out in `/home/hp-z6-workstation/workspace/wt-t40-176`
at `7dc70885`. Targeted run:
`./gradlew :app:testDebugUnitTest --tests '*AuthRepositoryTest' --tests '*ApiErrorTest' --tests '*AddServerProbeTest' --rerun-tasks`
→ **BUILD SUCCESSFUL in 2m 16s, exit 0**, 3 classes / **48 tests / 0 failures / 0 errors**
(`ApiErrorTest` 8, `AuthRepositoryTest` 30, `AddServerProbeTest` 10).

Correctness against the reference:

* `HermesApiClient.kt:112` becomes `val refused = response.code == 401 && response.request.url.isSameOriginAs(baseUrl)`
  — only a same-origin 401 becomes `HostStatusReply`; every other failure keeps
  `throw ApiError.Http(code, body + suffix)` at `:117-118`.
* `AuthRepository.probeHost` gains `catch (error: ApiError.Http)` (`if (404) return null; throw error`),
  narrows the `when` to `200`/`401`, and adds an unreachable-`else` that rethrows as `ApiError.Http`
  — a 403 or 5xx can no longer be returned as "no dashboard".
* iOS `HermesConnection.swift:655-665` reads `case 200: … notDashboard` / `case 401: throw body?.fields != nil ? .notDashboard : .blocked`
  / `case 404: .notDashboard` / `case let code: .rejected(code)`. The PR matches on all four:
  401-with-JSON → webui path (null), 401-without-JSON → `ApiError.Http(401)`, 404 → null,
  everything else → `ApiError.Http(code)`. The only remaining divergence is the iOS
  `case 400 where onlyHostRefusalIs400` Host-header special case, which `status()` alone uses and
  which was never ported — outside #176's acceptance text, and unchanged by this PR.
* Acceptance `(a)`–`(c)` of `architecture-tick-39.md` § MF1 are met: the 401 loop is now a single
  401 test, a new 403+500 test asserts `ApiError.Http` with the code, body and `requestCount == 1`
  (`AuthRepositoryTest.kt:603-631`), and `ApiError.kt` is untouched, so the refusal copy is unchanged.
* User-visible effect confirmed by reading the one caller: `SettingsViewModel.kt:1135` wraps
  `detectOrAddServer` in `runSuspendCatching`, and `:1196-1204` puts `error.message` into
  `addServerError` — a refused status becomes the sheet's error instead of the webui sign-in.
* Test count moves 29 → 30 in `AuthRepositoryTest` (one looping test split into a 401 test plus a
  two-code 403/500 test), which is the expected +1.

## PR #183 (#177 — journal append mutex) — FAIL

Diff `3f25ed6e..df9635f8` (4 files, +123/−12), checked out in `/home/hp-z6-workstation/workspace/wt-t40-177`
at `df9635f8`. Targeted run:
`./gradlew :app:testDebugUnitTest --tests '*MoveToHermesRunnerTest' --tests '*MoveToHermesJournalTest' --tests '*MoveToHermesReconcileTest' --rerun-tasks`
→ **BUILD FAILED in 2m 10s, exit 1**; 3 classes / **47 tests / 1 failure / 0 errors**.

```
TEST-com.uzairansar.hermex.move.MoveToHermesRunnerTest.xml  tests=14 failures=1
  appends that suspend before they store take contiguous sequences and send each write once
  java.lang.AssertionError: expected:<3> but was:<2>
    at MoveToHermesRunnerTest.kt:54
```

Cause, read from the branch:

* The new case (`MoveToHermesRunnerTest.kt:42-61`) builds a third chat at `:49`
  (`fixtures.first.copy(id = C, title = "Chat C")`) and expects three applied changes at `:54`.
* `Fixtures.init` (`:271-274`) registers `reads.snapshots` for `A` and `B` only — nothing for `C`.
  `FakeReads.snapshot` (`:369-372`) therefore answers `Absent` for `("default", C)`.
* `MoveToHermesReconcile.plan` maps `Absent` to `Planned.Missing` (`MoveToHermesReconcile.kt:155`),
  and `MoveToHermesProgress.planned` keeps `filterIsInstance<Planned.Ready>()` only
  (`MoveToHermesProgress.kt:128-129`), so chat C contributes **no operations**: two writes, not three.

So the fix's own regression test cannot pass as written, and § MF2 of
`architecture-tick-39.md:107-110` — "a runner test with ≥3 chats whose journal suspends between
computing the sequence and storing it, asserting contiguous sequences, no `SaveFailed`, and every
planned write sent exactly once" — is **not demonstrated**: the run stops at the first assertion
and the three-way concurrency the test is named for never happens. One line in the fixture
(`reads.snapshots["default" to C] = MoveSessionSnapshot()`) is the missing piece; without it the
PR is red and must not be merged.

The production change itself reads correctly and is not what fails:

* `move/MoveJournalAppender.kt:20-51` holds a `Mutex` across `insert(written.size + 1, event)`,
  the `written += event`, and the published snapshot — exactly the critical section iOS gets from
  `@MainActor final class MoveToHermesJournal` (`MoveToHermesJournal.swift:97`, `append` at `:201-217`).
* `RoomMoveJournal` (`MoveJournalDatabase.kt:194-230`) delegates to that appender, keeps
  `MoveJournalFailure` on a failed insert and leaves the line unnumbered; `discard` clears under the
  same lock.
* The race is real and still on master: `MoveToHermesRunner.kt:286-294` appends `Changing` from
  `MoveToHermesReconcile.apply`, fanned out by `MoveToHermesRequests.map`
  (`MoveToHermesScan.kt:19-27`, `PER_SERVER = 4` `async` coroutines).

## Verdict

**`master` green at `3f25ed6e`:** 196 app classes / 1393 tests with zero failures, errors or skips;
lint 0 errors; APK builds; transport 17/118; all five merge-gate scripts exit 0. The two merges added
9 classes and 64 tests with no coverage loss (`@Test` count 1329 → 1393 reconciles with the XML).

Both production-wiring issues are genuinely wired, not seam-only: the socket is decided per server
and driven from `ChatViewModel`, and push enrollment reaches the host through
`HttpPushHostPreparing` with the one shared registrar. What remains seam-only is `#180`'s
`HermesSocketMoveCalls` (no construction site) and `HermesSocketHostTransport.forPageToken` (no
call sites) — flagged above, neither previously worked.

Of the two fix PRs, **#182 PASSES** and is mergeable; **#183 FAILS** — its mutex is right but its new
three-chat test is red on a fixture that never registers the third chat's read snapshot. Neither PR
was merged, no CI run was dispatched.

## Gate coverage notes

1. **The transport module's tests are outside CI.** `android-ci.yml:101-103` runs
   `testDebugUnitTest lintDebug assembleDebug`; `:core:hermes-transport` is a plain JVM project
   whose task is `test`, so its 118 tests are green only when run by hand (row 5).
2. **The relay suite is outside this workflow too.** `python3 -m unittest discover relay` is
   documented in `relay/README.md`; `android-ci.yml` has one job and never invokes it, so it was not
   part of this tick's gate measurement.
3. **`ci/check_android_ui_copy.py` still has no `--check` flag** — it is check-by-default; row 9 is
   the bare invocation.
4. **Worktree setup caveat, again:** `wt-t40-176` and `wt-t40-177` had no `android/local.properties`;
   without `sdk.dir`/`ANDROID_HOME` the first Gradle call dies with `SDK location not found`.
5. **`PushHostApiTest.kt` holds two test classes** (`PushHostApiTest`, `PushHostStateTest`), which is
   why nine classes came from eight new files.

## Scope

Measurement and review only. The single added file is this report, committed on `tests/tick-41`; no
production code, test code or workflow was modified, no branch of #182/#183 was touched beyond
running its tests, and no CI run was dispatched or awaited.
