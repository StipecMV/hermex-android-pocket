# Agent Remediation Plan — Fixing Agent Mistakes & Enforcing 1:1 iOS 2.2.0 Parity

Status: **ACTIVE / MANDATORY** (2026-12-02). Every PM tick (job A), release gate (job B),
and spawned subagent (`dev-*`, `tester`, `architect`) MUST follow this file before
picking new feature work.

---

## 1. Audit of What Agents Did Wrong (Root Causes)

Independent verification of git history (`1.1.3.1` → `1.1.19` → `3985d1e7`), worktrees,
and PRs revealed six systematic failure modes in how agents worked:

### Mistake 1 — "Seam-only / Dead-code" PRs counted as Done
Agents repeatedly built isolated classes with unit tests, merged them, closed the issue,
and declared phases `done` **without wiring a single production caller**:
- **F3 / F4 (`/api/ws` socket, #158):** `:core:hermes-transport` and `ChatHostTransport`
  were built and F3/F4 were marked `done`, while `ChatHostSessionPolicy.ENABLED_BY_DEFAULT = false`
  and `HermexApplication.chatRepository()` never injected a `hostTransport`. The shipping
  app still runs legacy SSE (`/api/chat/stream`).
- **F7 Push (1.1.16 → 1.1.18):** 1.1.16 shipped `HermesPushPairingSession.Unavailable()`
  hardcoded in `SettingsRoute.kt`; 1.1.17 shipped without `FirebaseMessagingService` or
  token requests; 1.1.19 stopped at `GET /api/plugins/hermex-push/pairing` without
  host plugin preparation (#159) or dashboard sign-in (#148).
- **#154 (`edit a bot's persona`):** PR #166 added only `HermesProfileCalls` in
  `:core:hermes-transport` (0 callers in `:app`), carried `Closes #154`, and auto-closed
  the issue while 955 lines of `BotProfileEditorScreen.kt` / `BotProfileEditorState.kt`
  sat uncommitted in `/home/hp-z6-workstation/workspace/wt-t37-154`.
- **#144 / #145 / #146 (`Move to Hermes`):** ~2,500 lines of RPC, scan, reconcile,
  runner, and Room journal merged into `master` with **zero production call sites**
  because agents forgot to flip `#147` (Compose screen + Settings entry) from
  `status:blocked` to `status:todo` after `#146` merged (`e32e2fec`).

### Mistake 2 — Inventing or Misreading Contracts Instead of 1:1 iOS Translation
- **#170 / #173 (`/api/status` classification):** The tick-37 architect misread
  `BotProtocol.swift:38-49` and wrote that HTTP `403` with a JSON body means "not a
  dashboard (webui gate)". The dev agent implemented that and locked it in with a test.
  In reality, iOS `HermesConnection.swift:655-665` body-classifies **only 401**; `403`
  and `5xx` throw `BotFailure.rejected(code)`. Tracked in **#176**.
- **#169 (`open a bot from the roster`):** The dev agent read `canonical_session` from
  REST `/api/profiles`, which never carries that field (it comes from gateway RPC
  `profiles.list`), so every tap on a bot row falls back to `BotChatTarget.Create` and
  starts a brand-new chat instead of resuming the bot's canonical conversation. Tracked
  in **#174**.
- **#172 (`MoveToHermesJournal` concurrency):** iOS isolates `MoveToHermesJournal` and
  `MoveToHermesRunner` on `@MainActor`. The Android port dropped actor isolation while
  keeping `val seq = written.size + 1` before a suspending DB insert across 4 parallel
  coroutines (`PER_SERVER = 4`), causing primary-key sequence collisions. Tracked in
  **#177**.

### Mistake 3 — Attempting Whole 20-Item Epics in One Subagent Run
In tick 39, dev children were handed epic issues `#161` (20 checkboxes) and `#162`
(19 checkboxes) without scoping to a single slice. Both children hit the 80-iteration
cap and left uncompiled WIP commits (`46769f5a`, `089f3672`).

### Mistake 4 — Uncommitted Work Stranded Across Ticks (`#158`, `#154`, `#155`)
When a child hits `max_iterations`, its work sits uncommitted in a worktree (`wt-t37-158`
has 21 modified + 8 untracked files for `/api/ws`; `wt-t37-154` has 4 untracked files;
`wt-t38-155` has 5 untracked files). Subsequent ticks either re-ran from scratch or
ran out of iterations again before committing and opening a PR.

### Mistake 5 — Stale "Waiting on Reference Decision" After User Approval
`PHASES.md` kept claiming that re-vendoring `HermesMobile/` from iOS `1.4` to `v2.2.0`
was awaiting a maintainer decision, keeping `#53` and `#62` blocked. **The user
explicitly approved both decisions on 2026-12-02:**
- **(a) Invert PR CI classifier:** Done and merged (`#143`, `8c0f58fb`).
- **(b) Re-vendor `HermesMobile/` to `v2.2.0`:** **APPROVED.** Must be executed as tracked
  work so the endpoint and localization parity gates measure against real `v2.2.0`.

---

## 2. Mandatory Remediation Queue (Fix First — Before New Features)

Job A MUST prioritize these items in order before picking generic backlog items.

**Queue status — COMPLETE (verified 2026-12-03, tick 47 job B).** Every row below is merged,
tested and closed; do **not** resume those worktrees or re-open those issues. Merge shas:
#158 `3f25ed6e` · #159 `b125178d` · #176 `ae17782b` · #177 `bf7a78be` · #174 `a1acbee8` ·
#154 `c74a7fc4` · #147 `56872f38` · #155 `e60fc74c` · #181 `86680499`. The only 2.2.0 gates
left are #53 (re-scoped by measurement to 40 missing keys + 138 expression sites), #62
(checklist) and #63 (real-device smoke).

| Priority | Issue | Worktree / Branch | Required Action (all done — kept for the record) |
|---|---|---|---|
| **P0-1** | **#158** — Chat must dial `/api/ws` gateway | `/home/hp-z6-workstation/workspace/wt-t37-158` (`issue/158-ws-gateway`) | Resume existing worktree (408 LOC + 8 new files already written). Verify compile + unit tests, ensure `HermexApplication` injects `hostTransport`, flip host-socket policy on for `.hermes` servers, commit, push, open PR. Unblocks `#155`. |
| **P0-2** | **#159** — Push enrollment prepares host | `/home/hp-z6-workstation/workspace/wt-t37-159` (`issue/159-push-enrollment`, **PR #179**) | Check CI on PR #179 (`72ec7739`, 1364 local tests pass). Mark PR ready / merge when green and close `#159`. |
| **P0-3** | **#176** — Fix `/api/status` 403/5xx classification | new branch off `master` | Fix `AuthRepository.probeHost` + `HermesApiClient.hostStatus` so only HTTP 401 is body-classified; 403/5xx throw `ApiError.Http` per `HermesConnection.swift:655-665`. Update `AuthRepositoryTest` & `AddServerProbeTest`. |
| **P0-4** | **#177** — Fix `MoveJournalDatabase` sequence race | new branch off `master` | Guard `append` + sequence allocation in `MoveJournalDatabase` with a `Mutex` (mirroring iOS `@MainActor` serialization) and add a concurrent-append regression test. |
| **P0-5** | **#174** — Bot roster tap must resume canonical session | new branch off `master` | Fix bot roster / profile loading so `canonical_session` is populated (or resolved as iOS `BotInbox.swift` does) instead of always falling through to `BotChatTarget.Create`. |
| **P0-6** | **#154** (Reopened) — Wire `BotProfileEditorScreen` UI | `/home/hp-z6-workstation/workspace/wt-t37-154` (`issue/154-bot-persona`) | Rebase `wt-t37-154` onto `master`, wire `BotProfileEditorScreen` + `BotProfileEditorState` + `HermesSocketProfileCalls` into `BotsPreviewScreen` / navigation so a user can actually open and save bot persona edits. |
| **P0-7** | **#147** (Unblocked) — Move to Hermes Compose screen + Settings entry | new branch off `master` | Connect the already-merged scan/reconcile (`#150`) and runner/journal (`#172`) to a Compose screen and Settings entry matching `MoveToHermesView.swift`. Once merged, unblock `#55`. |
| **P0-8** | **#155** — Per-bot default model & provider | `/home/hp-z6-workstation/workspace/wt-t38-155` (`issue/155-bot-model`) | Once `#158`/`#154` land, resume `wt-t38-155` (5 files already drafted), wire into bot editor UI, test, and open PR. |
| **P1-1** | **Re-vendor `HermesMobile/` to `v2.2.0` (#180)** | dedicated branch `chore/revendor-ios-2.2.0` | Copy `.codex-tmp/ios-2.2/HermesMobile*` into the repo's vendored reference, update `ci/endpoint_parity.py` & localization catalog baselines, and unblock `#53` and `#62`. |

---

## 3. Iron Rules for Every Subagent (No Exceptions)

1. **No dead-code PRs:** Every feature PR MUST wire its new classes into the real app
   composition root (`HermexApplication`, `*Route`, `*ViewModel`, or `*Repository`).
   Tester and Architect agents must grep `android/app/src/main` for callers of every
   newly added class; if a user-facing issue has 0 production callers, the issue MUST
   stay open (or be reopened).
2. **1:1 iOS behaviour only:** Read `.codex-tmp/ios-2.2/HermesMobile/...` before writing
   a single line of Kotlin. Never invent status-code rules, fallback heuristics, or UI
   flows that are not in the Swift source.
3. **One slice per PR on epics (`#160`, `#161`, `#162`, `#163`):** Never attempt an
   entire epic in one subagent run. Pick **1–2 related checkboxes**, implement them
   end-to-end with tests, use `Part of #<epic>` in the PR body (**never** `Closes #<epic>`
   until the last checkbox is done), and tick the completed checkbox on the epic issue.
4. **Commit early in worktrees:** When a dev child has compiling code, it MUST `git add`
   and `git commit` **before** running the full 4-minute unit test suite so that hitting
   `max_iterations` during Gradle execution never leaves untracked files behind.
5. **Convert green Draft PRs to Ready & Merge:** Job A must check both open and draft PRs
   from previous ticks; if a draft PR has green `PR CI` and green `Android CI` (and is
   not a `wip:` uncompiled commit), mark it ready (`gh pr ready <n>`) and merge it.
