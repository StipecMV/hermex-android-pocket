# Android relay service — local contract implementation

**Status:** runnable locally, contract-complete for F7's device routes and push ingress;
**no Firebase credentials, no production deployment**. The service is
[`relay/hermes_relay.py`](../../relay/hermes_relay.py), with tests in
[`relay/test_relay.py`](../../relay/test_relay.py) and an observed curl round trip in
[`relay/README.md`](../../relay/README.md).

This page documents the other side of the contract the app already implements. It does not
replace [`push-pairing-host-api.md`](push-pairing-host-api.md) (host routes and field rules)
or [`push-relay.md`](push-relay.md) (what the Android path does today and does not).

## Why a local service

The client stack (`PushRelayDeviceApi`, `PushRelayClient`, `PushDeviceRegistrar`,
`RelayPushPayload`) was written against a relay that did not exist for Android: the iOS
relay speaks APNs, and this repository had no Firebase credentials. Without a server, the
client could only be tested against a mock. This service makes the contract executable:

- the exact four-field registration body the Kotlin client sends is accepted or rejected
  with the documented statuses;
- a sealed preview can travel from host ingress to a sender outbox without the relay ever
  holding the seal key;
- revoke, refresh and the device limit behave the way `PushDeviceRegistrar` assumes.

It is stdlib-only Python 3 (no third-party imports, no framework), one process, one JSON
file. That is deliberate: the contract is small, and a dependency-free service is one that
can be read in full before it is trusted with device tokens.

## Run

```bash
python3 relay/hermes_relay.py --host 127.0.0.1 --port 8787 \
    --state /tmp/hermes-relay-state.json \
    --outbox /tmp/hermes-relay-outbox.jsonl
```

`--port 0` picks a free port. Startup prints the bound address and the absolute state and
outbox paths; it never prints a key.

| Setting | CLI | Environment | Default |
|---|---|---|---|
| Bind address | `--host` | `HERMES_RELAY_HOST` | `127.0.0.1` |
| Port | `--port` | `HERMES_RELAY_PORT` | `8787` |
| State file | `--state` | `HERMES_RELAY_STATE` | `hermes-relay-state.json` |
| Outbox (local sender) | `--outbox` | `HERMES_RELAY_OUTBOX` | `hermes-relay-outbox.jsonl` |
| Devices per install | `--device-limit` | `HERMES_RELAY_DEVICE_LIMIT` | `32` |

There is no seal key setting, because the relay never needs one.

## Contract

The install key is the capability in the path, exactly as the client builds it
(`PushRelayDeviceApi.devicesUrl`). It must be 64 lowercase hex characters; anything else is
`400 invalid_install_key`. The relay validates it and immediately reduces it to
`sha256(install_key)` — the key itself is never stored or logged.

### `POST /installs/{install_key}/devices`

Registers or refreshes one device. The body is **exactly** what
`PushRelayDeviceApi.registrationBody` builds and nothing else:

```json
{
  "device_token": "…",
  "bundle_id": "sk.stipecmv.hermex.pocket",
  "environment": "sandbox",
  "prefs": {
    "replies": true,
    "mute_subagents": true,
    "previews": true,
    "presence_suppression": true
  }
}
```

| Status | When | Body |
|---|---|---|
| `201` | a new `(install, token)` was stored | `{"install_hash", "device": {…}, "created": true}` |
| `200` | the same token was refreshed (prefs replaced, no second device) | `{"install_hash", "device": {…}, "created": false}` |
| `400` | malformed JSON, missing/extra top-level field, missing/extra prefs key, non-boolean pref, bad environment, bad install key, or a token with no derivable transport | `{"error": "malformed_body" \| "invalid_install_key" \| "unprovenanced_token", "detail"}` |
| `409` | a **new** token and the install already holds `--device-limit` devices | `{"error": "device_limit_reached"}` |
| `411` / `413` | no `Content-Length` / body over 256 KiB | `{"error": …}` |
| `503` | the state file cannot be read or written | `{"error": "storage_unavailable"}` |

Android identity is read from the build, not guessed:

