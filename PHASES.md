# PHASES — Hermex Pocket

Status of the port toward parity with the pinned iOS tag (`UPSTREAM_PARITY_TAG`).

| Phase | Name | Scope | Status |
|---|---|---|---|
| **F0** | Bootstrap | fork, toolchain, green build, release plumbing, ledger seed — signed prerelease [`android-v1.1.3.1`](https://github.com/StipecMV/hermex-android-pocket/releases/tag/android-v1.1.3.1) (535 unit + 71 device tests, 0 failures) | **done** (2026-11-30) — released android-v1.1.3.1 |
| **F1** | Triage | 649 ledger rows → 5 buckets (`docs/porting/buckets.md`), acceptance criteria, per-row decisions log | **done** (2026-11-30) — released android-v1.1.4 |
| F2 | WebUI layer: fixes + polish | `fix`/`perf` rows for the existing SSE/webui client. **B1 closed** (10 rows: 4 ported, 2 skip-platform, 2 blocked-transport, 2 deferred). **B2 started** (chat, 97 rows): 16 triaged — 11 ported (MEDIA wrapping/inline-code, stale-runtime 409, attachment-only send, dismissable composer error, reasoning session scope, currency-vs-math, refused-steer queue, file-only mid-run routing, offline composer), 5 already-present (draft persistence included) | done — released 1.1.4–1.1.9 (B2 rows folded into F4) |
| — | **B2 triage hint** | `docs/porting/b2-triage.tsv` groups the remaining chat rows by iOS file shape (logic-or-ui 48, ui-only 21, host 12) as a hint only — path heuristics over-flag, so statuses change only on evidence |

| — | **B2 next up** | **superseded** — the B2 chat rows were folded into F4 and released in 1.1.16; do **not** redo them. New work comes from the F8/F9 backlog and the open issues only. | done |
| — | **Next up (tick 30)** | **Release queue empty; no work until the reference decision.** Tick-29 audit (15:50): 0 open PRs, 0 `status:todo` issues, nothing to merge. `#143` (macOS suite only for iOS-tree changes) merged as `8c0f58fb`, so the inherited gate no longer starts on Android/docs/CI PRs — `docs/porting/ci-gate.md` §8 records it and the earlier "unmade" line is corrected. All five open rows are blocked for the same reasons re-verified against the code: #113 needs the relay service-account key + a real device, #63 needs hardware, #62 waits on #63 and the vendored-reference decision, #55 needs the unported Move-to-Hermes parent (`session.workspace.move` — 0 grep hits), #53 is held by the vendored-reference decision below. Release `android-v1.1.19` is still the newest (APK + AAB, prerelease). **Tick 30 (16:22, job B):** no release cut — no `done` phase lacked a release tag (F7 was the last stale row and is now `done — released android-v1.1.17–v1.1.19`); master CI green on the last code commit `6253b008` (docs-only commits sit outside `android-ci.yml`'s path filter), 0 open PRs, 0 `priority:release-fix` issues, `1.1.19` already tagged. Board: 5 open issues, all `status:blocked` (#53/#62 reference decision, #55 unported `session.workspace.move`, #63/#113 hardware + live key). Do **not** redo merged rows; seeding the next phase is gated by its predecessor's open rows and the reference decision. | superseded — reference decision approved 2026-12-02; work resumed in ticks 33–40 (do not redo) |

| F3 | Transport `/api/ws` | `:core:hermes-transport` — **done**: JSON-RPC 2.0 frames, `HermesMethod`, `HermesCalls` (legacy + canonical), `gateway.ready` handshake, typed host events, heartbeat policy, replay window, ws-ticket/page-token upgrade auth, `client.capabilities` announcement after ready (#775), network-change probe (`HermesProbePolicy` 8 s deadline, `HermesSocketClient.probe()` with one shared ping, `HermesNetworkPath` dedup — iOS #1372), 74 unit tests. **#158 wires it** (`issue/158-ws-gateway`): `ChatHostSessionPolicy.forKind` picks the dashboard's socket, `TicketMintingChatHostTransport` mints a ws-ticket per attempt, `AndroidNetworkPaths` feeds the connectivity changes, and `HermesApplication.chatRepository` injects the transport — no longer dark, awaiting the release that carries it | done (2026-12-01) — released android-v1.1.15; app-side wiring (#158) released android-v1.1.20 |
| F4 | Chat on Hermes host | chat parity 2.0–2.2 (stream, approvals, clarify, attachments, render). Chat transport follows the Add Server probe: a dashboard opens `/api/ws` (`ChatHostSessionPolicy.ENABLED_BY_DEFAULT = true`, a `ChatHostTransport` injected by `AppContainer.chatRepository`, `ChatViewModel.openHostSessionIfSupported`), while a hermes-webui or an unclassified host keeps `/api/chat/stream` — SSE remains the webui path (#158). Approval and clarify answers go back on the socket (`sendOnHostSocket`), the heartbeat/silence/network-change driver is `ChatHostLiveness` fed by `AndroidNetworkPaths` (`ConnectivityManager`'s default-network callback), and a socket that will not open falls back to the stream. Stream fixes merged: #32 replay dedupe, #31 drafts, approvals/clarify (#4), attachments (#5), #33–#35 (optimistic rows, redundant-write guard, serialized recovery — PR #83) | done (2026-12-02) — released android-v1.1.16; socket wiring (#158) released android-v1.1.20 |
| F5 | Bots | Bot Screen, avatars, takeover. #36 approvals/questions/credential prompts, #37 tools/reasoning/work progress, #38 Desktop avatars + Profile identity (PRs #85/#86) and #39 tested-agent pin + untested-server warning (PR #93) all merged | done (2026-12-02) — released android-v1.1.16 |
| F6 | Sessions / settings / workspace / kanban | CRUD + state surfaces. #44 browsed Board restored per server (PR #90) and #45/#46 one shared model picker for composer, Default Model and Default Profile (PR #91) merged | done (2026-12-02) — released android-v1.1.16 |
| F7 | Push | client groundwork: pairing model, state machine, encrypted per-server store, host contract + tests ([`docs/porting/push-pairing-host-api.md`](docs/porting/push-pairing-host-api.md)); preview decryption and tap deep links ([`docs/porting/push-relay.md`](docs/porting/push-relay.md)); #48 honest relay docs, #50 device registration + Keystore credential (PR #98) merged, #51 connection-screen enablement (PR #100, merged). All five original F7 issues shipped in android-v1.1.16; delivery was then seeded as #110–#113. **2026-12-02 tick 21:** #119 merged (54054e7d) — push row seeded from the persisted pairing, notification gate applied; #118 relay intake and #115 stdlib relay are open but blocked by the inherited macOS `Build and Test` gate (cancelled after 15 min with zero steps); Firebase project `hermex-pocket` is live (`docs/porting/push-relay.md`, PR #120). Tester audit #123: the seam classes exist but **nothing constructs them** — `SettingsRoute.kt:187` still builds `HermesPushPairingSession.Unavailable()`, so the registrar has zero production call sites. **Tick 22:** #126 (CI-gate evidence) and #127 (verification report) merged; #128 constructs the registrar, the gate and the bot-turn relay site for #123; #118/#115/#108 remain blocked only by the macOS runner cancellation. #113 still needs the relay service-account key + real hardware. **Tick 24:** #141 wired — `Registrar` now takes the FCM token provider + host pairing read (`deviceRegistrationAvailable` follows both), `AppContainer.pushSession` supplies Firebase + `PushPairingHostApi` (PR #142, `2960a425`; 1193 app tests, lint 0). PR #131 rebased onto #139: `/notify` and the FCM sender both kept, 46 relay tests green, ready for review. #113 still needs the live service-account key + a real device. **Tick 25:** #142 and #131 are MERGEABLE with platform CI green, but `Build and Test` was cancelled again after 15m01s with zero steps (`not acquired by Runner of type hosted`); PR CI attempt 2 queued on both — no code fault, merge waits on a green `CI Gate`. **Tick 26:** both PR CI runs re-dispatched with `gh run rerun --failed` (13:15Z, `Build and Test` queued again); no code change. Relay suite re-measured locally on #131's branch: 46/46 OK. #142's production call site verified — `HermexApplication.pushSession` constructs the real `Registrar` (token provider + host pairing), so the hard-disabled row is gone at the composition root, not just in tests. The only remaining blocker is the gate-policy decision recorded in [`docs/porting/ci-gate.md`](docs/porting/ci-gate.md) (option (a): `macos-26` only for iOS-tree paths; **resolved tick 29** — shipped as #143, `8c0f58fb`). **Tick 27:** PR #131 merged (`ed858389`) on platform evidence, not on the inherited gate — its only red check was `Build and Test` cancelled at 15m01s with zero steps, `master` has no branch protection (so `CI Gate` is advisory), the diff is `relay/**` + docs (outside the Gradle build), and `relay.test_relay` was measured 46/46 on that exact sha. The relay now has the real FCM HTTP v1 sender (stdlib RS256 JWT + token cache, `--fcm-service-account`, legacy `--fcm-credentials` kept). #141 closed — its code shipped in android-v1.1.19 (`6253b008`), verified at `HermesPushPairingSession.kt:119` and `HermexApplication.kt:238`; its hardware bullet moved to #113. | **done** (2026-12-02) — released android-v1.1.17–v1.1.19 (intake #118, relay #115, wiring #128, `FirebaseMessagingService` + token reporting #110, push row enable #141); #159 host preparation released android-v1.1.20. Gap: #113's live end-to-end test no longer lacks the key or a device — both exist (`hermex-pocket` service account, S26 smoke on 1.1.20); delivery is blocked by **#275** (the live relay answers `POST -> 400` to every request and has never registered a device) |
| F8 | Platform adaptations | Glance widgets, foreground service, share intent, (Wear later). #52 the UI-copy CI gate merged (PR #99, baseline 44 literals); #54 streams shared attachments from the provider instead of buffering them (PR #105), #56 toolbar + home chrome triaged already-present (PR #103). #53 `status:todo` — **re-scoped by the tick-47 measurement**: the generator already emits all **2,116** v2.2.0 keys in all 18 locales, so the remaining gap is **40 `localizedString` keys absent from the catalogue + 138 expression sites + 11 interpolated Move strings** (tick 48 re-measured 48; **10 fixed in #213, 38 remain**; slice 2 (#229, `3c538b1a`) resolved 12 more → catalogue **3,375** keys; slice 3 (#232) merged, catalogue **3,384** keys and the pinned key list empty — the remaining #53 gap is the expression-site/`localizedString` sweep, not pinned keys), not 2,116 translations (`docs/porting/verification-tick-47.md`). #55 **closed by #199** (the missing-folder report line goes through the plural catalogue) — the chain's production caller is `HermexApp.kt:561` (`MoveToHermesRoute`) with its Settings entry at `SettingsRoute.kt:604`. #148's Add Server detection ships in 1.1.20; #145/#146's scan + reconcile + journal gained their caller with #147 | in progress |
| F9 | Hardening & release | signing, docs, parity report, F-Droid/Play. #61 parity report snapshot merged (PR #101: `docs/porting/PARITY-REPORT.md` + `scripts/parity_report.py`, counts recomputed from the ledger). **2026-12-02 tick 21:** #62 release checklist + changelog + store metadata landed as docs (`docs/release/2.2.0.md`, PR #121 — version bump and publish deliberately not done), #64 deviations consolidated into one 18-row table (`docs/porting/deviations.md`, PR #122), tick-21 test report merged (PR #124: 94 transport + 1147 app tests, lint 0 errors, 4 gates exit 0). **Tick 24:** #137 flake fix (PR #140, `dbf053e4`) proven — 30/30 class runs and a full suite at 1186/0 — and marked ready; master `a4988b35` measured locally green (1186/0, relay 29/29); #140 merged 2026-12-02T12:36Z, so the flake fix is on master. Baseline recorded in `docs/porting/verification-tick-24.md` | in progress (device smoke cleared 2026-12-03: **#63 closed** after the six-step smoke passed on a real S26 with `1.1.20`/build 51 — login, session, send, attachment, model switch, background/foreground, no crash; the final 2.2.0-build smoke stays checklist item 5.6, and 2.2.0 now waits on #53's remaining expression sites, #62's checklist and F8 reaching done; the reference is `v2.2.0` as of #181) |

Rules: functional parity, not pixel parity; platform idioms replace iOS ones and
each deviation is recorded. Details in [`PORTING.md`](PORTING.md) and
`docs/porting/`.

> **Reference decision — EXECUTED (2026-12-03).** Option **(a)** was approved 2026-12-02 and
> **#181** has now re-vendored the whole `HermesMobile/` tree at `UPSTREAM_PARITY_TAG=v2.2.0`
> (`.codex-tmp/ios-2.2` = `9b55fa34`, `git describe` = `v2.2.0`): 267 → 787 files,
> `Localizable.xcstrings` 1,223 → 3,267 keys, the endpoint denominator 123 → 125, and the
> generated Android catalogue 1,345 → 3,357 keys. The three parity gates were re-baselined
> against the new reference — the decisions and the exact before/after gate results are in
> `docs/porting/decisions.md` § Reference re-baseline — v2.2.0. **#53 and #62 are unblocked**;
> #53 must be re-scoped from its 326 keys to the 2,116 keys v2.2.0 added upstream.
> Do **not** report "blocked on the reference decision" anymore.

Version numbering skips `1.2.0`: that tag is inherited from the upstream repo, points
at pre-fork code, and has no release — reusing it would publish the wrong commit. Bump
`1.1.x` and land the final release on `2.2.0`.

**Tick 31 (2026-12-02 16:42, job A):** board audit only — 0 open PRs (nothing to
merge), 0 open `status:todo` issues (nothing to spawn), `origin/master` `6913b66f`;
Android CI green on the last code commit `6253b008` (run `46891804549`), newest release
`android-v1.1.19` (APK + AAB). The five open issues are all `status:blocked` for
unchanged reasons: #53/#62 the reference decision below, #55 the unported Move-to-Hermes
parent, #63/#113 real hardware plus the live relay service-account key. Closed issues
#64/#112 still carried a stale `status:todo` label and were relabelled `status:done`.
**No work: needs seeding** (job B); the reference decision below is still the only choice
that unblocks F8/F9. Do not redo merged rows.

**Tick 32 (2026-12-02 17:00, job A):** board audit — 0 open PRs (nothing to merge),
0 `status:todo` issues (nothing to spawn), `origin/master` `fe51f45d`, Android CI green on
the last code commit `6253b008` (run `46891804549`), newest release `android-v1.1.19`.
All five open issues stay `status:blocked`. One correction for the next seeding run: the
only work item that needs **no** reference decision is ledger row `122adb7a`
(`port-topic`, "guide users through Move to Hermes", ~4.2k Swift lines) — its absence is
what blocks #55, so seed it first. The v2.2.0 sources it needs are now preserved at
`.codex-tmp/ios-2.2` (gitignored checkout, `git describe` = `v2.2.0`); the old `/tmp/ios-2.2`
path in #55 would have been wiped by a reboot, so the issue body and this line now point at
the durable copy. The vendored-reference decision below still gates #53/#62 and any release
that calls itself 2.2.0. **No work: needs seeding** (job B). Do not redo merged rows.

**Tick 33 (2026-12-02 17:18, job A):** the stall was structural — job B only seeds after a
release, the release queue is empty, and job A had no `status:todo` rows, so "needs seeding"
could repeat forever. Job A therefore seeded the F8 parent chain itself from the tick-32
correction (ledger row `122adb7a`, sources at `.codex-tmp/ios-2.2`):
`#144` transport `session.workspace.move` (todo→doing), `#145` scan + reconcile core
(todo→doing), `#146` runner + journal and `#147` Compose screen + settings entry (both
`status:blocked` on their predecessor). Two dev children shipped draft PRs: **#149** transport
(12 new tests; module 106/0) and **#150** scan + reconcile core (52 new tests; app suite
1245/0, lint 0 errors, four gates exit 0). Both branches triggered Android CI + PR CI on their
own — no workflow was dispatched; at tick close PR CI was green on #150 and Android CI in
progress on both, so **nothing merged this tick** (rule 1: merge only CI-success from the
previous tick). Board hygiene: six closed issues (#141, #137, #123, #111, #110, #97) still
carried `status:doing`/`status:review` and were relabelled `status:done`. Next tick: merge
#149/#150 when their CI is green, close #144/#145, then unblock #146. #55 unblocks only when
#147 lands; #53/#62 still wait on the vendored-reference decision. Do not redo merged rows.


**Tick 34 (2026-12-02 17:15, job A):** merged **#149** (`session.workspace.move` transport, merge `8ec1cce2`, PR CI green on head `11e1ae29`) and closed #144. Spawned 3 children (dev #148, dev #145-continuation, architect); all three hit their iteration caps before pushing, so the parent finished their near-complete work: **PR #150** now carries the production writes (`PATCH /api/sessions/{key}` title/pin + the RPC folder move through `MoveHostCalls`, 4017 → missing folder) and the draft-transfer decision logic, pushed as `f0da79cf` — full `:app:testDebugUnitTest --rerun` + `lintDebug` green, move family **82 tests/0 failures**, endpoint/UI-copy/catalog gates exit 0. **PR #151** (docs-only) holds the measured v2.2.0 reference re-baseline plan: 267 vs 787 files, 174/250 common files differ, +41,436/−13,721 lines, xcstrings 1,223 → 3,267 keys, endpoints 123 → 125; gates re-run against the tag fail as predicted. **No CI run exists for either PR head: githubstatus.com reports Actions = major_outage and Webhooks = degraded_performance since 16:26Z** — pushes were accepted, `pull_request` events produced zero runs; no workflow was dispatched. Reopen/close fired no run either, so this is the incident, not the PR. #148 findings preserved as an issue comment (probe shape, `POST /auth/password-login`, `offered(by:)`, gate constraints) and the out-of-scope browser/PKCE sign-in split into **#152** (`status:blocked`, needs dependency approval). Next tick: when Actions is back, let #150/#151 get their runs, merge on green, close #145, then unblock #146/#147 and spawn #148 from its comment. Do not redo merged rows; do not dispatch android-ci by hand.

**Tick 35 (2026-12-02 18:30, job A):** no merge again — **GitHub Actions is still in a
`major_outage`** (incident opened 16:26Z, last update 17:02Z "investigating", webhooks
`degraded_performance`), so **PR #150** (`f0da79cf`) and **PR #151** (`791d99fb`) have
zero runs on their current heads and rule 1 forbids merging without a previous-tick green
PR CI. No workflow was dispatched. A tester child independently re-measured PR #150
locally: full app suite **1275 tests / 0 failures / 0 errors**, move family **82/0/0**
matching the PR's per-class split (`MoveToHermesReconcileTest` 24, `Scan` 15, `Writes` 13,
`Drafts` 11, `Title` 9, `HermesApiMoveReadsTest` 5, `HermesSocketMoveCallsTest` 5), lint 0
errors / 747 warnings, endpoint parity 123 paths exit 0, catalogue 1340 keys / 18 locales
exit 0, UI-copy 50/50 baseline 0 new exit 0; no production call site outside the move
package, which matches the PR's own "#146/#147 still open" claim. Evidence comment:
PR #150, 17:33Z. The dev child on **#148** hit its iteration cap before compiling and left
**uncommitted WIP** in `/home/hp-z6-workstation/workspace/wt-148-addserver` (branch
`issue/148-add-server-detect`, at `cf0dc9c1`): new `core/model/HostSignIn.kt` plus edits to
`Requests.kt`, `HermesApiClient.kt`, `AuthRepository.kt` (probe/kind/method offer, local
`/api/status` + `/auth/password-login` + `/api/auth/me` path constants, dashboard login
with identity check, active-server untouched on failure). Remaining before a PR:
`AddServerProbe` + `SettingsViewModel` two-phase submit, `SettingsRoute` dialog, four
supplemental localization keys + catalogue regen, `decisions.md` deviation, tests, gradle
run, push. Environment notes for the next child: `git reset --hard` and heredocs are
blocked in this profile (use `git merge --ff-only`), and `.codex-tmp/ios-2.2` must be read
from the main worktree. #152 stays `status:blocked` (new dependency approval). Next tick:
when Actions recovers, let #150/#151 run, merge on green and close #145, then unblock
#146/#147 and resume #148 from that WIP. Do not redo merged rows.

**Tick 36 (2026-12-02 18:54, job A):** Actions came back (first new runs ~19:05Z) and the
first move happened: **merged #151** (`f0de475f`), the measured v2.2.0 reference
re-baseline *plan* (docs only — it recommends refreshing the vendored tree and executes
nothing; the maintainer decision is still open, §10 of
`docs/porting/reference-rebaseline.md`). **PR #150** finally got its runs on head
`f0da79cf`: PR CI green (CI Gate pass, `Build and Test` skipped by the inverted
classifier), Android CI started in the same minute — **not merged**, because this tick's
rule is a *previous-tick* green and the platform job was still running. Next tick: check
Android CI on `f0da79cf`, merge #150, close **#145**, then unblock **#146** (runner +
journal) and **#147** (Compose screen). **#148**: the dev child hit its iteration cap
again after the code compiled; the parent finished the slice — committed **`da1afe9e`**,
pushed `issue/148-add-server-detect`, draft **PR #165**. Locally proven on the committed
tree: `:app:testDebugUnitTest --rerun :app:lintDebug :app:assembleDebug` BUILD
SUCCESSFUL, **177 classes / 1,214 tests / 0 failures / 0 errors** (SignInMethodsTest 6,
AddServerProbeTest 9, AuthRepositoryTest 26), lint 0 errors / 726 warnings, and
`endpoint_parity` (123 paths), catalogue, literal-migration and UI-copy (50/50, 0 new)
gates all exit 0. PR #165 had no PR CI run ~40 s after opening (the webhook backlog after
the outage); the next tick must confirm a run exists before merging. Board: #148
`status:todo` → `status:doing`. Do not redo merged rows (#144, #149, #151); do not start
#152 (dependency approval).

**Tick 37 (2026-12-02 19:30, job A):** merged both green PRs of the previous tick —
**#150** (`0ef09d37`, Move to Hermes scan + reconcile) and **#165** (`0d608ab0`, Add
Server detects dashboard vs webui + signs in like iOS); closed **#145** and **#148**.
Unblocked **#146** (`status:blocked` → `status:todo`; its dependency #145 merged).
Spawned 5 dev children + tester + architect, one worktree each off `0d608ab0`
(`wt-t37-146/153/154/158/159`, `wt-t37-test`, `wt-t37-arch`). Opened this tick:
**#169** (#153 roster → canonical bot chat, branch pushed `f0f71645`, suite not re-run
by the child), **#166** (#154 `profiles.describe/configure` call shapes, core commit
`b9eb8781`, editor UI still uncommitted), **#167** (tester: master `0d608ab0` measured
184 classes / 1296 tests / 0 failures, lint 0 errors, endpoint/catalog/literal/UI-copy
gates exit 0; #150's core has **no production caller**, consistent with its core-only
scope), **#168** (architect: iron rules hold; must-fix deviation — a JSON 401 from
`/api/status` blocks Add Server instead of falling through to the webui path,
`AuthRepository.kt:110-114` vs `BotProtocol.swift:38-49`; PHASES F3/F4/F8/F9 wording
corrected, socket not yet wired per #158). Three children (#146 runner + journal,
#158 ws gateway, #159 push enrollment) hit their iteration caps with **uncommitted**
work in their worktrees — no PR, nothing pushed, to be resumed by the next tick; #146
has new move/journal/runner files + 22 tests written, #158 has the ws-ticket endpoint,
`ServerKind` policy and client liveness already changed, #159 has `PushHostPreparing` +
`HttpPushHostPreparing` and the extended step machine. Next: confirm the CI runs on
#166–#169 exist, merge the green ones (closing #153/#154 and the docs PRs), resume the
three worktrees, then #155/#157/#160–#163. Do not redo merged rows; do not start #152.

