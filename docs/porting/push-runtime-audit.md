# Push runtime reachability audit

Evidence-only audit of the push classes in `android/app/src/main/java/com/uzairansar/hermex/push/`
and `android/app/src/main/java/com/uzairansar/hermex/ui/push/`, pinned to `origin/master`
`8f67aaaa`. Every line number below is from that commit.

Method: each symbol was searched across the **main** sourceset only
(`app/src/main/java/**`), so `app/src/test/**` and `app/src/androidTest/**` references never
count as a call site. Matches that fall inside KDoc or line comments were discarded. A class
is **reachable** only when a production path can execute it from an app entry point
(`MainActivity`, a manifest component, or the Compose tree rooted at `HermexApp`); otherwise
it is **unreferenced**, even when it compiles and is unit-tested.

Short paths below are relative to `android/app/src/main/java/com/uzairansar/hermex/`.

## Baseline suite (master `8f67aaaa`, worktree `tests/tick-20`)

`./gradlew :core:hermes-transport:test :app:testDebugUnitTest :app:lintDebug --no-daemon`
→ **BUILD SUCCESSFUL in 5m 43s, exit 0** (42 tasks: 29 executed, 13 from cache).

Counts parsed from `build/test-results/**/TEST-*.xml`, not from the console summary:

| Task | Test classes (XML files) | Tests | Failures | Errors | Skipped | How it ran |
|---|---|---|---|---|---|---|
| `:app:testDebugUnitTest` | 169 | 1136 | 0 | 0 | 0 | executed (`> Task :app:testDebugUnitTest`, no state suffix); XML written 09:22 CET |
| `:core:hermes-transport:test` | 15 | 94 | 0 | 0 | 0 | baseline was `FROM-CACHE`; re-forced with `--rerun-tasks` → `4 actionable tasks: 4 executed`, BUILD SUCCESSFUL, XML written 09:27 CET |
| **Total unit** | **184** | **1230** | **0** | **0** | **0** | |

`:app:lintDebug` executed and is green: `app/build/reports/lint-results-debug.txt` ends with
`0 errors, 747 warnings, 1 hint` (747 `severity="Warning"`, 1 `severity="Hint"`, 0 errors in
the XML report). No failing test on master; no flaky rerun needed.

The cache hit on `:core:hermes-transport:test` is the reason this table reports the forced
re-run: `FROM-CACHE` restores a previous result and is not proof that the suite executed in
this checkout.

## Every class, its entry point, and its production call site

"Prod call site" means a non-test caller of the class, or `none` when the only callers live in
`push/` itself behind another unreferenced class.

