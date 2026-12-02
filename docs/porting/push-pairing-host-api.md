# Push pairing — host contract

Client groundwork for **F7** (issue #8). This slice started model-only — no FCM, no
`FirebaseMessagingService`, no HTTP client — and that is still true of the transport: no
payload can reach the app. Since then the receive side has been added as pure classes
(`RelayPushPayload`, `PushPreviewCipher`, `RelayPushContent`, `RelayPushTap`,
`AndroidRelayPushNotificationSink`); none of them has a production caller. What exists,
what does not, and why is [`push-relay.md`](push-relay.md).

This page fixes the vocabulary the rest of F7 will use and records what a Hermes host must
expose before an Android phone can pair at all.

Parity reference: iOS 2.2.0 (`UPSTREAM_PARITY_TAG`, `9b55fa34`) —
`HermesMobile/Push/PushPairing.swift`, `Push/PushRegistrar.swift`,
`Networking/Bots/BotDashboardClient.swift`, `Features/Bots/HermexPushPairing.swift`.
Everything below is read from that code, not invented.

## Android pieces

| File | What it is |
|---|---|
| `app/.../push/PushPairing.kt` | Pairing value object, preferences, tolerant JSON codec, key validation |
| `app/.../push/PushRelayAddress.kt` | Relay URL normalisation (https anywhere, http loopback only) |
| `app/.../push/PushPairingHostApi.kt` | Plugin route URLs, `GET pairing` / `GET capabilities` classification, plugin version |
| `app/.../push/PushPairingState.kt` | Pure enable/disable state machine and persistence rule |
| `app/.../push/PushPairingStore.kt` | One encrypted document in `SecretStore`, per configured server |
| `app/.../push/RelayPushPayload.kt` … `AndroidRelayPushNotificationSink.kt` | receive side: decode, decrypt, deep-link, post — all unreferenced, no transport |

Tests: `app/src/test/.../push/` (16 classes).

## Host contract

The host is the user's Hermes server (`hermes-webui`). The plugin is `hermex-push`.
The client reads two routes; both must answer for the same authenticated session the
rest of the app uses (cookie/session auth), and neither may have browser-only side effects.

### `GET /api/plugins/hermex-push/pairing`

Reads (and on first use mints) the install's keys. This is the only route that has to work
for a first pairing.

| Status | Body | Meaning |
|---|---|---|
| 200 | `{"relay_url": "...", "install_key": "...", "preview_key": "...", "plugin_version": "0.7.0"}` | Pairing keys |
| 409 | anything | Plugin is loaded but `HERMEX_PUSH_RELAY_URL` is not set; host fixes this without reinstall/restart |
| 404 | `{"detail": "Plugin not found"}` | Plugin is off or not installed |
| 404 | `{"detail": "No such API endpoint…"}` or `{"error": "Headless backend…"}` | Plugin is on disk but the dashboard has not mounted it — needs a dashboard restart |
| other | — | Refusal (auth, 5xx); retryable, says nothing about the plugin |

Field rules (the client refuses a pairing that violates them, rather than storing keys the
relay could never use):

- `install_key` — exactly 64 lowercase hex characters. Bearer capability; whoever holds it
  manages this install's devices. Never log it, never embed it in a URL that is printed.
- `preview_key` — base64 of exactly 32 bytes (AES-256-GCM key for payload previews).
- `relay_url` — `https` anywhere, plain `http` only to loopback (`localhost`, `127.0.0.1`,
  `::1`). No userinfo, query or fragment. Trailing slashes are not significant.
- `plugin_version` — optional; dot-separated whole numbers. Absent means older than any
  known version (iOS treats it as such).

### `GET /api/plugins/hermex-push/capabilities` (plugin 0.5.0+)

`{"plugin_version": "0.7.0", "routes": ["GET /pairing", "POST /restart", "…"]}`

Each route is `"<METHOD> <path below the plugin mount>"`. A feature that needs a POST route
shows only where the list says it is mounted, because a POST cannot be probed without running
it. Any 404 reads as "supports nothing" — older plugin, unloaded plugin and no plugin all look
the same there; only `GET pairing` distinguishes them.

### Environment

- `HERMEX_PUSH_RELAY_URL` — the relay address the plugin reports as `relay_url`. A host that
  has never been set up answers 409 on `pairing` until it is written.

## Relay contract (target, no Android client yet)

The relay is a **separate service**, not the host. The client will call it directly; the host
never proxies these. Shapes below are from iOS `Push/PushRelayClient.swift` and the relay's
own contract, so they are the target, not a suggestion. This repository currently implements
none of them: `PushRelayAddress` validates a relay URL and nothing dials one.

| Call | Purpose |
|---|---|
| `POST {relay}/installs/{install_key}/devices` | Register or refresh this device |
| `DELETE {relay}/installs/{install_key}/devices/{device_token}` | Revoke this device (idempotent; unknown token still 200) |
| `PUT {relay}/installs/{install_key}/devices/{token}/activities/{session}` | Live-activity registration (iOS only; F7 scope TBD) |
| `POST {relay}/installs/{install_key}/notify` | Self-test notification |

Device registration body:

```json
{
  "device_token": "…",
  "bundle_id": "…",
  "environment": "sandbox" | "production",
  "prefs": {
    "replies": true,
    "mute_subagents": true,
    "previews": true,
    "presence_suppression": true
  }
}
```

Statuses the client must handle: 400 (body/environment wrong), 409 (install at its 32-device
limit), 503 (relay storage or push provider unavailable — retry), plus transport failure.

## What the host / relay must add for Android

These are open questions, deliberately not decided in this slice:

1. **Device identity.** `bundle_id` + `environment` are APNs fields. Android has
   `applicationId = sk.stipecmv.hermex.pocket` and FCM tokens; the relay must accept an
   Android registration (new field or a relaxed `bundle_id`) before FCM work starts.
2. **No default relay.** The iOS app defaults to the relay its maintainer runs. This fork
   does not bake any third-party relay into the client: `relay_url` must come from the host,
   and a host with none answers 409.
3. **Plugin version floor.** The vocabulary above matches `hermex-push` 0.7.0 (iOS 2.2.0).
   An older plugin still pairs if it answers `GET pairing`, but `plugin_version` and
   `capabilities` may be missing.
4. **Notification transport.** FCM/`FirebaseMessagingService` is still ahead; no Android
   client calls the relay yet, so nothing in this page is exercised outside tests. Preview
   decryption and tap routing landed in #49 (`23e00ad5`, ADR-15); the missing piece is the
   intake that receives the relay's `data` map and calls `AndroidRelayPushNotificationSink`.

## Invariants the client code already enforces

These are model and store rules that the unit tests pin. The relay calls they describe belong
to the state machine's transitions; with no relay client, none has run against a live relay.

- Notification permission is requested before the host is touched; a denied permission never
  reads the plugin.
- Keys are read into memory, and persisted only after the relay accepted the device token
  (`PushPairingMachine.persistable`). A failed enable leaves nothing to revoke.
- A device-token rotation while paired re-registers through `Registering`; the old token stays
  stored until the relay accepts the new one.
- Disabling calls the relay first and only then removes keys; a failed relay call changes
  nothing and the host stays paired. `Forget` always leaves nothing behind.
- Two server entries that reach one install (LAN and tunnel address) share the registration;
  turning one off must not silence the other.
