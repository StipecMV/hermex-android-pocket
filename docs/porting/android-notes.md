# Android-only notes

Behaviour the iOS app never had to solve. Each row is knowledge this fork owns —
upstream cannot supply it. Add a row whenever a port forces an Android-specific
decision.

| # | Area | Note | Phase |
|---|---|---|---|
| 1 | transport | iOS moved to `/api/ws` (JSON-RPC) in 2.0; the Android port is SSE-only (`SseStreamClient.kt`). Both transports must coexist while webui servers stay supported. | F3 |
| 2 | transport | SSE reconnect across network changes (Wi-Fi ↔ mobile ↔ Tailscale) needs explicit backoff + `Last-Event-ID` resume; iOS relies on URLSession behaviour that has no direct OkHttp equivalent. | F2 |
| 3 | auth | `PersistentCookieJar` keeps the webui session; Android process death can drop it, so the session must be restorable from DataStore, not memory. | F2 |
| 4 | background | Long streams die when the app is backgrounded without a foreground service; iOS keeps them alive. Notification permission (Android 13+) must be requested before the service starts. | F8 |
| 5 | background | Doze/App Standby delay reconnects; align heartbeat interval with the host's idle timeout instead of relying on OS wake-ups. | F8 |
| 6 | UI | iOS top navigation → Android bottom navigation + Material 3; iOS swipe-back → predictive back gesture. Functional parity, not pixel parity. | F4 |
| 7 | UI | Markdown/HTML rendering: iOS uses native WebKit views; Android uses Markwon + a WebView fallback for HTML reports and mermaid diagrams. | F4 |
| 8 | sharing | iOS share extension → `ACTION_SEND` intent filter; attachments arrive as content URIs, not file paths. | F8 |
| 9 | push | iOS Notification Service Extension decrypts E2E payloads; Android equivalent is `FirebaseMessagingService` + the same crypto, which must run before the notification is posted. The pairing keys are a bearer capability, so Android keeps them in `SecretStore` (keystore-encrypted) rather than the Keychain access group iOS shares with its extension — a `FirebaseMessagingService` in the same process reads the same document. Host contract: `docs/porting/push-pairing-host-api.md`. | F7 |
| 10 | build | Fork vendors the iOS tree for `ci/endpoint_parity.py`; pin the parity target via `UPSTREAM_PARITY_TAG` instead of tracking `master`. | F0 |
| 11 | transport | iOS `LDSwiftEventSource` silently drops `onError` when its connection-error handler answers `.shutdown`, so iOS had to re-deliver the error itself (`b5900d19`). OkHttp has no such gap: `IOException` reaches `SseStreamClient`'s callback and a clean EOF is classified by `ChatStreamRecoveryPolicy`. Do not add a second synthetic error — two existing tests define that contract. | F2 |
| 12 | transport | iOS probes a socket after `NWPathMonitor` fires; Android's equivalent is `ConnectivityManager.registerNetworkCallback`, which fires for every network that appears (VPN + Wi-Fi together) and often more than once per handover. Debounce through `HermesNetworkPath.publishesChangeFrom` (same satisfied+interfaces rule) before calling `HermesSocketClient.probe()`; the call blocks up to 8 s, so run it on a background executor, never the main thread. `NET_CAPABILITY_VALIDATED` is the closest `satisfied`; `NET_CAPABILITY_NOT_SUSPENDED` guards Doze's suspended path. | F4 |
| 13 | bots | Bot identity comes from Desktop's look block, which the **REST** roster already carries: `/api/profiles` rows include `bot_title` (the same value as `ui_meta["hermes-bots"].title`) and `ui_meta`. `BotRoster` now resolves Desktop title → `display_name` → Profile name (`default` reads as Hermes), and Desktop description → core `description`, matching iOS `BotProfile.init` (`492afe81`). The REST row has no `canonical_session.preview`, `last_active`, `has_avatar` or `ui_meta_revisions`, so the inbox subline falls back to the description → Profile id and shows no relative timestamp (both are gateway-row fields on iOS). | F5 |
| 14 | bots | Desktop avatars are read with the gateway call `profiles.get_asset`, which needs `/api/ws`. The Android inbox is REST-only (row 1) and production never constructs a `ChatHostTransport` yet, so `ui/bots/BotAvatarStore.kt` is shipped with no `Source`: rows keep the letter tile until the socket is wired. The store itself is done and JVM-tested — keyed by server + Profile, revision-aware (an unchanged look is not refetched), 3 MB data-URL cap, 192 px thumbnail, memory only, a failed call ends the pass without touching the roster. Only the final `BitmapFactory` decode lives in `ui/bots/BotAvatarTile.kt` and is not JVM-testable; the thumbnail bound is asserted through `BotAvatarStore.MaxPixelSize` instead. | F5 |
| 15 | kanban | The browsed Board is remembered per server in the app's existing DataStore document (`LocalSettingsRepository.saveKanbanBoard`, key `kanban.selectedBoard::<serverId>`), the same shape as `show_cli_sessions::<serverId>` — iOS uses `UserDefaults` keyed by the server URL. `KanbanBoardRestorePolicy` is pure and takes the fresh Board list + the saved slug + the server id, so the ViewModel never restores another server's Board and a slug missing from `GET /api/kanban/boards` is cleared instead of requested; a warm refresh keeps the in-session choice and only a cold load reads the preference. Browsing still never calls `POST /api/kanban/boards/{slug}/switch`. | F6 |
| 16 | bots | Compose has no `Task.detached(priority: .utility)`: a `remember { }` block runs on the composition (main) thread, so a `BitmapFactory` decode there blocks the frame for the whole payload — iOS decodes off-main in `BotAvatarStore.swift:63`. Any `BitmapFactory` work over bytes from the host belongs in `produceState`/`LaunchedEffect` on `Dispatchers.Default`, which also keeps the decode out of recomposition. | F5 |

## 11. Raw `Text("…")` literals fail CI, symbols do not

`ci/migrate_android_compose_literals.py --check` rejects any UI copy that is not in
the iOS-backed catalog — a plain `Text("×")` fails with
`Found unregistered Android UI copy`. Pass glyphs through `HermexIconButton(symbol = "×")`
or use `localizedString("Key")`; the checker only inspects literal `Text(...)` arguments.
