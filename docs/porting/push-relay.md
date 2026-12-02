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
they are unit-tested, and nothing calls them at runtime yet: no screen enables push, and no
service receives a payload. The intake below is the body a future messaging service will
delegate to, not a live delivery path.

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
| `RelayPushIntake.kt` | **New (#110).** The delivery decision: one relay `data` map in, `Notified(serverKey, destination)` or `Dropped(reason)` out. Drops when no pairing matches the install hash, when the pairing is disabled, or when the payload has no bot session a tap could open; tolerant of any map shape; no logging |
| `RelayMessagingIntake.kt` | **New (#110).** The Firebase seam: `onMessageReceived(data)` delegates to `RelayPushIntake`, `onNewToken(token)` forwards a transport-minted token to `PushDeviceRegistrar.refresh`. The `FirebaseMessagingService` itself is a `TODO(#110)` — see below |

The ongoing bot-turn notification (`BotTurnNotificationRelay`, `AndroidBotTurnNotificationSink`)
and the stream-status notification are **local**: the app draws them from its own connection
while it is open. They are not push and never touch a relay.

## #110: the intake path, and what still blocks it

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
- **No Firebase dependency.** `android/app/build.gradle.kts` is unchanged and
  `AndroidManifest.xml` declares no service. The vendor call site is marked
  `TODO(#110)` naming `com.google.firebase.messaging.FirebaseMessagingService`.

What a real payload still needs, none of which this repository can supply on its own:

1. **An Android Firebase project** and `android/app/google-services.json` (project id, sender
   id, API key). Without it the Firebase SDK refuses to initialise at all, so a service class
   could not be exercised even if it compiled.
2. **Maintainer approval for the `firebase-messaging` dependency**, which the issue's hard
   rules exclude from this slice.
3. **The service declaration** — `RelayMessagingService : FirebaseMessagingService`, its two
   overrides delegating to `RelayMessagingIntake`, and the
   `com.google.firebase.MESSAGING_EVENT` intent filter in `AndroidManifest.xml`.
4. **A relay that accepts Android.** The relay contract in
   [`push-pairing-host-api.md`](push-pairing-host-api.md) is written in APNs terms
   (`bundle_id`, `environment`); it has to accept an FCM token and
   `sk.stipecmv.hermex.pocket`.

### device-check-required

The end-to-end check cannot run in this slice and is **not** claimed. When Firebase and a
relay exist, this is the exact manual pass:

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
| FCM intake in the app | in review — PR #118 puts `FirebaseMessagingService` behind a seam |
| Relay | in review — PR #115 serves the Android contract as a small stdlib service |

**No Cloudflare account is required.** The upstream relay runs on a Cloudflare Worker because APNs
needs a provider; sending through FCM HTTP v1 needs no platform service at all, just a server that
holds the service-account key and can reach `fcm.googleapis.com`. The relay we ship is that server.

The one credential still missing is that key: Firebase console → Project settings → Service accounts
→ *Generate new private key*. It authorises the relay to send to devices; it must live beside the
relay's config, never in git.

## The real FCM HTTP v1 sender (#113)

The relay now ships the sender the seam was for. `FcmHttpSender` posts a data-only Android
message to `https://fcm.googleapis.com/v1/projects/{project_id}/messages:send`; it mints its
own OAuth access token from a Google service account with a pure-stdlib RS256 JWT, so there
is still no third-party dependency and still no credential in this repository.

### Enable it

Point the relay at the service-account JSON Firebase generated:

```bash
# flag
python3 relay/hermes_relay.py --port 8787 \
    --state /var/lib/hermes-relay/state.json \
    --fcm-service-account /etc/hermes-relay/fcm-service-account.json

# or environment
export HERMEX_RELAY_FCM_SA=/etc/hermes-relay/fcm-service-account.json
python3 relay/hermes_relay.py --port 8787 --state /var/lib/hermes-relay/state.json
```

With neither set, nothing changes: the relay keeps `FileFcmSender` and appends to
`--outbox`, so it still runs with no credentials. The startup line says which sender is
live (`outbox=…` or `fcm_project=…`); it never prints the key, a token or a path with the
key in it.

The service account needs the **Firebase Cloud Messaging API** enabled and the
`https://www.googleapis.com/auth/firebase.messaging` scope, which is the only scope the
relay requests. `project_id` comes from the JSON file itself.

### What the sender does

| Case | Behaviour |
|---|---|
| 200 | returns FCM's `projects/…/messages/<id>` name |
| 401 | drops the cached token, mints one new one and retries **once**; a second 401 is a failure |
| 404, or `UNREGISTERED` in the error details | retires the device token in `RelayStore`, so later pushes stop sending to it; the rest of the install's devices still get the push |
| 429 and 5xx | retries with bounded exponential backoff (`0.5s`, `1s`; 3 attempts total), then fails as `push_unavailable` |
| other 4xx | fails as `push_unavailable` without retrying |

The `data` map carries exactly what `parse_push` validates — `v`, `event_id`, `thread_id`,
`session_id`, `source`, `kind`, `is_subagent`, `sent_at`, `collapse_id`, `sealed` — plus
`install_hash`, which the app already reads. Values are strings, as FCM requires
(`is_subagent` is `"true"`/`"false"`); `collapse_id` also sets `android.collapse_key`, and
`android.priority` is `high`. No `notification` block is sent, so the app's own intake posts
the banner. Anything outside that key set is refused before a request is made, again so a
plaintext field cannot reach FCM through this path. The sender itself logs nothing.

### What a green unit run does and does not prove

`python3 -m unittest relay.test_relay` (43 tests) proves the JWT is structurally right and
that its signature verifies under `openssl dgst -sha256 -verify` against a throwaway RSA
key generated inside the test; that the token exchange is the right form POST and is
cached until 60 seconds before expiry; that the 401 refresh happens exactly once; that the
request body has the exact shape above; that a 404/`UNREGISTERED` answer removes the
device; and that 429/5xx retries are bounded. It uses a fake HTTP opener throughout.

**It does not prove the credentials work, and no live send was performed.** A real
service-account key was not available to this change, and no request reached
`oauth2.googleapis.com` or `fcm.googleapis.com`. What the live check still has to show:

1. Google accepts the assertion for the real key and client email (a wrong key id, a
   revoked key, or the FCM API not enabled all fail here, not in unit tests).
2. FCM accepts the message shape for `sk.stipecmv.hermex.pocket`, including the
   `collapse_key` and data-only payload, and returns a message name.
3. A device receives the data map and the app decrypts and posts the banner (the
   `device-check-required` pass above).
4. A genuinely stale token comes back `UNREGISTERED` and the relay then stops sending to
   it — the unit test fabricates that response, it does not produce one.

Until those four have run against the real project, "the relay can send push" is not a
claim this repository makes.
