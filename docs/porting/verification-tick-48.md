# Verification — tick 48 (2026-12-03 05:5x)

Measured by the tester agent in `wt-t48-test` on `tests/tick-48`, branched from `origin/master`.

## Environment

- Repo: `StipecMV/hermex-android-pocket`
- Master measured: `a9665008b39814d4c2ff5839497c81e1d0637c48`
  (`Merge pull request #201 from StipecMV/issue/160-plan-strip`) — no newer tip on
  `origin/master` at fetch time.
- Worktree: `wt-t48-test`, branch `tests/tick-48`
- `ANDROID_HOME=/home/hp-z6-workstation/Android/Sdk` (no `local.properties` in a fresh
  worktree; Gradle fails with "SDK location not found" until it is exported).

## Test suite (measured, `--rerun --continue`)

Command: `./gradlew :app:testDebugUnitTest --rerun :app:lintDebug :core:hermes-transport:test --continue`

- **BUILD FAILED in 4m 17s, exit 1** — one transport test is red on master; `--continue`
  was needed because the plain command aborts the build at `:core:hermes-transport:test`
  and never runs `:app:testDebugUnitTest` / `:app:lintDebug`.
- App (`app/build/test-results/testDebugUnitTest/*.xml`): **213 classes / 1614 tests /
  0 failures / 0 errors / 0 skipped**; `@Test` annotations under `android/app/src/test`
  = 1614, so no test was dropped or silently filtered.
- Transport (`core/hermes-transport/build/test-results/test/*.xml`): **17 classes /
  120 tests / 1 failure / 0 errors**.
  - Failing: `com.uzairansar.hermex.transport.HermesEventParserTest >
    anUnknownEventIsKeptRatherThanDropped`, `java.lang.AssertionError` at
    `HermesEventParserTest.kt:85` (`assertTrue(parsed is HermesEvent.Other)`);
    `TEST-com.uzairansar.hermex.transport.HermesEventParserTest.xml`, testcase
    time `0.004`.
  - Cause: #201 (`a9665008`) added `"todo.updated" -> HermesEvent.TodoUpdated(payload)`
    at `HermesEvent.kt:108` but left that string as the test's "unknown event"
    fixture (`HermesEventParserTest.kt:82-86`), so the sample is now a known event.
    Not fixed here (measurement slice).
- Lint (`:app:lintDebug`, report `app/build/reports/lint-results-debug.xml`):
  **0 errors**, 1599 warnings, 1 hint — identical to tick-47, so the five merges added
  no new lint debt even after the 18-locale catalogue regeneration.

## Parity gates (all exit 0)

| Gate | Result |
|---|---|
| `ci/endpoint_parity.py` | 125 iOS / 123 Android paths (1 android-only, 3 iOS pending) |
| `ci/generate_android_localization_catalog.py --check` | 3357 keys from 3267 iOS entries, 18 locales |
| `ci/migrate_android_compose_literals.py --check` | all catalog-backed Compose literals localized |
| `ci/check_android_ui_copy.py` | 41 literals, 41 baselined, 0 new (13 stale baseline entries) |
| `ci/check_android_ui_copy_test.py` | 23 tests OK |

## Dead-code audit (merged #199, #200, #201, #202, #203)

Every one of the five merges has a production call site under `android/app/src/main`:

- **#199 `32974ba7` count chats in the missing-folder report** — wired:
  `MoveStepRow.quantity` (`MoveToHermesUi.kt:126`, set at `:269`) read by
  `MoveToHermesRoute.kt:619` (`localizedPluralString(row.title, it)`), rendered from the
  live report rows in `MoveToHermesRoute`. Plural resource exists in the generated
  catalogue (`res/values/localization_catalog.xml:172-176`).