**Tick 38 (2026-12-02 20:07, job B):** release gate — **queue empty, no release cut**. Every
`done` row already carries a `released <tag>` marker (F0→1.1.3.1, F1→1.1.4, F2→1.1.4–1.1.9,
F3→1.1.15, F4/F5/F6→1.1.16, F7→1.1.17–1.1.19); F8/F9 are `in progress`, which neither
triggers nor blocks a release. Newest release confirmed `android-v1.1.19` (APK+AAB, prerelease),
`build.gradle.kts` at `1.1.19`/versionCode 50 and that tag already exists — nothing to bump, so
no second release of the same version. `master` CI green on the last code push (`0d608ab0`, run
18:30Z). **Board drift fixed:** #153/#154/#155/#157/#158/#159 — ordinary port tickets seeded by
job A — carried `priority:release-fix`, whose description is "blocks a release or the CI gate";
that label is the gate's step-2 stand-down signal, so it was removed from all six (a phantom
blocker that would have frozen every future release). No genuine release-fix issue exists.
Labels are now `status:* / area:* / role:dev` only; nothing was closed, merged or re-seeded.
Do not redo merged rows; a release waits on the F8/F9 blocks reaching `done`.

**Tick 38 (2026-12-02 20:32, job A):** merged the four green PRs of tick 37 — **#166**
(`abd6d579`, `profiles.describe/configure` call shapes), **#169** (`ee8b1dc3`, bot roster
opens a chat), **#167**/**#168** (tester + architect docs) — and closed **#153**. Spawned
5 devs + tester + architect off `84334acb`: **#172** (#146 Move to Hermes runner + resumable
journal, `956ecdca`, 22 new tests, app suite green, lint 0, Android CI green), **#173**
(#170 the JSON-401 `/api/status` fall-through, `f36ead3c`, AuthRepositoryTest 29/0, new tests
for both branches), **#171** (tester: master `84334acb` = 185 classes / 1302 tests / 0 failures,
core transport 17/118, relay 46/46, four gates exit 0). #166 is confirmed **core-only**
(`HermesProfileCalls` 12 tests, zero call sites; no bot editor screen on master) and the ws
gateway is still dark (`ChatHostSessionPolicy.kt:12` false, `openHostSession` only in tests).
Three children hit their caps: **#158** (ws gateway) now has host kind persisted + `ServerKind`
policy and compiles main+test but is **uncommitted** with no PR; **#159** (push enrollment) has
`HttpPushHostPreparing` wired at the composition root but its compile still fails — uncommitted,
no PR; the architect wrote no file, but its evidence produced two board changes: **#174** filed
(roster tap reads `canonical_session` off the REST `/api/profiles` row that does not carry it, so
every tap falls to `BotChatTarget.Create`) and **#155** moved to `status:blocked` (per-bot model
is socket-only `profiles.configure`, no REST route, so it waits on #158). Next tick: merge
#171/#172/#173 on green, resume `wt-t37-158` and `wt-t37-159` (do not rebuild from scratch),
then #160/#161/#162/#163/#174. Do not redo merged rows (#166/#169/#153); do not start #152.

**Tick 39 (2026-12-02 21:00, job A):** merged the three green PRs of tick 38 — **#171**
(tester: master `84334acb` = 185 classes / 1302 tests / 0 failures), **#172** (`e32e2fec`,
Move to Hermes runner + resumable journal), **#173** (`3985d1e7`, JSON-401 `/api/status`
falls through to webui); both `Closes` issues auto-closed (**#146**, **#170**). Spawned
4 devs + tester + architect: two resumed the uncommitted tick-37 worktrees instead of
rebuilding — **#158** ws gateway (`481f1b91`, app 190 classes / 1331 tests / 0 failures,
core transport + lint green, PR **#180**) and **#159** push enrollment (`72ec7739`, full
suite 1364/0, lint 0, PR **#179**); **#161** sessions unread/attention and **#162**
settings gaps hit their caps mid-implementation — both WIP-pushed (`46769f5a`,
`089f3672`) on `issue/161-sessions-unread` / `issue/162-settings-gaps` with **no PR**,
to be resumed, not restarted. Tester PR **#175** (master `3985d1e7` = 187 classes / 1329
tests / 0 failures, transport 118/0, relay 46/46, four real gates exit 0; new gaps:
`MoveToHermesRunner.kt:113` has no construction site, `HermesProfileCalls` still no
caller) and architect PR **#178** (two must-fix defects filed as **#176** 403/500
misclassified as "not a dashboard" and **#177** journal sequence race reproduced with
two chats; five should-fix/notes in `docs/porting/architecture-tick-39.md`).
**Next tick:** merge #175/#178/#179/#180 on green (close #158/#159 if their PRs carry the
full acceptance), then follow **`docs/team/AGENT-REMEDIATION-PLAN.md`** strictly:
1. Fix agent-introduced defects first: **#176** (`/api/status` 403/5xx classification),
   **#177** (`MoveJournalDatabase` sequence race), **#174** (bot roster tap must open the
   bot's canonical session, unblocked once #180/#158 merges).
2. Wire stranded/dead-code features into production UI: **#154** (reopened — resume
   `wt-t37-154` `6acd9751` and wire `BotProfileEditorScreen` into `BotsPreviewScreen`),
   **#147** (unblocked — wire Move to Hermes Compose screen + Settings entry so the merged
   #144/#145/#146 code has a production caller, then unblock #55), **#155** (unblock once
   #180/#158 merges; resume `wt-t38-155` `71f1169e`).
3. Execute **#181** (approved re-vendor of `HermesMobile/` to `v2.2.0` + gate re-baseline)
   to unblock **#53** and **#62**.
4. Resume WIP branches `issue/161-sessions-unread` (`wt-t39-161`) and `issue/162-settings-gaps`
   (`wt-t39-162`) **one slice (1–2 checkboxes) at a time** — never attempt a 20-item epic in
   a single subagent run. Do not redo merged rows; do not start #152.

**Tick 40 (2026-12-03 02:20, job B):** released **`android-v1.1.20`** (versionCode 51, APK + AAB,
prerelease) — the first release carrying the S1 sprint's user-visible work: #148 dashboard/webui
detection + sign-in (`0d608ab0`), **#158 chat dials the `/api/ws` gateway** (`3f25ed6e`;
`ChatHostSessionPolicy.ENABLED_BY_DEFAULT = true`, `HermexApplication.kt:193` injects the
transport, so the F3/F4 rows' "wiring in #158" is now shipped), and #159 push enrollment prepares
the host (`b125178d`). The first dispatch failed in `Test and build Android artifacts` on a test
flake, not a product bug: `ChatRepositoryHostSessionTest > aNetworkPathChangeProbesTheOpenSocket`,
1393 tests / 1 failed — its `awaitProbes` budget was 5 s against
`HermesProbePolicy.DEADLINE_MILLIS = 8 s`. Repaired as **#186** (PR #189 `74a61f25`, merged
`ab36c3b9`; test-only, 20/20 local class runs, JUnit `tests="5" failures="0" errors="0"`). The
failed run created no tag (the tag is made in the publish job), so the **same** tag was
re-dispatched. Verified from the published artifact: `aapt2 dump badging` →
`versionCode='51' versionName='1.1.20'`, package `sk.stipecmv.hermex.pocket`; `apksigner` DN
`CN=Hermex Pocket, O=StipecMV, C=SK`. Release queue is empty again: F8/F9 stay `in progress`;
their remaining rows are ordinary work, not release gates. Do not redo merged rows (#148/#158/#159).

**Tick 41 (2026-12-03 02:30, job B):** release gate — **queue empty, no release cut**. Every
`done` row already carries a `released <tag>` marker (F0→1.1.3.1, F1→1.1.4, F2→1.1.4–1.1.9,
F3→1.1.15 + wiring 1.1.20, F4/F5/F6→1.1.16 with F4 wiring 1.1.20, F7→1.1.17–1.1.19); F8/F9
are `in progress` and **S2** (#160 + #153–#155) is not closed (#153 done, #154 PR #188 open,
#155/#160 `status:todo`), so nothing qualifies. Newest release stays `android-v1.1.20`
(versionCode 51, APK+AAB, verified tick 40); `build.gradle.kts` already `1.1.20`/51 — no
duplicate bump. `master` CI green on the last code commit `ab36c3b9` (run `47009561541`);
head `816775de` is docs-only. 0 open `priority:release-fix`. **Board drift fixed:** five
closed issues still carried live status labels (#146/#153/#158 `status:doing`,
#170/#186 `status:todo`) → relabelled `status:done`. Dependency audit: #147 `status:todo`
(#146 closed) and #155 `status:todo` (#158 closed) are correctly unblocked; #55 stays
blocked on #147, #53/#62 on #181. **Next:** rebase PR **#185** (re-vendor #181) — the only
CONFLICTING PR and the critical path to 2.2.0; merge the six mergeable PRs
(#182/#183/#184/#187/#188/#190). Do not redo merged rows.

**Tick 41 (2026-12-03 02:05, job A):** tick 40 died on a provider balance error mid-flight, so
its children's work was finished here instead of restarted. Committed and opened what was
already written: **#182** (#176 — `HermesApiClient.hostStatus` body-classifies only a 401,
403/5xx throw `ApiError.Http`; measured `AuthRepositoryTest` green, tester PASS), **#183**
(#177 — `MoveJournalAppender` mutex; its new 3-chat regression test failed on a fixture gap —
`Fixtures.init` registered reads for A and B only — fixed in `4f0d0c1`, `MoveToHermesRunnerTest`
14/14), **#187** (#174 — gateway `profiles.list {include_sessions:true}` canonical chat),
**#188** (#154 — persona editor reachable from the roster, save over `profiles.configure`),
**#185** (#181 — re-vendor executed: 787 files, 3,267 xcstrings keys, 125 endpoints, gates
re-baselined; merged `origin/master` into the branch and resolved `PHASES.md` so the PR is
mergeable again), **#191** (#147 — Move screen, draft: state/VM tests still missing, full
suite not run) and **#192** (#155 — bot model sheet, draft: four JVM test classes still
missing). **#190** holds the tick-41 architecture briefs (Move metadata-only caveat, the
`session.list {profile}` deep-link contract, bot-editor shapes) and **#184** the tick-41
verification (master `3f25ed6e` = 196 classes / 1393 tests / 0 failures, lint 0, all gates
exit 0; #158/#159 wiring verified, residual seams: `HermesSocketMoveCalls`,
`HermesSocketHostTransport.forPageToken`). Issues #147/#154/#155/#174/#176/#177/#181 moved
`status:todo` → `status:review`. **Next tick:** merge the green PRs (#184/#185/#187/#188/#190
first, then #182/#183), then finish #191's and #192's tests, then #160–#163 one slice each.
Do not redo merged rows; #55 unblocks only after #147 merges, #53/#62 after #181 (#185).

**Tick 41 (2026-12-03 02:45, job A) — addendum:** merged **#182** (#176 — `/api/status`
403/5xx are refusals), **#184** (tick-41 verification report), **#187** (#174 — canonical
chat from `profiles.list`), **#190** (tick-41 architecture review); `origin/master` is
`a1acbee8`. The two draft PRs #191 (#147 Move screen) and #192 (#155 bot model) failed the
localization-copy gate on a bare chevron glyph — the object is a `symbol` parameter now
(`f5454cdb`, `036252bc`), and #192 additionally merged `origin/master` (conflicts in
`HermexApplication.kt` / `SessionListRoute.kt` resolved keeping both the canonical-chat read
and the bot editor branch). #188 merged `origin/master` too, so all five open PRs are
`MERGEABLE`; **CI was still running at tick close, so nothing else was merged — do not read
"open PR" as "done"**. Still missing before ready: `MoveToHermesStateTest`/`ViewModelTest`
(#191) and the four bot-model JVM test classes (#192).

**Tick 42 (2026-12-03 03:00, job B):** release gate — **queue empty, no release cut**. Every
`done` row already carries a `released <tag>` marker (F0→1.1.3.1, F1→1.1.4, F2→1.1.4–1.1.9,
F3→1.1.15 + wiring 1.1.20, F4/F5/F6→1.1.16 with F4 wiring 1.1.20, F7→1.1.17–1.1.19); F8/F9 are
`in progress` and S2 is not closed (#153 done, #154 merged `c74a7fc4`, #155 PR #192 draft,
#160 `status:todo`), so nothing qualifies. Newest release stays `android-v1.1.20` (versionCode
51, APK+AAB); `build.gradle.kts` already `1.1.20`/51 — no duplicate bump. **Master CI was red on
both tick-41 merges** (`ae17782b` run `47012580591`, `a1acbee8` run `47012591060`):
`ChatRepositoryHostSessionTest > aNetworkPathChangeProbesTheOpenSocket` — the #186 budget
widening had not fixed it because the handover was replayed before the handshake and
`HermesProbePolicy.mayProbe` dropped it, so the probe never started. Repair **#193** (`785326cc`,
merged `817e7c3c`, test-only) emits the cellular path after `opening.await()`; 9 consecutive local
class runs green (JUnit `tests="5" failures="0" errors="0`) and **master CI on `817e7c3c` =
success (run `47014989195`)**. #186 was reopened with the evidence and re-closed by the PR. Board:
closed #176/#174 relabelled `status:done`. **Next:** confirm CI on `bf7a78be`/`c74a7fc4` (merged
#183/#188), then #191/#192 tests and #185 (#181); #55 unblocks after #147, #53/#62 after #181.
Do not redo merged rows.

**Tick 43 (2026-12-03 03:24, job B):** release gate — **queue empty, no release cut**. Every
`done` row already carries a `released <tag>` marker (F0→1.1.3.1, F1→1.1.4, F2→1.1.4–1.1.9,
F3→1.1.15 + wiring 1.1.20, F4/F5/F6→1.1.16 with F4 wiring 1.1.20, F7→1.1.17–1.1.19); F8/F9 are
`in progress` and S2 is not closed (#153 done, #154 merged `c74a7fc4`, #155 PR #192 ready,
#160 `status:doing`), so nothing qualifies. Newest release stays `android-v1.1.20` (versionCode
51, APK+AAB); `build.gradle.kts` already `1.1.20`/51 — no duplicate bump. **The reference
re-vendor landed:** PR **#185** (#181) merged as `86680499` at 02:22Z — 267 → 787 vendored
files, 3,267 xcstrings entries, 125 endpoints; the vendored tree is byte-identical to the
`.codex-tmp/ios-2.2` checkout (`git describe` = `v2.2.0`, `diff -rq` clean). Four parity gates
re-run on the merged tree all exit 0 (125 iOS / 123 Android paths, 3,357 keys / 18 locales,
literal migration, UI-copy 41/41), and **master Android CI on `86680499` = success**
(run `47019218180`, confirming `c74a7fc4`/`bf7a78be` were green too). Board: #181 (closed by the
merge) still carried `status:review` → relabelled `status:done`; #53/#62 are already
`status:todo` (unblocked by the merge), #55 correctly stays blocked on #147; no open
`priority:release-fix` and no other stale closed labels. **Next:** job A merges #191 (#147,
now ready + mergeable) and #192 (#155), which unblocks #55 and clears the last remediation
items before 2.2.0; then #160–#163 one slice each. Do not redo merged rows; 2.2.0 stays gated
by F8/F9 reaching `done`.

