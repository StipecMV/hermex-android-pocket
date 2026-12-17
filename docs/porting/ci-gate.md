# PR CI gate: the inherited iOS job blocks every Android PR

**Status: proposal. No workflow has been changed.** This document records the failure, the
options and a recommendation; the classifier edit in §5 needs the maintainer's call.
Verified 2026-12-02 against master `0cd14d01`. All times UTC.

## 1. Observed behaviour

`.github/workflows/pr-ci.yml` is inherited verbatim from the iOS upstream. Its `changes` job
fails closed: anything outside a **docs-only** allowlist sets `run_ios=true`, which starts a
`macos-26` job (`Build and Test`) that builds the vendored Xcode project. Android PRs are
outside that allowlist, so **every Kotlin change starts a macOS build**.

While macOS runners were scarce, that job never acquired a runner: it is stamped as started,
runs **zero steps**, and is cancelled at almost exactly 15 minutes. `CI Gate` accepts only
`success` or `skipped`, so `cancelled` reads as a failure and the whole PR turns red.

| PR | Run | Attempt | `Build and Test` | Steps | `CI Gate` | Android gate |
|---|---|---|---|---|---|---|
| #118 `feat(push)` | [46842220374](https://github.com/StipecMV/hermex-android-pocket/actions/runs/46842220374) | 1 | 08:32:32 → 08:47:33 (15m01s), cancelled | 0 | fail | [46842219934](https://github.com/StipecMV/hermex-android-pocket/actions/runs/46842219934) **pass** 6m48s |
| #118 | same | 2 | 08:56:29 → 09:11:30 (15m01s), cancelled | 0 | fail | — |
| #118 | same | 3 | 09:12:47 → 09:27:48 (15m01s), cancelled | 0 | fail 09:27:54 | — |
| #118 | same | 4 | queued 09:33:03, still queued at 09:38 | 0 | pending | — |
| #115 `feat(relay)` | [46841495859](https://github.com/StipecMV/hermex-android-pocket/actions/runs/46841495859) | 3 | 09:12:44 → 09:27:45 (15m01s), cancelled | 0 | fail 09:27:52 | **none ran** (see §3) |
| #108 `fix(chat)` | [46834564898](https://github.com/StipecMV/hermex-android-pocket/actions/runs/46834564898) | 5 | 09:12:50 → 09:27:50 (15m00s), cancelled | 0 | fail 09:27:57 | [46834565176](https://github.com/StipecMV/hermex-android-pocket/actions/runs/46834565176) **pass** 7m29s |
| #119 `push wiring` (merged 08:56:05) | [46842625281](https://github.com/StipecMV/hermex-android-pocket/actions/runs/46842625281) | 1 | 08:35:12 → 08:42:52, **success** | 10 | pass 08:42:58 | [46842625349](https://github.com/StipecMV/hermex-android-pocket/actions/runs/46842625349) pass 7m40s |

Read together:

- `Detect changed paths` never failed — 3–7s every attempt, correctly emitting `run_ios=true`
  for these Android diffs. The classifier is doing what it was written to do; the policy is wrong.
- The 15m01s cut is not a build failure and not a timeout of the job (`timeout-minutes: 90`):
  the job never got a machine. Zero steps means no checkout ever ran.
- #119 proves the job *can* run — it built and tested in 7m40s, minutes earlier. So this
  is intermittent runner availability, not broken code and not a permanently removed label.
