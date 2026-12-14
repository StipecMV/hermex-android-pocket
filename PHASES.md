# PHASES — Hermex Pocket

Status of the port toward parity with the pinned iOS tag (`UPSTREAM_PARITY_TAG` = `v2.2.0`).
History lives in git log and merged PRs; this file is the current state only.

| Phase | Name | Status |
|---|---|---|
| F0 | Bootstrap (fork, toolchain, release plumbing, ledger seed) | done — released android-v1.1.3.1 |
| F1 | Triage (649 ledger rows, decisions log) | done — released android-v1.1.4 |
| F2 | WebUI layer fixes + polish (B1+B2, folded into F4) | done — released 1.1.4–1.1.9 |
| F3 | Transport `/api/ws` (`:core:hermes-transport`, #158 wiring) | done — released android-v1.1.15 + wiring 1.1.20 |
| F4 | Chat on Hermes host | done — released android-v1.1.16; socket wiring 1.1.20 |
| F5 | Bots | done — released android-v1.1.16 |
| F6 | Sessions / settings / workspace / kanban | done — released android-v1.1.16 |
| F7 | Push notifications (client + relay + FCM) | done — released android-v1.1.17–v1.1.19; host prep 1.1.20. Open: #113 hardware E2E, #275 live relay device registration |
| F8 | Platform adaptations + remaining parity (epics #157/#160–#163/#223–#225/#266) | in progress — see PLAN.md |
| F9 | Hardening & release 2.2.0 | in progress — see PLAN.md; final smoke #406, checklist #62 |
| — | Branch cleanup (only `master` remains) + Screen focus owner #307 (PR #417) | done — released android-v1.1.21 |
| — | Roster rooms #399 (PR #418) + scheduler stall #400 (PR #419) + section order #224 (PR #420) + neutral errors #411 (PR #422) | done — released android-v1.1.22 |
| — | Chat porty: #403 (PR #423) + #413 (PR #424) + #402 (PR #425) + #408 (PR #426) + #404 (PR #427) + #414 (PR #428) + #415 (PR #429) | done — released android-v1.1.23 |
| — | Screen testy #306 (PR #430) + Screen viewport #305 (PR #431) + Bot widget #405 (PR #432) | done — released android-v1.1.24 |
| — | User CA trust #435 (PR #436) + onboarding dashboard sign-in #434 (PR #437) | done — released android-v1.1.25 |

Rules: functional parity, not pixel parity; platform idioms replace iOS ones and
each deviation is recorded in `docs/porting/decisions.md`. Ledger:
`docs/porting/upstream-ledger.tsv` (649 rows). Version numbering skips `1.2.0`
(inherited upstream tag with no release) — bump `1.1.x`, land the final release on `2.2.0`.
Newest release: `android-v1.1.25` (versionCode 56, prerelease).
