# PHASES — Hermex Pocket

Status of the port toward parity with the pinned iOS tag (`UPSTREAM_PARITY_TAG`).

| Phase | Name | Scope | Status |
|---|---|---|---|
| **F0** | Bootstrap | fork, toolchain, green build, release plumbing, ledger seed — signed prerelease [`android-v1.1.3.1`](https://github.com/StipecMV/hermex-android-pocket/releases/tag/android-v1.1.3.1) (535 unit + 71 device tests, 0 failures) | **done** (2026-11-30) — released android-v1.1.3.1 |
| **F1** | Triage | 649 ledger rows → 5 buckets (`docs/porting/buckets.md`), acceptance criteria, per-row decisions log | **done** (2026-11-30) — released android-v1.1.4 |
| F2 | WebUI layer: fixes + polish | `fix`/`perf` rows for the existing SSE/webui client. **B1 closed** (10 rows: 4 ported, 2 skip-platform, 2 blocked-transport, 2 deferred). **B2 started** (chat, 97 rows): 16 triaged — 11 ported (MEDIA wrapping/inline-code, stale-runtime 409, attachment-only send, dismissable composer error, reasoning session scope, currency-vs-math, refused-steer queue, file-only mid-run routing, offline composer), 5 already-present (draft persistence included) | done — released 1.1.4–1.1.9 (B2 rows folded into F4) |
| — | **B2 triage hint** | `docs/porting/b2-triage.tsv` groups the remaining chat rows by iOS file shape (logic-or-ui 48, ui-only 21, host 12) as a hint only — path heuristics over-flag, so statuses change only on evidence |

| — | **B2 next up** | **superseded** — the B2 chat rows were folded into F4 and released in 1.1.16; do **not** redo them. New work comes from the F8/F9 backlog and the open issues only. | done |

| F3 | Transport `/api/ws` | `:core:hermes-transport` — **done**: JSON-RPC 2.0 frames, `HermesMethod`, `HermesCalls` (legacy + canonical), `gateway.ready` handshake, typed host events, heartbeat policy, replay window, ws-ticket/page-token upgrade auth, `client.capabilities` announcement after ready (#775), network-change probe (`HermesProbePolicy` 8 s deadline, `HermesSocketClient.probe()` with one shared ping, `HermesNetworkPath` dedup — iOS #1372), 74 unit tests. **Next**: F4 wires the socket into the chat repository and adds the Android `ConnectivityManager` callback | done (2026-12-01) — released android-v1.1.15 |
| F4 | Chat on Hermes host | chat parity 2.0–2.2 (stream, approvals, clarify, attachments, render). Socket wired into the chat repository (#2/#3); stream fixes merged: #32 replay dedupe, #31 drafts, approvals/clarify (#4), attachments (#5), #33–#35 (optimistic rows, redundant-write guard, serialized recovery — PR #83); `ConnectivityManager` callback through `HermesNetworkPath` probe is live | done (2026-12-02) — released android-v1.1.16 |
| F5 | Bots | Bot Screen, avatars, takeover. #36 approvals/questions/credential prompts, #37 tools/reasoning/work progress, #38 Desktop avatars + Profile identity (PRs #85/#86) and #39 tested-agent pin + untested-server warning (PR #93) all merged | done (2026-12-02) — released android-v1.1.16 |
| F6 | Sessions / settings / workspace / kanban | CRUD + state surfaces. #44 browsed Board restored per server (PR #90) and #45/#46 one shared model picker for composer, Default Model and Default Profile (PR #91) merged | done (2026-12-02) — released android-v1.1.16 |
| F7 | Push | client groundwork: pairing model, state machine, encrypted per-server store, host contract + tests ([`docs/porting/push-pairing-host-api.md`](docs/porting/push-pairing-host-api.md)); preview decryption and tap deep links ([`docs/porting/push-relay.md`](docs/porting/push-relay.md)); #48 honest relay docs, #50 device registration + Keystore credential (PR #98) merged, #51 connection-screen enablement (PR #100, merged). All five original F7 issues shipped in android-v1.1.16; delivery was then seeded as #110–#113. **2026-12-02 tick 21:** #119 merged (54054e7d) — push row seeded from the persisted pairing, notification gate applied; #118 relay intake and #115 stdlib relay are open but blocked by the inherited macOS `Build and Test` gate (cancelled after 15 min with zero steps); Firebase project `hermex-pocket` is live (`docs/porting/push-relay.md`, PR #120). Tester audit #123: the seam classes exist but **nothing constructs them** — `SettingsRoute.kt:187` still builds `HermesPushPairingSession.Unavailable()`, so the registrar has zero production call sites. **Tick 22:** #126 (CI-gate evidence) and #127 (verification report) merged; #128 constructs the registrar, the gate and the bot-turn relay site for #123; #118/#115/#108 remain blocked only by the macOS runner cancellation. #113 still needs the relay service-account key + real hardware. **Tick 24:** #141 wired — `Registrar` now takes the FCM token provider + host pairing read (`deviceRegistrationAvailable` follows both), `AppContainer.pushSession` supplies Firebase + `PushPairingHostApi` (PR #142, `2960a425`; 1193 app tests, lint 0). PR #131 rebased onto #139: `/notify` and the FCM sender both kept, 46 relay tests green, ready for review. #113 still needs the live service-account key + a real device | done (2026-12-02) — released android-v1.1.17 (intake #118, relay #115, wiring #128); the real `FirebaseMessagingService` + token reporting (#110) shipped in android-v1.1.18 |
| F8 | Platform adaptations | Glance widgets, foreground service, share intent, (Wear later). #52 the UI-copy CI gate merged (PR #99, baseline 44 literals); #54 streams shared attachments from the provider instead of buffering them (PR #105), #56 toolbar + home chrome triaged already-present (PR #103). #53 the 320-string migration is **held** — its branch imports the 326 keys, but the vendored reference is nine minor versions behind (see the reference note below). #55 blocked — its Move-to-Hermes report surface and the `session.workspace.move` call it edits are not ported (evidence: `docs/porting/decisions.md` § F8) | in progress |
| F9 | Hardening & release | signing, docs, parity report, F-Droid/Play. #61 parity report snapshot merged (PR #101: `docs/porting/PARITY-REPORT.md` + `scripts/parity_report.py`, counts recomputed from the ledger). **2026-12-02 tick 21:** #62 release checklist + changelog + store metadata landed as docs (`docs/release/2.2.0.md`, PR #121 — version bump and publish deliberately not done), #64 deviations consolidated into one 18-row table (`docs/porting/deviations.md`, PR #122), tick-21 test report merged (PR #124: 94 transport + 1147 app tests, lint 0 errors, 4 gates exit 0). **Tick 24:** #137 flake fix (PR #140, `dbf053e4`) proven — 30/30 class runs and a full suite at 1186/0 — and marked ready; master `a4988b35` measured locally green (1186/0, relay 29/29), but the flake is *not* fixed on master until #140 lands, so a local green is necessary but not sufficient. Baseline recorded in `docs/porting/verification-tick-24.md` | in progress (2.2.0 release gated by the reference decision below and #63 hardware smoke) |

Rules: functional parity, not pixel parity; platform idioms replace iOS ones and
each deviation is recorded. Details in [`PORTING.md`](PORTING.md) and
`docs/porting/`.

> **Blocking reference finding (2026-12-02, tick 8).** The vendored `HermesMobile/`
> tree is at **iOS 1.4** (last sync commit `ef7e3572 Merge upstream iOS 1.4`), not at
> `UPSTREAM_PARITY_TAG=v2.2.0`: `Networking/Endpoints.swift` differs from the v2.2.0
> checkout in 104 lines and `Resources/Localizable.xcstrings` holds 1223 entries
> against 3267 at the tag. Both parity gates therefore compare the port against a
> reference nine minor versions behind the target it claims. Options: **(a)** refresh
> the whole vendored tree to v2.2.0 and re-baseline endpoint parity and the
> localization catalog (honest; turns both gates red until the newly visible gaps are
> triaged into the ledger); **(b)** keep 1.4 as the real baseline and stop claiming
> v2.2.0 parity; **(c)** refresh per layer (endpoints now, catalog with #53, chat tree
> with F4 follow-up). Recommendation: **(a)**, run as one dedicated phase-gate job —
> it changes the denominator of the remaining port, so it does not belong inside a
> sprint tick. Until one is chosen, #53 stays held and no release may call itself
> 2.2.0 on the strength of the green parity gates.

Version numbering skips `1.2.0`: that tag is inherited from the upstream repo, points
at pre-fork code, and has no release — reusing it would publish the wrong commit. Bump
`1.1.x` and land the final release on `2.2.0`.