- **#200 `4e020a81` connection options + Cloudflare Access** — wired:
  `AddServerConnectionOptions.addressPreview` at `SettingsRoute.kt:2266`,
  `.changedOptionCount` at `SettingsRoute.kt:2335`, `.withAccessToken` at
  `SettingsViewModel.kt:1172` (the save path that builds the header list the request
  sends). No orphan entry point.
- **#201 `a9665008` plan strip + queued-prompt rows** — wired: `ChatPlanState` at
  `ChatViewModel.kt:500`, fed by `HermesEvent.TodoUpdated` (`ChatViewModel.kt:561`,
  `applyPlanPayload` `:573-575`), surfaced as `settledPlan` (`ChatViewModel.kt:376-384`)
  and rendered by `PlanStrip` (`ChatRoute.kt:1202`, `:5846`) and `QueuedPromptRow`
  (`ChatRoute.kt:1127`, `:5978`).
- **#202 `a7520913` attention states + "Needs you"** — wired: `mergeAttentionStates`
  `SessionListViewModel.kt:530`, `AttentionProbeResult` `:519-523`, poll loop on
  `AttentionPollIntervalMillis` `SessionListRoute.kt:203`, rows under `NeedsYouHeader`
  `SessionListRoute.kt:502-510`, tint via `attentionTint` `SessionListRoute.kt:868`.
  The two new repository probes (`approvalPending` / `clarificationPending`,
  `SessionRepository.kt`) are called at `SessionListViewModel.kt:521/523` (and already
  from `ChatViewModel.kt:4609/4623`).
- **#203 `19ce578a` webui push routing + subagent parent** — wired:
  `RelayPushConversationResolver` built at `HermexApp.kt:847` with
  `HostRelayPushSessionSource` (`:152`) and consumed at `HermexApp.kt:849` from
  `openPushedParentConversation` (`:841`), itself called from `HermexApp.kt:162`;
  `routesToSession` at `RelayPushIntake.kt:171` / `RelayPushTap.kt:89`,
  `opensParentConversation` at `RelayPushTap.kt:95`.

**Zero production callers (found):**

- `ChatPlan.fromJson` (`ChatPlan.kt:55`) — public, and called **only** from
  `ChatPlanTest.kt` (7 sites). Production reads plans through `ChatPlanState.apply`
  (`ChatViewModel.kt:574`) → `ChatPlan.fromRows` (`ChatPlan.kt:103`). Either delete it
  or make the test exercise `ChatPlanState.apply`, so the tested entry point is the one
  the app runs.
- Minor (public but in-file only): `AddServerConnectionOptions.isAccessHeader`,
  `.otherHeaders` and `.value` are `object` members used solely inside
  `AddServerConnectionOptions.withAccessToken`; they can be `private`. Same for
  `resolveAttentionState` (`SessionAttention.kt:40`), still `public` with callers only at
  `SessionAttention.kt:58` and `:100` (carried over from tick-47).

## Test-quality notes

- The red transport test is a **fixture-drift** failure, not a behaviour failure: #201
  added a wire event type without adding a parser regression test for it and without
  moving `anUnknownEventIsKeptRatherThanDropped` to a type nobody parses. There is now
  no transport-level test that `todo.updated` parses to `TodoUpdated`; the only coverage
  is app-level (`ChatPlanTest.kt`, `BotActivityTest.kt`).
- #199's tests pin the plural *key* (`"%lld chats open without a folder"`) plus
  `quantity`, and add a "one chat, not one folder" case that asserts the count is chats —
  good, but they assert on the row model, never the composed string, so a wrong plural
  `%d`/`%lld` in the generated resources would still pass.
- #203's `RelayPushConversationResolverTest` (244 lines) stubs a session source and is
  the strongest of the batch: it covers the webui/hermes split, subagent parent
  resolution and a missing Profile. `RelayPushTapTest` still only asserts URI shape, so
  `opensParent` is exercised as a string, not as navigation.
- `check_android_ui_copy.py` reports 13 stale baseline entries (unchanged from tick-47);
  prune with `--update-baseline`.
