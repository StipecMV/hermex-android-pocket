# Push enablement audit — issue #112

Issue #112 claims: *"The push classes compile but nothing calls them: no screen enables push
and no service keeps the connection alive."*

Audited on branch `sprint/f7-112-push-wiring`, cut from `origin/master` `8f67aaaa`, by
reading the call sites (`grep -rn` over `android/app/src/main`) and running the JVM suite
(`./gradlew :app:testDebugUnitTest --tests '*Push*'`). No claim below is scored by keyword
match: every `already-present` row names the production call site **and** the test that
executes it.

Headline: the premise is **stale for the UI shell and the foreground service**, and **true
for the last mile** — the screen is wired to a session that never reads the persisted
pairing document, and no code gates notifications on push state. Those two seams are the
real gap, and they are what this branch changes.

## Verdicts

| # | Claim | Verdict | Evidence |
|---|-------|---------|----------|
| a1 | An enable/disable toggle is reachable from the Hermes connection screen | `already-present` | `ui/settings/SettingsRoute.kt:629-641` renders `SettingsSection("Notifications") → HermesPushNotificationsSection` whenever `loggedIn != null`; the section is a pure render of the policy snapshot (`ui/push/HermesPushNotificationsSection.kt:40-155`). Proven by `HermesPushNotificationsPolicyTest.onlyTheConfirmationStartsTheRun` (policy:186) and `HermesPushNotificationsControllerTest.aConfirmedEnableHandsTheMachineThePermissionThenTheRun` (controller:117). |
| a2 | …and reflects the **persisted pairing state** | `gap` (closed at the seam; #123 constructs it) | `SettingsRoute.kt:187` constructs `HermesPushPairingSession.Unavailable()` unconditionally, so the row is always `Off` no matter what `PushPairingStore` holds. Before this branch there was **no** `HermesPushPairingSession` implementation that read the document at all. This branch adds `HermesPushPairingSession.Registrar` (`ui/push/HermesPushPairingSession.kt`), seeded from the stored pairing, tested by `HermesPushNotificationsSessionTest.theRowDrawsThePersistedPairingOnTheFirstFrame`. |
| b1 | Disabling removes the device token **on the relay** and then deletes the local pairing document | `already-present` (registrar) | `push/PushDeviceRegistrar.kt:124-142`: `revoke` calls `relay.deleteDevice` first, returns without touching the store on `Unreachable`/`Refused`, tolerates 404, and only then `store.remove(serverKey)`. Proven by `PushDeviceRegistrarTest.revokingDropsTheDeviceBeforeTheKeys` (:191), `aRefusedRevokeKeepsTheKeys` (:203), `anUnreachableRevokeKeepsTheKeys` (:219). |
| b2 | …reached from the UI | `gap` (was unreachable) | Two blockers: (i) the screen's session was `Unavailable` (no revoke), and (ii) the policy disabled the "Turn off" button whenever `deviceRegistrationAvailable` was false — but a revocation reuses the token already in the document and needs no fresh one (`HermesPushNotificationsStateGatingTest.aPairedHostWithoutDeviceRegistrationCannotStartATeardown` encoded that coupling). This branch splits the fact (`HermesPushNotificationsPolicy.Settings.teardownAvailable`, default = old behaviour) and runs the teardown through the real registrar: `HermesPushNotificationsSessionTest.onlyAConsideredTurnOffRemovesTheDeviceAndThenTheDocument`, `aRefusedTurnOffKeepsThePhonePaired`, `anUnreachableRelayLeavesTheDocumentAndNamesTheConnection`. |
| c1 | A foreground service keeps work alive while a turn runs | `already-present` (for stream recovery) | `AndroidManifest.xml:35-38` — `.ui.chat.StreamRecoveryService`, `foregroundServiceType="dataSync"`, `exported="false"`, `stopWithTask="false"`; started from `StreamStatusNotifier` (:64) and resumed at launch from `MainActivity.kt:49`; `StreamRecoveryService.kt:84` returns `START_STICKY`, `ensureForeground` (:184) calls `startForeground(..., FOREGROUND_SERVICE_TYPE_DATA_SYNC)`, `stopForeground` when the last record ends (:143-157). Policy covered by `ChatStreamRecoveryPolicyTest` / `StreamStatusNotifierIdTest`. |
| c2 | …with **one** ongoing notification | `already-present` | The service re-uses one id per `(serverId, sessionId)` (`StreamStatusNotifier.notificationId` :203, asserted by `StreamStatusNotifierIdTest`); the bot-turn relay retires the previous turn's card before drawing a new one (`push/BotTurnNotificationRelay.kt:60-66`, test `BotTurnNotificationRelayTest.aNewTurnRetiresTheOneStillShowing` :119) and removes it when the turn ends (`aFinalStatusRemovesTheNotificationAndForgetsTheTurn` :102). |
| c3 | "keeps the **connection** alive" | `already-present` but re-framed | There is no client socket to keep alive: delivery is the relay → push-provider path, and `BotTurnNotificationRelay` deliberately holds "no wake lock, no foreground service, and no timer of its own" (`BotTurnNotificationRelay.kt:26-30`). The FGS that exists keeps the *stream recovery poll* alive, which is the Android equivalent of the iOS Live Activity lifetime. Nothing to add for a socket. |
| d | No notification when push is off | `gap` (closed at the seam; #123 constructs it) | Before this branch nothing consulted the pairing state before posting: the relay posts on every delta and `AndroidRelayPushNotificationSink` only checks the OS permission/channel (:64-76), not whether this server is paired. This branch adds `ui/push/HermesPushNotificationGate.kt` — a `BotTurnNotificationSink` decorator that drops posts while the pairing is not live — tested by `HermesPushNotificationGateTest` (4 tests, including one that drives a real turn-off through the section). |
| e | The pairing state machine is driven by the UI, not only by tests | `gap` (last mile) | The controller → session → machine path is production code (`SettingsRoute.kt:188-204`, `HermesPushNotificationsController.onAction`), but the session it drives was the inert `Unavailable`, so the machine could never leave `Unpaired` in the app. With `HermesPushPairingSession.Registrar` the path is live for the disable direction (`HermesPushNotificationsSessionTest.onlyAConsideredTurnOffRemovesTheDeviceAndThenTheDocument` drives it through the controller, not by dispatching events by hand). The remaining wiring is listed below. |

## What this branch changed

- `ui/push/HermesPushPairingSession.kt` — new `Registrar` session: first state is the
  persisted pairing (read-only), teardown runs `PushDeviceRegistrar.revoke` and only emits
  `RelayRevoked` once the relay confirmed; the session never writes the document. New
  `teardownAvailable` fact (defaults to `deviceRegistrationAvailable`, so every existing
  call site keeps its behaviour).
- `ui/push/HermesPushNotificationsPolicy.kt` — `Settings.teardownAvailable`; the paired and
  failed-teardown rows enable "Turn off" from it; an unreachable relay is named as a
  connection problem instead of printing the sentinel status `0`.
- `ui/push/HermesPushNotificationsController.kt` — forwards `teardownAvailable`; the
  "no enable without a device token" guard no longer blocks a teardown.
- `ui/push/HermesPushNotificationGate.kt` — new sink decorator implementing "no
  notification when push is off".
- Tests: `HermesPushNotificationsSessionTest` (7) and `HermesPushNotificationGateTest` (4).

Not touched: `SettingsRoute.kt` (no change was needed for the findings above),
`AndroidManifest.xml`, `push/**`, `StreamRecoveryService`.

## Remaining wiring

#119 left the seams built but unreferenced. #123 constructed them; what is left is the parts
that need a surface that does not exist yet.

### Constructed by #123

1. `AppContainer.pushSession(serverKey)` (`HermexApplication.kt`) — built over the container's
   one `secretStore` (`PushPairingStore`, created once per container) and
   `PushDeviceRegistrar.create(secretStore)`, through `HermesPushPairingSession.forServer`.
   That factory returns `Registrar` when the pairing document can be read and `Unavailable`
   only when it cannot (a failed `AndroidSecretStore`, or a document read that throws): no
   second `AndroidSecretStore` exists, so a screen can no longer write a stale map back
   (ADR-18).
2. `SettingsRoute.kt` — `remember(activeServerKey) { pushSessionFor(activeServerKey) }`, where
   `pushSessionFor` is a route parameter that `HermexApp` fills with the container's builder.
   The row now seeds from the persisted document on its first frame, and a confirmed turn-off
   runs through the real registrar. Rendering the route without a container (the Compose
   tests) keeps `Unavailable` through the parameter's default.
3. `ui/chat/BotTurnNotifications.kt` — the one production construction site of
   `BotTurnNotificationRelay`, built in `ChatRoute` over
   `HermesPushNotificationGate.of(session, AndroidBotTurnNotificationSink(context))` and fed
   by the chat's own `ChatUiState` (`runningBotTurnNotification`). A turn is drawn only while
   this phone is paired with that server, and the card is removed when the turn ends or the
   chat surface goes away. `BotTurnActivity` still has no production producer: the live
   reducer is applied by nothing in `main`, so the snapshot is mapped from the fields the
   chat already publishes (`isStreaming`, `activeStreamId`, `liveToolActivity`,
   `liveReasoning`, the pending ask).

### Still open

4. Enable is wired since #141: `Registrar` takes the FCM token provider and the host `pairing`
   read, runs them in machine order (host keys → token → relay) and maps the plugin's answers
   to the row (`RelayUrlUnset` → 409, `RouteMissing` → not ready, keys it could not use →
   malformed). What remains is the real-device check below (#113): a phone, a signed-in host
   and a relay that accepts the device.
5. The turn card lives as long as the chat screen does. A card that keeps updating after the
   user leaves the chat needs a turn feed above the screen; that is the same socket/relay
   intake as FCM (#110, intake seam `RelayPushIntake` in PR #118, not on master), where a turn
   and its status arrive without a `ChatUiState` to read.
6. No `FirebaseMessagingService` and no `firebase-messaging` dependency: receive-side FCM is
   #118/#110, and building the receiver before `RelayPushIntake` lands would mean writing the
   intake a second time.

## Device checks (cannot be proven on the JVM)

These are behaviours of the OS, not of the code paths above; they need a phone with a
signed-in host and a relay that accepts the device:

1. **Enable**: Settings → connection → Notifications → "Turn on notifications…" → confirm.
   Expect the OS permission dialog the first time, the five steps in order, then "On" with
   the relay host.
2. **Persisted state**: force-stop and relaunch the app (and, separately, reinstall over the
   old install). The row must still say "On" without a new run.
3. **Disable**: "Turn off notifications…" → confirm. Then check the relay's device list for
   this install key (empty) and `adb shell run-as <app> cat shared_prefs/hermex_secure_v2.xml`
   (no `push.pairings` payload). Repeat while the phone is in airplane mode: the row must
   stay "On" and say the relay could not be reached.
4. **Foreground service**: start a long turn, background the app, lock the screen. Expect one
   ongoing notification for the turn and one for stream recovery (they use different ids
   today), both gone when the turn ends; `adb shell dumpsys activity services` shows the
   `dataSync` service while the turn runs.
5. **Push off**: with the server unpaired, trigger a turn from the host. No banner for that
   server; a banner already on screen from before turning off must still be dismissible.