| Class (file:line of declaration) | Public entry point | Prod call site | Manifest | Verdict |
|---|---|---|---|---|
| `AndroidBotTurnNotificationSink` (`push/AndroidBotTurnNotificationSink.kt:35`) | `post(snapshot)` :42, `clear(key)` :48, `canPost()` :53 | none | none | **unreferenced** |
| `AndroidRelayPushNotificationSink` (`push/AndroidRelayPushNotificationSink.kt:39`) | `post(data: Map<String,String>)` :48, `canPost()` :64 | none | none (only the `POST_NOTIFICATIONS` permission, `AndroidManifest.xml:4`; channel `relay_push` is created at runtime, `:133`) | **unreferenced** |
| `BotTurnNotification*` models (`push/BotTurnNotification.kt`: `BotTurnStatus` :20, `BotTurnNotificationKey` :118, `BotTurnNotificationSnapshot` :154, `BotTurnNotificationSanitizer` :206) | model/`from(...)` factories | only `push/` internals (`AndroidBotTurnNotificationSink.kt:42`, `BotTurnNotificationPolicy.kt:56`) | none | **unreferenced** |
| `BotTurnNotificationPolicy` (`push/BotTurnNotificationPolicy.kt:43`) | `canPost(...)` :52, `decision(...)` :55 | `push/AndroidBotTurnNotificationSink.kt:43`, `push/BotTurnNotificationRelay.kt:36,59` only | none | **unreferenced** |
| `BotTurnNotificationRelay` + `BotTurnNotificationSink` (`push/BotTurnNotificationRelay.kt:32`, `:11`) | `offer` :48, `finish` :78, `stop` :88, `attach(turns)` :108 | none | none | **unreferenced** |
| `PushAppInstanceStore` (`push/PushAppInstanceStore.kt:17`) | `appInstanceId()` :19 | `push/PushDeviceRegistrar.kt:220` (inside the uncalled `create()` factory) | none | **unreferenced** |
| `PushDeviceIdentity` (`push/PushDeviceIdentity.kt:46`) | `forThisBuild(...)` :62, `PushAppInstance` :71 | `push/PushDeviceRegistrar.kt:219`, `push/PushRelayClient.kt:25,75` | none | **unreferenced** |
| `PushDeviceRegistrar` (`push/PushDeviceRegistrar.kt:63`) | `register` :81, `refresh` :105, `revoke` :124, `forget` :150, `create(...)` :215 | none — `create()` has no caller anywhere in `main` | none | **unreferenced** |
| `PushPairingHostApi` (`push/PushPairingHostApi.kt:15`) | `pairingUrl` :23, `capabilitiesUrl` :25, `readPairing` :33, `decodePairing` :42, `decodeCapabilities` :76 | none | none | **unreferenced** |
| `PushPairing` (`push/PushPairing.kt:24`) | `fromJson`/`toJson`, `PushPairingKeys` :139 | only `push/` internals (`AndroidRelayPushNotificationSink.kt:41`, `PushDeviceRegistrar.kt:83`, `PushPairingHostApi.kt:45`) | none | **unreferenced** (type-only via `PushPairingState.Paired`; never constructed in production) |
| `PushPairingState` / `PushPairingEvent` / `PushPairingFailure` / `PushPairingStage` (`push/PushPairingState.kt:15`, `:59`, `:50`, `:48`) | state types | `ui/push/HermesPushNotificationsController.kt:37,48`, `ui/push/HermesPushNotificationsPolicy.kt:156,225` | none | **reachable** (state types; the screen reads `Unpaired`) |
| `PushPairingMachine` (`push/PushPairingState.kt:77`) | `transition` :83, `persistable` :184, `isStillPaired` :192 | `ui/push/HermesPushNotificationsPolicy.kt:276` (`isStillPaired` only; `transition` has no production caller) | none | **reachable** (read-only use) |
| `PushPairingStore` (`push/PushPairingStore.kt:19`) | `all` :20, `pairing` :31, `save` :33, `remove` :42 | `push/PushDeviceRegistrar.kt:217` (uncalled factory) | none | **unreferenced** |
| `PushPreviewCipher` + `PushInstallHash` (`push/PushPreviewCipher.kt:30`, `:11`) | `open(payload, pairing)` :38, `open(sealed, key, hash)` :50 | `push/RelayPushContent.kt:59` | none | **unreferenced** |
| `PushRelayAddress` (`push/PushRelayAddress.kt:14`) | `normalize` :17, `resolve` :32 | `push/PushPairing.kt:43,90`, `push/PushRelayDeviceApi.kt:21` | none | **unreferenced** |
| `PushRelayRegistering` / `OkHttpPushRelayClient` (`push/PushRelayClient.kt:17`, `:67`) | `registerDevice` :23, `deleteDevice` :30 | `push/PushDeviceRegistrar.kt:218` (uncalled factory) | none | **unreferenced** |
| `PushRelayDeviceApi` (`push/PushRelayDeviceApi.kt:17`) | `devicesUrl` :19, `deviceUrl` :24, `registrationBody` :35 | `push/PushDeviceRegistrar.kt:194`, `push/PushRelayClient.kt:78,83,93` | none | **unreferenced** |
| `RelayPushContent` (`push/RelayPushContent.kt:19`) | `of(...)` :53 | `push/AndroidRelayPushNotificationSink.kt:56` | none | **unreferenced** |
| `RelayPushPayload` (`push/RelayPushPayload.kt:17`) | `fromData(map)` :50 | `push/RelayPushContent.kt:54`, `push/PushPreviewCipher.kt:38` | none | **unreferenced** |
| `RelayPushTap` + `RelayPushDestination` (`push/RelayPushTap.kt:41`, `:14`) | `destination` :48, `matchingServerKey` :63, `parse` :77 | `push/AndroidRelayPushNotificationSink.kt:99`, `push/RelayPushContent.kt:55,71` | none (its output targets the `hermes-agent` filter, `AndroidManifest.xml:79-93`) | **unreferenced** |
| `HermesPushNotificationsController` (`ui/push/HermesPushNotificationsController.kt:20`) | `refresh` :44, `onAction` :58, `onPermissionResult` :47 | `ui/settings/SettingsRoute.kt:189` | none | **reachable** |
| `HermesPushNotificationsPolicy` (`ui/push/HermesPushNotificationsPolicy.kt:29`) | `snapshot` :156, `decide` :225 | `ui/push/HermesPushNotificationsController.kt:30,59` | none | **reachable** |
| `HermesPushNotificationsSection` (`ui/push/HermesPushNotificationsSection.kt:40`) | composable | `ui/settings/SettingsRoute.kt:635` | none | **reachable** |
| `HermesPushPairingSession` (`ui/push/HermesPushPairingSession.kt:21`) | `state`, `deviceRegistrationAvailable`, `dispatch` :28, `provision` :34 | `ui/settings/SettingsRoute.kt:187` — constructs **`Unavailable` only**; `pushController.session` at `HermesPushNotificationsController.kt:21` | none | **reachable as a stub** — `Unavailable.provision` is `= Unit` (`:52`), `dispatch` is inert (`:47-50`) |

