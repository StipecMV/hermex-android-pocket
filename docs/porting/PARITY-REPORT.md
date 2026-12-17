# Parity report — F0–F9 against the pinned `v2.2.0` tag

> Historical snapshot: F0–F9 closed against `v2.2.0`. The parity target is now `v2.5.0` (slice #496); the open port wave is tracked in epic #495 (slices #496–#507).

**Snapshot, not a release statement.** Data as of **2026-12-02**, read from
`docs/porting/upstream-ledger.tsv` at `master` = `89c4dc9`, while **F8 and F9 are still open**.
The numbers below are recomputed from the ledger by `scripts/parity_report.py`; nothing here is
carried over from a previous run.

- **Parity target:** [`UPSTREAM_PARITY_TAG`](../../UPSTREAM_PARITY_TAG) → `v2.2.0` (iOS `uzairansaruzi/hermex`)
- **Port:** this repo, Kotlin/Compose (`android/`)
- **Ledger window:** 2026-08-24 → 2026-11-17 (iOS last fork release 1.1.3 → v2.2.0), 649 rows
- **Scope of a "closed" row:** `done`, `already-present` or `skip-platform`. `port-topic`,
  `port-1to1`, `todo` and `blocked-transport` are **open**.

## What this document is not

It is not a parity claim. At this snapshot the port has **not** reached v2.2.0: the two large
queues (`port-topic` and `port-1to1`) are accepted-but-unstarted work, and the largest areas
(`chat`, `hermes`, `bots`) are the least finished. Read the per-area table before quoting any
total.

## Counts

<!-- parity:begin -->
Ledger rows: **649**. Closed (done + already-present + skip-platform): **68** (10%). Still open: **581** (90%).

| Status | Rows | Share | Meaning |
|---|---|---|---|
| `done` | 31 | 5% | ported; the port commit is linked in the PR/issue, the row keeps the iOS sha |
| `already-present` | 5 | 1% | Android already implements the behaviour; evidence in `decisions.md` |
| `skip-platform` | 32 | 5% | Apple-only surface; a reason is required (see the table below) |
| `blocked-transport` | 6 | 1% | needs the Hermes-host transport (`/api/ws`); not portable on the webui/SSE path |
| `todo` | 128 | 20% | not triaged yet |
| `port-topic` | 257 | 40% | accepted for porting as a `feat` topic; not started |
| `port-1to1` | 190 | 29% | accepted for a one-by-one `fix`/`perf` port; not started |

`port-topic` and `port-1to1` are **not** parity: they are the two open work queues (the F1 triage buckets them as `todo` in `buckets.md`). Only `done`, `already-present` and `skip-platform` count as closed.

### Per area

| Area | Rows | done | already-present | skip-platform | blocked-transport | todo | port-topic | port-1to1 | closed |
|---|---|---|---|---|---|---|---|---|---|
| `chat` | 158 | 15 | 5 | 4 | 4 | 9 | 53 | 68 | 15% |
| `hermes` | 112 | 1 | 0 | 2 | 0 | 9 | 74 | 26 | 3% |
| `bots` | 103 | 3 | 0 | 1 | 0 | 10 | 57 | 32 | 4% |
| *(none)* | 30 | 0 | 0 | 0 | 0 | 30 | 0 | 0 | 0% |
| `sessions` | 24 | 1 | 0 | 2 | 0 | 0 | 11 | 10 | 12% |
| `settings` | 22 | 3 | 0 | 0 | 0 | 1 | 16 | 2 | 14% |
| `push` | 21 | 2 | 0 | 0 | 0 | 2 | 10 | 7 | 10% |
| `release` | 16 | 0 | 0 | 2 | 0 | 14 | 0 | 0 | 12% |
| `workspace` | 13 | 0 | 0 | 0 | 0 | 0 | 10 | 3 | 0% |
| `live-activity` | 12 | 0 | 0 | 12 | 0 | 0 | 0 | 0 | 100% |
| `scripts` | 12 | 0 | 0 | 1 | 0 | 8 | 0 | 3 | 8% |
| `agents` | 9 | 0 | 0 | 0 | 0 | 9 | 0 | 0 | 0% |
| `kanban` | 9 | 1 | 0 | 0 | 0 | 1 | 1 | 6 | 11% |
| `ci` | 7 | 0 | 0 | 0 | 0 | 7 | 0 | 0 | 0% |
| `networking` | 6 | 3 | 0 | 2 | 1 | 0 | 0 | 0 | 83% |
| `tasks` | 6 | 0 | 0 | 0 | 0 | 1 | 4 | 1 | 0% |
| `changelog` | 5 | 0 | 0 | 0 | 0 | 5 | 0 | 0 | 0% |
| `onboarding` | 5 | 0 | 0 | 0 | 0 | 0 | 2 | 3 | 0% |
| `readme` | 5 | 0 | 0 | 0 | 0 | 5 | 0 | 0 | 0% |
| `voice` | 5 | 0 | 0 | 0 | 0 | 0 | 0 | 5 | 0% |
| `app` | 4 | 0 | 0 | 1 | 0 | 0 | 2 | 1 | 25% |
| `i18n` | 4 | 1 | 0 | 0 | 0 | 0 | 1 | 2 | 25% |
| `test` | 4 | 0 | 0 | 0 | 0 | 4 | 0 | 0 | 0% |
| `ui` | 4 | 0 | 0 | 0 | 0 | 1 | 0 | 3 | 0% |
| `appearance` | 3 | 0 | 0 | 0 | 0 | 0 | 3 | 0 | 0% |
| `dev` | 3 | 0 | 0 | 2 | 0 | 1 | 0 | 0 | 67% |
| `home` | 3 | 0 | 0 | 2 | 0 | 0 | 0 | 1 | 67% |
| `tests` | 3 | 0 | 0 | 0 | 0 | 0 | 0 | 3 | 0% |
| `audit` | 2 | 0 | 0 | 0 | 0 | 2 | 0 | 0 | 0% |
| `cache` | 2 | 0 | 0 | 0 | 0 | 0 | 0 | 2 | 0% |
| `composer` | 2 | 0 | 0 | 0 | 0 | 0 | 1 | 1 | 0% |
| `deps` | 2 | 0 | 0 | 0 | 0 | 2 | 0 | 0 | 0% |
| `insights` | 2 | 0 | 0 | 0 | 0 | 0 | 1 | 1 | 0% |
| `intents` | 2 | 0 | 0 | 0 | 0 | 0 | 1 | 1 | 0% |
| `models` | 2 | 0 | 0 | 0 | 0 | 0 | 1 | 1 | 0% |
| `notifications` | 2 | 0 | 0 | 0 | 0 | 0 | 2 | 0 | 0% |
| `privacy` | 2 | 0 | 0 | 0 | 0 | 0 | 0 | 2 | 0% |
| `screen` | 2 | 0 | 0 | 0 | 0 | 1 | 0 | 1 | 0% |
| `share` | 2 | 0 | 0 | 0 | 0 | 0 | 0 | 2 | 0% |
| `triage` | 2 | 0 | 0 | 0 | 0 | 2 | 0 | 0 | 0% |
| `usage` | 2 | 0 | 0 | 0 | 0 | 0 | 2 | 0 | 0% |
| `auth` | 1 | 0 | 0 | 0 | 1 | 0 | 0 | 0 | 0% |
| `contributing` | 1 | 0 | 0 | 0 | 0 | 1 | 0 | 0 | 0% |
| `docs` | 1 | 0 | 0 | 0 | 0 | 1 | 0 | 0 | 0% |
| `files` | 1 | 0 | 0 | 0 | 0 | 0 | 1 | 0 | 0% |
| `git` | 1 | 0 | 0 | 0 | 0 | 0 | 1 | 0 | 0% |
| `ipad` | 1 | 0 | 0 | 1 | 0 | 0 | 0 | 0 | 100% |
| `model-picker` | 1 | 0 | 0 | 0 | 0 | 0 | 0 | 1 | 0% |
| `picker` | 1 | 0 | 0 | 0 | 0 | 0 | 0 | 1 | 0% |
| `security` | 1 | 0 | 0 | 0 | 0 | 0 | 1 | 0 | 0% |
| `session` | 1 | 0 | 0 | 0 | 0 | 0 | 1 | 0 | 0% |
| `sessionlist` | 1 | 0 | 0 | 0 | 0 | 0 | 0 | 1 | 0% |
| `signing` | 1 | 0 | 0 | 0 | 0 | 1 | 0 | 0 | 0% |
| `streaming` | 1 | 1 | 0 | 0 | 0 | 0 | 0 | 0 | 100% |
| `upstream` | 1 | 0 | 0 | 0 | 0 | 1 | 0 | 0 | 0% |
| `widgets` | 1 | 0 | 0 | 0 | 0 | 0 | 1 | 0 | 0% |
| **Total** | **649** | **31** | **5** | **32** | **6** | **128** | **257** | **190** | **10%** |

### skip-platform rows (32 rows, 4 with a recorded reason)

| iOS sha | Area | Date | Upstream commit | Reason |
|---|---|---|---|---|
| `661a9b6c` | `app` | 2026-11-03 | feat(app): optimize Hermex for iPhone Duo (#1559) | reason not recorded — see row `661a9b6c` |
| `0a9e8c0d` | `bots` | 2026-09-18 | test(bots): fix presentation assertions on iPhone 17e iOS 27 (#567) | reason not recorded — see row `0a9e8c0d` |
| `20d2e104` | `chat` | 2026-09-27 | fix(chat): keep a blurred composer blurred when UIKit restores focus mid-pop (#832) | reason not recorded — see row `20d2e104` |
| `62aee355` | `chat` | 2026-11-16 | fix(chat): drop the empty trailing button when a chat has no actions (#1718) | the empty trailing button is a SwiftUI `ToolbarItem` artefact; Compose composes actions conditionally, so there is no blank cluster to remove. |
| `6c96d1dd` | `chat` | 2026-11-15 | fix(chat): keep a reply visible when a delegation delivery follows it (#1708) | Android has no transcript fold layer and no `delegation_completion` handling — every message is its own row, so the folding bug (#1706) cannot occur. |
| `b15b4eb4` | `chat` | 2026-11-08 | fix(chat): close the gap above the header on the folded iPhone Duo (#1621) | reason not recorded — see row `b15b4eb4` |
| `356caa24` | `dev` | 2026-09-18 | chore(dev): sign simulators in from the macOS Keychain (#574) | reason not recorded — see row `356caa24` |
| `ff3f9ba7` | `dev` | 2026-11-12 | chore(dev): make the iPhone 17e the main checkout's simulator (#1663) | reason not recorded — see row `ff3f9ba7` |
| `62ff9026` | `hermes` | 2026-10-21 | feat(hermes): show the Hermes home as a sidebar and chat on iPad (#1316) | reason not recorded — see row `62ff9026` |
| `6b81b511` | `hermes` | 2026-11-02 | fix(hermes): remove the gray bar from the iPad sidebar (#1545) | reason not recorded — see row `6b81b511` |
| `8dd1e4f5` | `home` | 2026-11-06 | fix(home): move the unfolded iPhone Duo's controls into its rail (#1599) | reason not recorded — see row `8dd1e4f5` |
| `ec066d97` | `home` | 2026-11-06 | fix(home): put the home's switch, search, and avatar in the iPhone Duo rail (#1597) | reason not recorded — see row `ec066d97` |
| `982b2682` | `ipad` | 2026-09-24 | perf(ipad): keep the sidebar's identity when the selection changes (#732) | reason not recorded — see row `982b2682` |
| `0eaf060a` | `live-activity` | 2026-10-29 | fix(live-activity): declare frequent updates for push-driven Live Activities (#1434) | reason not recorded — see row `0eaf060a` |
| `13fb0487` | `live-activity` | 2026-10-31 | fix(live-activity): quiet working states and remove invented progress (#1478) | reason not recorded — see row `13fb0487` |
| `306e8d7b` | `live-activity` | 2026-09-23 | feat(live-activity): show tool count and freshness instead of filler on webui activities (#645) | reason not recorded — see row `306e8d7b` |
| `34f8b627` | `live-activity` | 2026-09-23 | fix(live-activity): hide "Updated" when it would repeat the elapsed timer (#648) | reason not recorded — see row `34f8b627` |
| `3f903233` | `live-activity` | 2026-09-24 | perf(live-activity): coalesce repeated Thinking updates and bound excerpt work (#719) | reason not recorded — see row `3f903233` |
| `469a1dfc` | `live-activity` | 2026-10-31 | feat(live-activity): add a small Watch and CarPlay layout (#1482) | reason not recorded — see row `469a1dfc` |
| `59ad42a1` | `live-activity` | 2026-09-23 | feat(live-activity): hand webui runs off to the push relay (#642) | reason not recorded — see row `59ad42a1` |
| `76780110` | `live-activity` | 2026-10-03 | fix(live-activity): preserve waiting status in stale Bot Live Activities (#842) | reason not recorded — see row `76780110` |
| `8f3e7d7c` | `live-activity` | 2026-09-23 | fix(live-activity): keep a bot activity live while its relay handoff registers (#637) | reason not recorded — see row `8f3e7d7c` |
| `9e55d706` | `live-activity` | 2026-10-02 | fix(live-activity): open a tapped activity's session on its owning server (#982) | reason not recorded — see row `9e55d706` |
| `dcaf64eb` | `live-activity` | 2026-10-31 | fix(live-activity): adapt colors to the host and system material (#1480) | reason not recorded — see row `dcaf64eb` |
| `e5f7811e` | `live-activity` | 2026-10-02 | feat(live-activity): remove a finished Live Activity when tapped (#983) | reason not recorded — see row `e5f7811e` |
| `b1d2edfa` | `networking` | 2026-09-24 | perf(networking): share URLSessions across APIClient instances (#731) | OkHttpClient is already shared (`client.newBuilder()` in both clients) |
| `b5900d19` | `networking` | 2026-10-14 | fix(networking): report a dropped SSE connection to the stream's consumer (#1206) | fix targets LDSwiftEventSource swallowing `onError`. OkHttp delivers `IOException` already, and a clean EOF is classified by `ChatStreamRecoveryPolicy` — two existing tests assert that contract |
| `a08b9da1` | `release` | 2026-09-23 | chore(release): test and ship the same TestFlight build (#640) | reason not recorded — see row `a08b9da1` |
| `b26d7c56` | `release` | 2026-10-18 | chore(release): automate App Store Connect workflows (#1306) | reason not recorded — see row `b26d7c56` |
| `90be176f` | `scripts` | 2026-09-23 | chore(scripts): push to branch testflight in one command (#641) | reason not recorded — see row `90be176f` |
| `a1db996e` | `sessions` | 2026-10-29 | fix(sessions): restore iPad keyboard commands on the Hermes home (#1431) | reason not recorded — see row `a1db996e` |
| `e9b91fce` | `sessions` | 2026-09-29 | feat(sessions): multi-word search, live "2m ago" labels, and iPad chat shortcuts (#921) | reason not recorded — see row `e9b91fce` |

28 of these rows have **no** decision recorded in `docs/porting/decisions.md`. They stay `skip-platform` in the ledger, but their rationale is not evidence — treat them as a documentation gap, not as reviewed parity, until each one gets a row in `decisions.md`.
<!-- parity:end -->

## Phase state (F0–F9)

Verbatim from [`PHASES.md`](../../PHASES.md) at this snapshot:

| Phase | Name | Status | Note |
|---|---|---|---|
| F0 | Bootstrap | **done** (2026-11-30) | fork, toolchain, green build, release plumbing, ledger seed; signed prerelease `android-v1.1.3.1` (535 unit + 71 device tests) |
| F1 | Triage | **done** (2026-11-30) | 649 rows into 5 buckets (`docs/porting/buckets.md`), acceptance criteria, per-row decisions log |
| F2 | WebUI layer: fixes + polish | in progress (B2) | B1 closed (10 rows: 4 ported, 2 skip-platform, 2 blocked-transport, 2 deferred); B2 (chat, 97 rows) 16 triaged |
| F3 | Transport `/api/ws` | **done** (2026-12-01) | JSON-RPC frames, `HermesCalls`, `gateway.ready`, typed events, heartbeat, replay window, ticket upgrade, capabilities announcement, network probe; 74 unit tests |
| F4 | Chat on Hermes host | **done** (2026-12-02) | socket wired into the chat repository, stream fixes, replay dedupe, approvals/clarify, attachments, optimistic rows, recovery, `ConnectivityManager` probe |
| F5 | Bots | **done** (2026-12-02) | Bot Screen, avatars, takeover, approvals/questions, tools/reasoning/progress, Desktop avatars, tested-agent pin |
| F6 | Sessions / settings / workspace / kanban | **done** (2026-12-02) | CRUD + state surfaces, browsed Board per server, one shared model picker |
| F7 | Push | in progress | client groundwork + host contract + relay docs + device registration + connection-screen enablement (#51, PR #100). **Nothing delivers a push yet**: no FCM intake, no relay that accepts Android |
| F8 | Platform adaptations | in progress | #52 UI-copy CI gate merged (PR #99, baseline 44 literals); #53 320-string migration next; #55 blocked (Move-to-Hermes report surface not ported) |
| F9 | Hardening & release | planned | signing, docs, parity report (this file), F-Droid/Play |

Note the asymmetry: F3–F6 being "done" means *their scope* is done — the socket, the host chat, the
bots screens, the CRUD surfaces. It does **not** mean the ledger rows in `hermes`, `bots` or
`sessions` are closed; those areas still carry large open queues (see the per-area table).

## Release chain so far

The Android release chain lives in GitHub Releases, not in [`CHANGELOG.md`](../../CHANGELOG.md) —
that file is the vendored upstream iOS changelog (`1.5.0` / `2.2.0` sections). Every Android
release so far is a **signed prerelease**, all from the F2–F7 port waves:

| Tag | Title | Date (UTC) |
|---|---|---|
| `android-v1.1.3.1` | fork rebuild (F0) | 2026-11-30 20:32 |
| `android-v1.1.4` | port batch 1: transport + security | 2026-11-30 22:20 |
| `android-v1.1.5` | port batch 2: sign-in redirect guard | 2026-11-30 22:46 |
| `android-v1.1.6` | chat media parsing | 2026-11-30 23:05 |
| `android-v1.1.7` | stale-runtime 409 | 2026-11-30 23:20 |
| `android-v1.1.8` | attachment-only send | 2026-11-30 23:38 |
| `android-v1.1.9` | dismissable composer error | 2026-12-01 11:24 |
| `android-v1.1.10` | reasoning session scope | 2026-12-01 11:41 |
| `android-v1.1.11` | currency vs inline math | 2026-12-01 12:01 |
| `android-v1.1.12` | refused steer keeps the run | 2026-12-01 12:17 |
| `android-v1.1.13` | file-only mid-run queue | 2026-12-01 12:37 |
| `android-v1.1.14` | offline composer | 2026-12-01 12:51 |
| `android-v1.1.15` | F3 transport complete | 2026-12-01 22:42 |

F4–F7 merged after `android-v1.1.15` (PRs #83, #85, #86, #90, #91, #93, #98, #99, #100) with **no
release cut yet**. The first post-F7 release will be the first build that contains the host-chat,
bots, sessions and push groundwork; it is not in this chain, which is itself a known gap.

## Known gaps to v2.2.0

Generated from the ledger's open statuses plus the open issues on the repo (9 open at this
snapshot). Ordered by size.

1. **`chat` — 134 open rows** (68 `port-1to1`, 53 `port-topic`, 9 `todo`, 4 `blocked-transport`;
   24 closed). B2's own triage (`docs/porting/b2-triage.tsv`) still has 48 `logic-or-ui` and
   21 `ui-only` rows unstarted. This is the single largest parity gap and the one that matters
   most for "feels like the iOS app".
2. **`hermes` — 109 open rows** (74 `port-topic`, 26 `port-1to1`, 9 `todo`). The Hermes-host
   surfaces (home, sidebar, host settings) are accepted topics, not started; `hermes` is 1/112
   closed.
3. **`bots` — 99 open rows** (57 `port-topic`, 32 `port-1to1`, 10 `todo`). The bot *screens* are
   done (F5), the bot *topics* upstream shipped after 2.0 are not.
4. **`release` / `changelog` / `readme` — 24 open `todo` rows.** Release automation and store
   metadata are F9 work; the 13 prereleases above came from the named-release workflow, dispatched
   by hand.
5. **`blocked-transport` — 6 rows**, all waiting on behaviour that only exists on the Hermes-host
   path (`/rollback` routing, host theme requests, `/workspace` + `/interrupt`, Desktop photo
   rendering, the "check hermes-webui" copy, the dashboard-replacement prompt). Four are `chat`,
   one `networking`, one `auth`; they are not portable while webui servers stay supported.
6. **Unknown push delivery.** F7's client half is merged but nothing delivers a push: no FCM
   intake, no relay that accepts Android. The relay contract is documented
   (`docs/porting/push-relay.md`) and unproven.
7. **F8 platform adaptations.** 320 UI strings still unmigrated (#53); the missing-folder report
   line (#55) is blocked on the Move-to-Hermes surface; widgets, foreground service, share intent
   and Wear are unstarted. `live-activity` (12 rows) is Apple-only and skipped, but the Android
   equivalents (foreground service, widgets) do not exist yet.
8. **28 `skip-platform` rows have no recorded reason.** The decision is in the ledger, the
   rationale is not in `docs/porting/decisions.md`. Until each gets a row there, the skip is a
   claim without evidence.
9. **Open issue #97** — `ChatReplayStreamDedupTest` is flaky on `master` (replayed token tail
   re-appended). A flaky test in the replay path that F3/F4 depend on is a release risk.

Open issues at this snapshot: #97 (flaky replay test), #64 (deviations table), #63 (crash-free
smoke on a real device), #62 (2.2.0 release checklist + store metadata), #61 (this report),
#56, #55, #54, #53 (F8 items).

## Doc drift found while writing this

Recorded here rather than fixed, because F9 owns both files:

- `PORTING.md` line 9 still prints the F1-era tally (`port-1to1` 231 · `port-topic` 260 ·
  `skip-platform` 28 · `todo` 130). The ledger has moved: `port-1to1` 190 · `port-topic` 257 ·
  `skip-platform` 32 · `todo` 128 · `done` 31 · `already-present` 5 · `blocked-transport` 6.
- `PORTING.md`'s status table documents `done` as "Android commit sha recorded in the ledger's
  `android_sha` column"; the ledger has **no** `android_sha` column (6 columns: `sha date kind
  area status message`). The port commit for a `done` row is only recoverable from git log.
- `PORTING.md`'s status table does not list `blocked-transport`, which 6 rows use.
- 30 of the 128 `todo` rows carry `-` as their area (upstream commits with no file-group prefix).
  They are counted in the totals but invisible in the per-area table; the report prints them as
  *(none)* so the totals still add up.

## How to regenerate

The block between `<!-- parity:begin -->` and `<!-- parity:end -->` is generated; the prose around
it is curated and must be re-read by hand on each refresh (phase table, release chain, gaps).

```bash
# recompute the counts from the ledger and rewrite the block
python3 scripts/parity_report.py --write

# fail if the committed block no longer matches the ledger (release gate)
python3 scripts/parity_report.py --check

# print the block without touching the file
python3 scripts/parity_report.py
```

The script validates the ledger header (`sha date kind area status message`), refuses unknown
statuses, and pulls `skip-platform` rationales out of `docs/porting/decisions.md` (rows of the
shape `sha | skip-platform | reason`). A skip row with no such decision prints
`reason not recorded — see row <sha>`; it never invents one. Refresh the narrative sections
against `PHASES.md`, `gh release list --repo StipecMV/hermex-android-pocket`, and
`gh issue list --repo StipecMV/hermex-android-pocket --state open --limit 100`.

The ledger itself is regenerated upstream-first and should not be edited by hand for the report:

```bash
bash scripts/upstream_commit_ledger.sh uzairansaruzi/hermex 2026-08-24T00:00:00Z 2026-11-17T23:59:59Z \
  > docs/porting/upstream-ledger.tsv
```