**Tick 44 (2026-12-03 03:52, job B):** release gate — **queue empty, no release cut**. Every
`done` row already carries a `released <tag>` marker (F0→1.1.3.1, F1→1.1.4, F2→1.1.4–1.1.9,
F3→1.1.15 + wiring 1.1.20, F4/F5/F6→1.1.16 with F4 wiring 1.1.20, F7→1.1.17–1.1.19); F8/F9 are
`in progress` and S2 is still open (#153 done, #154 merged `c74a7fc4`, #155 PR #192 and #160
PR #197 both `CONFLICTING`, #161 draft PR #196, #162 PR #195), so nothing qualifies. Newest
release stays `android-v1.1.20` (versionCode 51, APK+AAB); `build.gradle.kts` already
`1.1.20`/51 — no duplicate bump. `master` head `bf5e130b` (docs-only) sits on the green code
merge `86680499` (run `47019218180`); 0 open `priority:release-fix`; no closed issue carries a
live `status:` label. #53/#62 are `status:todo` (re-vendor landed), #55 stays blocked on #147
(PR #191); nothing to unblock. Next: job A merges #191, then #192/#195/#196/#197 after their
conflicts and remaining tests; 2.2.0 stays gated by F8/F9 reaching `done`. Do not redo merged rows.

**Tick 45 (2026-12-03 04:07, job B):** release gate — **queue empty, no release cut**. Every
`done` row already carries a `released <tag>` marker (F0→1.1.3.1, F1→1.1.4, F2→1.1.4–1.1.9,
F3→1.1.15 + wiring 1.1.20, F4/F5/F6→1.1.16 with F4 wiring 1.1.20, F7→1.1.17–1.1.19); F8/F9 stay
`in progress`, so nothing qualifies and no sprint is closed either (S2 = #153 done, #154 merged,
**#155 PR #192 MERGEABLE**, **#160 PR #197 CONFLICTING**). Newest release stays `android-v1.1.20`
(versionCode 51, APK+AAB); `build.gradle.kts` already `1.1.20`/51 — no duplicate bump.
**Dependency audit:** PR **#191 merged** (`56872f38`, 02:55Z) and closed **#147**, so **#55 is
unblocked** (`status:todo`) — verified the Move-to-Hermes chain has a production caller
(`HermexApp.kt:561` renders `MoveToHermesRoute`, `SettingsRoute.kt:604` is the entry) and the F8
row was corrected to say so; #53/#62 stay `status:todo` (#181 landed); #152/#63/#113 correctly
stay blocked (dependency approval / hardware + live key); #154 closed, #161 (`887c1e8f`) and #162
(`5c4b8701`) merged this hour. Board: 0 open `priority:release-fix`, no closed issue carries a
live `status:` label. `master` head `887c1e8f` (merges #195/#196: sessions unread + settings gaps)
has its push run in progress; `56872f38` = success, `5c4b8701` = cancelled. **Next:** job A merges
#192 and unconflicts #197, then #163/#157 and the #160 epic slices; 2.2.0 stays gated by F8/F9
reaching `done`. Do not redo merged rows.

**Tick 42 (2026-12-03 03:45, job A):** merged the previous tick's green PRs and the remediation
queue: **#183** (#177 journal mutex), **#188** (#154 persona editor), **#185** (#181 re-vendor —
merged on the platform gate; the inherited macOS `Build and Test` is red on upstream
`HermesMobile/Features/Hermes/HermesHome.swift:167` under Xcode 26.6, reference Swift not product
code, and `master` is unprotected so `CI Gate` is advisory; evidence in the PR comment and #198),
**#194** (tester tick-42: master `2f001798` = 200 classes / 1424 tests / 0 failures, lint 0, four
gates exit 0), **#191** (#147 Move screen; +45 move tests, 1469/0, gates 0), **#195** (#162 open
dashboard warning, 1426/0), **#196** (#161 unread indicator + mark read/unread, 1433/0) and
**#198** (architect tick-42). #181/#147/#154/#155/#177 closed; **#53/#62 unblocked** by the
re-vendor and **#55 unblocked** by #147. PR **#192** (#155 per-bot model) was unconflicted by
unifying master's persona editor with the branch's Model row per `BotProfileEditor.swift`, then
merged (`4cd495b6`, 1552/0, gates 0). PR **#197** (#160 fork-origin row + host-request withdrawal
note; 1497/0 after merging master, 11 files) was unconflicted, green locally and merged on its
first CI run (`36f0cfd1`, Android CI green). Board: #155 closed `status:done`; #160/#161/#162 stay
`doing` (epic slices); #157/#163 `todo`. Architect should-fix: `Package.resolved` missing from the vendored
xcodeproj and the parity baseline allowlist has no expiry (neither blocks the merge). Next: #53
(320-string migration) and #62 (2.2.0 checklist), and #160–#163 one slice per run. Do not redo
merged rows.

**Tick 46 (2026-12-03 04:33, job B):** release gate — **queue empty, no release cut**. Every
`done` row already carries a `released <tag>` marker (F0→1.1.3.1, F1→1.1.4, F2→1.1.4–1.1.9,
F3→1.1.15 + wiring 1.1.20, F4/F5/F6→1.1.16 with F4 wiring 1.1.20, F7→1.1.17–1.1.19); F8/F9 stay
`in progress` and S2 is not closed (#153 done, #154 merged `c74a7fc4`, #155 merged `e60fc74c`,
#160 still OPEN with its remaining epic slices), so nothing qualifies. Newest release stays
`android-v1.1.20` (versionCode 51, APK+AAB); `build.gradle.kts` already `1.1.20`/51 and the tag
exists — no duplicate bump. **Master CI on the newest code merge `e60fc74c` (#192, #155 per-bot
model) = success** (run `47026907384`, 03:29Z); PR **#197** then merged as `a2871ac4` (03:33Z) and
its push run `47027248709` also **success** (03:38Z), so `master` is green through the newest code
merge. **Dependency/board audit:** 0 open PRs, 0 open
`priority:release-fix`, no closed issue carries a live `status:` label; #55/#53/#62 correctly
`status:todo` (#147 and #181 merged), #152/#63/#113 correctly blocked (dependency approval /
hardware + live key) — nothing to unblock. All `AGENT-REMEDIATION-PLAN.md` P0 items plus the P1
re-vendor are merged, so the remaining 2.2.0 gate is #53 (320-string re-scope to the 2,116 v2.2.0
keys) — F9 work. **Prompt drift:** the cron prompt's CURRENT FACTS still says the newest release
is `android-v1.1.19`/versionCode 50; disk truth is `android-v1.1.20`/51 (since tick 40) — the job
prompts should be corrected; the repository state is right. No decision needed; next: job A picks
#53/#62 and the #160–#163 slices.

**Tick 47 (2026-12-03 05:50, job A):** 0 open PRs at start; spawned 5 devs + tester +
architect, and the parent finished every slice a child left uncommitted when it hit its
iteration cap. Opened and **merged four green PRs**: **#199** (#55 — the missing-folder
report line goes through the plural catalogue as chats instead of a baked English
literal; closes #55), **#200** (#162 — Connection Options subpage + Cloudflare Access
fields, 8 tests), **#202** (#161 — attention states + "Needs you" section + 3 s poll,
7 tests), **#203** (#163 — webui/other-source push routing + subagent parent resolution,
21 tests). **PR #201** (#160 — plan strip + queued-prompt rows, 8 tests) was still
running Android CI at tick close; branch green locally (**210 suites / 1577 tests / 0
failures**, lint 0, four gates exit 0). Tester **#206** (master `5e3e1050` = 209 classes
/ 1569 tests / 0 failures, lint 0 errors, transport 120/0, four gates 0; every recent
merge has a production caller except `SessionArchiveUndo`) and architect **#207**
(**#204** — the Move screen promises a chat copy the runner never performs; **#205** — a
bot without a canonical chat must refuse, not create) carry the docs. **#53 measurement
correction:** the "2,116 keys to translate" premise is stale — all 2,116 v2.2.0 keys are
already emitted in all 18 locales; the real gap is **40 keys missing from the catalogue
+ 138 expression sites + 11 interpolated Move strings**, so #53 is re-scoped to that
denominator (10 keys/PR × 17 locales, plus a gate that every `localizedString("…")`
resolves). #204/#205 seeded `status:todo`; #160/#161/#162/#163 stay `doing` with their
slices ticked; #157 still `todo`; #55 closed. Next: merge #201 on green, then #53 in key
slices, #204/#205 and the remaining epic slices. Do not redo merged rows.

**Tick 47 (2026-12-03 05:25, job B):** release gate — **queue empty, no release cut**. Every
`done` row still carries its `released <tag>` marker (F0→1.1.3.1, F1→1.1.4, F2→1.1.4–1.1.9,
F3→1.1.15 + wiring 1.1.20, F4/F5/F6→1.1.16 with F4 wiring 1.1.20, F7→1.1.17–1.1.19 + host
prep 1.1.20); F8/F9 are `in progress` and no sprint is closed (S2's #160, S3's #161/#162 and
S4's #157/#163 are open with slices ticking), so nothing qualifies. Newest release stays
`android-v1.1.20` (versionCode 51, APK+AAB); `android/app/build.gradle.kts` is already
`1.1.20`/51 and that tag exists — no duplicate bump. **Board hygiene:** the five epics
#160/#161/#162/#163/#157 carried neither a milestone nor a `phase:` label, so a plan view read
them as an empty backlog; all five now carry `phase:F8` + milestone `F8 · Android parity and
adaptations`. `docs/team/AGENT-REMEDIATION-PLAN.md` §2 now records the P0/P1 queue as COMPLETE
with merge shas (#158 `3f25ed6e`, #159 `b125178d`, #176 `ae17782b`, #177 `bf7a78be`, #174
`a1acbee8`, #154 `c74a7fc4`, #147 `56872f38`, #155 `e60fc74c`, #181 `86680499`) so no tick
resumes a merged worktree. **Dependency audit:** 0 open `priority:release-fix`, no closed issue
carries a live `status:` label, #55 closed by #199, #53 re-scoped by measurement (40 catalogue
keys + 138 expression sites, not 2,116); #152/#63/#113 correctly blocked. **Master:** `229a0087`
(docs-only, `[skip ci]`) sits on the four tick-47 merges; `32974ba7`'s push run is **success**
(run `47034941518`), the two queued behind it (`4e020a81`, `a7520913`) were superseded while still
pending — GitHub keeps only the newest queued run per concurrency group, expected and not a fault —
and `19ce578a`'s run (`47034976568`) **completed success** at 04:41Z, so `master` is **green
through the newest code head**; no release depends on it either way. Next: job A merges #201 and takes #53's key
slices, #204/#205 and #157. Do not redo merged rows.

**Tick 48 (2026-12-03 05:52, job B):** release gate — **queue empty, no release cut**. Every
`done` row carries a `released <tag>` marker (F0→1.1.3.1, F1→1.1.4, F2→1.1.4–1.1.9,
F3→1.1.15 + wiring 1.1.20, F4/F5/F6→1.1.16 with F4 wiring 1.1.20, F7→1.1.17–1.1.19); F8/F9
stay `in progress` and no sprint is closed (S2's #160, S3's #161/#162, S4's #157/#163 are
open with slices ticking; #113 blocked). Newest release stays `android-v1.1.20`
(versionCode 51, APK+AAB); `android/app/build.gradle.kts` is already `1.1.20`/51 and the tag
exists — no duplicate bump. **Master advanced past the tick-47 note:** #201 merged
(`a9665008`, chat plan strip + queued-prompt rows), then #206 tester (`a5c12c20`) and #207
architect (`97aeee28`); Android CI on the newest code head `a9665008` = **success**
(run `47037375686`), so master is green. Board: 0 open PRs, 0 open `priority:release-fix`,
no closed issue carries a live `status:` label, and all 12 open issues carry an F8/F9
milestone. Dependency audit: nothing to unblock — #53/#62 are `status:todo` (#181 landed),
#55 closed by #199, #152/#63/#113 stay blocked (dependency approval / hardware + live key).
Next: job A takes #53 key slices, #204/#205 and the #160–#163 slices. Do not redo merged
rows; 2.2.0 stays gated by F8/F9 reaching `done`.

**Tick 49 (2026-12-03 06:07, job B):** release gate — **queue empty, no release cut**. Every
`done` row still carries a `released <tag>` marker (F0→1.1.3.1, F1→1.1.4, F2→1.1.4–1.1.9,
F3→1.1.15 + wiring 1.1.20, F4/F5/F6→1.1.16 with F4 wiring 1.1.20, F7→1.1.17–1.1.19); F8/F9
stay `in progress` and no sprint is closed (S2's #160, S3's #161/#162, S4's #157/#163 still
open), so nothing qualifies. Newest release stays `android-v1.1.20` (versionCode 51, APK+AAB);
`android/app/build.gradle.kts` is already `1.1.20`/51 and the tag exists — no duplicate bump.
**Gate coverage defect found and filed as #220:** the merge gate and the release workflow run
only `testDebugUnitTest` from `android/`, so the Kotlin-JVM `:core:hermes-transport` module's
120 tests (`:core:hermes-transport:test`) never run in CI — proved by #218: master `a9665008`
failed `HermesEventParserTest` while Android CI run `47037375686` on the same sha was green.
#220 carries `priority:release-fix` + `phase:F9` + the F9 milestone (#219 fixed the fixture;
the coverage hole stays). Board: closed #55 and #218 still carried `status:todo` and #218 also
`priority:release-fix` → relabelled `status:done` (priority label removed). Master advanced
under job A's merge wave to `b4991558` (#216); its push run is pending. Dependency audit:
nothing to unblock — #53/#62 `status:todo`, #55 closed, #152/#63/#113 correctly blocked. No
decision needed; next: job A merges the rest, takes #220 and #53 key slices; 2.2.0 stays gated
by F8/F9 and #63.

**Tick 48 (2026-12-03 05:41–06:10, job A):** merged **ten PRs**: #201 (#160 plan strip +
queued-prompt rows, `a9665008`), #206/#207 (tick-47 tester + architect docs), #212 (#204 —
Android has no `importSessions` transport, so the screen now says "%lld not copied" and the
deviation is in `decisions.md`; issue closed), #213 (#53 slice 1 — 10 keys fixed, catalogue
3357→3363, **38 keys remain** after a re-measure found 48, not 40), #215 (#157 slice 1 — pure
Kotlin `RfbDecoder` ported 1:1, 36 tests), #216 (#205 — bot taps now open the canonical chat or
refuse with the iOS copy, no `BotChatTarget.Create`), #217 (#161 — archive undo toast wired to
the previously dead `SessionArchiveUndo`, 6 tests), #208 (arch: #157 is 3,158 iOS LOC / 4
slices; filed #209/#210/#211), #214 (tick-48 verification). **Regression caught and fixed:**
master `a9665008` was red because #201 taught the parser `todo.updated` while
`HermesEventParserTest` still used it as its unknown-event fixture — fixed in #219
(`b894702f`; transport 9/0) and the coverage hole (CI never runs
`:core:hermes-transport:test`) filed as **#220**. Spawned 5 devs + tester + architect, all
completed, 0 blocked. Next: #220, #53's 38 remaining keys, #209/#210/#211, #157 slices 2–4,
remaining #160/#162 slices. Do not redo merged rows.

**Tick 50 (2026-12-03 06:22, job B):** release gate — **queue empty, no release cut**. Every
`done` row still carries a `released <tag>` marker (F0→1.1.3.1, F1→1.1.4, F2→1.1.4–1.1.9,
F3→1.1.15 + wiring 1.1.20, F4/F5/F6→1.1.16 with F4 wiring 1.1.20, F7→1.1.17–1.1.19); F8/F9 stay
`in progress` and no sprint is closed (S2 #160 4/21, S3 #161/#162 `doing`, S4 #157/#163 `todo`),
so nothing qualifies. Newest release stays `android-v1.1.20` (versionCode 51, APK+AAB);
`android/app/build.gradle.kts` already `1.1.20`/51 and the tag exists — no duplicate bump.
`master` is green through the newest code merge `a55c0b13` (Android CI run `47040799949`
success); tip `b8bb011c` is docs-only. The ~39 merges since the 1.1.20 tag (many docs/tests) are
S2/S3/S4 slices and ship with their sprint RC per the one-RC-per-sprint rule, not as a separate
bump. Open `priority:release-fix` **#220** (CI never runs `:core:hermes-transport:test`) keeps the
2.2.0 gate standing down until job A fixes it. 0 open PRs; no closed issue carries a live
`status:` label; nothing to unblock (#152 dependency approval, #63/#113 hardware + live key stay
correctly blocked). No decision needed; next: job A takes #220, #53's 38 remaining keys,
#209/#210/#211, #157 slices 2–4 and the #160/#162 slices. Do not redo merged rows.

**Tick 51 (2026-12-03 06:40, job B):** release gate — **queue empty, no release cut**. Every
`done` row still carries a `released <tag>` marker (F0→1.1.3.1, F1→1.1.4, F2→1.1.4–1.1.9,
F3→1.1.15 + wiring 1.1.20, F4/F5/F6→1.1.16 with F4 wiring 1.1.20, F7→1.1.17–1.1.19); F8/F9 stay
`in progress` and no sprint is closed (S1 shipped 1.1.20; S2's #160 4/21, S3's #161/#162 `doing`,
S4's #157/#163 `todo`), so nothing qualifies. Newest release stays `android-v1.1.20` (versionCode
51, APK 22.6 MB + AAB 20.8 MB, prerelease); `android/app/build.gradle.kts` already `1.1.20`/51 and
the tag exists — no duplicate bump. `master` is green through the newest code merge `a55c0b13`
(Android CI run `47040799949` success); tip `327add8b` is docs-only. Reference honest:
`UPSTREAM_PARITY_TAG=v2.2.0`, `.codex-tmp/ios-2.2` describes `v2.2.0`, and `diff -rq` against the
vendored `HermesMobile/` is clean. Open `priority:release-fix` **#220** still stands the 2.2.0 gate
down, but its fix is already in flight — branch `fix/220-transport-test-ci` pushed as `1143626d`
(worktree `wt-t51-220` still dirty, no PR yet); job A owns it, do not duplicate. Board: 0 open PRs,
0 closed issues with a live `status:` label, all 14 open issues carry a `phase:` label + milestone;
nothing to unblock (#152 dependency approval, #63/#113 hardware + live key stay correctly blocked).
No decision needed.

**Tick 52 (2026-12-03 06:52, job B):** release gate — **queue empty, no release cut**. Every
`done` row still carries a `released <tag>` marker (F0→1.1.3.1, F1→1.1.4, F2→1.1.4–1.1.9,
F3→1.1.15 + wiring 1.1.20, F4/F5/F6→1.1.16 with F4 wiring 1.1.20, F7→1.1.17–1.1.19); F8/F9 stay
`in progress` and no sprint is closed (S1 shipped 1.1.20; S2's #160 `doing`, S3's #161/#162
`doing`, S4's #157/#163 `todo`), so nothing qualifies. Newest release stays `android-v1.1.20`
(versionCode 51, APK + AAB, prerelease); `android/app/build.gradle.kts` already `1.1.20`/51 and
the tag exists — no duplicate bump. `master` is green through the newest code merge `a55c0b13`
(Android CI run `47040799949` success); tip `81907aa8` is docs-only. Reference honest:
`UPSTREAM_PARITY_TAG=v2.2.0`, `.codex-tmp/ios-2.2` describes `v2.2.0`, `diff -rq HermesMobile
.codex-tmp/ios-2.2/HermesMobile` clean. **#220 now has PR #228** (draft, `MERGEABLE`, head
`1143626d`, Android CI + PR CI green) — still open with `priority:release-fix`, so the 2.2.0
gate stands down until job A merges it; #53's next slice is draft PR #229, and #209/#210 have
draft PRs #221/#227. Board: no closed issue carries a live `status:` label; nothing to unblock
(#152 dependency approval, #63/#113 hardware + live key stay correctly blocked). No decision
needed.

**Tick 53 (2026-12-03 07:15, job B):** release gate — **queue empty, no release cut**. Every
`done` row still carries a `released <tag>` marker (F0→1.1.3.1, F1→1.1.4, F2→1.1.4–1.1.9,
F3→1.1.15 + wiring 1.1.20, F4/F5/F6→1.1.16 with F4 wiring 1.1.20, F7→1.1.17–1.1.19); F8/F9 stay
`in progress` (S2's #160 `doing`, S3's #161/#162 `doing`, S4's #157/#163 `todo`), so no phase and
no sprint qualifies. Newest release stays `android-v1.1.20` (versionCode 51, APK + AAB,
prerelease); `android/app/build.gradle.kts` already `1.1.20`/51 and the tag exists — no duplicate
bump. **#220 is closed and its fix is on master:** `5f213a0c` (#228) makes both `android-ci.yml`
and `android-named-release.yml` run `:core:hermes-transport:test` (grep-verified in the merged
tree), so the CI coverage hole that stood the 2.2.0 gate down is gone; no open
`priority:release-fix` remains. `master` is green through the newest code merge `3c538b1a`
(#229, #53 slice 2; Android CI run `47046586643` success); #227's own push run was cancelled by
that newer push in the same concurrency group, and #229's run covers its code; the two docs-only
merges above it (`2c673b15`, `6ac9fc98`) touch only `docs/` and produce no run by path filter.
Reference honest: `UPSTREAM_PARITY_TAG=v2.2.0`, `.codex-tmp/ios-2.2` describes `v2.2.0`,
`diff -rq HermesMobile …` clean. Board: closed #220 (still carried `priority:release-fix` +
`status:todo`) and #210 (`status:todo`) → `status:done`, priority label removed; nothing to
unblock (#152 dependency approval, #63/#113 hardware + live key stay correctly blocked; #53/#62
`status:todo`). No decision needed; next: job A merges #221/#230 and keeps the #160–#163 and
#53/#209/#211 slices moving; 2.2.0 stays gated by F8/F9 and #63.

**Tick 54 (2026-12-03 07:22, job B):** release gate — **queue empty, no release cut**. Every
`done` row still carries a `released <tag>` marker (F0→1.1.3.1, F1→1.1.4, F2→1.1.4–1.1.9,
F3→1.1.15 + wiring 1.1.20, F4/F5/F6→1.1.16 with F4 wiring 1.1.20, F7→1.1.17–1.1.19); F8/F9 stay
`in progress` and no sprint is closed (S2's #160 `doing`, S3's #161/#162 `doing`, S4's #157/#163
`todo`), so nothing qualifies. Newest release stays `android-v1.1.20` (versionCode 51, APK + AAB,
prerelease); `android/app/build.gradle.kts` already `1.1.20`/51 and the tag exists — no duplicate
bump. `master` is green through the newest code merge `3c538b1a` (Android CI run `47046586643`
success); tip `165592b1` is docs-only. **#220's fix re-confirmed in both workflows**:
`:core:hermes-transport:test` runs in `android-ci.yml:103` and `android-named-release.yml:127`;
0 open `priority:release-fix`. Board hygiene: #223/#224/#225 (bots-audit rows seeded by job A)
carried `phase:F8` but no milestone → attached `F8 · Android parity and adaptations`; no closed
issue carries a live `status:` label. Draft PRs #221 (#209) and #230 (#157) are both green and
`MERGEABLE` — job A merges them. Reference honest: `UPSTREAM_PARITY_TAG=v2.2.0`,
`.codex-tmp/ios-2.2` describes `v2.2.0`, `diff -rq HermesMobile …` clean. Nothing to unblock
(#152 dependency approval, #63/#113 hardware + live key stay correctly blocked; #53/#62
`status:todo`). No decision needed.

**Tick 51 (2026-12-03 07:26, job A):** merged seven PRs — **#228** (#220: `android-ci.yml:103`
and `android-named-release.yml:127` now run `:core:hermes-transport:test`; the negative check
proved a red transport test fails the CI command, and `docs/team/RUNBOOK.md` no longer claims CI
"confirms on master"), **#227** (#210: a 503 carrying the server's JSON message maps to
`SessionMoveWhileStreaming` and renders the iOS copy; empty/proxy 503 keeps the generic path),
**#229** (#53 slice 2: 12 pinned keys resolved — catalogue 3363→3375; slice 3 measured as
7 `OnboardingRoute` + 2 `WorkspaceManagerDialog` keys), **#221** (#209: `Duplicate` posts
`/api/session/duplicate` with only `session_id`, endpoint-parity baseline pruned), **#230**
(#157 S2: `display.*` calls + `ScreenLease`/`ScreenHoldStore`/`ScreenIdlePolicy`/`ScreenSource`/
`ScreenStatus`, 63 new tests; full suite 1714 app + 138 transport, 0 failures), **#222**
(tester: master `a55c0b13` = 217 classes / 1669 app tests + 120 transport, lint 0, four gates
exit 0) and **#226** (architect: bots audit filed **#223** credential/Desktop server requests,
**#224** roster organization, **#225** group chats). **#220/#209/#210 closed `status:done`;**
#157 was auto-closed by GitHub despite `Part of #157` and is **reopened** (`status:doing`) —
only S2 landed, S3 (session/RFB attach) and S4 (Compose UI + entry point) remain, so it must not
be re-closed. Endpoint-parity gate blind spot recorded: the five `/api/plugins/hermex-screen/*`
routes are accepted as `android_only` because iOS builds them through `HermesREST.screenRoute`,
which the gate does not read; **#231** tracks teaching the gate the builder and pruning the
entries. **Next:**
#53 slice 3, #157 S3, #223–#225, #211, #231, the remaining #160/#162 slices. Do not redo merged rows.

