# Tick 37 — independent verification of `master` `0d608ab0` (#150, #165)

2026-12-02. `master` at `0d608ab0` (`Merge pull request #165`), which contains `0ef09d37`
(`#150`, Move to Hermes scan + reconcile core) and `0d608ab0` itself (`#165`, Add Server
detects dashboard vs webui). Worktree `wt-t37-test`, branch `tests/tick-37` cut clean from
`origin/master`; no tracked file edited, no production code touched. Linux, JDK 17.0.21.1,
Gradle 9.6.1, Kotlin 2.3.21. The worktree has no `local.properties`, so every Gradle run
exported `ANDROID_HOME=/home/hp-z6-workstation/Android/Sdk`.

The whole Android CI gate (`.github/workflows/android-ci.yml`, job `test`) was replicated
locally by hand: the four parity scripts, then `cd android && ./gradlew testDebugUnitTest
lintDebug assembleDebug`. CI itself was not dispatched and no CI run was waited on.

## Results

| # | Check | Command | Result |
|---|---|---|---|
| 1 | App unit suite | `cd android && ./gradlew :app:testDebugUnitTest --rerun` | **PASS** — 184 classes, **1296 tests, 0 failures, 0 errors, 0 skipped**, `BUILD SUCCESSFUL in 1m 32s` (31 tasks: 15 executed, 16 from cache) |
| 2 | Lint | `./gradlew :app:lintDebug` | **PASS** — **0 errors**, 747 warnings, 1 hint (748 issues; lint 9.2.1) |
| 3 | Assemble | `./gradlew :app:assembleDebug` | **PASS** — `app-debug.apk`, 29 945 924 bytes |
| 3b | Whole CI Gradle line | `./gradlew testDebugUnitTest lintDebug assembleDebug` | **PASS** — `BUILD SUCCESSFUL in 3m 02s`, 58 tasks (23 executed, 5 cache, 30 up-to-date) |
| 4 | Endpoint parity | `python3 ci/endpoint_parity.py` | **exit 0** — `Endpoint parity OK: 123 paths` |
| 5 | Localization catalog | `python3 ci/generate_android_localization_catalog.py --check` | **exit 0** — 1345 Android keys from 1223 iOS entries, 18 locales |
| 6 | Literal migration | `python3 ci/migrate_android_compose_literals.py --check` | **exit 0** — all catalog-backed Compose literals localized |
| 7 | UI copy gate | `python3 ci/check_android_ui_copy.py` | **exit 0** — 50 literals, 50 baselined, 0 new in 24 Compose files |
| 8 | UI copy gate's own tests | `python3 ci/check_android_ui_copy_test.py` | **exit 0** — `Ran 23 tests` / `OK` |

Row 1 totals were summed from `app/build/test-results/testDebugUnitTest/TEST-*.xml`
(184 files, every suite `failures="0"` `errors="0"` `skipped="0"`). Against the tick-24
baseline (`a4988b35`: 175 suites, 1186 tests) the two merges take the app suite to **184
suites and 1296 tests (+9 classes, +110 tests)**, all green: #150 adds 7 app test classes
(`HermesSocketMoveCallsTest`, `HermesApiMoveReadsTest`, `MoveToHermes{Drafts,Reconcile,Scan,
Title,Writes}Test`) plus the core-module `HermesWorkspaceMoveTest`; #165 adds
`SignInMethodsTest` and `AddServerProbeTest` and extends `AuthRepositoryTest` (+168 lines).

## Reachability of the merged code

**#165 — Add Server dashboard detection/sign-in: reachable, has a production caller.**
`AddServerProbe` is called from `SettingsViewModel` (state + `afterEdit`/`afterHeadersEdit`/
`canSubmit`/`detected`/`webuiAnswered` at lines 1052, 1074, 1112, 1222, 1238, 1254) and from
`SettingsRoute.kt:2262` (submit button enable). The sign-in itself runs through the UI path
that #165 touched: `SettingsViewModel.detectOrAddServer` → `AuthRepository.addDashboardServer`
→ `POST /auth/password-login` (`basic`) → `GET /api/auth/me` provider check, with
`NeedsDashboardSignIn` handing the detected host back to the dialog, whose username/password
rows read `addServerDetection.showsUsername` / `showsDashboardPassword`
(`SettingsRoute.kt:2189-2201`). `AddServerDialog` is mounted from `SettingsRoute.kt:1578`
under `state.addServerDialogVisible`. Nothing is orphaned.

**#150 — Move to Hermes scan/reconcile: no production caller.** Every `MoveToHermes*` symbol
in `app/src/main` lives inside `com.uzairansar.hermex.move` and is referenced only from that
package's own tests. Grepping `MoveToHermesScan|MoveToHermesReconcile|MoveToHermesWrites|
MoveToHermesDrafts|MoveToHermesTransport|HermesApiMoveReads` outside `move/` on `master`
returns only KDoc prose (`core/model/Dto.kt:228,2409`, `core/hermes-transport/.../HermesCalls.kt:47,210`) —
no UI, ViewModel or repository constructs any of them; no `ui/` file mentions `move`.
`MoveToHermesReconcile.apply` / `plan` therefore has **zero production call sites**. That is
consistent with #150 being described as core-only (the UI is a later ticket), so it is not a
regression — but as of `0d608ab0` the feature is unreachable to a user, and its only
coverage is the 6 unit-test classes.

## Findings

1. **No regression.** Every gate CI would run is green on `0d608ab0` at the measured commit;
   the suite, lint (0 errors), APK build and all four parity scripts pass with exit 0. Nothing
   found here would fail the Android CI gate.
2. **The `:core:hermes-transport` module's tests are outside the CI gate.** CI runs
   `./gradlew testDebugUnitTest`, and that module is a plain `kotlin("jvm")` project whose
   test task is `test`, not `testDebugUnitTest` — `--dry-run` shows it being compiled/jarred
   for `:app` but never tested. Run by hand:
   `./gradlew :core:hermes-transport:test --rerun` → **16 classes, 106 tests, 0 failures,
   0 errors, `BUILD SUCCESSFUL in 46s`**, a green result CI never observes. #150's
   `HermesWorkspaceMoveTest` (the 4017/`git_repo_root` contract) is one of those ungated
   tests. Closing that gap would mean adding `test` to the workflow, i.e. a CI change, not a
   fix in this report's scope.
3. **Local-only caveat that already bit this tick:** a fresh worktree has no
   `android/local.properties`, so `./gradlew` fails with `SDK location not found` unless
   `ANDROID_HOME` is exported. The release-note in tick-24 applies unchanged.

## Scope

Measurement only. The single added file is this report, committed on `tests/tick-37`; no
production code, test code or workflow was modified, and no CI run was dispatched or awaited.
