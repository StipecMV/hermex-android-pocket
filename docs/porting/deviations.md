# Deviations from iOS

Every place where the Android port cannot do what the iOS app does, or does it by a different
platform mechanism, in one table. Functional parity, not pixel parity: a platform idiom replaces an
iOS one only when this row says so.

- **Why a row exists** → the `decisions.md` entry that introduced it, as an anchor to that section
  (table rows inside a section have no anchor, so the link names the sha and lands on its section).
- **`— (undocumented)`** → the behaviour is in the code and was never argued in `decisions.md`. Those
  rows are candidates for an ADR, not for deletion.
- **Android-only knowledge that is not a deviation** (how the port solves something iOS never had to)
  lives in [`android-notes.md`](android-notes.md).

| # | Area | iOS behaviour | Android behaviour | Why | Introduced in |
|---|---|---|---|---|---|
| 1 | UI toolkit | SwiftUI views; toolbar items and containers are declared and the framework decides what to draw. | Jetpack Compose + Material 3; actions are composed conditionally, so a slot cannot render blank. | Compose has no `ToolbarItem` slot to leave empty, and the framework difference is not a behaviour difference. | [`62aee355`](decisions.md#b2-triage--behaviour-already-present-on-android) (B2 triage, skip-platform) |
| 2 | Model / profile picker surfaces | One `.sheet` preset pair; `ContentUnavailableView` for empty and failed loads; `.searchable` nav-bar search; profile glyphs drawn per provider. | Composer opens a `ModalBottomSheet`, Settings keeps an `AlertDialog`; empty and failed states are in-list rows with the same copy; search field stays inline; no profile glyphs, the provider shows in the details line. | Share the surface and the policy, not the container: existing dialog chrome and test tags stay stable. | [Shared model picker](decisions.md#shared-model-picker-ios-2739afe3--b4f1d4b4) |
| 3 | Markdown + maths rendering | `MarkdownUI` (SwiftUI-native) plus the app's own LaTeX formatter and segmenter (`MarkdownMathFormatter`, `MarkdownMathSegmenter`, `DisplayMathView`). | Markwon with `ext-latex` (JLatex), rendered through a View in `AndroidView`; `MarkdownMathEscaper` re-applies iOS's `$` boundary rules and escapes currency before Markwon sees the text. | No SwiftUI markdown renderer exists for Compose; the *rules* are ported 1:1, the renderer is not. | [`c6cb3a95` + `28895f2d`](decisions.md#b2-triage--behaviour-already-present-on-android) (B2 triage) |
| 4 | Host protocol | `/api/ws` JSON-RPC only (2.0+). | SSE for WebUI hosts and `/api/ws` for Hermes hosts; neither client is deleted for the other. | WebUI servers are SSE-only and stay supported; the adapter picks a source per host. | [ADR-12, rule 6](decisions.md#adr-12--the-socket-ends-at-datatransport-the-chat-state-begins-in-uichat) |
| 5 | Socket liveness after a network change | `NWPathMonitor` fires `publishesChange`, then one `gateway.ping` with an 8 s deadline; silence ends the socket as `.transport`. | Same rule, wired since android-v1.1.20: `AndroidNetworkPaths` registers `ConnectivityManager.registerDefaultNetworkCallback` in a cold `callbackFlow` (unregistered when the chat closes), `HermexApplication` passes `networkPaths.paths()` into `ChatRepository`, and `HostChatSession` feeds `ChatHostLiveness` — 15 s ping cadence, 45 s silence triggers the 8 s `HermesProbePolicy` probe, and `HermesNetworkPath.publishesChangeFrom` debounces handover callbacks. Covered by `ChatHostLivenessTest` (7) and `ChatRepositoryHostSessionTest` (5, incl. `aNetworkPathChangeProbesTheOpenSocket`). | `ConnectivityManager` replaces `NWPathMonitor`; its per-network callbacks are debounced into one change, whereas iOS sees a single path flip. | [`e26e4566`](decisions.md#f3-transport) (F3 transport), wired by `3f25ed6e` (#158) |
| 6 | Keeping a running turn alive | `beginBackgroundTask` buys the OS-granted window; when it expires the view model calls `suspendStreamForBackground()` and the turn resumes on return. | Android suspends background network work: a `dataSync` foreground service (`StreamRecoveryService`, `START_STICKY`) polls `chatStreamStatus` per stream, shows an ongoing notification, and drops records after 5 h; Doze and App Standby delay anything not in a foreground service. | There is no bounded "extra time" grant on Android, and a backgrounded socket is killed rather than suspended. | — (undocumented) |
| 7 | Notifications permission and grouping | `UNUserNotificationCenter.requestAuthorization([.alert, .sound])` once; the system owns grouping. | `POST_NOTIFICATIONS` runtime permission (13+) requested at first use, and every post needs a channel: `Streaming` (low), `Response complete` (default), `relay_push`. | Channels are per-category and user-mutable; a push that arrives before the permission is granted cannot be shown. | — (undocumented) |
| 8 | Push transport | APNs, gated by the `aps-environment` entitlement; the relay identifies a device by `bundle_id` + `environment`. | FCM. The relay body is unchanged; `bundle_id` is the Gradle `applicationId` and is the platform discriminator, `environment` follows the build type. The 32-hex app instance id stays local in `SecretStore` — the relay has no field for it — to tell a token rotation apart from another install's token. | One relay contract, two transports: the relay derives platform and token provenance from `bundle_id` and never guesses. | [ADR-20](decisions.md#adr-20--one-relay-contract-carries-both-platforms-ios-by-bundle_id-android-by-applicationid--fcm-token) |
| 9 | Push preview decryption | A Notification Service Extension decrypts the sealed preview and rewrites the banner before it is shown. | No extension: the app process decrypts in `AndroidRelayPushNotificationSink` (AES-256-GCM, `nonce\|ciphertext\|tag`, AAD `hermex-preview-v1:<sha256(install_key)>`); plaintext is never written to disk or logs, and the tap intent carries only `hermes-agent://chat?serverId=…&sessionId=…`, read by `MainActivity.onCreate` (cold) or `onNewIntent` (warm). | Android has no out-of-process hook into notification rendering, so intake is the only place left — and the tap needs a destination, not content. | [ADR-15](decisions.md#adr-15--a-push-preview-is-opened-in-the-notification-layer-transport-never-sees-a-key) |
| 10 | Push credentials at rest | Keychain, in a shared access group (`<team>.<bundle>.push`) so the extension reads the same keys. | One AES-256-GCM document in `SecretStore` (`hermex_secure_v2`) under a per-install Android Keystore key; `PushDeviceRegistrar` is the only writer. | Neither a Keychain nor a second process exists; in-process decryption must read the same document the registrar wrote. | [ADR-18 §1](decisions.md#1-what-the-app-persists-and-where) |
| 11 | Push provisioning | `HermexPushProvisioner` sets the relay env, installs the plugin, restarts the gateway, then registers the APNs token; disable turns the plugin off first and skips that write while another entry shares the pairing. | The same sequence over the dashboard's own routes (`PUT api/env`, `POST agent-plugins/install`, `…/enable`, `POST gateway/restart`, then `GET pairing`), driven by `HermesPushPairingSession` and only after the host's `GET pairing` says what it needs; a 200 host is only paired and a 409 host only gets the relay address. Disable calls `…/disable` first, skipping it when another entry shares the pairing. One host state is still out of reach: a plugin installed after the dashboard started is unmounted, and only restarting the dashboard on the host loads it — the run says so instead of pretending. | Ported from iOS `HermexPushProvisioner.swift:308-421` and `HermesREST.swift:489,520,521`; the phone can restart the gateway but not the dashboard process. | [#159](https://github.com/StipecMV/hermex-android-pocket/issues/159) (amends [ADR-18 §5](decisions.md#5-when-the-host-has-no-push-plugin)) |
| 12 | Where the notification switch lives | The Notifications section sits on the per-server "Hermes connection" screen (`BotConnectionView`), opened from the server's Settings row. | A `Notifications` card in Settings for the active server; same copy, same routing. | Android has one connection per server and no separate bot-connection screen. | [ADR-17](decisions.md#adr-17--the-hermes-agent-pin-lives-at-the-repo-root-android-warns-in-place-of-holding-the-connect-screen) |
| 13 | Untested hermes-agent release note | The connect screen stays open after a successful connect so the note is seen once; Done closes it. | The note renders on the onboarding Connect page and under Settings → Servers; onboarding is never held. | Finishing onboarding is the platform's idea of done; trapping the user there would be worse than the note landing in Settings. | [ADR-17](decisions.md#adr-17--the-hermes-agent-pin-lives-at-the-repo-root-android-warns-in-place-of-holding-the-connect-screen) |
| 14 | Session cookie and credential persistence | `HTTPCookieStorage.shared` holds the webui cookie; server URL, custom headers and the server registry live in the Keychain. | `PersistentCookieJar` persists cookies through `SecretStore` (Keystore-encrypted) and `ServerRegistry` keeps servers in the same store, so process death does not end the session. | Android's default cookie store is in-memory; losing the session on process death would re-prompt for a password the user never invalidated. | — (undocumented) |
| 15 | Incoming share | A share extension target (`HermesShareExtension.appex`) receives text and files. | `ShareActivity` on `ACTION_SEND` / `ACTION_SEND_MULTIPLE`; attachments arrive as content URIs and are copied into an app-owned cache before the draft is staged. | A content URI outlives no permission grant, so the bytes must be copied in while the intent is still valid. | — (undocumented) |
| 16 | Live run surface | An ActivityKit Live Activity (`HermesLiveActivityWidget`) on the lock screen and Dynamic Island while a run is active. | An ongoing, low-importance notification from `StreamStatusNotifier`, backed by the foreground service. | No ActivityKit equivalent; the notification is the only background surface Android offers. | — (undocumented) |
| 17 | Home-screen widgets | WidgetKit `BotWidget` (#1643): a Bot widget with a per-widget AppIntent picker (1/4/8 slots), a snapshot the app writes, and taps that open a bot's chat (`hermes-agent://bot-widget?server=<digest>&profile=<name>`). | Two `RemoteViews` providers: `HermexWidgetProvider` (Android-only: Sessions, New session, New voice shortcuts) and `BotWidgetProvider` + `BotWidgetConfigActivity` (the Bot widget, #405: slots by widget size, snapshot in `filesDir`, deep link through `HermexApp.hermexRoute`); faces are initial letter tiles until avatars render. | No Glance dependency for either provider; the config activity is Android's widget-picker idiom where iOS uses AppIntents. | [§405](decisions.md#f8-bot-widget-on-the-home-screen-issue-405) |
| 18 | System-level entry points | App Intents (`NewChatIntent`, `NewChatVoiceIntent`, `NewChatInProfileIntent`) with per-Profile entities, for Siri and Shortcuts. | Dynamic launcher shortcuts published per Profile (`ProfileShortcutPublisher`, `ShortcutManagerCompat`). | App Intents have no Compose/Android counterpart; shortcuts are the nearest platform surface. | — (undocumented) |

## How to verify

Each row names the file or symbol that implements the Android side; the anchors above land on the
`decisions.md` section that argued it. To re-check the whole table against the tree:

```sh
cd /path/to/hermex-android-pocket

# 1. rows 1-3: UI toolkit and rendering
grep -rn 'AndroidView(' android/app/src/main/java/com/uzairansar/hermex/ui/chat/MarkdownText.kt
grep -n 'markwon' android/app/build.gradle.kts

# 2. rows 4-5: protocol and network path
grep -rn 'SseStreamClient\|HermesSocketClient' android/app/src/main/java/com/uzairansar/hermex/data/transport
grep -rn 'publishesChangeFrom\|HermesProbePolicy' android/core/hermes-transport/src
grep -rn 'registerNetworkCallback' android/app/src/main/java || echo 'none — row 5 gap, expected'

# 3. rows 6-7, 16: background work and notifications
grep -n 'foregroundServiceType\|POST_NOTIFICATIONS' android/app/src/main/AndroidManifest.xml
grep -rn 'createNotificationChannel' android/app/src/main/java

# 4. rows 8-11: push paths
grep -rn 'bundle_id\|BuildConfig.APPLICATION_ID' android/app/src/main/java/com/uzairansar/hermex/push
grep -rn 'PushPreviewCipher\|ReadPairing' android/app/src/main/java/com/uzairansar/hermex/push

# 5. rows 14-18: persistence, share, widget, shortcuts
grep -rn 'class PersistentCookieJar' android/app/src/main/java/com/uzairansar/hermex/core/network
grep -n 'intent.action.SEND\|HermexWidgetProvider' android/app/src/main/AndroidManifest.xml
grep -rn 'ShortcutManagerCompat' android/app/src/main/java

# 6. no WorkManager anywhere: the background work is the service in row 6
grep -rni 'androidx.work\|WorkManager' android/ || echo 'none — expected'
```

The iOS column is checkable in the read-only vendored tree: `grep -rn 'import SwiftUI' HermesMobile`
(84 files), `HermesMobile/Features/Chat/MarkdownRenderer.swift` (`import MarkdownUI`),
`ChatView.swift:1989` (`beginBackgroundTask`), `Auth/KeychainStore.swift`,
`HermesMobile.xcodeproj/project.pbxproj` (`HermesShareExtension.appex`),
`HermesLiveActivityWidget/Resources/Info.plist` (`com.apple.widgetkit-extension`),
`HermesMobile/AppIntents/`.

A row is only correct if the Android cell matches the code and the link lands on the entry that
introduced it. When a new platform deviation lands without an ADR, add its row with
`— (undocumented)` rather than leaving it out.