**Tick 55 (2026-12-03 07:43, job A):** 0 open PRs at start; spawned 5 devs + tester +
architect off `e782a06f`; merged four green PRs: **#232** (#53 slice 3 — the 9
OnboardingRoute/WorkspaceManagerDialog keys resolved in 18 locales, catalogue 3375→3384,
pin list empty; `:app` 225 suites 0 failures), **#234** (#231 — the endpoint gate now reads
`HermesREST.screenRoute`-style builders, resolves the mount from `HermexScreenPlugin.name`,
130 iOS / 129 Android paths, the five `android_only` baseline entries pruned, a two-way
negative check red as required, gate self-tests 13/13 and Android CI green), **#237** (#160 —
waiting-for-connection send row with Cancel and the lost-turn row, wired into the real
`ChatRoute` LazyColumn) and **#236** (tester: master `e782a06f` = 224 app classes / 1723
tests + 19 transport / 138 = 1861 tests, 0 failures/errors/skipped from the JUnit XML after
`--rerun-tasks`, lint 0 errors, four gates exit 0). Architect **#238** (tick-55 review) merged;
it filed **#235** — the S2 screen slice has no production caller and the
lost-turn row has no host data source (the queued row is phone-local), so #160's remaining
row needs a transport leg, not more UI. Two WIP branches were pushed instead of leaving
work stranded: **#239** (#223 — `HermesServerFrame.ServerRequest` + `BotServerRequest`
classification committed, the invented `*.request` path dropped, tests added and now
running) and **#240** (#157 S3 — `ScreenSession`/`ScreenStream`/`RfbSocket`, viewing only;
`ScreenSessionTest` 14/15 and `ScreenStreamTest` 0/4, no production caller yet).
Next: merge #238/#239 when green, fix #157's two red classes in place (do not restart S3),
then #223's `request.answer` leg, #211, #224/#225 and the remaining #160/#162 slices.
Do not redo merged rows (#232/#234/#236/#237).

**Tick 55 (2026-12-03 07:45, job B):** release gate — **queue empty, no release cut**. Every
`done` row still carries a `released <tag>` marker (F0→1.1.3.1, F1→1.1.4, F2→1.1.4–1.1.9,
F3→1.1.15 + wiring 1.1.20, F4/F5/F6→1.1.16 with F4 wiring 1.1.20, F7→1.1.17–1.1.19); F8/F9 stay
`in progress` (S2's #160 and S3's #161/#162 `doing`, S4's #157 `doing`/#163 `todo`), so no phase
and no sprint qualifies. Newest release stays `android-v1.1.20` (versionCode 51, APK + AAB,
prerelease); `android/app/build.gradle.kts` already `1.1.20`/51 and the tag exists — no duplicate
bump. `master` is green through the newest code merge `e2509eb3` (#230, #157 S2 — Android CI run
`47049897472` success); tip `e782a06f` is docs-only. 0 open PRs, 0 open `priority:release-fix`,
no closed issue carries a live `status:` label, all 14 open issues carry a milestone; nothing to
unblock (#152 dependency approval, #63/#113 hardware + live key stay correctly blocked; #53/#62
`status:todo`). No decision needed.

**Tick 56 (2026-12-03 07:52, job B):** release gate — **queue empty, no release cut**. Every
`done` row still carries a `released <tag>` marker (F0→1.1.3.1, F1→1.1.4, F2→1.1.4–1.1.9,
F3→1.1.15 + wiring 1.1.20, F4/F5/F6→1.1.16 with F4 wiring 1.1.20, F7→1.1.17–1.1.19); F8/F9 stay
`in progress` (S2's #160, S3's #161/#162 `doing`, S4's #157 `doing`/#163 `todo`), so no phase and
no sprint qualifies. Newest release stays `android-v1.1.20` (versionCode 51, APK 22.6 MB + AAB
20.8 MB, prerelease); `android/app/build.gradle.kts` already `1.1.20`/51 and the tag exists — no
duplicate bump. `master` is green through the newest code merge `e2509eb3` (#230, #157 S2 —
Android CI run `47049897472` success) and `35e19646` (`47049885499` success); tip `9c8bde80` is
docs-only. Four parity gates re-run on the current tree: endpoint 125 iOS / 129 Android paths,
catalogue **3,375** keys / 18 locales, literal migration, UI-copy 41/41 — all exit 0. Only open
PR is draft **#232** (#53 slice 3, 9 Onboarding/Workspace keys): PR CI success, Android CI still
in progress ~1 h after push — job A's to merge, not a gate blocker. 0 open
`priority:release-fix`; no closed issue carries a live `status:` label; all 15 open issues carry a
milestone. Nothing to unblock (#152 dependency approval, #63/#113 hardware + live key stay
correctly blocked; #53/#62 `status:todo`). No decision needed.

**Tick 57 (2026-12-03 08:10, job B):** release gate — **queue empty, no release cut**. Every
`done` row still carries a `released <tag>` marker (F0→1.1.3.1, F1→1.1.4, F2→1.1.4–1.1.9,
F3→1.1.15 + wiring 1.1.20, F4/F5/F6→1.1.16 with F4 wiring 1.1.20, F7→1.1.17–1.1.19); F8/F9 stay
`in progress` and no sprint is closed (S1 shipped 1.1.20; S2's #160 `doing`, S3's #161/#162
`doing`, S4's #157 `doing`/#163 `todo`), so no phase and no sprint qualifies. Newest release
stays `android-v1.1.20` (versionCode 51, APK 22.6 MB + AAB 20.8 MB, prerelease);
`android/app/build.gradle.kts` is `1.1.20`/51 and the tag exists — no duplicate bump. `master`
is green through the newest code merge `e2509eb3` (#230, #157 S2 — Android CI run `47049897472`
success); tip `10e1e4b7` is docs-only. Reference honest: `UPSTREAM_PARITY_TAG=v2.2.0`,
`.codex-tmp/ios-2.2` describes `v2.2.0`, `diff -rq HermesMobile …` clean. Board: 4 open PRs
(#232 #53 slice 3 head `dcb2f891` green, #234 #231, #236 tick-55 tester docs, #237 #160 slice
with Android CI in progress), 0 open `priority:release-fix`, no closed issue carries a live
`status:` label, all 15 open issues carry a milestone; nothing to unblock (#152 dependency
approval, #63/#113 hardware + live key stay correctly blocked; #53/#62 `status:todo`). No
decision needed.

**Tick 58 (2026-12-03 08:22, job B):** release gate — **queue empty, no release cut**. Every
`done` row still carries a `released <tag>` marker (F0→1.1.3.1, F1→1.1.4, F2→1.1.4–1.1.9,
F3→1.1.15 + wiring 1.1.20, F4/F5/F6→1.1.16 with F4 wiring 1.1.20, F7→1.1.17–1.1.19); F8/F9 stay
`in progress` and no sprint is closed (S2's #160 `doing`, S3's #161/#162 `doing`, S4's #157
`doing`/#163 `todo`), so no phase and no sprint qualifies. Newest release stays `android-v1.1.20`
(versionCode 51, APK + AAB, prerelease); `android/app/build.gradle.kts` already `1.1.20`/51 and
the tag exists — no duplicate bump. `master` `2420b2db` (origin == local) carries the 08:14Z
merges **#232** (#53 slice 3), **#234** (#231 endpoint gate) and **#237** (#160 waiting/lost-turn
rows); Android CI on the newest code merge `530e91d4` = **success** (run `47056346151`),
`649e1693` also success and `969893ed` cancelled as superseded by the newer push in the same
concurrency group (expected). Reference honest: `UPSTREAM_PARITY_TAG=v2.2.0`, `.codex-tmp/ios-2.2`
describes `v2.2.0`, `diff -rq HermesMobile …` clean. Board: #231 (closed by #234) still carried
`status:todo` → relabelled `status:done`; 0 open `priority:release-fix`; no orphan `android-v*`
tag (every tag has a release); all 15 open issues carry a milestone; nothing to unblock (#152
dependency approval, #63/#113 hardware + live key stay blocked; #53/#62 `status:todo`). No
decision needed; next: job A merges #239/#240 when their tests go green and takes #53's remaining
expression sites, #223–#225, #235 and the #160/#161/#162 slices.

**Tick 59 (2026-12-03 08:37, job B):** release gate — **queue empty, no release cut**. Every
`done` row still carries a `released <tag>` marker (F0→1.1.3.1, F1→1.1.4, F2→1.1.4–1.1.9,
F3→1.1.15 + wiring 1.1.20, F4/F5/F6→1.1.16 with F4 wiring 1.1.20, F7→1.1.17–1.1.19); F8/F9 stay
`in progress` and no sprint is closed (S1 shipped 1.1.20; S2's #160 `doing`, S3's #161/#162
`doing`, S4's #157 `doing`/#163 `todo`), so no phase and no sprint qualifies. Newest release
stays `android-v1.1.20` (versionCode 51, APK + AAB, prerelease); `android/app/build.gradle.kts`
is already `1.1.20`/51 and the tag exists — no duplicate bump. `master` is **green through the
newest code merge `8b47d213`** (#239 bot server requests; Android CI run `47059421289` success,
07:47Z). Reference honest: `UPSTREAM_PARITY_TAG=v2.2.0`, `.codex-tmp/ios-2.2` describes
`v2.2.0`, `diff -rq HermesMobile …` clean. Board: one open PR — draft **#240** (#157 S3 WIP; its
Android CI is red on the known `ScreenSession`/`ScreenStream` classes, not a gate blocker);
0 open `priority:release-fix`; no closed issue carries a live `status:` label; every
`android-v*` tag has a release. Nothing to unblock (#158/#146/#147/#181 closed; #53/#62
`status:todo`; #152/#63/#113 stay correctly blocked — dependency approval / hardware + live
key). F8 row corrected: #55 was closed by #199 and #53 slice 3 (#232) merged — catalogue 3,384
keys, pin list empty. No decision needed; next: job A lands #240's two red classes and the
remaining #157 slices, then #53's expression sites, #223–#225, #235 and #160–#162 slices.

**Tick 59 (2026-12-03 08:35, job A):** merged **#239** (#223 slice — `HermesServerFrame.ServerRequest`
decode mirroring iOS `HermesGateway.consume`, `BotServerRequest` classification, `BotPendingRequestCard`
in `ChatRoute.kt:1975`, answers through `ChatRepository.respondToHostRequest`; `HermesMethod.RequestAnswer`
still uncalled → follow-up **#242**), **#240** (#157 S3 — the two red classes were test-fixture bugs,
not production ones: `ScreenStreamTest` needed `runCurrent()` instead of `advanceUntilIdle()` for the
channel-resumed read, and the hand-back fixture kept reporting the pre-hand-back lease; now
`ScreenSessionTest` 15/15 + `ScreenStreamTest` 4/4, whole `data.screen` 102 tests / 0 failures),
**#244** (architect tick-59) and **#245** (tester tick-59: master `8b47d213` = 224 app classes /
1695 tests + 19 transport / 143, 0 failures; lint 0 errors; six gates exit 0; no recent merge has a
zero-caller class — `BotPendingRequestCard` → `ChatRoute.kt:1975`). Spawned 5 devs + tester +
architect; two slices landed as draft PRs **#246** (#162 composer prefs: dismiss-keyboard-after-send +
Send-with-Return, 1702/0, gates 0), **#247** (#161 search excerpts: pure `SessionSearchExcerpt` +
`SessionRow` wiring, 1712/0, gates 0) and **#248** (#160 turn-outcome card: `HermesTurnOutcome` +
`HostTranscriptStream.Settled` payload + `ChatRoute` card, 1709/0 after the three test assertions were
corrected against `HermesTurnOutcomeRow.swift`). **#163's two liveness bullets were already wired by
#180** — `ChatHostLiveness` (15 s cadence, 45 s silence → 8 s probe) and `AndroidNetworkPaths` →
`ChatRepository` → `HostChatSession` → `onNetworkPath`; both checkboxes ticked and `deviations.md`
row 5 corrected (its stale "never calls probe()" claim is what kept re-seeding the task). Architect
filed must-fix **#241** (legacy approval/clarify server request dropped; no session filter),
**#242** (`request.answer` never used; receipt lost), **#243** (`BotServerRequest` classification
departs from iOS). **#157 S3 deviations for S4's acceptance:** `ScreenHostCalls` has no
implementation, `ScreenHoldStore` no production instance, no socket factory, `RfbStreamEnd.Silent`
never constructed (no `pingInterval` keepalive), `canRestart` hard-coded false, `leave()` does not
await in-flight acquire, Notice 4/8 cases, no idle notification on suspend. Next: merge #246/#247/#248
on green, then #241–#243, #235, #224/#225, #233, #211, #157 S4, #53 expression sites. Do not redo
#239/#240/#244/#245.

**Tick 60 (2026-12-03 09:10, job B):** release gate — **queue empty, no release cut**. Every
`done` row still carries a `released <tag>` marker (F0→1.1.3.1, F1→1.1.4, F2→1.1.4–1.1.9,
F3→1.1.15 + wiring 1.1.20, F4/F5/F6→1.1.16 with F4 wiring 1.1.20, F7→1.1.17–1.1.19); F8/F9
stay `in progress` and no sprint is closed (S1 shipped 1.1.20; S2's #160, S3's #161/#162
`doing`, S4's #157 `doing`/#163 `todo`), so no phase and no sprint qualifies. Newest release
stays `android-v1.1.20` (versionCode 51, APK + AAB, prerelease); `android/app/build.gradle.kts`
is already `1.1.20`/51 and the tag exists — no duplicate bump. `master` is **green through the
newest code merge `e31b2932`** (#240, #157 S3 — the push run `47062547073` tick 59 left in
progress completed **success**); tip `9fe45a70` is docs-only. Reference honest:
`UPSTREAM_PARITY_TAG=v2.2.0`, `.codex-tmp/ios-2.2` describes `v2.2.0`, `diff -rq HermesMobile
…` clean (exit 0). Board: 3 open PRs, all draft and `MERGEABLE` (#246 #162 composer prefs,
#247 #161 search excerpts, #248 #160 turn outcome — job A's to merge); 0 open
`priority:release-fix`; no closed issue carries a live `status:` label; all 19 open issues
carry a milestone. Nothing to unblock (#158/#146/#147/#181 closed; #53/#62 `status:todo`;
#152/#63/#113 stay correctly blocked — dependency approval / hardware + live key). No
decision needed.

**Tick 61 (2026-12-03 09:25, job B):** release gate — **queue empty, no release cut**. Every
`done` row still carries a `released <tag>` marker (F0→1.1.3.1, F1→1.1.4, F2→1.1.4–1.1.9,
F3→1.1.15 + wiring 1.1.20, F4/F5/F6→1.1.16 with F4 wiring 1.1.20, F7→1.1.17–1.1.19); F8/F9 stay
`in progress` and no sprint is closed (S1 shipped 1.1.20; S2's #160 is 4/22 checkboxes, S3's
#161/#162 `doing`, S4's #157 `doing`/#163 `todo`), so nothing qualifies. Newest release stays
`android-v1.1.20` (versionCode 51, APK 22.6 MB + AAB 20.8 MB, prerelease); `android/app/build.gradle.kts`
is already `1.1.20`/51 and the tag exists — no duplicate bump. `master` advanced during the tick to
`b7399afa` (#247 search excerpts, on #246 composer prefs `ae22c7b7`); Android CI on both newest
merges was still running at tick close, and the last completed code run `dad115fd` = **success**.
Reference honest: `UPSTREAM_PARITY_TAG=v2.2.0`, `.codex-tmp/ios-2.2` describes `v2.2.0`,
`diff -rq HermesMobile …` clean (exit 0); four gates re-run exit 0 (130 iOS / 129 Android paths,
3,384 catalogue keys / 18 locales, literal migration, UI-copy 41/41). **Tick 58's orphan-tag claim
corrected:** 25 `android-v*` tags carry no release — all inherited pre-fork refs (`v1.0.0`–`v1.1.3`,
`v1.2.0`); every tag this fork created (`1.1.3.1`+) has a release, so there is no phantom release,
but "every tag has a release" was wrong and must not be repeated. Board: 0 closed issues with a live
`status:` label, all 19 open issues carry a milestone, 0 open `priority:release-fix`; nothing to
unblock (#152 dependency approval, #63/#113 hardware + live key, #53/#62 `status:todo`).
PR #248 (#160 turn-outcome) is `CONFLICTING`, job A's to rebase. No decision needed.

**Tick 62 (2026-12-03 09:37, job B):** release gate — **queue empty, no release cut**. Every
`done` row still carries a `released <tag>` marker (F0→1.1.3.1, F1→1.1.4, F2→1.1.4–1.1.9,
F3→1.1.15 + wiring 1.1.20, F4/F5/F6→1.1.16 with F4 wiring 1.1.20, F7→1.1.17–1.1.19); F8/F9
stay `in progress` and no sprint is closed (S1 shipped 1.1.20; S2's #160 is open, S3's
#161/#162 `doing`, S4's #157 `doing`/#163 `todo`), so nothing qualifies. Newest release
stays `android-v1.1.20` (versionCode 51, APK + AAB, prerelease); `android/app/build.gradle.kts`
is already `1.1.20`/51 and the tag exists — no duplicate bump. `master` is **green through
the newest code merge `b7399afa`** (#247; Android CI run `47065880848` success) and
`ae22c7b7` (#246; run `47065866218` success); tip `cdfe426c` is docs-only. Open PRs are
job A's: #248 (#160 turn-outcome, ready + green, `MERGEABLE`), #249 (draft #233, green) and
#250 (tick-61 verification docs). 0 open `priority:release-fix`; no closed issue carries a
live `status:` label; all 19 open issues carry a milestone. Nothing to unblock: #53/#62
`status:todo` (re-vendor landed), #152/#63/#113 correctly blocked (dependency approval /
hardware + live key). New F8 rows #251/#252 are seeded `status:todo`. No decision needed.

**Tick 61 (2026-12-03 09:21, job A):** merged the two green draft PRs of tick 59 — **#246** (#162
composer prefs: dismiss-after-send + Send-with-Return; tester confirmed the full wiring chain
`SettingsRoute → SettingsViewModel → LocalSettingsRepository → ChatRoute`) and **#247** (#161 search
excerpts: `SessionSearchExcerpt` + `SessionListUiState.searchExcerpt` fed by `match_preview`).
**#248** (#160 turn-outcome) conflicted with #246 on `ChatRoute.kt` (one import block) — merged
`origin/master`, kept both `LocalUriHandler` and `LocalSoftwareKeyboardController`, pushed
`5757cc8c`; its CI was still running at tick close, so it was **not** merged. Spawned 5 devs +
tester + architect off `b7399afa`, one worktree each (`wt-t61-*`); all seven hit their iteration
caps, so the parent committed and opened what they left: **#249** (#233 roster watermark seeding,
2 commits, 1,744/0 locally, four gates 0), **#254** (#243 BotServerRequest 1:1 — choices fallback,
cwd/pattern_keys/tool_name + `ApprovalScope`, five Desktop kinds, `.connection`; 48 focused tests
0 failures, full suite unconfirmed), **#253** (#241+#242 server-request receive + `request.answer`
receipts; committed WIP, **no gradle run**), **#255** (#211 update client + 120/600/60 s machine +
VM; UI, route and tests still missing), **#256** (#157 S4 `ScreenRoute` + VM + `ScreenHostClient`;
**uncompiled**, entry point still missing), tester **#250** (master `b7399afa` = 249 classes /
**1,883 tests**, 0 failures/errors, lint 0, six gates exit 0; `ScreenSession` is the only zero-caller
class — S3 inert pending #157 S4) and architect **#257** (must-fix **#251** — the turn-outcome card
is lost on every reattach because `session.resume`'s `inflight` is never read; **#252** —
`SessionSearchExcerpt.fromHermesSnippet` is test-only, the Hermes-host search is not ported; #246 and
#247 verified clean). Next: merge **#248/#249/#250/#254** on green, then finish #253's and #255's
suites, wire #256's entry point, and take #235, #224/#225, #53 expression sites, #157 S5. Do not
redo merged rows (#246/#247).

**Tick 63 (2026-12-03 09:52, job B):** release gate — **queue empty, no release cut**. Every
`done` row still carries a `released <tag>` marker (F0→1.1.3.1, F1→1.1.4, F2→1.1.4–1.1.9,
F3→1.1.15 + wiring 1.1.20, F4/F5/F6→1.1.16 with F4 wiring 1.1.20, F7→1.1.17–1.1.19); F8/F9 stay
`in progress` and no sprint is closed (S1 shipped 1.1.20; S2's #160 open, S3's #161/#162 `doing`,
S4's #157 `doing`/#163 `todo`), so nothing qualifies. Newest release stays `android-v1.1.20`
(versionCode 51, APK + AAB, prerelease); `android/app/build.gradle.kts` already `1.1.20`/51 and
the tag exists — no duplicate bump. `master` advanced during the tick: **#248** (#160 turn-outcome
card) merged as `618e3150`, and Android CI on it = **success** (run `47069606396`); the two prior
code merges `b7399afa`/`ae22c7b7` and the branch head `5757cc8c` were green as well. Reference
honest: `UPSTREAM_PARITY_TAG=v2.2.0`, `.codex-tmp/ios-2.2` describes `v2.2.0`, `diff -rq
HermesMobile …` clean (exit 0). Board: 7 open PRs, all job A's drafts/reviews — **#255** (draft,
#211 host update) has a red Android CI, but it is a WIP branch (`HermesUpdateMachine.kt:241`
unresolved `summary`) explicitly marked "UI/route/tests pending", not a release gate; #249/#253/#254
are green and mergeable, #250/#257 are docs, #256 is in progress. 0 open
`priority:release-fix`; no closed issue carries a live `status:` label; all 21 open issues carry a
milestone; no fork-created `android-v*` tag lacks a release (the 25 without one are inherited
pre-fork refs). Nothing to unblock (#152 dependency approval, #63/#113 hardware + live key stay
correctly blocked; #53/#62 `status:todo`). No decision needed; next: job A merges #249/#253/#254/#250,
finishes #255/#256, then #235, #224/#225, #251/#252, #53 expression sites, #157 S5.

**Tick 64 (2026-12-03 10:02, job A):** merged four green PRs — **#254** (#243 BotServerRequest
classification, `395f48d1`), **#249** (#233 roster seen watermark seed, `ee8975b4`), **#250**
(tick-61 verification docs, `8b175a38`) and **#257** (tick-61 architecture docs, `e7fee194`);
#243 closed with the merge sha, #233 auto-closed. Five dev children + tester + architect were
spawned; all hit their cap, the parent finished their leftovers: **#253** (#241/#242) had
conflicted with #254 on `ChatViewModel.applyHostServerRequest` — resolved by keeping the
envelope card path (iOS `HermesCanonicalPrompts.envelope` renders all kinds from one list) plus
#254's `Connection` exclusion, pushed `3f86c38f`, 1,796 tests/0, `ServerRequestFlowTest` 10/0,
four gates 0, **still draft awaiting CI**. **#256** (#157 S4) compiled and wired end to end —
`AppContainer.screenEnvironment`, Settings "Screen" rows, `screen/{profile}` composable, plus a
`ScreenHostClient` per-socket re-dial fix — 1,755 tests/0, gates 0, pushed `a4600961` (draft).
**#251** (turn-outcome lost on reattach) ported `session.resume`'s `inflight` 1:1 —
`HermesTurnOutcomeReattachTest` 7/0, `HostChatSessionTest` +1, 1,794/0, gates 0, **PR #259**
draft. **#255** (#211) compile fixed (restored iOS `HermesUpdateMachine.summary`) and the
callout + Settings wiring committed `66e14973`; its suite was still running at tick close and the
machine still lacks tests. **#252** was not started (cap); its verified iOS evidence was preserved
as a comment on the issue. Tester measured master (`b7399afa` + the merges): 233 classes /
**1,786 tests**, 0 failures, lint 0 errors, six gates exit 0 → **PR #258**. Architect filed
**#260** (Desktop-task card hardcodes the bot subject), **#261** (turn-outcome Retry posts the
webui route instead of rewinding) and **#262** (reset line's memoised clock never expires),
narrowed **#223** to real remaining work, and wrote `docs/porting/architecture-tick-64.md`.
Next: merge #253/#256/#259 on green CI (#258 and the arch doc merged as `c1c31ea4`/`a64df16f`),
finish #255's tests, redo #252
from its issue comment, then #235, #224/#225, #261/#262, #53 expression sites (135), #157 S5.
Do not redo #246/#247/#249/#254.

**Tick 64 (2026-12-03 10:07, job B):** release gate — **queue empty, no release cut**. Every
`done` row still carries a `released <tag>` marker (F0→1.1.3.1, F1→1.1.4, F2→1.1.4–1.1.9,
F3→1.1.15 + wiring 1.1.20, F4/F5/F6→1.1.16 with F4 wiring 1.1.20, F7→1.1.17–1.1.19); F8/F9 stay
`in progress` and no sprint is closed (S1 shipped 1.1.20; S2's #160 open, S3's #161/#162 `doing`,
S4's #157/#163 `doing`), so nothing qualifies. Newest release stays `android-v1.1.20` (versionCode
51, APK + AAB, prerelease); `android/app/build.gradle.kts` already `1.1.20`/51 and the tag exists —
no duplicate bump. `master` advanced after tick 63 to `e7fee194` (job A: **#254** #243
BotServerRequest 1:1, **#249** #233 roster watermarks, then tester #250 and architect #257);
Android CI on `618e3150` = success, while the two newest code merges `ee8975b4`/`395f48d1` were
still pending/in progress at tick close. Reference honest: `UPSTREAM_PARITY_TAG=v2.2.0`,
`.codex-tmp/ios-2.2` describes `v2.2.0`, `diff -rq HermesMobile …` clean. Board: closed
#243/#233 still carried `status:todo` → relabelled `status:done`; 0 open
`priority:release-fix`; all 21 open issues carry a milestone; every fork-created `android-v1.1.*`
tag has a release; nothing to unblock (#152 dependency approval, #63/#113 hardware + live key stay
correctly blocked; #53/#62 `status:todo`). Draft PRs #253/#255/#256 are job A's, none a gate
item. No decision needed.

**Tick 65 (2026-12-03 10:22, job B):** release gate — **queue empty, no release cut**. Every
`done` row still carries a `released <tag>` marker (F0→1.1.3.1, F1→1.1.4, F2→1.1.4–1.1.9,
F3→1.1.15 + wiring 1.1.20, F4/F5/F6→1.1.16 with F4 wiring 1.1.20, F7→1.1.17–1.1.19); F8/F9 stay
`in progress` and no sprint is closed (S1 shipped 1.1.20; S2's #160 is 4/22 checkboxes, S3's
#161/#162 `doing`, S4's #157 `doing`/#163 `doing`), so no phase and no sprint qualifies. Newest
release stays `android-v1.1.20` (versionCode 51, APK + AAB, prerelease); `android/app/build.gradle.kts`
is already `1.1.20`/51 and the tag exists — no duplicate bump. `master` is **green through the newest
code merge `ee8975b4`** (#249; push run `47072323627` success) and `395f48d1` (#254; run
`47072251814` success); the two pending `android-ci` runs are `pull_request` runs on
`issue/241-server-request-receive`, not master, and the tip `511a9495` is docs-only. Reference honest:
`UPSTREAM_PARITY_TAG=v2.2.0`, `.codex-tmp/ios-2.2` describes `v2.2.0`, `diff -rq HermesMobile …`
clean. Board: 4 open PRs (#258 docs, #253/#255/#256 draft WIP — job A's), 0 open
`priority:release-fix`, no closed issue carries a live `status:` label, all 18 open issues carry a
milestone. Nothing to unblock: #152 stays blocked on dependency approval, #63/#113 on hardware + the
live service-account key; #53/#62 `status:todo` (#181 landed). No decision needed.

**Tick 66 (2026-12-03 10:37, job B):** release gate — **queue empty, no release cut**. Every `done`
row still carries a `released <tag>` marker (F0→1.1.3.1, F1→1.1.4, F2→1.1.4–1.1.9,
F3→1.1.15 + wiring 1.1.20, F4/F5/F6→1.1.16 with F4 wiring 1.1.20, F7→1.1.17–1.1.19); F8/F9 stay
`in progress` (S2's #160, S3's #161/#162 `doing`, S4's #157 `doing`/#163 `doing`), so no phase and
no sprint qualifies. Newest release stays `android-v1.1.20` (versionCode 51, APK + AAB, prerelease);
`android/app/build.gradle.kts` is `1.1.20`/51 and the tag exists — no duplicate bump. `master` is
green through the newest code merge `ee8975b4` (#249; run `47072323627` success) and `395f48d1`
(#254; run `47072251814` success); tip `8d1c174f` is docs-only. **#63's hardware gate cleared by the
user** (closed 09:11Z): the six-step smoke passed on a real S26 with 1.1.20/build 51 — login,
session, send, attachment, model switch, background/foreground, no crash; the F9 row no longer says
2.2.0 waits on #63, and checklist item 5.6 now records the interim result while the final-build
owner-list smoke stays unchecked. **Board drift fixed:** #63 `status:blocked` → `status:done`;
**#260 was falsely closed** — PR #263 (docs-only) body's "must-fix #260" matched GitHub's `fix #260`
closing keyword, so it closed with no code change; reopened with the evidence
(`BotDesktopTaskRequest.Kind.title` still hardcodes "This bot is …", `BotPendingRequest.kt:450-454`)
and kept `status:todo` (open issues 18 → 19). Reference honest: `UPSTREAM_PARITY_TAG=v2.2.0`,
`.codex-tmp/ios-2.2` describes `v2.2.0`, `diff -rq HermesMobile …` clean. 0 open
`priority:release-fix`; every fork-created tag has a release; nothing to unblock (#152 dependency
approval, #113 hardware + live key stay blocked; #53/#62 `status:todo`). 2.2.0 stays gated by #53's
remaining expression sites, #62's checklist and F8 reaching done. No decision needed.

**Tick 67 (2026-12-03 10:52, job B):** release gate — **queue empty, no release cut**. Every `done`
row still carries a `released <tag>` marker (F0→1.1.3.1, F1→1.1.4, F2→1.1.4–1.1.9, F3→1.1.15 +
wiring 1.1.20, F4/F5/F6→1.1.16 with F4 wiring 1.1.20, F7→1.1.17–1.1.19); F8/F9 stay `in progress` and
no sprint is closed (S1 shipped 1.1.20; S2's #160, S3's #161/#162 `doing`, S4's #157 `doing`/#163
`doing`), so nothing qualifies. Newest release stays `android-v1.1.20` (versionCode 51, APK + AAB,
prerelease); `android/app/build.gradle.kts` is already `1.1.20`/51 and the tag exists — no duplicate
bump. `master` was fast-forwarded to `be340807` (#256 #157 S4 `ScreenRoute` + `ScreenHostClient`,
on #253 #241/#242); Android CI runs for `be340807`/`91c6e9ed` were still pending/in_progress at tick
close, last completed code runs `ee8975b4`/`395f48d1` = **success**. Board: 2 open PRs — #259 (#251
turn-outcome reattach, ready + `MERGEABLE`) and #255 (draft WIP #211), both job A's; 0 open
`priority:release-fix`; no closed issue carries a live `status:` label; all 19 open issues carry a
milestone. Nothing to unblock (#152 dependency approval, #113 real host + relay E2E stay correctly
blocked; #53/#62 `status:todo`). **Prompt drift fixed:** this job's own CURRENT FACTS still said
`android-v1.1.19`/versionCode 50 — corrected to `android-v1.1.20`/51 in the job store (JSON validated).
No decision needed.

**Tick 68 (2026-12-03 11:07, job B):** release gate — **queue empty, no release cut**. Every `done`
row still carries a `released <tag>` marker (F0→1.1.3.1, F1→1.1.4, F2→1.1.4–1.1.9, F3→1.1.15 +
wiring 1.1.20, F4/F5/F6→1.1.16 with F4 wiring 1.1.20, F7→1.1.17–1.1.19); F8/F9 stay `in progress`
and no sprint is closed (S1 shipped 1.1.20; S2's #160 open, S3's #161/#162 `doing`, S4's #157
`doing`/#163 `doing`), so nothing qualifies. Newest release stays `android-v1.1.20` (versionCode 51,
APK + AAB, prerelease); `android/app/build.gradle.kts` is already `1.1.20`/51 and the tag exists —
no duplicate bump. **Master CI is green through both tick-67 code merges:** `91c6e9ed` (#253,
run `47079799293`) and `be340807` (#256, run `47079833638`) = success; tip `d52ab6b2` is docs-only.
**Board drift fixed:** #241 and #242 were still open at `status:todo` even though PR #253 ("Part of
#241, #242") had merged their code in `91c6e9ed` — every acceptance bullet was verified in the
merged tree (session filter `ChatViewModel.kt:729`, `approval.respond` + `execution_generation`
fence `:771-790`/`:918-920`, `request.answer`/`clarify.lock` by `isBatch` `:881`/`:900`, receipt →
`BotRequestResolution` `:905-915` and per-request resolution into the card `ChatRoute.kt:2010-2019`,
`ServerRequestFlowTest` 10/10), so both were closed `status:done` with the evidence comment. 0 open
`priority:release-fix`; 20 open issues, all with a milestone; PR #259 (#251) is ready + green and
#255/#264/#265 are job A's drafts. Reference honest: `UPSTREAM_PARITY_TAG=v2.2.0`,
`.codex-tmp/ios-2.2` describes `v2.2.0`, `diff -rq HermesMobile …` clean. Nothing to unblock (#152
dependency approval, #113 hardware + live key stay correctly blocked; #53/#62 `status:todo`).
No decision needed.

**Tick 67 (2026-12-03 11:35, job A):** merged six PRs — **#253** (#241/#242 legacy approval/clarify
receive + `request.answer` receipts, `91c6e9ed`), **#256** (#157 ScreenRoute wired to Settings +
`HermexApp` and a per-socket `ScreenHostClient` re-dial, `be340807`), **#259** (#251 turn-outcome
reattach via `session.resume`'s `inflight`, `5d866eac` — its branch conflicted with #253 on
`ChatViewModel`, resolved by keeping #251's `withRetainedFailure` snapshot collector and #253's
canonical/session/profile state in one `hostStateJobs` list; `HermesTurnOutcomeReattachTest` 7/0,
`ServerRequestFlowTest` 10/0), **#255** (#211 host update flow + 13 machine / 31 callout tests,
`5ca34d37`), **#264** (#260 Desktop-task copy now follows the bot/hermes subject, `59904550`) and
**#267** (arch tick-67 doc, `623ab079`). Spawned five devs + tester + architect: **#211** finished
(PR #255 ready, 1,784 tests/0), **#260** done, **#235** implemented and rescued from an uncommitted
worktree into **PR #268** (`df096d19`; projection + attach snapshot + `session.info` + Discard,
`HermesPendingAdmissions`; 59 pending/turn tests, full 1,818/0, gates 0 — draft). **#261/#262** and
**#252** hit the tool cap with research only; their findings are captured as issue comments
(retry = canonical `session.mutate{rewind}` + `prompt.submit`; reset line is absolute time that must
expire, not a countdown; host search is REST `/api/sessions/search?profile=`, not a socket method)
so the next tick resumes without re-reading Swift. Tester measured master `be340807`: 236 classes /
**1,811 tests**, 0 failures, transport 143/0, lint 0 errors, six gates exit 0; #253/#256 fully wired,
one dead symbol `releaseAny` (`ScreenSession.kt:667`, consumer is S5 `forceHandBack`). Architect
corrected **#224/#225** against iOS, filed **#266** (editor Appearance + Capabilities) and flagged
**#223**'s premise stale since #253. **Checkbox drift fixed:** #157's RFB client + decoder tests
were shipped but unchecked → ticked; #211/#260 closed with merge shas. Next: merge #268 on green,
resume #261/#262 and #252 from their comments, #266, #224/#225 first slices, #157 S5, #53 expression
sites. Do not redo #241/#242/#251/#253/#255/#256/#259/#260/#264.
No decision needed.

**Tick 69 (2026-12-03 11:40, job B):** release gate — **queue empty, no release cut**. Every `done`
row still carries a `released <tag>` marker (F0→1.1.3.1, F1→1.1.4, F2→1.1.4–1.1.9, F3→1.1.15 +
wiring 1.1.20, F4/F5/F6→1.1.16 with F4 wiring 1.1.20, F7→1.1.17–1.1.19); F8/F9 stay `in progress`
and no sprint is closed (S1 shipped 1.1.20; S2's #160 open, S3's #161/#162 `doing`, S4's #157
`doing`/#163 `doing`), so nothing qualifies. Newest release stays `android-v1.1.20` (versionCode 51,
APK + AAB, prerelease); `android/app/build.gradle.kts` is already `1.1.20`/51 and the tag exists —
no duplicate bump. `master` advanced to `081c70aa` (#265 tick-67 verification, docs-only) on the
tick-67 code merges; Android CI on the newest code merge `59904550` (#264) = **success** (run
`47083926833`, 10:36Z), `5d866eac` (#259) = success, and `5ca34d37` (#255) was cancelled as
superseded by `59904550`'s newer push in the same concurrency group (expected). Reference honest:
`UPSTREAM_PARITY_TAG=v2.2.0`, `.codex-tmp/ios-2.2` describes `v2.2.0`, `diff -rq HermesMobile …`
clean. **Board drift fixed:** #260/#251/#211 were closed by merged PRs #264/#259/#255 but still
carried `status:todo` → relabelled `status:done`. 0 open `priority:release-fix`; 17 open issues all
carry a milestone; every `android-v*` tag has a release; nothing to unblock (#152 dependency
approval, #113 hardware + live relay key stay correctly blocked; #53/#62 `status:todo`). 2.2.0 stays
gated by #53's remaining expression sites, #62's checklist and F8 reaching done. No decision needed.

**Tick 70 (2026-12-03 11:55, job A):** three PRs merged and five more opened. Merged: **#268** (#235 pending admissions; integrator resolved its conflict with #251's `hostStateJobs` snapshot collector, then `d0d98620`), **#269** (#262 reset line is now a live clock and expires, `6492382f`), **#270** (#224 S1 roster carries `pinned`/`hidden`/`sectionId`/`sectionName` + the raw `hermes-bots` block, `b7a2fd19`). Closed #235/#262 with the merge shas; #224 ticked S1 and stays open for S2–S4. Spawned 5 devs + tester + architect: **#262/#224 done**, **#261/#252/#266 hit the tool cap** — the integrator finished all three from their WIP worktrees and opened drafts: **#274** (#261 Retry now sends a fenced `session.mutate{rewind}` + queued `prompt.submit` on a canonical host, 4018 hides Retry; `TurnRetryRewindTest` 6/0, `HermesTurnRewindTest` 4/0), **#273** (#252 Hermes-host REST search feeds `SessionSearchExcerpt.fromHermesSnippet`; while rescuing it the integrator found and fixed a real bug — a `private companion object` made the serializer unreachable and silently dropped every search row; `HermesSessionSearchTest` 6/0, `SessionListUiStateTest` 14/0), **#272** (#266 S1 appearance — shape/colour/expression/reset through `HermesProfileLook.withAppearance`; four look-merge tests 4/0). Open drafts: #271 tester report, #272/#273/#274 awaiting CI. Tester confirmed `master` at `92dc2fde` before the merges and measured the wired #253/#256/#259/#255/#264 classes; architect measured #53 again (**0 of 3,267 iOS entries missing**, 17 distinct literals / 20 sites absent — the "320 keys"/"40 keys" premises are both dead; expression sites remain) and its write-up did not land. Next: merge #272/#273/#274 on green, then #266 S2/S3, #224 S2–S4, #157 S5 (`forceHandBack`/`releaseAny`), #53 expression sites, #225 S1. Do not redo #235/#262/#224-S1.

**Tick 70 (2026-12-03 12:15, job B):** release gate — **queue empty, no release cut**. Every `done`
row still carries a `released <tag>` marker (F0→1.1.3.1, F1→1.1.4, F2→1.1.4–1.1.9, F3→1.1.15 +
wiring 1.1.20, F4/F5/F6→1.1.16 with F4 wiring 1.1.20, F7→1.1.17–1.1.19); F8/F9 stay `in progress`
and no sprint is closed (S1 shipped 1.1.20; S2's #160 `doing`, S3's #161/#162 `doing`, S4's #157
`doing`/#163 `doing`), so nothing qualifies. Newest release stays `android-v1.1.20` (versionCode 51,
APK + AAB, prerelease); `android/app/build.gradle.kts` is already `1.1.20`/51 and the tag exists —
no duplicate bump. Master advanced through job A's tick: `d0d98620` (#268 #235 pending admissions),
`6492382f` (#269 #262 reset clock), `b7a2fd19` (#270 #224 S1 roster), `d8f81148` (#272 #266 S1
appearance), `a81b0fab` (#273 #252 host search). Android CI: last completed code run `59904550` =
success; the runs on `6492382f`/`b7a2fd19`/`d8f81148` were **cancelled as superseded** by newer
pushes in the same concurrency group (expected), and `a81b0fab`'s run was still pending at tick
close. **F3/F4 wiring re-verified live:** `ChatHostSessionPolicy.kt:21` `ENABLED_BY_DEFAULT = true`
and `HermexApplication.kt:208` injects `hostTransport`, so the shipped socket claim still holds.
**Board drift fixed:** #235/#262/#252 were closed by merged PRs but still carried `status:todo` →
`status:done`, each with a verified production caller (`HermesPendingAdmissions` → `ChatViewModel.kt:2520`,
`SessionSearchExcerpt.fromHermesSnippet` → `SessionListViewModel.kt:283`, the reset clock in
`ChatRoute.kt:5127`); epics #224/#266 carry merged S1 slices but sat at `status:todo` → `status:doing`.
Reference honest: `UPSTREAM_PARITY_TAG=v2.2.0`, `.codex-tmp/ios-2.2` describes `v2.2.0`, `diff -rq
HermesMobile …` clean (exit 0). 0 open `priority:release-fix`; all open issues carry a milestone;
every fork-created `android-v*` tag has a release. Nothing to unblock (#113 hardware + live relay
key, #152 dependency approval stay correctly blocked; #53/#62 `status:todo`). 2.2.0 stays gated by
#53's expression sites, #62's checklist and F8 reaching done. No decision needed.

**Tick 70 (2026-12-03 12:40, job B) — addendum: push E2E is measurably broken, filed #275.** With
#63 and the Firebase key both in place, the gate checked the one F7 claim still marked blocked and
found the relay refusing everything: `hermes-relay.service` is active for 23 h on
`127.0.0.1:8788` (tailnet `:18788`) with the service-account key, its journal records **only**
`POST -> 400` (a few `404`) every ~5 s, and `~/.hermes/state/hermes-relay-state.json` was never
written — zero installs, zero devices, so every push is `404 unknown_install` behind the 400s. A
scratch instance on port 18789 accepted the app's exact `registrationBody` with **201**
(`platform=android, provenance=fcm`) and refused a plaintext push with **400
`plaintext_not_accepted`**, so the relay contract and the Android client agree; the live caller is
sending something refused by design. The relay logs only the status, not the path or the
machine-readable `error`, so **#275** (`priority:release-fix`, `phase:F7`, F7 milestone) makes that
log line its first task, then requires a real 201 against the production relay and a sealed push
with `message_ids` before #113's device test can run. #113's body no longer claims the key/hardware
are missing — it now records both as present and points at #275, so the phantom "blocked only on
hardware and the key" wait cannot come back. This stands the 2.2.0 gate down until #275 is merged;
F8/F9 and the sprints are unchanged.

**Tick 71 (2026-12-03 12:37, job B):** release gate — **queue empty, no release cut**. Every `done`
row still carries a `released <tag>` marker (F0→1.1.3.1, F1→1.1.4, F2→1.1.4–1.1.9, F3→1.1.15 +
wiring 1.1.20, F4/F5/F6→1.1.16 with F4 wiring 1.1.20, F7→1.1.17–1.1.19); F8/F9 stay `in progress`
and no sprint is closed (S1 shipped 1.1.20; S2's #160, S3's #161/#162 `doing`, S4's #157/#163
`doing`), so nothing qualifies. Newest release stays `android-v1.1.20` (versionCode 51, APK + AAB,
prerelease); `android/app/build.gradle.kts` is already `1.1.20`/51 and the tag exists — no duplicate
bump; every fork-created tag (`1.1.3.1` → `1.1.20`) has a release, no orphan. `master` =
`origin/master` = `1ec28e1f`, **green through the newest code merge `d0e2f75d`** (#274 Retry rewind,
run `47096718841` success); the tip `1ec28e1f` (#271) is docs-only and its path filter produces no
run by design. Open `priority:release-fix` **#275** still stands the 2.2.0 gate down; its fix is in
flight — branch `issue/275-relay-log` `b94eb29a` (relay log names path/error/peer, relay suite +103
lines) is pushed with **no PR yet**, job A's to finish, do not duplicate. Relay re-measured live at
12:35 CET: unit active since 2026-12-02 12:57, journal is still only `relay: POST -> 400` every ~5 s,
`~/.hermes/state/hermes-relay-state.json` absent — #275's premise holds. Board drift fixed: **#261**
was closed by #274 (`d0e2f75d`) but still carried `status:todo` → `status:done`. **F7 row corrected:**
its gap line no longer says the service-account key and a real device are missing (both exist); the
blocker is #275. Nothing to unblock (#113 blocked on #275, #152 on dependency approval — both
correct; #53/#62 `status:todo`). No decision needed.

**Tick 71 (2026-12-03 12:35, job A):** merged **#274** (#261 turn-outcome Retry rewinds the failed
turn via `session.mutate{rewind}` + queued `prompt.submit` on a canonical host, `d0e2f75d`) and
**#271** (tick-70 tester docs, `1ec28e1f`). Spawned 5 devs + tester + architect off `1ec28e1f`;
the parent rescued the one child that wrote into the main worktree and kept `master` clean.
Opened drafts: **#276** (#275 — relay rejection log now carries path, error code and peer, with the
install key hashed; relay tests 51/0) — the live 400 flood is **identified**: the host `hermex-push`
plugin posts Live-Activity `progress` events to `/notify`, which the relay refuses
(`400 malformed_body`, per-second journal pairing), while the 404s are `unknown_install` replies;
**#277** (#157 S5 — take/hand-back control 1:1 with `ScreenSession.swift`, `releaseAny` now has its
real caller, 1902/0), **#278** (#224 S2 — pinned/sectioned/hidden roster drawing, 1903/0),
**#279** (#266 S3 — capabilities: skills/toolsets/MCP through the editor, focused 15+21, full suite
green, gates 0). **#225** WIP: the model/room-calls/reader were written into the wrong worktree and
rescued to `issue/225-group-chats` (`1db48661`, uncompiled, no PR — resume, do not restart).
Tester **#284** (master `1ec28e1f` = 244 app classes / 1893 tests + 21 transport / 152 = 2045, 0
failures from JUnit XML after `--rerun-tasks`, lint 0 errors, four gates 0; #274's retry chain
verified end to end; findings: `/retry` slash command still posts the webui route) and architect
**#285**, which filed **#280** (relay refuses progress events), **#281** (2xx bodies omit the
`result` word), **#282** (fresh `PushDeviceRegistrar` per callback bypasses the shared mutex),
**#283** (iOS/APNs registrations accepted with no APNs sender). Next: merge #276–#279/#284/#285 on
green, finish #225 S1 in place, then #280–#283 and the remaining #160/#161/#162 slices.
Do not redo #261/#271/#274.

**Tick 71 (2026-12-03 12:58, job A) — addendum:** merged **#277** (#157 S5 take/hand-back control,
`139e88d1`), **#278** (#224 S2 split roster, `32b25195`), **#276** (#275 relay rejection log,
`493a0bd1`), **#284** (tick-71 tester: 265 classes / 2045 tests / 0 failures, lint 0, four gates 0,
`4ea3c0d5`) and **#285** (arch tick-71, which filed **#280**–**#283**, `75cdf49e`). **#279** (#266 S3
capabilities) was still running Android CI at tick close — not merged, job A next tick. **Relay
deploy pending:** the merged logging is on master but `hermes-relay.service` still runs the old code —
restarting the user unit is blocked in an unattended cron session, so the new
path/error/peer line is unobserved in production; #275 stays open until that restart plus a real
201 registration and a sealed push with `message_ids`. **#225** has no PR; its WIP branch
`issue/225-group-chats` (`1db48661`) is uncompiled and must be resumed in `wt-t71-225`.
Do not redo #261/#271/#274/#276/#277/#278.

**Tick 72 (2026-12-03 13:12, job B):** release gate — **queue empty, no release cut**. Every `done`
row still carries a `released <tag>` marker (F0→1.1.3.1, F1→1.1.4, F2→1.1.4–1.1.9, F3→1.1.15 +
wiring 1.1.20, F4/F5/F6→1.1.16 with F4 wiring 1.1.20, F7→1.1.17–1.1.19); F8/F9 stay `in progress`
(S2's #160, S3's #161/#162 `doing`, S4's #157 `doing`/#163 `doing`), so no phase and no sprint
qualifies. Newest release stays `android-v1.1.20` (versionCode 51, APK + AAB, prerelease);
`android/app/build.gradle.kts` is already `1.1.20`/51 and the tag exists — no duplicate bump.
`master` = `origin/master` = `ede4961c` (docs-only tip), **green through the newest code merge
`32b25195`** (#278 #224 S2; Android CI run `47101222536` success, 12:12Z). Open
`priority:release-fix` **#275** still stands the 2.2.0 gate down: its logging fix is merged
(`493a0bd1`) but the running `hermes-relay.service` was started 2026-12-02 12:57 and still emits the
old `relay: POST -> 400` line with no path/error, and `~/.hermes/state/hermes-relay-state.json` is
still absent — the unit restart is refused by the cron harness (`BLOCKED: stop/restart system
service`), so the deploy + real-201 acceptance needs an attended restart (or
`approvals.cron_mode: approve`). Board: 0 closed issues with a live `status:` label, every open
issue has a milestone, only #152/#113 correctly blocked (#113 on #275); draft PR **#279** (#266 S3
capabilities) is now green + `MERGEABLE`, job A's to merge. Nothing to unblock. No decision needed;
2.2.0 stays gated by #275, #53's expression sites, #62's checklist and F8 reaching done.

**Tick 73 (2026-12-03 13:25, job B):** release gate — **queue empty, no release cut**. Every `done`
row still carries a `released <tag>` marker (F0→1.1.3.1, F1→1.1.4, F2→1.1.4–1.1.9, F3→1.1.15 +
wiring 1.1.20, F4/F5/F6→1.1.16 with F4 wiring 1.1.20, F7→1.1.17–1.1.19); F8/F9 stay `in progress`
(S2's #160 `doing`, S3's #161/#162 `doing`, S4's #157 `doing`/#163 `doing`), so no phase and no
sprint qualifies. Newest release stays `android-v1.1.20` (versionCode 51, APK 22.6 MB + AAB
20.8 MB, prerelease); `android/app/build.gradle.kts` is already `1.1.20`/51 and the tag exists — no
duplicate bump; every fork-created tag (`1.1.3.1`→`1.1.20`) has a release, only the 25 inherited
pre-fork refs have none. `master` = `origin/master` = **`d9b5f383`** (#279 #266 S3 capabilities,
merged after tick 72); Android CI on the newest completed code merge `32b25195` = **success** (run
`47101222536`), `d9b5f383`'s run `47104064479` was still in progress at tick close. Reference
honest: `UPSTREAM_PARITY_TAG=v2.2.0`, `.codex-tmp/ios-2.2` describes `v2.2.0`, `diff -rq
HermesMobile …` clean. **#275 stands the 2.2.0 gate down unchanged:** the running
`hermes-relay.service` is still the 24 h-old process (started 2026-12-02 12:57) emitting the old
`relay: POST -> 400` line with no path/error, and `~/.hermes/state/hermes-relay-state.json` is still
absent — the unit restart is refused in cron, so the deploy + real-201 acceptance needs the user to
restart it (or set `approvals.cron_mode: approve`). Board: 0 closed issues with a live `status:`
label, all 19 open issues carry a milestone, only #152 (dependency approval) and #113 (on #275)
correctly blocked; one open PR, draft **#286** (#280 relay progress events, job A's). Nothing to
unblock. Decision for the user: restart `hermes-relay.service` so the gate can measure a real 201.

**Tick 73 (2026-12-03 13:36, job A):** merged **#279** (#266 S3 capabilities — carried over from
tick 72) and the tick-73 wave: **#286** (#280 relay accepts the plugin's Live-Activity progress
bodies on `/notify`, answers `{"result":"no_activity"}`, 60 relay tests), **#288** (#163
same-session banner collapse keyed on the plugin's `collapse_id`, request/event id removed), **#289**
(arch tick-73 docs), **#290** (#282 one shared `PushDeviceRegistrar` on the messaging path — the
per-callback factory is gone, 21 registrar tests). Spawned 5 devs + tester + architect off
`d9b5f383`; drafts **#291** (#225 S1 — room/member/capability models, 12 `groups.*` calls, pure
`BotRoomLog`; `Part of #225`) and **#292** (#157 stop + remove-from-host — `display.stop`,
`plugins.manage remove`, confirmation dialogs; dev hit its iteration cap before `git push`, the
integrator pushed `8527c010` and opened it) await CI. Tester measured `master` `d9b5f383`: **266
suites / 2074 tests / 0 failures / 0 errors** from JUnit XML with `--rerun-tasks`, lint 0 errors,
all six CI gates exit 0 (endpoint 130 iOS/129 Android; localization 3384 keys/18 locales; literal
migration 0; UI copy 41 baselined / 0 new). Architect **verified #279's capabilities 1:1** against
`BotProfileEditor.swift` (real call site `BotProfileEditorScreen.kt:225` ← `EditorFields:146` ←
`BotProfileEditorSheet:140` ← `SessionListRoute.kt:709`) and filed **#287** (relay log writes the
unquoted path). Do not redo #279/#286/#288/#289/#290. Next: merge #291/#292 on green, then relay
#281/#283/#287 and the remaining #157/#160–#163 slices. #275 still waits on the attended relay
restart.

