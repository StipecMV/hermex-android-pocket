# Team charter — Hermex Pocket port

Eleven roles, one board, one rule: **an agent may only claim what a later reader can verify.**

## The board

GitHub Issues in `StipecMV/hermex-android-pocket` are the only source of truth.

| label | meaning |
|---|---|
| `status:todo` | ready to be picked up; acceptance criteria are in the body |
| `status:doing` | one agent owns it right now (assigned) |
| `status:review` | code pushed on a branch, PR open, CI running |
| `status:done` | merged to `master` **and** verified (tests + parity gates) |
| `area:*` | transport / chat / bots / sessions / platform / tests / arch |
| `role:*` | which role the issue is written for |

`docs/team/BOARD.md` is a generated snapshot (`scripts/team_board.py`). It exists so an
agent that cannot reach GitHub still sees the state; the snapshot is never edited by hand.

## Roles and their only artifacts

| role | produces | never does |
|---|---|---|
| **PM** (Richtár, orchestrator) | spawns the wave, merges PRs in dependency order, bumps versions, runs releases, reports | writes feature code |
| **SM** | board hygiene report (stale `doing`, missing acceptance criteria), blocker list, the next wave's split | edits code, merges |
| **PO** | acceptance criteria per issue, priority order, scope calls within the pinned tag | edits code |
| **Architect** | one ADR per relevant decision in `docs/porting/decisions.md`, PR review verdicts | merges, edits feature code |
| **Dev 1–5** | one increment + unit tests + branch + PR | touches `master`, other areas' files |
| **Tester A** | unit/instrumented coverage for merged code, regression tests | edits production code |
| **Tester B** | parity gates (`ci/endpoint_parity.py`, `ci/generate_android_localization_catalog.py`, `ci/migrate_android_compose_literals.py`), device smoke, `aapt2` release check | edits production code |

## Tester B — parity gate checklist

Before a PR is reported GREEN, tester B runs the three gates from the repo root and pastes the exact
output lines into the PR (`docs/team/PARITY.md` has the commands, the green strings, the red
messages and the release `aapt2` check):

1. `python3 ci/endpoint_parity.py` → `Endpoint parity OK: <n> paths`
2. `python3 ci/generate_android_localization_catalog.py --check` → `Verified <n> … for 18 locales.`
3. `python3 ci/migrate_android_compose_literals.py --check` → `Verified that all catalog-backed Compose literals are localized.`
4. `gh release list -L 1` + `aapt2 dump badging` → `versionCode`/`versionName` match the tag.

A gate that was not run is `SKIPPED: <reason>`, never green. A red gate on someone else's area is a
PR comment for the PM plus `BLOCKED:` in the issue — tester B does not edit production code or `ci/**`
to make a gate pass.

## Why SM and PO cannot command devs

Subagents cannot call `delegate_task` — only the PM can spawn. SM and PO therefore work
**through artifacts** (board updates, acceptance criteria, split proposals) that the PM
turns into assignments. Anyone who claims to have "assigned a dev" is wrong by construction.

## The wave (one cron tick)

1. **PM** reads `BOARD.md` + CI, picks ≤5 `status:todo` issues, one per dev, marks `status:doing`.
2. **Wave 1 (parallel, 5 devs)**: each in its own worktree `../wt-<area>`, branch `sprint/<area>-<issue>`, commit, push, open PR, mark `status:review`.
3. **Wave 1b (parallel, 2 testers + architect)**: run against the *previous* tick's merged code, so nobody waits on the devs.
4. **PM**: CI green → merge `--no-ff` in dependency order (transport before chat), close issues as `status:done`, bump + release when a block completes, report.

## File ownership (conflict avoidance)

| path | owner |
|---|---|
| `android/core/hermes-transport/**` | dev-transport |
| `android/app/src/main/java/**/ui/chat/**` | dev-chat |
| `android/app/src/main/java/**/ui/bots/**` | dev-bots |
| `android/app/src/main/java/**/ui/sessions/**`, `ui/settings/**` | dev-sessions |
| `android/app/src/main/java/**/push/**`, `glance/**`, `share/**` | dev-platform |
| `android/app/src/test/**` (new files) | tester A |
| `ci/**` | tester B |
| `docs/porting/decisions.md` | architect |

A file that must change outside your area is a **PR comment to the PM**, not an edit.

## Definition of done (all four, no exceptions)

1. behaviour copied from the iOS source at `v2.2.0` — the commit/issue is cited in the PR,
2. at least one test that fails without the change, or a written reason why a test is impossible,
3. `:core:hermes-transport:test`, `:app:testDebugUnitTest`, `:app:lintDebug` green,
4. both parity gates pass; the issue is closed only after the merge.

## Escalation

A subagent cannot ask a question. When blocked it must:
1. write the blocker into the issue as a comment starting `BLOCKED:`,
2. return `BLOCKED:` as the first line of its report,
3. stop — no workarounds, no invented API names.

The PM decides or escalates to Miroslav. A blocker that is not in the issue does not exist.
