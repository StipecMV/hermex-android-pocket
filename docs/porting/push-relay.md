# Push — what the Android path does today

Push notifications are **not enabled for any user yet**: no published release has been paired
with a relay, and the app bakes no relay URL in. The receive path is no longer a seam, though —
since #110 the APK contains a real `FirebaseMessagingService`, so a build with the CI Firebase
config and a relay that accepts Android receives relay payloads. This page says what the code
does, what it does not do, and what a release would still have to add. It mirrors the
intent of iOS commit `24a739e8` ("docs(push): describe the relay honestly in README and
docs"), whose lesson was: never promise a privacy property that the first push build will
break.

## The four components on iOS, and their Android counterparts

iOS describes four pieces: the `hermex-push` plugin on the host, a relay service, the app,
and a Notification Service Extension. Android has the first, parts of the third, and
neither of the others.

| iOS component | Android today |
|---|---|
| `hermex-push` plugin on the user's host (seals previews, posts events to the relay) | **Host-side only, unchanged.** Nothing in this repository ships or installs it. |
| Relay service (stores install hashes and device tokens, forwards to APNs) | **Present as a repository service, not defaulted.** `relay/hermes_relay.py` is the Android contract in stdlib Python ([`push-relay-service.md`](push-relay-service.md)); the app still bakes no relay URL and requires the user's host to supply one. |
| App: provision host, store pairing, register device, route taps | **Present.** Registration, revocation, the persisted pairing and tap routing are wired; the receive callback is `RelayMessagingService`. |
| `HermesNotificationService` extension that decrypts the banner | **Not needed and not present.** Android has no extension process; decryption is a function call in the app process, before the notification is posted. |

## What is in the APK

The classes live in `android/app/src/main/java/com/uzairansar/hermex/push/`. They compile and
are unit-tested; the connection screen drives the pairing session, and `RelayMessagingService`
is the runtime entry point a relay payload arrives on. Since #141 the enable run is wired end
to end: `AppContainer.pushSession` hands the session an FCM token provider and a client for
the plugin's `GET pairing`, so the row can be turned on for a signed-in server.

| File | What it does |
|---|---|
| `PushPairing.kt` | Pairing value object (relay URL, install key, preview key), tolerant JSON codec, key validation |
| `PushRelayAddress.kt` | Relay URL normalisation: `https` anywhere, plain `http` only to loopback |
| `PushPairingHostApi.kt` | URL builders and failure classification for the plugin's `GET pairing` / `GET capabilities` answers (makes no request itself) |
| `PushPairingState.kt` | Pure enable/disable state machine; decides when a pairing may be persisted |
| `PushPairingStore.kt` | One encrypted document per configured server in `SecretStore` (Keystore-backed) |
| `RelayPushPayload.kt` | Reads the relay's FCM `data` map (`install_hash`, `session_id`, `source`, `kind`, `sealed`) and the plaintext preview shape |
| `PushPreviewCipher.kt` | Opens a sealed preview with AES-256-GCM in memory; any failure yields no preview |
| `RelayPushContent.kt` | Turns a payload plus the matching pairing into banner title/subtitle/body |
| `RelayPushTap.kt` | Turns `install_hash` + `session_id` into a `hermes-agent://chat` deep link |
| `AndroidRelayPushNotificationSink.kt` | Posts the resulting notification; takes the relay's raw `data` map |
| `RelayPushIntake.kt` | **#110.** The delivery decision: one relay `data` map in, `Notified(serverKey, destination)` or `Dropped(reason)` out. Drops when no pairing matches the install hash, when the pairing is disabled, or when the payload has no bot session a tap could open; tolerant of any map shape; no logging |
| `RelayMessagingIntake.kt` | **#110.** The seam behind the service (`RelayMessagingEndpoint`): `onMessageReceived(data)` delegates to `RelayPushIntake`, `onNewToken(token)` forwards a transport-minted token to `PushDeviceRegistrar.refresh` |
| `RelayMessagingService.kt` | **#110.** The real `com.google.firebase.messaging.FirebaseMessagingService`: `onMessageReceived(RemoteMessage)` hands `remoteMessage.data` to the seam, `onNewToken(String)` runs the registration to completion before returning. Registered in `AndroidManifest.xml` with `com.google.firebase.MESSAGING_EVENT`, `exported=false` |
| `RelayMessagingCallbacks.kt` | **#110.** The service's guard and delegation, off the vendor class so it is JVM-tested: a build with no initialised `FirebaseApp` returns `TransportUnavailable` without reading the container, the store or the network; a throw becomes `Failed`, never a process crash |

The ongoing bot-turn notification (`BotTurnNotificationRelay`, `AndroidBotTurnNotificationSink`)
and the stream-status notification are **local**: the app draws them from its own connection
while it is open. They are not push and never touch a relay.

## #110: the receive path

What ships in this slice, all unit-tested on the JVM with no Firebase and no Android:

- **One decision per payload.** `RelayPushIntake.receive` reads the relay's `data` map and
  returns `Notified(serverKey, destination)` after calling the sink exactly once, or
  `Dropped(NoInstallHash | UnknownInstall | PairingDisabled | UnusablePayload | SinkFailed)`.
  A blank, absent or hostile map produces a drop, never an exception; a lookup that throws is
  treated as an unknown install, so a broken secure store cannot crash a messaging callback.
- **Pairing gate.** The payload is drawn only for the pairing whose
  `sha256(install_key)` equals its `install_hash` (two servers that share one install prefer
  the active server, as a tap does), and only while that pairing is enabled.
- **Tap routing.** The reported destination is resolved by `RelayPushTap`, and the Android
  sink builds the same `hermes-agent://chat` URI, so the tap lands on the session the payload
  named, on the server that sent it.
- **Token refresh.** `RelayMessagingIntake.onNewToken` never mints a token: it hands the
  transport's value to `PushDeviceRegistrar.refresh(token)`, which re-registers every stored
  pairing. Blank tokens are ignored; a throwing registrar is reported as
  `RelayPushTokenDecision.Failed` rather than propagated.
- **The service.** `RelayMessagingService : FirebaseMessagingService` overrides
  `onMessageReceived(RemoteMessage)` (handing `remoteMessage.data` to the seam) and
  `onNewToken(String)` (running the registration to completion before it returns). It is
  declared in `AndroidManifest.xml` with the `com.google.firebase.MESSAGING_EVENT` intent
  filter and `android:exported="false"`; no other app can bind it.
- **The dependency is unconditional; the config is not.** `firebase-bom` and
  `firebase-messaging` are plain `implementation` dependencies, because the vendor service
  class has to compile in every clone, config or no config. The `google-services` *plugin* is
  still applied only when `android/app/google-services.json` exists — that file carries the
  API key and is a CI secret (`GOOGLE_SERVICES_JSON`), not a committed file.
- **A config-less build is safe.** With no `google-services.json` Firebase never initialises.
  `RelayMessagingCallbacks` checks `FirebaseApp.getApps(...)` first and answers
  `TransportUnavailable` without touching the container, the secure store or the network, so
  such a build simply never receives a push and never crashes a service callback. A throw from
  either path is reported as `Failed`; nothing propagates to the process.

What a real payload still needs, none of which this repository can supply on its own:

1. **`android/app/google-services.json` in the building machine or CI.** CI decodes it from the
   `GOOGLE_SERVICES_JSON` secret; a local clone without it compiles and runs but never
   initialises Firebase, so it cannot receive anything.
2. **A relay that accepts Android.** `relay/hermes_relay.py` implements the Android device and
   push routes; it still needs the Firebase service-account key and a deployment the phone can
   reach (see [`push-relay-service.md`](push-relay-service.md)).
3. **A host `pairing` read.** Supplied since #141: `AppContainer.readHostPairing` calls the
   plugin's route through the app's OkHttp client (saved session cookie plus the server's
   custom headers) and classifies the answer with `PushPairingHostApi.readPairing`.

### device-check-required

The end-to-end check cannot run in this slice and is **not** claimed. With a signed build that
has a real `google-services.json`, a paired host and a reachable relay, this is the exact
manual pass:

1. Pair a server, confirm push shows as on, then kill the app from Recents.
2. From the host, trigger a bot reply the plugin forwards; confirm **one** notification
   appears with the sealed preview's text when previews are on, and the localized
   "New activity" body when they are off.
3. Tap it: the app cold-starts on the session the payload named, with that server active.
4. Repeat with the app in the background (not killed): the banner appears and the tap goes
   through `onNewIntent` without a second task.
5. Turn push off for that server, trigger another reply: **no** notification appears, and the
   payload that arrives anyway is dropped as `PairingDisabled` (or `UnknownInstall` once the
   document is gone) in logcat-free form — the intake logs nothing.
6. Rotate the token (reinstall, or clear app data and pair again): the relay shows the new
   token under the same install and the old one retired.

Until steps 1–6 have run on a device with a real `google-services.json`, "push works" is not
a claim this repository makes. `PHASES.md` F7 tracks the remainder.

## The rules the code already follows

These hold for any future intake and are enforced by tests today:

- **Pairing is per configured server.** Keys are stored per server key; removing a server
  removes its document. Two server entries that reach the same host share one install, and a
  tap prefers the active server, otherwise the first matching one.
- **One decryptor.** `PushPreviewCipher` is the only code that opens a sealed preview. A
  preview is opened only with the key of the pairing whose
  `sha256(install_key)` matches the payload's `install_hash`, so server A's blob cannot be
  opened with server B's key.
- **No plaintext is stored or logged.** `RelayPushPreview` and `RelayPushContent` redact
  `toString`, nothing writes them to disk, and the tap `PendingIntent` carries a
  `hermes-agent://chat` URI only — no text, no blob, no key.
- **Nothing is persisted until the relay accepts the device.** A failed enable leaves nothing
  to revoke; disabling calls the relay before deleting keys.
- **No default relay.** The iOS app falls back to its maintainer's relay. This fork bakes no
  relay URL into the client: it must come from the user's host, and a host without one
  answers 409.

## What the relay will see, when one exists

Same data inventory the iOS page settled on, so the promise is written before the code that
would break it:

- The relay stores `sha256(install_key)`, never the key itself, plus device tokens.
- It sees device tokens, the notification kind, a coarse source (`bot`, `webui`, other), a
  subagent flag, thread and collapse ids, the session id, and timestamps.
- Title, subtitle, body, profile name, request id and tool arguments stay inside the sealed
  blob. The relay cannot open it; the preview key never leaves the host and the phone.

## References

- [`push-pairing-host-api.md`](push-pairing-host-api.md): the host routes and field rules the
  client enforces, and the relay shapes a future client must match.
- `PHASES.md` F7: current status and the next slice.
- `docs/porting/decisions.md` ADR-15: why preview decryption belongs to `push/` and to
  nothing else.
- iOS `docs/agents/push.md` at `24a739e8`: the source of this page's structure and its
  "describe what is true" rule.

## Status 2026-12-02 — what is done, and what the relay actually needs

| piece | state |
|---|---|
| Firebase project | **done** — `hermex-pocket`, project number `843441558186`, package `sk.stipecmv.hermex.pocket` |
| Config in builds | **done** — secret `GOOGLE_SERVICES_JSON` decoded by both workflows (PR #117); the file is gitignored |
| FCM intake in the app | **in review** — PR #134 adds `RelayMessagingService`, the real `FirebaseMessagingService`, over the intake seam from PR #118 |
| Relay | **merged** — `relay/hermes_relay.py` serves the Android contract as a small stdlib service (PR #115) |

**No Cloudflare account is required.** The upstream relay runs on a Cloudflare Worker because APNs
needs a provider; sending through FCM HTTP v1 needs no platform service at all, just a server that
holds the service-account key and can reach `fcm.googleapis.com`. The relay we ship is that server.

The one credential still missing is that key: Firebase console → Project settings → Service accounts
→ *Generate new private key*. It authorises the relay to send to devices; it must live beside the
relay's config, never in git.

## Host dependency: the `hermex-push` plugin

Push is not self-contained in the app. Like the iOS original, it needs a plugin on the Hermes
host that owns pairing and sends the sealed events — without it the app has nothing to pair
with, so the notification settings stay unusable even though the APK has everything.

| piece | where from | what it does |
|---|---|---|
| `hermex-push` (hermes-agent plugin) | `https://github.com/uzairansaruzi/hermex-push.git/plugin` | mints the pairing (relay URL + install key), seals previews, posts `reply` / `progress` events to the relay on every turn boundary |
| relay | `relay/hermes_relay.py` in this repository, or the upstream Cloudflare Worker | stores `sha256(install_key)` and device tokens, fans out to FCM |
| app | this repository | registers the FCM token, decrypts the preview in-process, routes the tap |

Install on the host (profile-scoped; the root `.env` value is inherited by profiles):

```bash
hermes plugins install 'https://github.com/uzairansaruzi/hermex-push.git/plugin'
hermes plugins enable hermex-push
# in <hermes home>/.env and every profile .env that should push:
HERMEX_PUSH_RELAY_URL=https://<relay-host>:<port>
```

Then restart the gateway so the plugin reads the relay URL, and pair the phone from the
connection screen. A profile without its own plugin copy still pushes as long as one copy is
enabled in a process that shares the Hermes home (the plugin wraps `invoke_hook` for that).

The relay must reach Google: give it the service-account key from
`docs/porting/push-firebase-config.md` via `--fcm-credentials` (or
`HERMES_RELAY_FCM_CREDENTIALS`). Without it the relay writes to an outbox file instead of
calling FCM, which is how the contract is tested.
