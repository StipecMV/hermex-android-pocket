# Team runbook — one cron tick

Short prompt, versioned procedure. The cron job says only: *read this file and run a tick*.
Everything below is what the PM (the cron agent) executes.

## 0. Preconditions

- **Remediation plan (READ FIRST):** `docs/team/AGENT-REMEDIATION-PLAN.md` defines the mandatory P0/P1 queue (fixing agent-introduced defects and wiring dead-code seams before new features) and the iron rules (no seam-only PRs without production callers; 1 slice per PR on epics `#160–#163`).
- Repo: `/home/hp-z6-workstation/workspace/hermex-android-pocket` (branch `master`, remote `origin`).
- Build: `JAVA_HOME=/usr/lib/jvm/java-17-openjdk ANDROID_HOME=/home/hp-z6-workstation/Android/Sdk ./gradlew …` inside `android/`.
- iOS reference: `.codex-tmp/ios-2.2` and `/tmp/ios-2.2` (checkout of `v2.2.0`). The user approved re-vendoring `HermesMobile/` to `v2.2.0` (tracked in `#181`).
- Board: GitHub Issues + `docs/team/BOARD.md` (regenerate with `python3 scripts/team_board.py`).
- Hard limits: **at most 10 subagents per tick**; a subagent cannot delegate, ask questions, or merge.

## 1. Tick budget

One tick = one wave. Do not try to finish a phase in a tick.

| wave | agents | who |
|---|---|---|
| 1 | 5 | dev-transport, dev-chat, dev-bots, dev-sessions, dev-platform |
| 1b | 3 | tester A, tester B, architect |
| 1c | 2 | SM (board hygiene), PO (acceptance criteria for the next 5 issues) |

Total 10 children — the ceiling. If an issue is not ready, spawn a smaller wave rather than
inventing work.

## 2. PM sequence