- #118 attempt 1 started at 08:32:32 and was still starving at 08:47 while #119 was building.
  Availability is per-job, not per-repo: retrying eventually wins, and cost is paid in 15-minute
  wall-clock slices per attempt (five for #108).

`CI Gate` is advisory, not enforced: `GET /branches/master/protection` → *Branch not protected*,
`/rulesets` → `[]`. Nothing is technically blocked from merging, but the red check is what authors
and reviewers read, and it is the reason #118/#115/#108 are being re-run instead of reviewed.

Reproduce:

```bash
gh api repos/StipecMV/hermex-android-pocket/actions/runs/46842220374/attempts/3/jobs \
  --jq '.jobs[] | {name, conclusion, started_at, completed_at, steps: (.steps|length)}'
```

## 2. Why the inherited gate is wrong for this fork

1. **The iOS tree is a read-only reference, not a build target.** `AGENTS.android.md`: "The repo
   root also contains the vendored iOS tree (`HermesMobile/`, `Config/`, `PROJECT_SPEC.md`, iOS
   `AGENTS.md`). It is the **read-only parity reference** … never edit it, never build it."
   `pr-ci.yml` builds it on every non-docs PR — the one thing the fork's own rules forbid.
2. **Android changes cannot affect it.** None of #118, #115 or #108 touches a `.swift` file,
   `HermesMobile.xcodeproj` or `Config/`. The 191 Swift sources are vendored from upstream at
   `UPSTREAM_TESTED_SHA` and the fork's rule is not to edit them; the only cross-tree coupling is
   `ci/endpoint_parity.py`, which *reads* `HermesMobile/Networking/Endpoints.swift` — and that
   script runs in the Android job, in seconds, on Ubuntu.
3. **The classifier is inverted for a fork.** Its allowlist names docs and metadata, so the
   default for every unknown path — `android/`, `ci/`, `relay/` — is "run macOS". That default was
   right upstream, where `android/` did not exist and every non-docs path really was iOS source.
4. **The failure mode is silent and misattributed.** Zero steps, no logs, "Build and Test did not
   pass". Nothing on the PR says "no runner"; the author sees a red build beside a green Android
   suite and treats the suite as unreliable.
5. **The real gate is elsewhere.** `android-ci.yml` (`Kotlin, Lint, Build And Parity`: unit tests,
   lint, `assembleDebug`, four parity checks) is the gate that means something here, and it is
   green on #118 and #108. `pr-ci.yml` degrades the signal by competing with it for the PR's
   status row.

## 3. Secondary finding: the Android workflow's path filter is narrower than the app

#115's diff is `relay/**` + one doc. `android-ci.yml` lists individual `ci/` scripts, not
`relay/**` or `core/**`, so **no Android check ran on #115 at all** — the only check on that PR was
the inherited iOS job, which is the one that goes red. `core/` does not exist on master yet; when
it does, a `core/**`-only PR will hit the same hole. Fixing §5 without this leaves relay/core PRs
with no signal at all, so the two belong in the same change or in a paired follow-up.

## 4. Options

| | Change | Pros | Cons |
|---|---|---|---|
| **(a)** | Fix the `changes` classifier: `macos-26` runs only when iOS-tree paths change (`HermesMobile/**`, `HermesMobileTests/**`, `HermesShareExtension/**`, `HermesLiveActivityWidget/**`, `*.xcodeproj/**`, `*.swift`, `*.xcstrings`, `Config/**`), with unknown paths still failing closed to iOS. Android CI stays the real gate. | ~10 lines in one step; keeps verification of the vendored tree for the rare PR that syncs it; restores one run per PR; `CI Gate` semantics unchanged (it already accepts `skipped`); works today, no runner needed for Android. | Gate-policy change — maintainer's call. Two path lists to keep current; a new iOS path not on the list silently loses macOS coverage (mitigated by the fail-closed default). Still burns ~7m40s macOS when the tree does change, which is correct but should be rare. |
| **(b)** | Delete the inherited `test` job; keep a docs-only `changes` + `CI Gate` shim (or drop `pr-ci.yml` and let `android-ci.yml` be the whole gate). | Smallest CI; immune to macOS outages by construction; matches "native Kotlin, no shared code" reality; one fewer platform to keep alive. | Zero verification that the vendored tree still compiles — including the `Endpoints.swift` contract the parity script parses. Re-adding it after an upstream sync is a rebuild, not a re-enable. Also a gate-policy change. |
| **(c)** | Keep re-running; merge nothing until runners return. | No policy change, no under-trigger risk, no argument. | Unbounded: merges are hostage to a third-party outage with no ETA. Each retry costs a 15-minute wall-clock slice plus a manual `gh run rerun` (5 already on #108), and each red X re-teaches authors to ignore the check. Acceptable as a few-hour bridge, not as a steady state. |

## 5. Recommendation: (a), with the classifier inverted

Keep `Build and Test` for iOS-tree changes only; make the fork's default "do not build iOS".
The job's steps need no edit — only the `changes` step, which currently asks "is this docs-only?"
and should ask "does this touch the iOS tree?":

```yaml
      - name: Classify changed files
        id: filter
        env:
          GH_TOKEN: ${{ github.token }}
        run: |
          set -euo pipefail
          files=$(gh api "repos/${{ github.repository }}/pulls/${{ github.event.pull_request.number }}/files" \
            --paginate --jq '.[].filename')
          echo "Changed files:"; echo "${files}"
          # The vendored iOS tree is the only thing xcodebuild can test. Not an allowlist of
          # what to skip: an allowlist of what to build, plus a fail-closed default.
          ios='^(HermesMobile/.*|HermesMobileTests/.*|HermesShareExtension/.*|HermesLiveActivityWidget/.*|HermesMobile\.xcodeproj(/.*)?|Config/.*|.*\.swift|.*\.xcstrings|.*\.pbxproj)$'
          non_ios='^(android/.*|core/.*|relay/.*|ci/.*|docs/.*|\.github/.*|LICENSE|\.gitignore|.*\.md)$'
          hits_ios=$(echo "${files}" | grep -E "${ios}" || true)
          unknown=$(echo "${files}" | grep -vE "${ios}" | grep -vE "${non_ios}" || true)
          if [[ -n "${hits_ios}" || -n "${unknown}" ]]; then
            echo "iOS-tree or unrecognised paths — running the macOS suite:"; echo "${hits_ios}"; echo "${unknown}"
            echo "run_ios=true" >> "$GITHUB_OUTPUT"
          else
            echo "Android/docs/CI-only change — skipping the macOS runner."
            echo "run_ios=false" >> "$GITHUB_OUTPUT"
          fi
```

Notes on the lists:

- `android/**`, `core/**`, `relay/**`, `ci/**`, `docs/**` are the non-iOS trees. `ci/` is safe to
  skip because `pr-ci.yml`'s `test` job only runs `xcodebuild`; it never executes the `ci/` scripts
  (`endpoint_parity.py`, the TestFlight helpers), which `android-ci.yml` covers.
- `HermesMobile/Networking/Endpoints.swift` and `HermesMobile/Resources/Localizable.xcstrings`
  match **both** lists. `ios` is evaluated first, so a change there still runs macOS — correct,
  since it is real iOS source — while `android-ci.yml` already runs on the same paths.
- The `unknown` branch preserves the inherited fail-closed instinct: a new top-level tree that
  matches neither list runs the suite rather than silently dropping coverage. Nothing becomes
  unchecked by accident; only the explicit non-iOS trees stop paying for macOS.
- `CI Gate` stays exactly as it is. It already treats `skipped` as pass, so no branch-protection
  semantics change, and no required-check rename.

The regex pair was exercised against the real diffs before being written down:

| Input | `run_ios` |
|---|---|
| #118 (`android/**` + one doc) | `false` |
| #115 (`relay/**` + one doc) | `false` |
| #108 (`android/**`) | `false` |
| this PR (`docs/**`) | `false` |
| `HermesMobile/Networking/Endpoints.swift`, `*.xcstrings`, `HermesMobile.xcodeproj/project.pbxproj` | `true` |
| unrouted path (`scripts/new_tool.py`) | `true` — fail-closed default holds |

**Caveat:** this is a **gate-policy change, and the maintainer's call, not a maintainer's
observation.** It decides that the fork will not verify the vendored tree on Android PRs — a
coverage trade the fork's own `AGENTS.android.md` ("never build it") supports, but a trade
nonetheless. It also does not fix the runner outage, add branch protection, or widen
`android-ci.yml`'s path filter (§3). If the maintainer prefers "no macOS job at all", option (b)
is the honest version of the same decision and should be taken deliberately rather than by
erosion.

Not proposed here, for the record: a scheduled (nightly) iOS build would keep compile coverage of
the vendored tree without putting it on every PR's critical path. That is a separate workflow and
a separate decision.

## 6. What stays blocked meanwhile

- **#118** `feat(push): relay push intake behind a Firebase seam [#110]` — 3 cancelled attempts,
  attempt 4 queued at 09:33; Android gate green (6m48s).
- **#115** `feat(relay): serve the Android relay contract locally [#111]` — 3 attempts; no Android
  check exists for `relay/**` at all (§3), so this PR has no green CI signal today.
- **#108** `fix(chat): draw each paced reveal slice once … [#97]` — 5 attempts; Android gate green
  (7m29s).
- **Every new code PR**, since any non-docs path sets `run_ios=true`. Docs-only PRs are unaffected —
  they take the `run_ios=false` branch and pass through `CI Gate` in seconds, which is why this
  document can land while the code PRs cannot.

The three rows above merged at 09:58Z on 2026-12-02 and shipped in android-v1.1.16/1.1.17. The
workaround ("re-run `PR CI` until a macOS runner is free") is historical: the classifier changed
in §8, so an Android/docs/CI PR no longer starts the macOS job at all.

## 7. Update — one merge taken on this evidence (tick 27)

`#131` (relay FCM HTTP v1 sender, `relay/**` + docs only) was merged as `ed858389` after the
starvation repeated a fourth time. The merge did **not** change gate policy; it recorded why the
red check was not a code verdict:

- `GET /branches/master/protection` → *Branch not protected*; `/rulesets` → `[]`. `CI Gate` is
  advisory, exactly as §1 states.
- `Build and Test` on that head: started 13:15:07Z, cancelled 13:30:08Z, **zero steps** — never
  acquired a runner. `Detect changed paths` passed.
- The diff does not enter the Gradle build (`relay/**`, `docs/**`), so the APK could not regress.
- Measured on the merged sha: `python3 -m unittest relay.test_relay` → `Ran 46 tests … OK`.

This is not a precedent for merging app-code PRs around the gate: for `android/**` the real gate
is `android-ci.yml`, and a red `CI Gate` there means reading that run, not this document. The
classifier edit in §5 has since shipped — see §8.

## 8. Update — option (a) shipped (#143, tick 29)

`#143` ("ci: run the macOS suite only for iOS-tree changes") merged as `8c0f58fb` on 2026-12-02
at 14:50Z, PR head `12611c19`, after the maintainer approved option (a). The `changes` step now
allowlists the iOS tree (`HermesMobile/**`, `HermesMobileTests/**`, `HermesShareExtension/**`,
`HermesLiveActivityWidget/**`, `HermesMobile.xcodeproj/**`, `Config/**`, `*.swift`, `*.xcstrings`,
`*.pbxproj`) and treats `android/**`, `core/**`, `relay/**`, `ci/**`, `docs/**`, `.github/**` and
`*.md` as non-iOS; any unrecognised path still fails closed into the macOS suite.

What this changes: an Android, relay, CI or docs PR no longer queues a `macos-26` job it can never
acquire, so `CI Gate` stops going red for runner starvation on those changes. What it does not
change: `master` still has no branch protection (`CI Gate` is advisory), the Android verdict is
still `Kotlin, Lint, Build And Parity` from `android-ci.yml`, and the vendored iOS tree is simply
not verified on non-iOS PRs — the coverage trade §5 names.

`pr-ci.yml` is read from a PR's **own head branch**, so branches cut before `8c0f58fb` keep the
old classifier and can still cancel themselves red; refresh them from `master` or cut new ones.

## 9. Update — no-Mac policy for the vendored tree (#416, 2026-12-14)

The maintainer has no Mac and no iOS device, so the vendored iOS tree cannot be built or tested
anywhere this fork controls. The hosted `macos-26` runners carry Xcode 26.6, which lacks the
iOS 27.1 SDK the v2.2.0 tree needs: `@Environment(\.toolbarVerticalEdge)`
(`HermesMobile/Features/Hermes/HermesHome.swift:167`) fails to compile there, identically on
`master` (tree re-vendored at v2.2.0 in `f6a55a46`). PR #325 hit exactly this; #409's classifier
only shielded Android-only PRs.

Decision (maintainer-approved constraint, recorded here per #416's acceptance criteria —
option "exclude the vendored build until the SDK lands", taken permanently for this fork):

- `pr-ci.yml`'s `changes` job still detects iOS-tree paths (`HermesMobile/**`, `*.swift`,
  `*.xcodeproj`, `*.pbxproj`, `Config/**`, plus fail-closed unknown paths), logs them, and then
  **explicitly skips** the macOS suite with the reason printed; `run_ios=false` always. `CI Gate`
  passes via its existing legitimate-skip branch. A PR touching only Swift therefore gets a
  truthful result — skipped, with the SDK reason in the log — never a misleading red.
- `*.xcstrings` alone remains Android localization data (the catalog generators read it), not an
  iOS build trigger.
- The `test` job definition stays in the workflow (dormant): if a runner with the iOS 27.1 SDK
  ever appears, flipping the classifier's output back to `true` re-enables it deliberately.
- The vendored tree's role is unchanged: read-only parity reference pinned at
  `UPSTREAM_PARITY_TAG` (`v2.5.0`). Its contract with the port is verified on Ubuntu by
  `ci/endpoint_parity.py` and the localization catalog gates in `android-ci.yml` — that is the
  real gate for every PR here.

No Android behaviour changes. The external/internal TestFlight workflows are upstream artefacts
and were not touched.

## Pre-push preflight (#407) and the localizedString key check (#394)

`python3 ci/preflight.py` runs the fast gates a PR runs, locally, before pushing: endpoint parity
and its test, the localization catalog check, the compose literal migration check, the
localizedString key check and its test, the UI copy gate and its test, then a compile smoke
(`./gradlew :app:compileDebugKotlin` in `android/`). `--skip-compile` keeps it to the script-only
checks; it stops at the first failure and prints which step. `ci/preflight_test.py` covers the
step list and the stop-at-first-failure rule. It is not the full suite — the unit tests, lint and
APK build stay in Android CI.

`ci/check_localized_string_keys.py` fails when a literal `localizedString("…")`,
`localizedStringFormat("…", …)` or `localizedPluralString("…", count)` key in
`android/app/src/main/java` does not resolve in the generated `AndroidLocalizationCatalog` — such a
key falls back to English at runtime. It runs in `android-ci.yml` next to the catalog parity step,
with `ci/check_localized_string_keys_test.py`. The keys that predate the gate are listed in
`ci/android_localized_string_keys_baseline.json` (#391 localises them);
`--update-baseline` rewrites that list.
