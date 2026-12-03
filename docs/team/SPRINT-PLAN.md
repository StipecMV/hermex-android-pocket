# Sprint plan — parity audit as fuel for F8/F9

Status: framework (2026-12-02). The audit tables below are filled from the six-area
parity audit (`docs/porting/PARITY-AUDIT.md`) as its results land.

## Why this exists

On tick 32 the board had **no `status:todo` work left**: five open rows were all
`status:blocked` and `PHASES.md` recorded "release queue empty". A blocked board is
not an empty port — it is an unmeasured one. The audit measures iOS 2.2.0 against
the Android tree and turns every evidenced gap into a seeded issue, so job A always
has parity work to sprint on while the reference decision and hardware rows unblock.

## Rules

1. **One gap = one issue.** Title `port(<area>): <behaviour> [ios <sha-or-issue>]`,
   labels `status:todo` + `area:*` + `role:dev`, body carries the iOS evidence
   (file:line) and the Android state (`absent` or file+symbol).
2. **No invented behaviour.** A gap is only filed when the iOS source shows the
   behaviour. If the iOS behaviour is iOS-only (Share Extension, Live Activities),
   the issue is labelled `platform:ios-only` and lands in the F8 adaptation bucket,
   not as a parity gap.
3. **Sprints are phases, not new tracks.** Every sprint item belongs to F8
   (adaptations) or F9 (hardening) unless the audit proves it belongs to an earlier
   phase that is already `done` — then it is a `priority:release-fix` row.
4. **Seeding budget unchanged:** job A keeps taking at most 5 `status:todo` rows and
   spawning at most 8 children per tick. The audit only changes *what* is queued,
   never the tick budget.
5. **Blocked rows stay blocked.** #53/#62 wait on the reference decision (now
   approved: re-vendor to v2.2.0), #63/#113 wait on hardware + the live service
   account key. The audit must not re-file them under new numbers.

## Sprint sequence

| Sprint | Theme | Phase | Exit criterion |
|---|---|---|---|
| S1 | Host auth and Add Server | F8 | Dashboard and webui kinds are detected via `/api/status`; both sign-in methods work; push pairing succeeds on a dashboard host (#148) |
| S2 | Chat parity | F8 | Every audit gap in `ui/chat` closed; composer, attachments, tool calls, steering and regeneration match iOS |
| S3 | Settings, sessions, workspace, tasks, kanban | F8 | Audit gaps in those areas closed; tasks and insights surfaces either ported or recorded iOS-only |
| S4 | Push E2E and Android adaptations | F8 | #113 verified on a real device; widgets, foreground service and share intent match the iOS equivalents |
| S5 | Re-vendor, gates, 2.2.0 | F9 | Vendored reference at v2.2.0, both parity gates re-baselined, full release 2.2.0 published and `PORT COMPLETE` |

## Audit injection (filled per area)

Filled from `docs/porting/PARITY-AUDIT.md` (6 auditors, 118 evidenced gaps, 9 blockers).

| Area | Gaps | Blockers | Seeded |
|---|---|---|---|
| Settings / onboarding / auth | 24 | 2 | #148 (kind detection + dashboard username/password), #162 (rest of the area) |
| Chat | 26 | 0 | #160 (epic) |
| Bots | 19 | 3 | #153 roster→chat, #154 persona editor, #155 per-bot model |
| Sessions / workspace / tasks / kanban | 22 | 0 | #161 (epic) |
| Insights / Move / Screen / Skills / Memory / Share | 11 | 2 | #156 Move to Hermes, #157 Screen |
| Push / transport / networking | 16 | 2 | #158 dial /api/ws in chat, #159 enrollment prepares the host, #163 (notification layer) |

Sprint mapping: S1 = #148 + #158 + #159 (auth and the two dead transports, because
both are prerequisites for every host-side surface), S2 = #160 + #153–#155,
S3 = #161, S4 = #156/#157 + #163 + #113, S5 = re-vendor and 2.2.0.

**S1 released `android-v1.1.20`** (2026-12-03, job B): all three merged — #148 `0d608ab0`,
#158 `3f25ed6e` (chat dials `/api/ws`), #159 `b125178d` (enrollment prepares the host);
APK verified `versionCode 51 / versionName 1.1.20`. S2 is next and has no release yet.

Blocker note: #158 and #159 contradicted shipped promises — `PHASES.md` recorded the
socket as wired and the enable dialog promised plugin install + gateway restart. Both
were `priority:release-fix`; both merged (#180 `3f25ed6e`, #179 `b125178d`) and shipped
in `android-v1.1.20`, so neither label nor blocker remains. The chat and sessions audits hit their iteration
caps, so their counts are lower bounds, not totals.

## Ordering rule inside a sprint

Highest severity first (`blocker` → `parity` → `ui-only`), then smallest diff, so a
tick can close several rows and keep the release cadence (one RC per sprint that
lands user-visible work).