1. `python3 scripts/team_board.py` — refresh the snapshot.
2. Read `BOARD.md`; pick up to five `status:todo` issues, one per area, respecting dependencies
   (transport before chat; nothing in F5+ before F4's socket wiring is merged).
3. For each pick: `gh issue edit <n> --add-label status:doing --remove-label status:todo` and
   `gh issue edit <n> --add-assignee @me`.
4. Spawn wave 1 with `delegate_task` (all five in one call). Give each child the brief from
   section 3, the issue number, and its worktree path.
5. While wave 1 runs, spawn wave 1b (testers + architect) against the previous tick's merged code.
6. Collect results. For each PR: wait for CI (`gh pr checks <n> --watch`), then merge with
   `gh pr merge <n> --merge --delete-branch` **only if green**.
7. On merge: close the issue (`status:done`), update `PHASES.md`/ledger, regenerate `BOARD.md`.
8. When a block is complete: bump `versionCode`/`versionName`, run
   `gh workflow run android-named-release.yml -f tag_name=android-v<ver> …`, then verify the APK
   with `aapt2 dump badging` before reporting the version.
9. Report (Telegram, ≤15 lines): merged PRs, tests, version, blockers, next tick's picks.

## 3. Child briefs

Every brief must contain: repo path, worktree path, branch name, the issue number, the iOS file
to read, the acceptance criteria, the build command, and the rules below. A child that is not
told where to work will work in `master`.

### dev-<area>

```
You are dev-<area> on the Hermex Pocket port. Work ONLY in <worktree> on branch <branch>.
Issue: #<n> — <title> (acceptance criteria are in the issue body; read it with gh issue view <n>).
Read the iOS implementation first: /tmp/ios-2.2/<path>. Copy the behaviour, cite the commit in the
commit message ("[ios <sha> #<issue>]").
Rules:
- never touch master, never edit files outside <area> ownership (docs/team/ROLES.md)
- add at least one unit test that fails without your change
- run: cd android && ./gradlew :core:hermes-transport:test :app:testDebugUnitTest --no-daemon
- commit, push branch, open a PR with `gh pr create --fill --base master`, mark the issue status:review
- if blocked: comment "BLOCKED: …" on the issue, return "BLOCKED: …" as your first line, stop
Report: branch, commit hash, test counts, PR number, or BLOCKED.
```

### tester A

```
You are tester A. Add or fix tests for the code merged since the last tick (git log --since="60 min ago").
Do not change production code. One branch, one PR, same build command. Report test counts.
```

### tester B

```
You are tester B. Run the parity gates on master: python3 ci/endpoint_parity.py,
python3 ci/generate_android_localization_catalog.py --check, python3 ci/migrate_android_compose_literals.py --check.
Then verify the newest release APK with aapt2 dump badging (versionCode/versionName must match the tag).
Commands, expected green lines and the PR checklist: docs/team/PARITY.md.
Report pass/fail per gate with the exact failing line.
```

### architect

```
You are the architect. Read one merged PR (PM names it) and decide whether the boundary between
:core:hermes-transport and the chat layer is still honest. Write ONE ADR into
docs/porting/decisions.md (decision, why, what it forbids), open a PR, and return a verdict:
APPROVE / CHANGES: <one line>. Never merge, never edit feature code.
```

### SM

```
You are the scrum master. Do not touch code. Report: issues stuck in status:doing > 60 min,
issues in status:review with failing CI, issues missing acceptance criteria, and the proposed
split of the next five issues into one increment each. Write the report as an issue comment on
the oldest affected issue and return a 10-line summary.
```

### PO

```
You are the product owner. For the next five status:todo issues write or tighten acceptance
criteria (observable outcome + test), and order them by dependency and user value. Edit the issue
bodies. Do not touch code, do not change the pinned parity target (v2.2.0).
```

## 3b. Two jobs, not one

| job | interval | does |
|---|---|---|
| **A — sprint tick** | 15 min | the wave from section 1; merges on the **local** test gate, pushes to `master`, where CI is the real gate |
| **B — phase gate** | 15 min (offset) | cheap check; when the phase block is complete it builds the RC, and on failure it repairs and re-triggers |

**CI runs automatically on `pull_request`/`push` again** (verified 2026-12-02: every PR opened this tick produced its own `Android CI` + `PR CI` run with `event=pull_request`, and `master` push runs are green). Do **not** dispatch `android-ci.yml` manually for a PR — a manual `workflow_dispatch` run is not the PR's gate. After pushing, verify the run exists with `gh run list --branch <branch> --json event,status,conclusion`; a PR with no run is not green.

Device tests are not part of that gate: the three managed-device `*DebugAndroidTest` runs live in
`android-device-tests.yml` (workflow_dispatch only, non-blocking), so a red device run never blocks a
merge — dispatch it only when a change touches device-only behaviour.

Why the split: a PR's CI takes 10–14 min, longer than a 15-min tick. The sprint therefore gates
on local tests (`:core:hermes-transport:test` + `:app:testDebugUnitTest`, ~3–4 min) first, but CI
is not a weaker gate on that module: the `Android CI` workflow's `Test, lint, and build` step runs
both `:core:hermes-transport:test` and `:app:testDebugUnitTest` (then lint and the debug APK), and
the `Android Named Release` workflow runs `:core:hermes-transport:test` alongside
`:app:testDebugUnitTest`, release lint and the signed APK/AAB build. A red `master` is the next
tick's first priority.

### The release gate (job B)

1. Read `PHASES.md` and release **every phase that is `done` but not yet in a release tag** — one
   release can cover several phases at once (1.1.16 covers F4, F5 and F6). Do nothing and report
   `waiting: <reason>` only when there is no unreleased `done` phase, `master` CI is red, the
   version already has a tag, or an issue labelled `priority:release-fix` is open.

   A phase row left at `in progress` never blocks a release either — only a `done` row that
   has no `released <tag>` marker asks for one. Keep the table honest anyway: a stale
   `in progress` row (F2 sat like that while its work had shipped in 1.1.4–1.1.9) makes every
   report look wrong even when the gate is behaving.

   **Open pull requests from later phases never block a release.** They used to: the gate demanded
   zero open PRs, which is never true while the next phase keeps opening them, so F4, F5 and F6
   reached `done` with no candidate cut for 143 commits. Released phases are marked
   `done — released <tag>` in `PHASES.md`, which is what tells the gate the work is out.
2. If the block is complete and `master` CI is green: bump `versionCode`/`versionName`, commit,
   push, `gh workflow run android-named-release.yml -f tag_name=android-v<ver> …`, wait for the
   run, then verify with `aapt2 dump badging` (versionCode + versionName must match the tag).
3. **On success**: mark the phase done in `PHASES.md`, close its milestone issues, seed the next
   phase's five issues from the ledger, report the released tag.
4. **On failure**: do not retry blindly. Read the failing step, open an issue
   `status:todo area:<area> priority:release-fix` containing the exact error, spawn up to two
   fix children in their own branches, merge their PRs when local tests pass, then re-dispatch the
   release run in the same tick. At most **two** repair rounds per tick; a third failure stops and
   reports `BLOCKED: release …` with the log excerpt.
5. Never report a version that `aapt2` did not confirm, and never mark a phase done on a red release.

## 4. Merge order

1. `area:arch` (docs only, no risk), 2. `area:transport`, 3. `area:chat`, 4. `area:bots`,
5. `area:sessions`, 6. `area:platform`, 7. `area:tests`.

A PR that conflicts with an already-merged one goes back to its author as `BLOCKED: rebase on master`.

## 4b. The road to 2.2.0 — the gate never stops early

The port is done only when **`2.2.0` is released and verified**. Every phase release is a
checkpoint, not the end. The gate drives the roadmap:

| phase | area labels for its issues | after a green release |
|---|---|---|
| F4 chat | `area:chat` | seed F5 |
| F5 bots | `area:bots` | seed F6 |
| F6 sessions/settings/workspace/kanban | `area:sessions` | seed F7 |
| F7 push | `area:platform` | seed F8 |
| F8 Android adaptations | `area:platform` | seed F9 |
| F9 hardening | `area:arch`, `area:tests` | release **2.2.0** as a full (non-prerelease) release, then `PORT COMPLETE` |

Seeding a phase means creating its first five issues from `docs/porting/upstream-ledger.tsv`
for that area, each with acceptance criteria, labels `status:todo` + `area:*` + `role:dev` +
`phase:F<n>`, and **assigned to that phase's milestone** (`F5 · bots`, `F6 · sessions…`, …).
The milestone is how a human sees the plan; an issue without one is invisible in the
Issues view and looks like an empty backlog.

Guard rails:

- never seed the next phase while the current one still has open issues,
- never release twice for the same version (check `gh release list` first),
- if a phase's release fails twice, stop at `BLOCKED:` rather than rolling forward,
- when F9's `2.2.0` is verified: report `PORT COMPLETE`, pause job A and job B, and say so in
  the report — that is the only legitimate stop.

## 5. What the PM must never do

- merge a red PR "because the code looked fine",
- mark a ledger row `done` without a merged commit,
- let a child push to `master`,
- report a version that `aapt2` did not confirm,
- spawn more than 10 children, or a child that is asked to spawn its own team.