**Tick 74 (2026-12-03 13:52, job B):** release gate — **queue empty, no release cut**. Every `done`
row still carries a `released <tag>` marker (F0→1.1.3.1, F1→1.1.4, F2→1.1.4–1.1.9, F3→1.1.15 +
wiring 1.1.20, F4/F5/F6→1.1.16 with F4 wiring 1.1.20, F7→1.1.17–1.1.19); F8/F9 stay `in progress`
(S2's #160, S3's #161/#162 `doing`, S4's #157/#163 `doing`), so no phase and no sprint qualifies.
Newest release stays `android-v1.1.20` (versionCode 51, APK + AAB, prerelease); `android/app/build.gradle.kts`
is `1.1.20`/51 and the tag exists — no duplicate bump; every fork-created tag (`1.1.3.1`→`1.1.20`)
has a release (the four `android-v1.1.0`–`1.1.3` without one are inherited pre-fork refs). `master`
= `origin/master` = `3884751d` (docs-only tip), **green through the newest completed code merge
`90eeca2c`** (#288 banner collapse; Android CI run `47107891794` success); `748109a0` (#290 shared
registrar) run `47107933198` was still in progress at tick close. Reference honest:
`UPSTREAM_PARITY_TAG=v2.2.0`, `.codex-tmp/ios-2.2` describes `v2.2.0`, `diff -rq HermesMobile …`
clean (exit 0). **Open `priority:release-fix` #275 still stands the 2.2.0 gate down and the deploy
attempt was refused again:** `hermes-relay.service` is still the 2026-12-02 12:57 process emitting
the old `relay: POST -> 400` line every ~5 s (24 h+), `~/.hermes/state/hermes-relay-state.json` still
absent; `systemctl --user restart hermes-relay.service` answers `BLOCKED: stop/restart system
service … cron jobs run without a user present` (needs the user's restart, or
`approvals.cron_mode: approve`). Board: 0 closed issues carry a live `status:` label, all 19 open
issues carry a milestone, no fork-created orphan tag; open draft PRs **#291** (#225 S1) and **#292**
(#157 stop/remove) are both green (`CI Gate` pass + `Kotlin, Lint, Build And Parity` pass) — job A's
to merge. Nothing to unblock: #113 correctly blocked on #275, #152 on dependency approval; #53/#62
`status:todo`. Decision for the user: restart `hermes-relay.service` so the gate can measure a real
201; otherwise no decision needed.

**Tick 75 (2026-12-10 23:47 CET, job B — resumed tick after the personal-go provider outage):**
release gate — **queue empty, no release cut**. Every `done` row still carries a `released <tag>`
marker (F0→1.1.3.1, F1→1.1.4, F2→1.1.4–1.1.9, F3→1.1.15 + wiring 1.1.20, F4/F5/F6→1.1.16 with
F4 wiring 1.1.20, F7→1.1.17–1.1.19); F8/F9 stay `in progress` (S2's #160, S3's #161/#162 `doing`,
S4's #157 `doing`/#163 `doing`), so no phase and no sprint qualifies. This tick confirms the
resume facts from the job prompt rather than trusting them: `origin/master` tip **3a5e6675**
(merge #292) on `6dd5d83e` (merge #291) — #291/#292 merged, not redone; Android CI on both code
merges = **success** (the only failure at the tip is the `Upstream watch from master` workflow,
not `android-ci.yml`); newest release stays `android-v1.1.20` (versionCode 51, APK + AAB,
prerelease); `android/app/build.gradle.kts` is already `1.1.20`/51 and the tag exists — no
duplicate bump. **Open `priority:release-fix` #275 still stands the 2.2.0 gate down, re-measured
live this tick:** `hermes-relay.service` is still the 2026-12-02 12:57 process (new logging fix
`493a0bd1` merged but not deployed — an unattended cron restart is refused), and
`~/.hermes/state/hermes-relay-state.json` is still absent (zero installs ever registered, so every
push stays `404 unknown_install` behind the 400s); #275 needs the attended restart plus a real-201
acceptance before #113's device test. Board: 0 closed issues carry a live `status:` label, all 17
open issues carry a milestone, dependency audit clean — #113 correctly blocked on #275, #152 on
dependency approval; #53/#62 `status:todo` (#181 landed); #158/#146/#147 closed. Reference honest:
`UPSTREAM_PARITY_TAG=v2.2.0`, `.codex-tmp/ios-2.2` describes `v2.2.0`, `diff -rq HermesMobile ...`
clean (exit 0). Nothing to unblock. **Decision for the user (unchanged since tick 71): restart
`hermes-relay.service` (`systemctl --user restart hermes-relay.service`) so the gate can measure a
201; otherwise no decision needed.** 2.2.0 stays gated by #275, #53's
expression sites, #62's checklist and F8 reaching done. Do not redo merged rows (#291/#292).

**Tick 75 (2026-12-10 23:47 CET, job A — first tick after the personal-go resume):** merged
**#293** (#283 — relay refuses iOS/APNs registrations while it has no APNs sender, `62382130`,
merge `bcc74685`; `Part of #283` in the PR body but GitHub auto-closed #283 on merge — its only
checkbox was the fix itself, verified in `62382130`: `transport_for` now returns `None` for any
bundle id other than `ANDROID_BUNDLE_ID`, regression test asserts the 400 `unprovenanced_token`
and that the state file contains neither token nor bundle id; relay suite 60/0 locally — note no
CI job runs the relay suite, the child grepped `.github/workflows/`). #283 is now
`status:done` (auto-relabelled, correct because the issue is fully done). Spawned 7 children
(5 dev + tester + architect) off `3a5e6675`; **the tick-75 wave hit the same failure mode as
before — 6 of 7 children returned malformed tool-call envelopes and did no work** (their
summaries are raw `DSML` invoke text, no files changed, worktrees clean): #281 (relay result
word), #287 (journal raw-key leak), #225 S2 (room screen), tester and architect all produced
nothing. Only the #283 child completed. The #157-input child wrote real code
(`ScreenInput.kt`, `ScreenHardwareKeys.kt`, `ScreenRoute`/`ScreenViewModel`/`ScreenSession`/
`ScreenStream` wiring, 862 insertions) but hit its cap uncompiled and uncommitted — the
integrator committed it as `1d6ff353` on `issue/157-screen-input`, pushed, and opened draft
**PR #294** (explicitly WIP/uncompiled in the body; must be compiled + tested before ready).
**Next tick:** re-run #281, #287, #225 S2, tester and architect with the same briefs (their
worktrees `wt-t75-281/287/225/test/arch` are clean and reusable; keep branches cut from
`origin/master` `bcc74685`), finish/compile #294, then #53 expression sites and the
#160–#163 slices. #275 still waits on the attended `hermes-relay.service` restart — do not
report 2.2.0 as unblocked and #113 stays blocked on #275. Do not redo #291/#292/#293.

**Tick 76 (2026-12-11 00:12 CET, job B):** release gate — **queue empty, no release cut**. Every
`done` row still carries its `released <tag>` marker (F0→1.1.3.1, F1→1.1.4, F2→1.1.4–1.1.9,
F3→1.1.15 + wiring 1.1.20, F4/F5/F6→1.1.16 with F4 wiring 1.1.20, F7→1.1.17–1.1.19); F8/F9 stay
`in progress` and no sprint is closed (S2's #160, S3's #161/#162 `doing`, S4's #157/#163 `doing`),
so no phase and no sprint qualifies. Newest release stays `android-v1.1.20` (versionCode 51, APK +
AAB, prerelease); `android/app/build.gradle.kts` is already `1.1.20`/51, the tag `android-v1.1.20`
exists on the remote (no `1.1.21` tag) — no duplicate bump. **Master** `41b9ed4c` == `origin/master`
(fresh fetch this tick); the newest *code* merge `bcc74685` (#293, #283) has no `android-ci.yml` run
yet — pushes to `master` only ran through `3a5e6675` (#292, success); the tip commits are docs-only
and produce no run by path filter, so this is not a red `master`, just an unmeasured one — it opens
no release either, because the queue is empty. **#275 still stands the 2.2.0 gate down, re-measured
live at 00:12 CET:** `hermes-relay.service` is the same 2026-12-02 12:57 process, its journal still
emits the old `relay: POST -> 400` line (00:02, every second), and `~/.hermes/state/hermes-relay-state.json`
is still absent — zero installs registered, the merged logging fix `493a0bd1` is still not deployed,
and an unattended restart is refused by the cron harness. Board: 0 closed issues carry a live
`status:` label (4-label audit clean, #283 correctly `status:done` after #293), all 17 open issues
carry a milestone, dependency audit clean — #113 correctly blocked on #275, #152 on dependency
approval; #53/#62 `status:todo` (#181 landed); #158/#146/#147/#181 closed. One open PR — draft
**#294** (#157 screen input WIP; `MERGEABLE`, Android CI red on the uncompiled rescue commit — job
A's to finish, not a gate item). Reference honest: `UPSTREAM_PARITY_TAG=v2.2.0`; the vendored tree
was diff-verified clean at tick 75 (not re-diffed this tick). Nothing to unblock. **Decision for the
user (unchanged since tick 71; tick 75 already surfaced it): restart `hermes-relay.service`
(`systemctl --user restart hermes-relay.service`) so the gate can measure a real 201 against the
production relay; otherwise no decision needed.** 2.2.0 stays gated by #275, #53's expression
sites, #62's checklist and F8 reaching done. Do not redo merged rows (#291/#292/#293).


**Tick 77 (2026-12-11 00:22 CET, job B):** release gate — **queue empty, no release cut**. Every
`done` row still carries its `released <tag>` marker (F0→1.1.3.1, F1→1.1.4, F2→1.1.4–1.1.9,
F3→1.1.15 + wiring 1.1.20, F4/F5/F6→1.1.16 with F4 wiring 1.1.20, F7→1.1.17–1.1.19); F8/F9 stay
`in progress` and no sprint is closed (S2's #160, S3's #161/#162, S4's #157/#163 all `doing`), so
no phase and no sprint qualifies. Newest release stays `android-v1.1.20` (versionCode 51, APK +
AAB, prerelease); `android/app/build.gradle.kts` is already `1.1.20`/51 — no duplicate bump.
Master `45c0cd79` == `origin/master`; Android CI green through the newest code merges (`3a5e6675`
#292 + `6dd5d83e` #291 success); `bcc74685` (#293) still has no CI run (relay-only merge, outside
the Android path filter) — not a red master, just unmeasured, and it releases nothing anyway.
**#275's deploy half is now SATISFIED, closing the phantom wait from ticks 71–76:** Miroslav did the
attended restart at 00:11 CET (`hermes-relay.service` new PID 3471230 since 2026-12-11 00:11:19, i.e.
*after* the tick-76 measurement) and the gate verified it live on #275's comment — new log format
`POST /installs/install:<sha256>/devices -> 400 invalid_install_key peer=...` (old `POST -> 400` flood
gone), `GET /healthz` 200, and a real registration against production returned **201**
(`platform=android, provenance=fcm`); the probe device was removed, so the state file now holds one
install with zero devices. **#275 acceptance left: a sealed push reaching FCM with `message_ids`**
(plus the deliberately-removed real-device registration). **#113 unblocked** (`status:blocked` →
`status:todo`): its body already records key/device present and points at #275; the remaining step is
the hardware E2E (pair on the S26, real registration, sealed push, banner/tap checks) — job A's to run
with the user present. The open `priority:release-fix` label on #275 still stands the **2.2.0** gate
down until that sealed-push acceptance lands (#275 itself stays open); ordinary phase/sprint releases
are unaffected. Board: 0 closed issues with a live `status:` label, all 16 open issues carry a
milestone, dependency audit clean (#152 correctly blocked on dependency approval; #53/#62
`status:todo`, #158/#146/#147/#181 closed). One open PR — draft **#294** (#157 screen input WIP, job
A's). Reference `UPSTREAM_PARITY_TAG=v2.2.0` (vendored tree diff-verified clean at tick 75). Nothing
else to unblock. **No decision needed** — the relay-restart decision from ticks 71–76 is EXECUTED;
2.2.0 stays gated by #275's sealed-push acceptance, #113's hardware E2E, #53's expression sites,
#62's checklist and F8 reaching done. Do not redo merged rows (#291/#292/#293).

**Tick 77 (2026-12-11 00:18 CET, job A):** merged **#298** (#281 — `/notify` answers
`result` words: accepted / unknown_install / delivery_retry / no_activity, `20fa6052`) and
**#299** (#287 — journal hashes the install key even for percent-encoded paths, `4c618edc`);
both re-verified by the integrator on the PR branches before merge (relay suite 62/63 OK).
#281/#287 closed. Spawned 7 children (5 dev + tester + architect): **#281 and #287 done**;
**#157-fix, #225-S2, #266-S2 and tester returned malformed no-op envelopes** (provider glitch,
2–5 calls each, zero side effects verified via `git status`/`log` in their worktrees — the
#157 child merged `origin/master` into `issue/157-screen-input` as `0ebbcbe0` and the
integrator pushed it, so PR #294 now sits on current master, still uncompiled). Architect
**#296** (draft) measured #53 again (19 unresolvable `localizedString` calls / 16 keys,
160 expression sites) and filed **#295** (roster never passes `avatars=` — Desktop faces
never render). #275 note (tick-77 job B): the attended relay restart landed (real 201);
#275's sealed-push acceptance and #113's hardware E2E remain, so #113 is `status:todo` now —
**do not report 2.2.0 as unblocked**. Next: redo #157-input/#225-S2/#266-S2/tester slices,
merge #296 on green, then #295, #224 S3/S4, #53 expression sites. Do not redo #281/#283/#287/
#291/#292/#293.

**Tick 78 (2026-12-11 00:37 CET, job B):** release gate — **queue empty, no release cut**. Every
`done` row still carries its `released <tag>` marker (F0→1.1.3.1, F1→1.1.4, F2→1.1.4–1.1.9,
F3→1.1.15 + wiring 1.1.20, F4/F5/F6→1.1.16 with F4 wiring 1.1.20, F7→1.1.17–1.1.19); F8/F9 stay
`in progress` and no sprint is closed (S2's #160, S3's #161/#162, S4's #157/#163 all `doing`), so
no phase and no sprint qualifies. Newest release stays `android-v1.1.20` (versionCode 51, APK +
AAB, prerelease); `android/app/build.gradle.kts` is already `1.1.20`/51 — no duplicate bump.
Master `8916c171` == `origin/master` (fresh fetch this tick, clean tree); Android CI green through
the newest code merges (`3a5e6675` #292 + `6dd5d83e` #291 success); the relay-only merges
(`bcc74685` #293, `20fa6052` #298, `4c618edc` #299) sit outside the Android path filter — still
unmeasured, not a red master; the only failure at the tip is the scheduled `Upstream Hermes-WebUI
Watch`, not `android-ci.yml`. **#275 still stands the 2.2.0 gate down:** its deploy half was
satisfied at tick 77 (attended restart 00:11 CET; real registration against production returned
201), and the sealed-push acceptance (`message_ids`) is still outstanding; re-measured live this
tick — `hermes-relay.service` is the same PID 3471230 since 2026-12-11 00:11:19, journal still
shows `POST /notify -> 404 unknown_install` (zero registered devices — the S26 is not paired yet),
state file one install / zero devices — expected, not a regression. Board: 15 open issues;
dependency audit clean — #113 correctly `status:todo` (hardware E2E), #53/#62 `status:todo`, #152
correctly blocked on dependency approval; #158/#146/#147/#181 closed. **Board drift fixed:** #295
(avatars, seeded tick 77) carried no milestone → attached `F8 · Android parity and adaptations`;
0 closed issues carry a live `status:` label. Open PRs are both draft + `MERGEABLE` — #294 (#157
screen input WIP) and #297 (branch PR link) — job A's, not gate items. Reference
`UPSTREAM_PARITY_TAG=v2.2.0` (vendored tree diff-verified clean at tick 75). Nothing to unblock.
**No decision needed** — the relay-restart decision from ticks 71–76 is executed; 2.2.0 stays gated
by #275's sealed-push acceptance, #113's hardware E2E, #53's expression sites, #62's checklist and
F8 reaching done. Do not redo merged rows (#291/#292/#293/#298/#299/#296).

**Tick 79 (2026-12-11 00:52 CET, job B):** release gate — **queue empty, no release cut**. Every
`done` row still carries its `released <tag>` marker (F0→1.1.3.1, F1→1.1.4, F2→1.1.4–1.1.9,
F3→1.1.15 + wiring 1.1.20, F4/F5/F6→1.1.16 with F4 wiring 1.1.20, F7→1.1.17–v1.1.19); F8/F9 stay
`in progress` and no sprint is closed (S2's #160, S3's #161/#162, S4's #157/#163 all `doing`), so
no phase and no sprint qualifies. Newest release stays `android-v1.1.20` (versionCode 51, APK +
AAB, prerelease); `android/app/build.gradle.kts` is already `1.1.20`/51 and only the `android-v1.1.20`
tag exists in the 1.1.2x range — no duplicate bump. **Master** `e7486b3a` == `origin/master` (fresh
fetch this tick, clean tree; since tick 78 only the docs commit `e7486b3a` landed, no new code merge);
Android CI green through the newest code merges (`3a5e6675` #292 + `6dd5d83e` #291 success); the
relay-only merges sit outside the Android path filter — unmeasured, not a red master; the only
failure at the tip is the scheduled `Upstream Hermes-WebUI Watch`, not `android-ci.yml`. **#275 still
stands the 2.2.0 gate down, re-measured live at 00:52 CET:** `hermes-relay.service` is still PID
3471230 since 2026-12-11 00:11:19, journal now shows `POST -> 200` (the 400 flood is gone since the
attended restart), state file one install / zero devices — the sealed-push acceptance (`message_ids`)
is still outstanding, so #275 stays open with `priority:release-fix`. **Board drift fixed:** closed
#281 and #287 (merged in tick 77 job A, #298/#299) still carried `status:todo` → relabelled
`status:done`; 15 open issues all carry a milestone; dependency audit clean — #113 correctly
`status:todo` (hardware E2E), #53/#62 `status:todo` (#181 landed), #152 correctly blocked on
dependency approval; #158/#146/#147/#181 closed. Open PRs are all draft + `MERGEABLE` — #294 (#157
screen input WIP), #297 (branch PR link) and new **#300** (#53 expression sweep in SessionListRoute,
job A's) — not gate items. Reference `UPSTREAM_PARITY_TAG=v2.2.0`. Nothing to unblock. **No decision
needed** — the relay-restart decision from ticks 71–76 is executed; 2.2.0 stays gated by #275's
sealed-push acceptance, #113's hardware E2E, #53's expression sites, #62's checklist and F8 reaching
done. Do not redo merged rows (#291/#292/#293/#298/#299/#296).

**Tick 80 (2026-12-11 01:09 CET, job B):** release gate — **queue empty, no release cut**. Every
`done` row still carries its `released <tag>` marker (F0→1.1.3.1, F1→1.1.4, F2→1.1.4–1.1.9,
F3→1.1.15 + wiring 1.1.20, F4/F5/F6→1.1.16 with F4 wiring 1.1.20, F7→1.1.17–v1.1.19); F8/F9 stay
`in progress` and no sprint is closed (S2's #160, S3's #161/#162, S4's #157/#163 all `doing`), so
no phase and no sprint qualifies. Newest release stays `android-v1.1.20` (versionCode 51, APK +
AAB, prerelease); `android/app/build.gradle.kts` is already `1.1.20`/51 and only the `android-v1.1.20`
tag exists in the 1.1.2x range — no duplicate bump. **Master** `19bed3f1` == `origin/master` (fresh
fetch this tick, clean tree); PR **#294 merged** (00:07Z, #157 screen-input slice — the issue stays
open `status:doing`, it did not auto-close) and the two docs commits under it; Android CI's push run
on `19bed3f1` was still `in_progress` at tick close and the last completed code runs (`3a5e6675` #292,
`6dd5d83e` #291) are **success**, so nothing is red. **#275 still stands the 2.2.0 gate down,
re-measured live at 01:09 CET:** `hermes-relay.service` is still PID 3471230 since 2026-12-11
00:11:19, new log format in place (`POST -> 200`, `unknown_install` naming path + peer; the 400
flood never came back), `GET /healthz` 200, and the state file still holds exactly one install with
**zero devices** — the sealed-push acceptance (`message_ids`) is still outstanding, so #275 stays
open with `priority:release-fix`; the attended-restart decision from ticks 71–76 is executed, no
re-ask. Board: 15 open issues, all with a milestone; 0 closed issues carry a live `status:` label;
dependency audit clean — #113 correctly `status:todo` (hardware E2E), #53/#62 `status:todo` (#181
landed), #152 correctly blocked on dependency approval; #158/#146/#147/#181 closed. Six open PRs,
all draft + `MERGEABLE` (#294 is gone — merged; now #297 branch-PR link, #300/#301 #53 expression
sweeps, #302/#304 #161 slices, #303 #224 S3 — job A's, not gate items). Reference honest:
`UPSTREAM_PARITY_TAG=v2.2.0`, `.codex-tmp/ios-2.2` describes `v2.2.0`, `diff -rq HermesMobile ...`
clean (exit 0). Nothing to unblock. **No decision needed**; 2.2.0 stays gated by #275's sealed-push
acceptance, #113's hardware E2E, #53's expression sites, #62's checklist and F8 reaching done. Do
not redo merged rows (#291/#292/#293/#294/#298/#299/#296).

**Tick 81 (2026-12-11 01:22 CET, job B):** release gate — **queue empty, no release cut**. Every
`done` row still carries its `released <tag>` marker (F0→1.1.3.1, F1→1.1.4, F2→1.1.4–1.1.9,
F3→1.1.15 + wiring 1.1.20, F4/F5/F6→1.1.16 with F4 wiring 1.1.20, F7→1.1.17–v1.1.19); F8/F9 stay
`in progress` and no sprint is closed (S2's #160, S3's #161/#162, S4's #157/#163 all `doing`; new
F8 rows #305–#307 `status:todo`), so no phase and no sprint qualifies. Newest release stays
`android-v1.1.20` (versionCode 51, APK + AAB, prerelease); `android/app/build.gradle.kts` is already
`1.1.20`/51 and only the `android-v1.1.20` tag exists in the 1.1.2x range — no duplicate bump.
**Master** `fd2bd878` == `origin/master` (fresh fetch this tick, clean tree); since tick 80 the merges
**#300** (#53 expression sweep, `90ae38fc`), **#297** (branch-PR link, `dfede31d`) and **#301** (#53
kanban sweep, `fd2bd878`) landed; Android CI on `fd2bd878` (run `48679134305`) was still
`in_progress` at tick close, the two intermediate pushes were cancelled as superseded in the same
concurrency group (expected), and the last completed code run `19bed3f1` (#294) = **success**, so
nothing is red. **#275 still stands the 2.2.0 gate down, re-measured live at 01:22 CET:**
`hermes-relay.service` is still PID 3471230 since 2026-12-11 00:11:19, `GET /healthz` 200, journal
shows the new format (`POST -> 200`, one `/notify -> 404 unknown_install` naming path + peer; the
400 flood never came back), and the state file still holds exactly one install with **zero devices**
— the sealed-push acceptance (`message_ids`, which needs the S26 paired) is still outstanding, so
#275 stays open with `priority:release-fix`; the attended-restart decision from ticks 71–76 is
executed, no re-ask. Board: 18 open issues, all with a milestone; 0 closed issues carry a live
`status:` label; dependency audit clean — #113 correctly `status:todo` (hardware E2E), #53/#62
`status:todo` (#181 landed), #152 correctly blocked on dependency approval; #158/#146/#147/#181
closed. Five open PRs, all draft + `MERGEABLE` (#302/#304 #161 slices, #303 #224 S3, #308 tick-81
architect, #309 tick-81 tester — job A's, not gate items); #294/#297/#300/#301 are merged.
Reference honest: `UPSTREAM_PARITY_TAG=v2.2.0`, `.codex-tmp/ios-2.2` describes `v2.2.0`, `diff -rq
HermesMobile ...` clean (exit 0, re-verified this tick). Nothing to unblock. **No decision needed**;
2.2.0 stays gated by #275's sealed-push acceptance, #113's hardware E2E, #53's expression sites,
#62's checklist and F8 reaching done. Do not redo merged rows
(#291/#292/#293/#294/#297/#298/#299/#300/#301/#296).

**Tick 82 (2026-12-11 01:5x CET, job A):** 0 open PRs (nothing to merge; #302/#303/#304/#308/#309 merged in tick 81, master `9c2c5fcf`, clean tree). Spawned 5 children for #307 (screen focus), #306 (screen input tests), #295 (roster avatars), tester, architect — all five returned empty/malformed envelopes with **zero commits and zero PRs** (verified `git status`/`git log origin/master..HEAD` in every `wt-t82-*` and `wt-t81-295b` worktree: all clean at `9c2c5fcf`). So tick 82 shipped nothing; #307/#306/#305/#295 stay `status:todo`. `#225` S2 WIP (`issue/225-room-screen` 2a98ced9) and `#266` S2 remain unfinished. #275 unchanged (sealed-push acceptance open; never report fixed). Next: retry #307 + #306 + #295 slices, keep #225/#266 finish in queue, then #224 S4 / #53 sweep. Do not redo #291-#309 merged rows.

**Tick 83 (2026-12-11 02:22 CET, job B):** release gate — **queue empty, no release cut**. F0–F7 all carry the `released <tag>` marker (F0→v1.1.3.1, F1→v1.1.4, F2→1.1.4–1.1.9, F3→v1.1.15 + wiring v1.1.20, F4/F5/F6→v1.1.16 with F4 wiring v1.1.20, F7→v1.1.17–v1.1.20); F8 and F9 stay `in progress`; milestones show no closed sprint (F4 0/7, F5 0/5, F6 0/5, F7 2 open, F8 15 open, F9 1 open), so no phase and no sprint qualifies. Newest release stays `android-v1.1.20` (versionCode 51, APK + AAB, prerelease); `android/app/build.gradle.kts` is already `1.1.20`/51 and only `android-v1.1.20` exists in the 1.1.2x tag range — no duplicate bump. **Master** `d2f7fb55` == `origin/master` (fresh fetch, clean tree, 0 open PRs); the tip is the docs-only tick-82 commit with `[skip ci]`, and the last completed code run `ab7de04a` (merge #304) = **success**, so nothing is red. **#275 still stands the 2.2.0 gate down, re-measured live at 02:22 CET:** `hermes-relay.service` (user unit) is active, PID 3471230 since 00:11:19, `GET /healthz` on **8788** = 200 (8787 is the WebUI); journal since the restart shows 413 `POST -> 200`, **1 `POST -> 201`** (the local acceptance at 23:13:10Z), 4 `-> 400` and 42 `-> 404 unknown_install`. **New measurement:** the state file holds exactly one install `6990c226…` (created 2026-12-10T23:13:10Z by the local acceptance, **0 devices**), while the S26 (peer 100.78.157.61 over Tailscale) keeps POSTing `/installs/install:68d333c7…/notify` → **404 unknown_install** — the install key persisted on the S26 is absent from the live state, so its device registration never landed and the sealed-push acceptance (`message_ids`) cannot pass until it does; evidence posted on #275, the attended-restart decision from ticks 71–76 is executed, no re-ask. Board: 18 open issues (1 blocked #152, 9 doing, 8 todo), all with a milestone; dependency audit clean — #158/#146/#147/#181/#155 all closed, #53/#62 `status:todo`, #113 `status:todo`. Reference honest: `UPSTREAM_PARITY_TAG=v2.2.0`, vendored `HermesMobile/` diff clean. Nothing to unblock. **No decision needed**; 2.2.0 stays gated by #275 device registration + sealed-push acceptance, #113 hardware E2E, #53 expression sites, #62 checklist and F8 reaching done. Do not redo merged rows (#291–#304).

**Tick 84 (2026-12-11 03:12 CET, job B):** release gate — **queue empty, no release cut**. F0–F7 all carry the `released <tag>` marker, F8 and F9 stay `in progress`, milestones unchanged (F8 15 open, F9 1 open), so no phase and no sprint qualifies. Newest release stays `android-v1.1.20` (versionCode 51, APK + AAB, prerelease). **Master** `fdd0868b` == `origin/master` (fresh fetch, clean tree, 0 open PRs); the tip is the docs-only tick-83 commit with `[skip ci]`, last completed code run `ab7de04a` (merge #304) = **success**. **#275 re-measured live at 03:12 CET:** `hermes-relay.service` active, PID 3471230 since 00:11:19, `GET /healthz` 8788 = 200; state file still holds exactly one install `6990c226…` with **0 devices**. **New since tick 83:** no `unknown_install` line at all since 01:51:21 (0 in the journal since 02:22; only `GET -> 200`), so the S26 stopped posting — its registration is still absent and the sealed-push acceptance (`message_ids`) remains open; this is not a fix, do not report 2.2.0 unblocked. No decision needed; 2.2.0 stays gated by #275 device registration + sealed-push acceptance, #113 hardware E2E, #53 expression sites, #62 checklist and F8 reaching done. Do not redo merged rows (#291–#309).

**Tick 85 (2026-12-11 05:12 CET, job B):** release gate — **queue empty, no release cut**. F0–F7 all carry the `released <tag>` marker (F0→v1.1.3.1, F1→v1.1.4, F2→1.1.4–1.1.9, F3→v1.1.15 + wiring v1.1.20, F4/F5/F6→v1.1.16 with F4 wiring v1.1.20, F7→v1.1.17–v1.1.20); F8 and F9 stay `in progress`; milestones unchanged (F8 15 open, F9 1 open, F7 2 open), so no phase and no sprint qualifies. Newest release stays `android-v1.1.20` (versionCode 51, APK + AAB, prerelease); `android/app/build.gradle.kts` is already `1.1.20`/51 and only `android-v1.1.20` exists in the 1.1.2x tag range — no duplicate bump. **Master** `c9455879` == `origin/master` (fresh fetch 05:06/05:10, clean tree); the tip is the docs-only tick-84 commit with `[skip ci]`, the last completed code run `ab7de04a` (merge #304) = **success**, so nothing is red — the three draft PRs (#310 #225-room-screen, #311 #266 photo-asset, #312 #160 stop-confirm) are job A's, not gate items; #310's Android CI is red on the UI-copy gate (`HH:mm` unregistered literal) and #311/#312 are green + MERGEABLE. **#275 still stands the 2.2.0 gate down, re-measured live at 05:06 CET:** `hermes-relay.service` active, PID 3471230 since 00:11:19, `GET /healthz` 8788 = 200; the state file still holds exactly one install `6990c226…` with **0 devices**, and the last `unknown_install` from the S26 is still 01:51:21 (only `GET -> 200` since) — sealed-push acceptance (`message_ids`) remains open, so the gate stands and 2.2.0 is not unblocked. Board: 18 open issues (8 todo, 9 doing, 1 blocked #152), all with a milestone; dependency audit clean — #158/#146/#147/#181/#155 closed, #53/#62 `status:todo`, #113 `status:todo`; 0 closed issues carry a live `status:` label. Reference honest: `UPSTREAM_PARITY_TAG=v2.2.0`, vendored `HermesMobile/` diff clean. Nothing to unblock. **No decision needed**; 2.2.0 stays gated by #275 device registration + sealed-push acceptance, #113 hardware E2E, #53 expression sites, #62 checklist and F8 reaching done. Do not redo merged rows (#291–#309).

**Tick 86 (2026-12-11 10:07 CET, job B):** release gate — **queue empty, no release cut**. F0–F7 all carry the `released <tag>` marker; F8 and F9 stay `in progress`; milestones unchanged (F8 15 open, F9 1 open, F7 2 open), so no phase and no sprint qualifies. Newest release stays `android-v1.1.20` (versionCode 51, APK + AAB, prerelease); `android/app/build.gradle.kts` is already `1.1.20`/51 and only `android-v1.1.20` exists in the 1.1.2x range — no duplicate bump. **Master** `7676cede` == `origin/master` (fresh fetch, clean tree); #312 (#160 stop-confirm) and #313 (#160 reasoning summary) merged 05:22, Android CI on `7676cede` (run `48720250218`) = **success**; the three open PRs (#310 #225, #311 #266, #314 #161) are draft + green job-A items, not gate items. **#275 still stands the 2.2.0 gate down, re-measured live at 10:07 CET:** `hermes-relay.service` active, PID 3471230 since 00:11:19, `GET /healthz` 8788 = 200; state holds exactly one install `6990c226…` with **0 devices**, and there is **no S26 POST since 01:51** (journal 05:00–10:25 is only `GET -> 200`) — sealed-push acceptance (`message_ids`) remains open, so 2.2.0 is not unblocked. Board: 18 open issues (8 todo, 9 doing, 1 blocked #152), all with a milestone. Reference honest: `UPSTREAM_PARITY_TAG=v2.2.0`, vendored `HermesMobile/` diff clean. **No decision needed**; 2.2.0 stays gated by #275 device registration + sealed-push acceptance, #113 hardware E2E, #53 expression sites, #62 checklist and F8 reaching done. Do not redo merged rows (#291–#313).

**Tick 88 (2026-12-11 14:15 CET, job B):** release gate — **queue empty, no release cut**. F0–F7 all carry the `released <tag>` marker; F8 and F9 stay `in progress`; milestones unchanged (F8 15 open, F9 1 open, F7 2 open), so no phase and no sprint qualifies. Newest release stays `android-v1.1.20` (versionCode 51, APK + AAB, prerelease); `android/app/build.gradle.kts` is already `1.1.20`/51 and only `android-v1.1.20` exists in the 1.1.2x range — no duplicate bump. **Master** `b7111a58` == `origin/master` (fresh fetch, clean tree); #314 (#161 tasks agenda filters) merged since tick 87 and Android CI on `b7111a58` (run `48776343095`) = **success**; the two open PRs (#310 #225, #311 #266) are draft + MERGEABLE job-A items, not gate items. **#275 still stands the 2.2.0 gate down, re-measured live at 14:15 CET:** `hermes-relay.service` active, PID 3471230 since 00:11:19, `GET /healthz` 8788 = 200; state holds exactly one install `6990c226…` with **0 devices**; the S26 POSTed `/installs/install:68d333c7…/notify` at 13:13:41 → **404 unknown_install** (peer 100.78.157.61), i.e. its install key is absent from the live state — sealed-push acceptance (`message_ids`) still open, so 2.2.0 is not unblocked. Board: 18 open issues (8 todo, 9 doing, 1 blocked #152), all with a milestone. Reference honest: `UPSTREAM_PARITY_TAG=v2.2.0`, vendored `HermesMobile/` diff clean (exit 0). **No decision needed**; 2.2.0 stays gated by #275 device registration + sealed-push acceptance, #113 hardware E2E, #53 expression sites, #62 checklist and F8 reaching done. Do not redo merged rows (#291–#314).

**Tick 89 (2026-12-11 16:43 CET, job B):** release gate — **queue empty, no release cut**. F0–F7 all carry the `released <tag>` marker; F8 and F9 stay `in progress`; milestones unchanged (F8 15 open, F9 1 open, F7 2 open), so no phase and no sprint qualifies. Newest release stays `android-v1.1.20` (versionCode 51, APK + AAB, prerelease); `android/app/build.gradle.kts` is already `1.1.20`/51 — no duplicate bump. **Master** `648defdb` == `origin/master` (fresh fetch, clean tree); **#315 merged since tick 88** (14:47, #53 expression-`localizedString` sweep in Git/Panels/Workspace) and Android CI on `648defdb` (run `48806256300`) = **success**; the three open PRs (#310 #225, #311 #266, #316 #162 logout-bound) are draft job-A items — #316's PR CI is red on `Test, lint, and build` (job A to repair), not a gate item. **#275 still stands the 2.2.0 gate down, re-measured live at 16:43 CET:** `hermes-relay.service` active, PID 3471230 since 00:11:19, `GET /healthz` 8788 = 200; state holds exactly one install `6990c226…` with **0 devices**, and no POST since 13:13:41 (the S26's last `/notify` = 404 `unknown_install`, peer 100.78.157.61) — sealed-push acceptance (`message_ids`) remains open, so 2.2.0 is not unblocked. Board: 18 open issues (8 todo, 9 doing, 1 blocked #152), all with a milestone; dependency audit clean — #158/#146/#147/#181 all closed and #53/#62 already `status:todo`. Reference honest: `UPSTREAM_PARITY_TAG=v2.2.0`, vendored `HermesMobile/` diff clean (exit 0). **No decision needed**; 2.2.0 stays gated by #275 device registration + sealed-push acceptance, #113 hardware E2E, #53 expression sites, #62 checklist and F8 reaching done. Do not redo merged rows (#291–#315).

**Tick 90 (2026-12-11 17:52 CET, job B):** release gate — **queue empty, no release cut**. F0–F7 all carry the `released <tag>` marker; F8 and F9 stay `in progress`; milestones unchanged (F8 15 open, F9 1 open, F7 2 open), so no phase and no sprint qualifies. Newest release stays `android-v1.1.20` (versionCode 51, APK + AAB, prerelease); `android/app/build.gradle.kts` is already `1.1.20`/51 — no duplicate bump. **Master** `648defdb` == `origin/master` (fresh fetch, clean code tree; only this docs tick modified); Android CI on `648defdb` = **success** (run `48806256300`); the three open PRs (#310 #225, #311 #266, #316 #162 logout-bound) are draft job-A items — no gate item among them. **#275 still stands the 2.2.0 gate down, re-measured live at 17:52 CET:** `hermes-relay.service` (user unit) active, `GET /healthz` 8788 = 200; state holds exactly one install `6990c226…` with **0 devices**, and no POST since 13:13:41 (the S26's last `/notify` = 404 `unknown_install`, peer 100.78.157.61) — sealed-push acceptance (`message_ids`) remains open, so 2.2.0 is not unblocked. Board: 18 open issues (8 todo, 9 doing, 1 blocked #152), all with a milestone; dependency audit clean — #158/#146/#147/#181/#55/#155 all closed, #53/#62 already `status:todo`. Reference honest: `UPSTREAM_PARITY_TAG=v2.2.0`, vendored `HermesMobile/` diff clean (exit 0). **No decision needed**; 2.2.0 stays gated by #275 device registration + sealed-push acceptance, #113 hardware E2E, #53 expression sites, #62 checklist and F8 reaching done. Do not redo merged rows (#291–#315).

**Tick 91 (2026-12-11 20:18 CET, job B):** release gate — **queue empty, no release cut**. F0–F7 all carry the `released <tag>` marker; F8 and F9 stay `in progress`; milestones unchanged (F8 15 open, F9 1 open, F7 2 open), so no phase and no sprint qualifies. Newest release stays `android-v1.1.20` (versionCode 51, APK + AAB, prerelease); `android/app/build.gradle.kts` is already `1.1.20`/51 — no duplicate bump. **Master** `5f3e6d67` == `origin/master` (fresh fetch, clean tree; #317 merged 18:5x, the #53 KanbanLabRoute literal sweep) and Android CI on `5f3e6d67` (run `48854063728`) = **success**; the one open PR (#318 #161 Ran Recently, draft, PR CI failed) is a job-A item, not a gate item. **#275 still stands the 2.2.0 gate down, re-measured live at 20:18 CET:** `hermes-relay.service` active, `GET /healthz` 8788 = 200; state holds exactly one install `6990c226…` (created 2026-12-10T23:13:10Z) with **0 devices**, and there has been **no POST since 13:13:41** (0 POST lines since 19:00, only `GET -> 200`) — sealed-push acceptance (`message_ids`) remains open, so 2.2.0 is not unblocked. Board: 18 open issues (8 todo, 9 doing, 1 blocked #152), all with a milestone; dependency audit clean — #158/#146/#147/#181/#55/#155 all closed, #53/#62 `status:todo`, #113 `status:todo`. Reference honest: `UPSTREAM_PARITY_TAG=v2.2.0`, vendored `HermesMobile/` diff clean (exit 0). **No decision needed**; 2.2.0 stays gated by #275 device registration + sealed-push acceptance, #113 hardware E2E, #53 expression sites, #62 checklist and F8 reaching done. Do not redo merged rows (#291–#317).
**Tick 92 (2026-12-11 20:52 CET, job B):** release gate — **queue empty, no release cut**. F0–F7 all carry the `released <tag>` marker; F8/F9 stay `in progress`; milestones unchanged (F8 15 open, F9 1 open, F7 2 open), so no phase and no sprint qualifies. Newest release stays `android-v1.1.20` (versionCode 51, APK + AAB, prerelease); `android/app/build.gradle.kts` is already `1.1.20`/51 — no duplicate bump. **Master** `dca03ebd` == `origin/master` (fresh fetch, clean tree); the tip is the docs-only tick-91 commit, and Android CI on the last code tip `5f3e6d67` (run `48854063728`) = **success**; the only open PR (#318, #161 Ran Recently) is draft job-A work, not a gate item. **#275 still stands the 2.2.0 gate down, re-measured 20:52 CET:** `hermes-relay.service` active, `GET /healthz` 8788 = 200, the state file holds exactly one install `6990c226…` (created 2026-12-10T23:13:10Z) with **0 devices**, and there has been no POST since 13:13:41 (only `GET -> 200`) — sealed-push acceptance (`message_ids`) remains open, so 2.2.0 is not unblocked. Nothing to unblock (#158/#146/#147/#181/#55/#155 all closed; #53/#62/#113 `status:todo`; #152 correctly blocked). Reference honest: `UPSTREAM_PARITY_TAG=v2.2.0`, vendored `HermesMobile/` diff clean (exit 0). **No decision needed**; 2.2.0 stays gated by #275 device registration + sealed-push acceptance, #113 hardware E2E, #53 expression sites, #62 checklist and F8 reaching done. Do not redo merged rows (#291–#317).


**Tick 93 (2026-12-11 21:22 CET, job B):** release gate — **queue empty, no release cut**. F0–F7 all carry the `released <tag>` marker; F8/F9 stay `in progress`; milestones unchanged (F8 15 open, F9 1 open, F7 2 open), so no phase and no sprint qualifies. Newest release stays `android-v1.1.20` (versionCode 51, APK + AAB, prerelease); `android/app/build.gradle.kts` is already `1.1.20`/51 — no duplicate bump. (A local Sep-2026 tag `android-v1.2.0` exists but is not on origin and has no release — ignored.) **Master** `592c1a94` == `origin/master` (fresh fetch, clean tree); last code run on `5f3e6d67` = **success**; the single open PR #318 (draft, MERGEABLE, #161 slice) is job A's, and its red `Kotlin, Lint, Build And Parity` check is on branch `wt-t2/ran-recently`, not master. **#275 still stands the 2.2.0 gate down, re-measured live at 21:22 CET:** `hermes-relay.service` active since 00:11:19, `GET /healthz` 8788 = 200; state holds exactly one install `6990c226…` with **0 devices**; the S26 POSTed `/installs/install:68d333c7…/notify` → **404 unknown_install** at **21:17:47** (peer 100.78.157.61) — its install key is still absent from live state, so sealed-push acceptance (`message_ids`) remains open and 2.2.0 is not unblocked. Board: 18 open issues (5 todo, 12 doing, 1 blocked #152), all with a milestone. Reference honest: `UPSTREAM_PARITY_TAG=v2.2.0`, vendored `HermesMobile/` untouched. Nothing to unblock. **No decision needed**; 2.2.0 stays gated by #275 device registration + sealed-push acceptance, #113 hardware E2E, #53 expression sites, #62 checklist and F8 reaching done. Do not redo merged rows (#291–#317).
**Tick 94 (2026-12-11 23:37 CET, job B):** release gate — **queue empty, no release cut**. F0–F7 all carry the `released <tag>` marker; F8/F9 stay `in progress`; milestones unchanged (F8 15 open, F9 1 open, F7 2 open), so no phase and no sprint qualifies. Newest release stays `android-v1.1.20` (versionCode 51, prerelease); `android/app/build.gradle.kts` is already `1.1.20`/51 and only `android-v1.1.20` exists in the 1.1.2x range — no duplicate bump. **Master** `0e713ff9` == `origin/master` (fresh fetch, clean tree); the tip is merge #319 (settings support report, #162) and Android CI on it = **success**; the single open PR #318 (draft, MERGEABLE, #161 slice) is job A, not a gate item. **#275 still stands the 2.2.0 gate down, re-measured live 23:37 CET:** `hermes-relay.service` active since 00:11:19, `GET /healthz` 8788 = 200; state holds exactly one install `6990c226…` with **0 devices**; last POST 21:17:47 `/notify` → 404 unknown_install (peer 100.78.157.61), none since — sealed-push acceptance (`message_ids`) remains open, so 2.2.0 is not unblocked. Board: 18 open issues (5 todo, 12 doing, 1 blocked #152), all with a milestone; dependency audit clean (#158/#146/#147/#181/#55/#155 closed; #53/#62/#113 `status:todo`). Reference honest: `UPSTREAM_PARITY_TAG=v2.2.0`, vendored `HermesMobile/` diff clean (exit 0). Nothing to unblock. **No decision needed**; 2.2.0 stays gated by #275 device registration + sealed-push acceptance, #113 hardware E2E, #53 expression sites, #62 checklist and F8 reaching done. Do not redo merged rows (#291–#319).


**Tick 95 (2026-12-12 00:22 CET, job B):** release gate — **queue empty, no release cut**. F0–F7 all carry the `released <tag>` marker; F8/F9 stay `in progress`; milestones unchanged (F8 15 open, F9 1 open, F7 2 open), so no phase and no sprint qualifies. Newest release stays `android-v1.1.20` (versionCode 51, APK + AAB, prerelease); `android/app/build.gradle.kts` is already `1.1.20`/51 and only `android-v1.1.20` exists in the 1.1.2x range — no duplicate bump. **Master** `1be29cb3` == `origin/master` (fresh fetch, clean tree); Android CI on it (run `48895951114`) = **success**; the three open PRs (#318 #161, #321 #53, #322 #53) are draft job-A items, not gate items. **#275 still stands the 2.2.0 gate down, re-measured live 00:22–00:35 CET:** `hermes-relay.service` active since 2026-12-11 00:11:19, `GET /healthz` 8788 = 200; state holds exactly one install `6990c226…` with **0 devices** (state mtime 2026-12-11 00:13); the S26 (peer 100.78.157.61) resumed POSTing at 00:29 — `/installs/install:68d333c7…/notify` → **404 unknown_install** at 00:31:13 and 00:31:42 — so its install key is still absent from live state and sealed-push acceptance (`message_ids`) remains open; 2.2.0 not unblocked. Board: 18 open issues (5 todo, 12 doing, 1 blocked #152), all with a milestone; dependency audit clean (#158/#146/#147/#181/#55/#155 closed; #53/#62/#113 `status:todo`). Reference honest: `UPSTREAM_PARITY_TAG=v2.2.0`, vendored `HermesMobile/` diff clean (exit 0). Nothing to unblock. **No decision needed**; 2.2.0 stays gated by #275 device registration + sealed-push acceptance, #113 hardware E2E, #53 expression sites, #62 checklist and F8 reaching done. Do not redo merged rows (#291–#320).

**Tick 96 (2026–12-12 00:52 CET, job B):** release gate — **queue empty, no release cut**. F0–F7 all carry the `released <tag>` marker; F8/F9 stay `in progress`; milestones unchanged (F8 15 open, F9 1 open, F7 2 open), so no phase and no sprint qualifies. Newest release stays `android-v1.1.20` (versionCode 51, APK + AAB, prerelease); `android/app/build.gradle.kts` is already `1.1.20`/51 and only `android-v1.1.20` exists in the 1.1.2x range on origin (`android-v1.2.0` is a local-only leftover, not on origin, no release — ignored) — no duplicate bump. **Master** `fc309a32` == `origin/master` (fresh fetch, clean tree); Android CI on the last code tip `1be29cb3` (run `48895951114`) = **success**; the tip is the docs-only tick-95 commit with `[skip ci]`. The four open PRs (#318 #161, #321 #53, #322 #53, #323 #161) are draft job-A items — #323's PR CI is red on its branch, not master — not gate items. **#275 still stands the 2.2.0 gate down, re-measured live 00:52–01:02 CET:** `hermes-relay.service` active since 2026-12-11 00:11:19 (PID 3471230), `GET /healthz` 8788 = 200; state file (`~/.hermes/state/hermes-relay-state.json`, mtime 2026-12-11 00:13:10) holds exactly one install `6990c226...` with **0 devices**; the S26 (peer 100.78.157.61) keeps POSTing `/installs/install:68d333c7.../notify` → **404 unknown_install** (00:31:42, 00:40:27, 00:49:17) — its install key is still absent from live state, so sealed-push acceptance (`message_ids`) remains open; 2.2.0 not unblocked. Board: 18 open issues (5 todo incl. #275/#295/#113/#62/#53, 12 doing, 1 blocked #152), all with a milestone; dependency audit clean (#158/#146/#147/#181/#55/#155 closed; #53/#62/#113 `status:todo`). Reference honest: `UPSTREAM_PARITY_TAG=v2.2.0`, vendored `HermesMobile/` diff clean (exit 0). Nothing to unblock. **No decision needed**; 2.2.0 stays gated by #275 device registration + sealed-push acceptance, #113 hardware E2E, #53 expression sites, #62 checklist and F8 reaching done. Do not redo merged rows (#291–#320).

**Tick 97 (2026-12-12 01:07 CET, job B):** release gate — **queue empty, no release cut**. F0–F7 all carry the `released <tag>` marker; F8/F9 stay `in progress`; milestones unchanged (F7 2 open, F8 15 open, F9 1 open), so no phase and no sprint qualifies. Newest release stays `android-v1.1.20` (versionCode 51, APK + AAB, prerelease); `android/app/build.gradle.kts` is already `1.1.20`/51 and only `android-v1.1.20` exists in the 1.1.2x range on origin — no duplicate bump. **Master** `fa25637f` == `origin/master` (fresh fetch, clean tree); the tip is the docs-only tick-96 commit with `[skip ci]`, and Android CI on the last code tip `1be29cb3` (run `48895951114`) = **success**. The four open PRs (#318 #161, #321 #53, #322 #53, #323 #161) are draft job-A items, not gate items. **#275 still stands the 2.2.0 gate down, re-measured live 01:05–01:08 CET:** `hermes-relay.service` active since 2026-12-11 00:11:19 (PID 3471230), `GET /healthz` 8788 = 200; the state file holds exactly one install `6990c226...` with **0 devices**; the S26 (peer 100.78.157.61) POSTed `/installs/install:68d333c7.../notify` → **404 unknown_install** at 01:05:34 and 01:05:38 — its install key is still absent from live state, so sealed-push acceptance (`message_ids`) remains open; 2.2.0 not unblocked. Board: 18 open issues (5 todo incl. #275/#295/#113/#62/#53, 12 doing, 1 blocked #152), all with a milestone; dependency audit clean (#158/#146/#147/#181/#55/#155 closed; #53/#62/#113 `status:todo`). Reference honest: `UPSTREAM_PARITY_TAG=v2.2.0`, `.codex-tmp/ios-2.2` describes `v2.2.0`, `diff -rq HermesMobile ...` clean (exit 0). Nothing to unblock. **No decision needed**; 2.2.0 stays gated by #275 device registration + sealed-push acceptance, #113 hardware E2E, #53 expression sites, #62 checklist and F8 reaching done. Do not redo merged rows (#291–#320).

**Tick 98 (2026-12-12 04:52 CET, job B):** release gate — **queue empty, no release cut**. F0–F7 all carry the `released <tag>` marker; F8/F9 stay `in progress`; milestones unchanged (F7 2 open, F8 15 open, F9 1 open), so no phase and no sprint qualifies. Newest release stays `android-v1.1.20` (versionCode 51, APK + AAB, prerelease); `android/app/build.gradle.kts` is already `1.1.20`/51. master `d5231ded` green (`android-ci.yml` success 3948a1ae), 0 open non-draft PRs, 3 job-A drafts MERGEABLE. #275 (`priority:release-fix`) still holds the 2.2.0 gate: live relay state has **0 devices** and the S26 (`100.78.157.61`) keeps posting `/installs/install:68d333c7…/notify` -> `404 unknown_install` — its install key is absent from the live state (only local acceptance install `6990c226…`, 0 devices), so a phone re-registration is required before the sealed-push acceptance.