- `bundle_id` = Gradle `applicationId`, `sk.stipecmv.hermex.pocket` → `platform: "android"`,
  `provenance: "fcm"`.
- Any other syntactically valid reverse-DNS bundle id → `platform: "ios"`,
  `provenance: "apns"` (the iOS side of the same contract).
- A `bundle_id` that is absent, blank or neither of those has **no transport**, and the
  registration is refused `400 unprovenanced_token` rather than defaulted to FCM or APNs.
- `environment` is one of the two values `PushRelayEnvironment.wireValue` sends:
  `sandbox` (debug build) or `production` (release build). Case-sensitive; `prod`,
  `Sandbox` and `""` are `400`.

`prefs` is the four flags `PushPreferences.toJson()` sends. All four are required and must be
JSON booleans, so a partial or renamed set cannot be mistaken for the app's defaults.

### `DELETE /installs/{install_key}/devices/{device_token}`

Revokes one device. The token is the URL-encoded path segment the client builds
(`PushRelayDeviceApi.encodeSegment`), decoded before lookup.

| Status | When | Body |
|---|---|---|
| `200` | always, including a token or install the relay does not hold | `{"revoked": true, "removed": true\|false}` |
| `400` | malformed install key, or an empty token segment | `{"error": "invalid_install_key" \| "malformed_body"}` |
| `503` | the state file cannot be written | `{"error": "storage_unavailable"}` |

Idempotency is the contract: the client must be able to retry a revoke, and a rotation
deletes the old token after the new one is accepted.

### `POST /installs/{install_key}/push`

Host-side ingress: one sealed preview plus the cleartext envelope. The relay forwards it to
every device registered under that install and stores nothing from it.

```json
{
  "v": 1,
  "event_id": "evt-1",
  "thread_id": "thread-1",
  "session_id": "session-1",
  "source": "bot",
  "kind": "reply",
  "is_subagent": false,
  "sent_at": 1700000000,
  "collapse_id": "collapse-1",
  "sealed": "base64(nonce || ciphertext || tag)"
}
```

Only `sealed` is required; the rest are optional envelope fields. The allowlist is exactly
the envelope inventory in [`decisions.md`](decisions.md) ADR-15, and `install_hash` is
computed by the relay rather than accepted from the body.

| Status | When | Body |
|---|---|---|
| `202` | forwarded to every device | `{"install_hash", "accepted": N, "message_ids": […]}` |
| `400` | plaintext field present (`plaintext_not_accepted`), unknown field, missing/non-base64 `sealed`, bad field type | `{"error", "detail"}` |
| `404` | the install has no registered device | `{"error": "unknown_install"}` |
| `503` | the sender raised | `{"error": "push_unavailable"}` |

A sender failure is `503` (retryable), matching the contract's "storage or push provider
unavailable" status. The relay does not retry on its own and does not queue: this is a
forwarder, not a delivery system.

### `GET /healthz`

`200 {"ok": true, "service": "hermes-relay", "version": 1}`. No other `GET` is served, so
there is no route that lists tokens.

## Storage

One JSON document at `--state`, written atomically (temp file in the same directory,
`fsync`, `os.replace`, then a directory `fsync` where supported):

```json
{
  "version": 1,
  "installs": {
    "5604b28faf3f277eff8e3f611e4f85c590e98cf2d3ef4ecc9010adb569ab2993": {
      "created_at": "2026-12-02T08:25:16Z",
      "devices": {
        "<device_token>": {
          "token": "<device_token>",
          "bundle_id": "sk.stipecmv.hermex.pocket",
          "environment": "sandbox",
          "platform": "android",
          "provenance": "fcm",
          "prefs": {
            "replies": true,
            "mute_subagents": true,
            "previews": true,
            "presence_suppression": true
          },
          "registered_at": "2026-12-02T08:25:16Z",
          "updated_at": "2026-12-02T08:25:16Z"
        }
      }
    }
  }
}
```

