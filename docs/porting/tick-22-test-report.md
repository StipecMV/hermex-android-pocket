# Tick 22 — master and PR-branch verification

2026-12-02. Master `0cd14d01aef58c86e06ffe048dc0febd0eaf98e7`. Linux, JDK 17.0.21.1, Gradle 9.6.1.
Worktrees carry no `local.properties`, so runs exported `ANDROID_HOME=/home/hp-z6-workstation/Android/Sdk`; nothing in the tree was edited.

## Master suite

```
cd android
./gradlew :core:hermes-transport:test :app:testDebugUnitTest :app:lintDebug --no-daemon
```

`BUILD SUCCESSFUL in 3m 34s` (43 tasks: 22 executed, 13 from cache, 8 up-to-date). Counts read from `build/test-results/**/TEST-*.xml`, not from the Gradle summary:

| Module / task | Classes | Tests | Failures | Errors | Skipped |
|---|---|---|---|---|---|
| `:core:hermes-transport:test` | 15 | 94 | 0 | 0 | 0 |
| `:app:testDebugUnitTest` | 171 | 1147 | 0 | 0 | 0 |
| `:app:lintDebug` | — | — | 0 errors | — | 747 warnings, 1 hint |

The transport task resolved `FROM-CACHE` in the combined run, so it was re-executed alone (`--rerun-tasks --no-daemon`, `BUILD SUCCESSFUL in 48s`, 4/4 tasks executed); same 94 tests, 0 failures. Lint XML holds 748 issues: 747 warnings (TypographyEllipsis 495, UnusedQuantity 192, UseKtx 20, GradleDependency 13, NewerVersionAvailable 8, UnusedAttribute 4) and 1 hint — none are errors, so `lintDebug` passes.

## PR branches (read-only; no branch modified)

### #108 `fix/97-replay-flake` @ `1b198222` — the #97 flake

```
cd android
./gradlew :app:testDebugUnitTest --tests 'com.uzairansar.hermex.ui.chat.ChatReplayStreamDedupTest' --rerun-tasks --no-daemon   # ×3
```

| Run | Gradle | Tests | Failures | Errors | Suite time |
|---|---|---|---|---|---|
| 1 | `BUILD SUCCESSFUL in 1m 35s` | 5 | 0 | 0 | 1.309 s |
| 2 | `BUILD SUCCESSFUL in 1m 31s` | 5 | 0 | 0 | 1.196 s |
| 3 | `BUILD SUCCESSFUL in 1m 43s` | 5 | 0 | 0 | 1.307 s |

3/3 green, `--rerun-tasks` on every run so nothing came from cache. No flake reproduced in three consecutive runs on this host.

### #115 `sprint/f7-111-relay-contract` @ `2e1a3706`

```
python3 -m unittest discover -s relay
```

`Ran 27 tests in 14.931s` — `OK` (exit 0).

### #118 `sprint/f7-110-fcm-intake` @ `a37c8851`

```
cd android
./gradlew :app:testDebugUnitTest --tests '*RelayPushIntake*' --no-daemon
```

First invocation reported `:app:testDebugUnitTest FROM-CACHE`, so it was repeated with `--rerun-tasks`: `BUILD SUCCESSFUL in 1m 31s`, 31/31 tasks executed. `RelayPushIntakeTest` — **17 tests, 0 failures, 0 errors, 0 skipped**, 0.147 s.

## CI evidence (run ids, not colours)

| PR | Android CI | PR CI run | `Build and Test` (macos-26) | `CI Gate` |
|---|---|---|---|---|
| #108 | 46834565176 success | 46834564898 failure | job 143347583839 — cancelled 09:12:50Z → 09:27:50Z, **0 steps** | failure (inherits cancellation) |
| #115 | no run — path filter (`android/**` only; diff is `relay/` + docs) | 46841495859 failure | job 143347531608 — cancelled 09:12:44Z → 09:27:45Z, **0 steps** | failure |
| #118 | 46842219934 success | 46842220374 (incomplete) | job 143359220386 — queued since 09:33:03Z, **0 steps** | not run yet |

Both cancellations land exactly 15 minutes after the job is assigned a start time, with `steps: []` — GitHub's hosted `macos-26` runners never booted, so no checkout, no `xcodebuild`, no test failure. The "CI Gate" red is the aggregate reacting to that cancellation. `Detect changed paths` classified all three PRs as code-changing (`run_ios=true`) and succeeded in ~6 s each. #118's macOS job is still queued as of 09:48Z; it will likely hit the same 15-minute ceiling.

Note: Android CI is the merge gate for this port and it is green on #108 and #118. It legitimately did not run on #115 because no `android/**` path changed — its relay work is covered by the local unittest run above, not by CI.

## What is not proven

Everything here is JVM-host and local-process only: **no device or emulator instrumentation, no relay round-trip against a real host, no FCM delivery**. The PR CI macOS XCTest suite never executed on any of the three PRs, so the iOS side of these branches is unverified too.
