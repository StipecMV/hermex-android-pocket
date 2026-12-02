# Tick 24 — independent baseline of `master` `a4988b35` for the release gate

2026-12-02. `master` at `a4988b35` (merge of #139). Worktree `tests/tick-24`, branch
`tests/tick-24`, checked out clean from `origin/master`, no tracked file edited. Linux, JDK
17.0.21.1, Gradle 9.6.1. No `local.properties` in the worktree, so the Gradle runs exported
`ANDROID_HOME=/home/hp-z6-workstation/Android/Sdk`.

Purpose: the last Android CI run (`46870722602` at `c370d5cc`) is red on a single flaky test.
This measures whether a local green on the current master can stand in for that CI run.

## Results

| # | Check | Command | Result |
|---|---|---|---|
| 1 | App unit suite | `cd android && ./gradlew :app:testDebugUnitTest --rerun-tasks` | **PASS** — 175 classes, 1186 tests, 0 failures, 0 errors, 0 skipped |
| 2 | `ChatDraftAttachmentRestoreTest` ×20 | `./gradlew :app:testDebugUnitTest --tests "com.uzairansar.hermex.ui.chat.ChatDraftAttachmentRestoreTest" --rerun` | **20/20 PASS** (3 tests per run, 60 test executions, 0 failures) |
| 3 | Relay suite | `python3 -m unittest discover -s relay` | **PASS** — `Ran 29 tests in 15.853s` / `OK` |

Totals for row 1 were summed from `app/build/test-results/testDebugUnitTest/TEST-*.xml`
(175 files, `tests="1186"`, all `failures="0"` `errors="0"`). The run executed all 31 Gradle
tasks (`31 actionable tasks: 31 executed`) in 1 m 58 s.

## Finding 1 — the flake is not fixed on master, and local green does not clear it

`git diff --stat c370d5cc a4988b35` touches only `PHASES.md`, `README.md`,
`docs/porting/push-relay.md`, `docs/release.json`, `relay/hermes_relay.py`, `relay/test_relay.py`.
**No file under `android/` changed**, so `ChatDraftAttachmentRestoreTest` and the chat draft code
it exercises are byte-identical to the commit whose CI run is red. The class passed 20/20 here,
so the failure is timing/environment dependent (CI host), not a deterministic bug that a green
local run disproves. A local green is evidence of "not reproducible on this workstation", not of
"fixed". Until the #140 change lands, the gate should treat a green local suite as necessary but
not sufficient for this test.

## Finding 2 — a plain Gradle run can replay cached test results and report green

`./gradlew :app:testDebugUnitTest` with no flags resolved to `> Task :app:testDebugUnitTest
FROM-CACHE` and printed `BUILD SUCCESSFUL in 10s` without executing a single test. A measured
local green needs `--rerun-tasks` (whole task graph) or `--rerun` (the test task only, keeping
compiled classes — ~7 s per iteration, which is how row 2 was run). This matters for release
sign-off: a cache hit is not a test execution.

## Finding 3 — `unittest discover -s relay -t .` does not work in this repo

`relay/` has no `__init__.py`, so with an explicit `-t .` the loader rejects the start directory:

```
ImportError: Start directory is not importable: '.../relay'
```

Python 3.14.9, exit 1. The working forms are `python3 -m unittest discover -s relay`
(29 tests) or `python3 -m unittest relay.test_relay -v` (the form used in the tick-23 report).
The relay count moved from 27 to 29 with the `/notify` path added in `c153b350`; both new tests
pass.

## Scope

Measurement only: no production code, test code, or workflow was changed. The only file added is
this report, committed on `tests/tick-24`; no PR opened.
