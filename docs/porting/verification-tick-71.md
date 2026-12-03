# Tick 71 verification — 2026-12-03

Measured on `1ec28e1f` (docs merge #271; newest code merge `d0e2f75d` = #274 #261 retry rewind),
worktree `wt-t71-test`, branch `tests/tick-71`.

## Test totals

| Task | Result | Classes | Tests | Failures | Errors | Skipped |
|---|---|---|---|---|---|---|
| `:app:testDebugUnitTest --rerun-tasks` | BUILD SUCCESSFUL 8m24s, 40/40 tasks executed | 244 | 1893 | 0 | 0 | 0 |
| `:core:hermes-transport:test --rerun-tasks` | BUILD SUCCESSFUL 33s | 21 | 152 | 0 | 0 | 0 |
| **total** | | **265** | **2045** | **0** | **0** | **0** |

Counts read from `build/test-results/**/*.xml` suite attributes (265 files, all mtime this run);
`grep -l '<failure\|<error'` → 0 files. No `FROM-CACHE`, zero up-to-date tasks.

Lint (`:app:lintDebug`): **0 Error**, 1600 Warning, 1 Hint (UnusedQuantity 848,
TypographyEllipsis 623, Typos 69, UseKtx 20, GradleDependency 13, NewerVersionAvailable 8) —
identical to the tick-64/70 baseline.

## Parity gates (repo root, all exit 0)

- `ci/endpoint_parity.py --check` → 130 iOS paths, 129 Android paths (1 android-only, 2 iOS pending port).
- `ci/generate_android_localization_catalog.py --check` → 3384 keys from 3267 iOS entries, 18 locales.
- `ci/migrate_android_compose_literals.py --check` → verified.
- `ci/check_android_ui_copy.py` → 41 literals, 41 baselined, 0 new unregistered; 13 stale baseline entries.
- Gate self-tests: `endpoint_parity_test.py` 13 OK, `check_android_ui_copy_test.py` 23 OK.

## #274 (#261) caller audit — fully wired

- `ChatRoute.kt:1155` `onRetry = viewModel::retryTurn` → `ChatViewModel.kt:2776 retryTurn` →
  `retryHermesTurn` (`:2792`).
- `retryHermesTurn` posts `session.mutate{operation:"rewind", payload.target_message_id}` through
  `repository.callHostSocket` (`:2811-2812`, `HermesTurnRewind.kt:32-45`; fence params
  `profile/session_id/request_id/expected_revision/expected_generation`), then `prompt.submit`
  with `queued=true`, `submission_id`, `profile` (`:2848-2854`, `HermesTurnRewind.kt:53-61`).
- Reply plumbing: `HostChatSession.call` (`:282-312`, 4018-code-preserving) →
  `ChatRepository.callHostSocket` (`:338`) → `HostCallReply` (3 impls, all consumed at
  `:2813/:2824/:2829/:2855`).
- Fences populated from `session.resume` top-level `revision`/`execution_generation`
  (`ChatViewModel.kt:531-539`, collector `:1523`) — matches iOS `HermesConversation.swift:489/496`.
- Tests: `HermesTurnRewindTest` 4, `TurnRetryRewindTest` 6, both 0 failures.

## Findings (report-only)

1. **`/retry` slash command bypasses the rewind on a canonical host** — `ChatViewModel.kt:3452`
   `"retry" -> retryLastTurn()` → `ChatRepository.kt:381` → `Endpoint.RetrySession`
   `"/api/session/retry"`. iOS routes `/retry` through `retryHermesTurn` when a hermes turn
   exists (`ChatViewModel.swift:5680`). No canonical-host guard on `handleSlashCommand`
   (`:3408`). Real parity gap.
2. **No ViewModel-level test for `retryHermesTurn`** — only pure-helper/wire-shape tests; the
   two-call sequence, refusal→`uncuttableRetryRowId`, and cut-then-resent-failure draft restore
   are unpinned (harness exists: 59 files under `ui/chat`).
3. **Orphaned KDoc** at `TurnRetryRewind.kt:5-20` — a doc block followed by a second doc block on
   `TurnRetryRetryTarget`; the first documents nothing.
4. `HostChatSession.call` has no deadline: a silent host leaves `isRunningAction = true`
   (Retry disabled). Same shape as pre-existing `answerRequest` (`:254`), inherited, not new.

## Board hygiene

At measurement start: 88 closed / 14 open; 1 closed issue with a live status label (#261
`status:todo`, closed 11:31:11Z) — fixed during the tick, now `status:done`; 0 open issues
without a milestone (14/14: F8 11, F7 2, F9 1). No bulk edit performed.

## Composition since tick 70

Six code merges landed: #268/#235 pending admissions, #269/#262 reset clock, #270/#224 roster S1,
#272/#266 editor S1, #273/#252 host search, #274/#261 retry rewind — plus #271 docs. Tick-70's
red item (#235) is an ancestor; nothing from it is left open on master.
