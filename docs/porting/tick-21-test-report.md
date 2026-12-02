# Tick 21 — master test report

Master `54054e7d` (PR #119 merged), branch `tests/tick-21`, Linux, JDK 17.0.21.1, Gradle 9.6.1.
`android/local.properties` was created with `sdk.dir=/home/hp-z6-workstation/Android/Sdk` (gitignored).

## Suite

```
cd android
./gradlew --no-daemon :core:hermes-transport:test :app:testDebugUnitTest :app:lintDebug
```

`BUILD SUCCESSFUL in 5m 4s` (42 tasks: 26 executed, 16 from cache). Counts read from `build/test-results/…/TEST-*.xml`, not from the Gradle summary:

| Task | Classes | Tests | Failures | Errors | Skipped |
|---|---|---|---|---|---|
| `:core:hermes-transport:test` | 15 | 94 | 0 | 0 | 0 |
| `:app:testDebugUnitTest` | 171 | 1147 | 0 | 0 | 0 |
| `:app:lintDebug` | — | — | 0 errors | — | 747 warnings, 1 hint |

PR #119's new classes did run: `HermesPushNotificationsSessionTest` 7, `HermesPushNotificationGateTest` 4 (11 total, result files stamped 10:00). One run only — no flake observed, nothing disabled or skipped.

## Parity gates (repo root)

| Gate | Exit | Output |
|---|---|---|
| `python3 ci/endpoint_parity.py` | 0 | `Endpoint parity OK: 123 paths` |
| `python3 ci/generate_android_localization_catalog.py --check` | 0 | `Verified 1340 Android localization keys from 1223 iOS entries for 18 locales.` |
| `python3 ci/migrate_android_compose_literals.py --check` | 0 | `Verified that all catalog-backed Compose literals are localized.` |
| `python3 ci/check_android_ui_copy.py` | 0 | `50 literals found, 50 baselined, 0 new unregistered strings in 24 Compose files.` |

## Push reachability (PR #119 claim)

Method: import- and same-package-reference graph over `android/app/src/main/java` (181 files), BFS from the manifest-rooted entry points (`MainActivity`, `HermexApplication`, `AppVisibilityTracker`, `ShareActivity`, `HermexWidgetProvider`, `ui/chat/StreamRecoveryService`).

- Push-related production files: **24** (`push/` + `ui/push/`).
- Reachable from a production entry point: **15**.
- Reachable only from tests: **9** — `BotTurnNotification`, `BotTurnNotificationPolicy`, `BotTurnNotificationRelay`, `AndroidBotTurnNotificationSink`, `AndroidRelayPushNotificationSink`, `RelayPushContent`, `RelayPushTap`, `PushPreviewCipher`, `HermesPushNotificationGate`.
- Constructor call sites in `main`: `BotTurnNotificationRelay(` 0, `AndroidBotTurnNotificationSink(` 0, `AndroidRelayPushNotificationSink(` 0, `HermesPushNotificationGate(` 0, `PushDeviceRegistrar.create` 0.

Verdict: the claim holds **at the seam**, not in the app.

- `SettingsRoute.kt:187` still builds `HermesPushPairingSession.Unavailable()` unconditionally, so `HermesPushPairingSession.Registrar` (the class that seeds from the persisted pairing) has **zero** production construction. Enablement therefore has no production path at all.
- `HermesPushNotificationGate` has **zero** production references outside its own file, and the relay it wraps is never constructed, so nothing gates a shipped notification. `docs/porting/push-ui-audit.md` says so itself ("wiring pending"), while the PR title reads as shipped behaviour.
- No `FirebaseMessagingService` subclass and no `onMessageReceived` in `main`; `google-services.json` is absent from the tree (plugin applied only when the file exists, `app/build.gradle.kts:11-13`). The receive path is unconstructed too.

Tracked as [#123](https://github.com/StipecMV/hermex-android-pocket/issues/123).

## Regressions

None. Master is green on the full JVM suite, lint, and all four parity gates; the push gap above is pre-existing (unwired seams), not a regression from #119.