Manifest registration: **no push component is registered at all**. `AndroidManifest.xml`
declares `POST_NOTIFICATIONS` (`:4`) and the `hermes-agent` VIEW filter on `.MainActivity`
(`:73-97`), and nothing else that push touches — no `<service>`, no
`FirebaseMessagingService`, no receiver. The only `<service>` is
`.ui.chat.StreamRecoveryService` (`:34-38`).

## The chain end to end

| # | Link | Evidence | Status |
|---|---|---|---|
| 1 | Host pairing endpoint → app | `PushPairingHostApi.PAIRING_PATH = "api/plugins/hermes-push/pairing"` (`push/PushPairingHostApi.kt:17`) and `pairingUrl` (`:23`) exist; no caller of either in `main`. `SettingsRoute.kt:187` builds `HermesPushPairingSession.Unavailable()`, so the screen has no host call. | **missing** — client exists, never invoked |
| 2 | Device registration | `PushDeviceRegistrar.register` (`:81`) requires a `token` the app never mints: `push/PushDeviceRegistrar.kt:59-60` — "FCM lands with F8 … Callers pass `FirebaseMessaging.token`" — and `PushDeviceRegistrar.create()` (`:215`) has no caller. | **missing** — no token source, no wiring |
| 3 | FCM intake | `grep -rn "FirebaseMessagingService\|onMessageReceived\|firebase" android --include=*.kt --include=*.xml --include=*.kts` → no match; `app/build.gradle.kts:100-141` lists no `firebase-messaging`; `AndroidManifest.xml` declares no messaging service. | **missing entirely** — a payload cannot arrive |
| 4 | Relay | `OkHttpPushRelayClient` (`push/PushRelayClient.kt:67`) is only referenced by `PushDeviceRegistrar.kt:218` (uncalled factory); `docs/porting/push-relay.md:18` states no relay exists for Android and none is defaulted in the app. | **missing** — client dead, relay service absent |
| 5 | Notification post | `AndroidRelayPushNotificationSink.post` (`:48`) builds the channel (`:118-130`) and posts (`:52`); no `main` caller. Nothing constructs the sink, so `canPost()` (`:64`) is never consulted either. | **missing** — the intake that would call `post` is link 3 |
| 6 | Tap deep link | `RelayPushTap` emits `hermes-agent://chat?serverId=…&sessionId=…` (`push/RelayPushTap.kt:25-26`); the manifest declares scheme `hermes-agent` + host `chat` (`AndroidManifest.xml:83,89`); `ui/HermexApp.kt:731` maps `"chat", "session"` → `chat/{sessionId}`, and `:748-757` reads `serverId`. | **present and already wired** — a `PendingIntent` built at `AndroidRelayPushNotificationSink.kt:97-115` would route correctly today |

Net: links 1–5 are absent, link 6 works. Since link 5 never fires, no notification on this
build ever carries a `chat` URI, so link 6 is exercised by unit tests only.

## Three drifts worth recording

- `docs/porting/push-relay.md:49-50` says there is "no call to register a device token … and
  no code posts to `{relay}/installs/…`". That was true when written; `PushDeviceRegistrar`
  and `OkHttpPushRelayClient` now do exactly that (`PushRelayDeviceApi.devicesUrl` →
  `installs/{installKey}/devices`, `push/PushRelayDeviceApi.kt:19-22`). The accurate statement
  is "the registration client exists and nothing calls it". Line 51 likewise says
  `PushPairingStore` "has no UI caller": it now has a non-UI caller in the uncalled
  `PushDeviceRegistrar.create()`.
- `docs/porting/push-relay.md:41-43` says the app draws bot-turn notifications "from its own
  connection while it is open". It does not: `BotTurnNotificationRelay` and
  `AndroidBotTurnNotificationSink` have no production construction. The in-app completion
  banner users actually see comes from `ui/chat/StreamStatusNotifier.kt:35`, which is reached
  from `ui/chat/ChatRoute.kt:356` and `ui/chat/StreamRecoveryService.kt:38`.
- `ui/push/HermesPushPairingSession.kt:15` attributes the registrar to "#50"; `PushDeviceRegistrar`
  is written and the screen still hard-wires `Unavailable` (`SettingsRoute.kt:187`).

## Order to close the chain

1. FCM dependency + `FirebaseMessagingService` subclass registered in the manifest, whose
   `onMessageReceived` hands `data` to `AndroidRelayPushNotificationSink.post` (link 3 → 5).
2. A real `HermesPushPairingSession` that constructs `PushDeviceRegistrar.create(...)` and
   `PushPairingHostApi`, replacing `Unavailable` at `SettingsRoute.kt:187` (links 1, 2, 4).
3. Relay accepting Android device tokens (`docs/porting/push-pairing-host-api.md:113-124`
   already flags `bundle_id`/`environment` as APNs-only).

No code was changed by this audit; it documents the state at `8f67aaaa`.