The map key is `sha256(install_key)`, which is also the `install_hash` the app reads in a
push's `data` map. There is no field for the key, the seal key, a plaintext preview, a
session id, or a timestamp from a push. Revoking the last device leaves the install entry
with `"devices": {}`; the hash is not secret and keeping it makes a re-pair a known install.

The state file contains device tokens: treat it as a credential store (mode `0600`, not in
git — `relay/.gitignore` covers the default filenames).

## What real Firebase credentials add

Nothing in the contract, the storage layout or the routes changes. The only code change is
one `FcmSender` implementation:

1. Implement `FcmSender.send(message)` against FCM HTTP v1
   (`https://fcm.googleapis.com/v1/projects/{project}/messages:send`) using a service
   account; obtain the OAuth token with the standard library (`urllib` + a signed JWT) or a
   small vendored helper, keeping the no-third-party rule if desired.
2. Map the relay's `message` to an FCM message: `message.token` becomes
   `message.token`, and `message.data` is sent as a **string-valued** data map (FCM requires
   strings, so `v`/`sent_at`/`is_subagent` are stringified on the wire — the app already
   reads the relay's map as strings, `RelayPushPayload.fromData`).
3. Use `collapse_id` as `android.collapse_key` where present, and set a short TTL
   consistent with the notification kind.
4. Delete the device on FCM `UNREGISTERED`/`404` (the relay-owned revocation the client
   assumes), and return `503` on `429`/`5xx` so the host retries later.
5. For `provenance: "apns"` devices, add a second sender and dispatch on provenance; the
   Android sender must not be handed an APNs token.

Credentials would arrive as a service-account file path in an environment variable and
would live only in the deployment, never in this repository. Until then the default sender
appends each message to `--outbox` as one JSON line and returns a deterministic local
message id, which is what the README's round trip reads.

## Privacy invariants

These are properties of the service, enforced in code and pinned by tests:

1. **Only the install hash is stored.** The key is validated and hashed in the handler;
   `RelayStore` never receives it. Asserted by reading the raw state file.
2. **The raw path is never logged.** An accepted request logs method and status only. A
   refused one (#275) adds the path with its install segment replaced by
   `install:<sha256>` — the identifier the state file and the responses already carry — plus
   the response's machine-readable `error` code and the peer (`X-Forwarded-For`, else the
   TCP address). No query string, no headers beyond that, no body; the install key itself
   never reaches the log. Pinned by `RejectionLogTest`.
3. **No plaintext is accepted, let alone stored.** A push naming `title`, `subtitle`,
   `body`, `profile`, `request_id`, `bot_name`, `text` or `preview` is refused `400
   plaintext_not_accepted`. Unknown fields are refused too, so a future plaintext field
   cannot slip through.
4. **Nothing from a push is persisted.** The ingress body is validated, forwarded, and
   dropped; the state file holds device metadata only. Asserted by searching the state file
   for the sealed marker and envelope values after a push.
5. **No seal key exists in the service.** There is no CLI flag, environment variable, field
   or storage slot for it. The relay cannot open a preview because it never has the key.
6. **The sealed blob is forwarded unchanged.** No decode, re-encode or normalization; the
   sender receives the exact string the host posted, which is required for the app's
   AES-GCM AAD (`hermex-preview-v1:<install_hash>`) to verify.
7. **No default transport.** A registration that names neither the Android id nor a valid
   iOS bundle id is rejected rather than guessed, so a token is never sent to the wrong
   provider.
8. **Responses carry no capability.** Registration and push responses name the hash, the
   token's metadata and message ids; the install key and sealed blob are not echoed by the
   push response.

## Limits and non-goals

- Single process, single JSON file; no replication, no queue, no retry. Fine for a homelab
  relay and for contract tests, not for multi-node production.
- No TLS and no client authentication beyond the install-key capability. Put it behind a
  TLS reverse proxy; loopback-only is the default bind.
- No live-activity route (`PUT …/activities/{session}`) and no `POST …/notify` self-test;
  both are iOS-only in the contract and outside F7's Android scope.
- Not referenced by the Android app (no Firebase intake yet), so nothing here runs in a
  release build.
