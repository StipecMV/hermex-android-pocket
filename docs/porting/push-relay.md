# Push — what the Android path does today

Push notifications are **not shipped** in any Android release. This page says what the
code does, what it does not do, and what a release would still have to add. It mirrors the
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
| Relay service (stores install hashes and device tokens, forwards to APNs) | **Does not exist for Android.** This repository ships no relay, and no relay is bundled or defaulted in the app. |
| App: provision host, store pairing, register device, route taps | **Partially present, unreferenced.** See the table below. |
| `HermesNotificationService` extension that decrypts the banner | **Not needed and not present.** Android has no extension process; decryption is a function call in the app process, before the notification is posted. |

## What is in the APK

The classes live in `android/app/src/main/java/com/uzairansar/hermex/push/`. They compile,
they are unit-tested, and nothing calls them at runtime: no screen enables push, no service
receives a payload.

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

The ongoing bot-turn notification (`BotTurnNotificationRelay`, `AndroidBotTurnNotificationSink`)
and the stream-status notification are **local**: the app draws them from its own connection
while it is open. They are not push and never touch a relay.

## What is missing before a user sees a remote notification

1. **A transport.** `AndroidManifest.xml` declares no messaging service and
   `android/app/build.gradle.kts` declares no `firebase-messaging`. A payload cannot arrive.
2. **A relay client.** There is no call to register a device token, refresh it, or revoke it,
   and no code posts to `{relay}/installs/…`. `PushRelayAddress` only validates an address.
3. **A way to pair.** `PushPairingStore` and `PushPairingState` have no UI caller; there is no
   screen that reads the plugin's pairing route or asks for notification permission on its
   behalf.
4. **A relay that accepts Android.** The relay contract in
   [`push-pairing-host-api.md`](push-pairing-host-api.md) is written in APNs terms
   (`bundle_id`, `environment`). It has to accept an FCM token and
   `sk.stipecmv.hermex.pocket` first.

Until all four exist, "push notifications" is not a feature of this app, and the README does
not list it as one. `PHASES.md` F7 tracks the remainder.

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
| FCM intake in the app | in review — PR #118 puts `FirebaseMessagingService` behind a seam |
| Relay | in review — PR #115 serves the Android contract as a small stdlib service |

**No Cloudflare account is required.** The upstream relay runs on a Cloudflare Worker because APNs
needs a provider; sending through FCM HTTP v1 needs no platform service at all, just a server that
holds the service-account key and can reach `fcm.googleapis.com`. The relay we ship is that server.

The one credential still missing is that key: Firebase console → Project settings → Service accounts
→ *Generate new private key*. It authorises the relay to send to devices; it must live beside the
relay's config, never in git.
