# Verification — tick 51 (2026-12-03 05:35–06:45 UTC)

Measured by the tester agent in `wt-t51-test` on `tests/tick-51`, branched from
`origin/master` and rebased onto it before this file was written.

## Environment

- Repo: `StipecMV/hermex-android-pocket`
- Master measured: `327add8b` (`docs(phases): tick 50 (job B) …`) — docs-only on code head
  `a55c0b13` (merge of #217, archive Undo). `origin/master` advanced to `81907aa8`
  (`docs(phases): tick 51 (job B) … [skip ci]`) during the run; that tip is **docs-only**,
  so the code measured below is byte-identical to current master's code head.
- Worktree: `wt-t51-test`, branch `tests/tick-51`
- `ANDROID_HOME=/home/hp-z6-workstation/Android/Sdk` — a fresh worktree has no
  `android/local.properties` (it is gitignored), so Gradle fails with
  "SDK location not found" until the env var is exported or the file is copied.
- Modules (`android/settings.gradle.kts:18-19`): `:app`, `:core:hermes-transport`.
  **No `:tools` or relay Gradle module exists**, so there is no relay module test task to run.

## Test suite — green, not cached

Command: `./gradlew :core:hermes-transport:test :app:testDebugUnitTest --rerun-tasks :app:lintDebug`

- **BUILD SUCCESSFUL in 7m 18s**, 42 actionable tasks: 42 executed. No `--continue` was
  needed; both test tasks and lint ran in one pass.
- Gradle's own per-task totals were outside the tail window I captured, so the counts below
  come from enumerating the JUnit XML (suite attributes and `<testcase>` elements agree
  exactly):

| Task | Classes | Tests | Failures | Errors | Skipped |
|---|---|---|---|---|---|
| `:app:testDebugUnitTest` | 217 | 1669 | 0 | 0 | 0 |
| `:core:hermes-transport:test` | 17 | 120 | 0 | 0 | 0 |
| **Total** | **234** | **1789** | **0** | **0** | **0** |

- Executed, not cached: `--rerun-tasks` forced re-execution, XML mtimes are 06:36–06:38
  local and the newest suite carries `timestamp="2026-12-03T05:37:59.376Z"` (run start was
  05:35), i.e. inside this run. No `FROM-CACHE` line appeared for either test task.
- Tick-48's red transport test (`HermesEventParserTest.anUnknownEventIsKeptRatherThanDropped`)
  is fixed: #219 (`2120cc66`) gave the test a genuinely unknown fixture. Transport is
  120/120 green.
- Lint (`:app:lintDebug`, `app/build/reports/lint-results-debug.txt`): **0 errors,
  1599 warnings, 1 hint** — unchanged from tick-48, so the merges since then added no new
  lint debt.

## Parity gates — all exit 0

| Gate | Exit | Headline |
|---|---|---|
| `ci/endpoint_parity.py` | 0 | 125 iOS / 123 Android paths; 1 android-only (`/api/session/usage`), 3 iOS pending port (`/api/crons/recent`, `/api/provider/quota`, `/api/session/duplicate`) |
| `ci/generate_android_localization_catalog.py --check` | 0 | 3363 Android keys from 3267 iOS entries, 18 locales |
| `ci/migrate_android_compose_literals.py --check` | 0 | all catalog-backed Compose literals localized |
| `ci/check_android_ui_copy.py` | 0 | 41 literals found, 41 baselined, 0 new unregistered strings in 27 Compose files; 13 stale baseline entries (prune with `--update-baseline`) |

Key count is 3363 (tick-48: 3357), i.e. +6 from the two i18n/copy merges (#212, #213).

## Dead-code audit — user-facing features

All greps are over `android/app/src/main`. Definition file:line → first production caller.

| Feature | Definition | Production call site | Verdict |
|---|---|---|---|
| Session archive Undo | `ui/sessions/SessionListViewModel.kt:108` (`data class SessionArchiveUndo`), window at `ui/sessions/SessionArchiveUndoWindow.kt:20` | produced `SessionListViewModel.kt:1017`; state field `:126`; undo action `:1033` wired at `SessionListRoute.kt:401` → rendered `SessionListRoute.kt:973-974` | **wired** |
| Move to Hermes screen | `ui/move/MoveToHermesRoute.kt:62` | nav destination `ui/HermexApp.kt:579` | **wired** |
| Move to Hermes Settings entry | `ui/settings/SettingsRoute.kt:2700` (`SettingsMoveToHermes`), section const `:2692` | `SettingsRoute.kt:605-606` inside the live Settings list; callback passed from `HermexApp.kt:562` | **wired** |
| Bot persona editor screen | `ui/bots/BotProfileEditorScreen.kt:56,63` — the file is `BotProfileEditorScreen.kt` but the composables are `rememberBotProfileEditorState` / `BotProfileEditorSheet`; no symbol literally named `BotProfileEditorScreen` exists | `ui/sessions/SessionListRoute.kt:695` (state), `:702` (sheet), fed by the roster Edit action `:685` | **wired** (name drift only) |
| Per-bot model sheet | `ui/bots/BotModelSheet.kt:60` | `ui/sessions/SessionListRoute.kt:729` (opened from the editor's Model row, `:715`) | **wired** |
| Session seen / attention | `ui/sessions/SessionSeen.kt:20` (`internal object SessionSeen`); attention `SessionListViewModel.kt:228` (`attentionStateFor`) | `SessionListViewModel.kt:217,221,913,926,953,966`; rendered `SessionListRoute.kt:331` (`attentionState = state.attentionStateFor(session)`) | **wired** |
| Push notification router | `push/RelayMessagingService.kt:23`, declared `AndroidManifest.xml:44`; tap routing `push/AndroidRelayPushNotificationSink.kt:99` (`RelayPushTap.parse`) | sink constructed at `push/RelayMessagingIntake.kt:70`; tap URI consumed by the sessions deep link `ui/HermexApp.kt:319` | **wired** |
| Screen `RfbDecoder` (slice 1, #215) | `data/screen/RfbDecoder.kt:87` | **none in `src/main`** — only `app/src/test/.../RfbDecoderTest.kt:722` | **expected**: slice 4 wires it; #157 stays open. Acceptable |

No user-facing feature class other than `RfbDecoder` has zero production callers.

## PR audit

`gh pr list --repo StipecMV/hermex-android-pocket --state open` returned **no open PRs** at
measurement time (05:35 UTC). No PR was awaiting ready/merge review, and therefore no PR
diff could carry a dead-code violation.

- Last five merges are all wired as audited above: #215 RfbDecoder (slice 1, test-only by
  design), #216 bot canonical refusal, #217 archive Undo toast, #218 transport fixture,
  #219 transport fixture follow-up.
- One remote branch has no PR: `fix/220-transport-test-ci` (`1143626d`) — CI/workflow +
  RUNBOOK only (`.github/workflows/{android-ci,android-named-release}.yml`,
  `docs/team/RUNBOOK.md`). It adds no classes, so it cannot trip the caller rule; it is
  either still in flight or waiting to be opened.
- This report's own PR is docs-only and uses `[skip ci]`.

## Verdict

- Master code at `a55c0b13` (docs tip `81907aa8`): **1789/1789 tests green**, lint 0 errors,
  all four parity gates green.
- Every user-facing feature merged through #219 has a production caller; `RfbDecoder` is the
  single intentionally unwired slice, tracked by the still-open #157.
- No dead-code PR is open at this tick.
