# Android relay — local contract service

A minimal, stdlib-only Python 3 service that speaks the relay contract the Android app is
already written against (`android/app/src/main/java/com/uzairansar/hermex/push/`,
[`docs/porting/push-pairing-host-api.md`](../docs/porting/push-pairing-host-api.md)).
It exists because the client had a contract and no server: this repository shipped no relay
and no Firebase credentials, so nothing could exercise `PushRelayClient` outside a
`MockWebServer`.

What it does:

- registers a device token for an install (`POST /installs/{key}/devices`), upserting by
  token so the launch refresh is idempotent;
- revokes one (`DELETE /installs/{key}/devices/{token}`), idempotently;
- forwards a sealed preview to every registered device of the install
  (`POST /installs/{key}/push`, and `POST /installs/{key}/notify` — the path the
  `hermex-push` host plugin posts to; both share one handler) through an injectable sender;
- persists only `sha256(install_key)`, device tokens and their derived transport metadata.

What it is not: a production push service, a TLS terminator, or an authentication proxy.
The install key in the path is the capability, exactly as the contract says. Run it behind
a TLS reverse proxy for anything but loopback.

There are **no third-party dependencies** — standard library only, one JSON file, no
framework. The FCM sender is a seam; with no Firebase credentials the default sender writes
each message to a local JSONL outbox so the round trip is observable. Naming a Google
service-account file switches to the real FCM HTTP v1 sender (see
[`docs/porting/push-relay.md`](../docs/porting/push-relay.md#the-real-fcm-http-v1-sender-113)).

## Run

```bash
python3 relay/hermes_relay.py --host 127.0.0.1 --port 8787 \
    --state /tmp/hermes-relay-state.json \
    --outbox /tmp/hermes-relay-outbox.jsonl
```

`--port 0` binds a free port and prints the chosen one on stderr. The startup line names
the state path and either the outbox path or the FCM project, and never a key.

| Option | Environment variable | Default | Meaning |
|---|---|---|---|
| `--host` | `HERMES_RELAY_HOST` | `127.0.0.1` | bind address |
| `--port` | `HERMES_RELAY_PORT` | `8787` | bind port (`0` = pick a free one) |
| `--state` | `HERMES_RELAY_STATE` | `hermes-relay-state.json` | JSON state file, written atomically |
| `--outbox` | `HERMES_RELAY_OUTBOX` | `hermes-relay-outbox.jsonl` | local sender's message log |
| `--fcm-service-account` | `HERMEX_RELAY_FCM_SA` | unset | service-account JSON; enables the real FCM sender (stdlib) |
| `--fcm-credentials` | `HERMES_RELAY_FCM_CREDENTIALS` | unset | legacy alias for the same file via the google-auth sender; ignored when `--fcm-service-account` is set |
| `--device-limit` | `HERMES_RELAY_DEVICE_LIMIT` | `32` | devices per install before `409` |

## Test

```bash
python3 -m unittest relay.test_relay
```

The suite covers the exact registration body the Kotlin client sends, upsert idempotency,
revoke then re-register, the 409 device limit, every 400 case (unknown/missing field, unknown
bundle id, bad environment, bad prefs, malformed JSON, bad install key), push forwarding with
a byte-identical sealed blob into a fake sender, and that no plaintext is persisted.

## Observed round trip

Run on 2026-12-02 against `relay/hermes_relay.py` on a free high port, with a throwaway
state/outbox under the session scratch directory. Token and install key below are test
values; the token is shown as `$TOKEN` in commands and redacted in output.

```bash
PORT=45105
KEY=a1b2c3d4a1b2c3d4a1b2c3d4a1b2c3d4a1b2c3d4a1b2c3d4a1b2c3d4   # test capability
TOKEN=<test FCM token>
BASE=http://127.0.0.1:$PORT
```

```bash
$ curl -sS -w '\nHTTP %{http_code}\n' $BASE/healthz
{"ok": true, "service": "hermes-relay", "version": 1}
HTTP 200
```

**1. Register** — exactly the body `PushRelayDeviceApi.registrationBody` builds:

```bash
$ curl -sS -o /tmp/register.json -w 'HTTP %{http_code}\n' \
    -X POST "$BASE/installs/$KEY/devices" -H 'Content-Type: application/json' \
    --data-binary '{"device_token":"'$TOKEN'","bundle_id":"sk.stipecmv.hermex.pocket","environment":"sandbox","prefs":{"replies":true,"mute_subagents":true,"previews":true,"presence_suppression":true}}'
HTTP 201
$ cat /tmp/register.json
{"created": true, "device": {"bundle_id": "sk.stipecmv.hermex.pocket", "environment": "sandbox", "platform": "android", "provenance": "fcm", "token": "<redacted>"}, "install_hash": "5604b28faf3f277eff8e3f611e4f85c590e98cf2d3ef4ecc9010adb569ab2993"}
```

**2. Re-register the same token** (the launch refresh path) — one device, `200` not `201`:

```bash
$ curl -sS -w 'HTTP %{http_code}\n' -X POST "$BASE/installs/$KEY/devices" \
    -H 'Content-Type: application/json' --data-binary '…"previews":false…'
HTTP 200
{"created": false, ...}
```

**3. Push** — sealed blob plus the cleartext envelope; the relay never has the seal key:

```bash
$ curl -sS -w 'HTTP %{http_code}\n' -X POST "$BASE/installs/$KEY/push" \
    -H 'Content-Type: application/json' \
    --data-binary '{"v":1,"event_id":"evt-rt-1","session_id":"session-rt-1","source":"bot","kind":"reply","is_subagent":false,"sent_at":1700000000,"collapse_id":"collapse-rt-1","sealed":"q83vEjRWeJq83vEjRWeJq83vEjRWeJq83vA=="}'
HTTP 202
{"accepted": 1, "install_hash": "5604b28f…", "message_ids": ["local-9e4366ce6a227c8fda9ff890"]}
```

**4. Read the sender outbox** — one message, sealed value byte-identical
(`q83vEjRWeJq83vEjRWeJq83vEjRWeJq83vA==`):

```json
{
  "data": {
    "collapse_id": "collapse-rt-1",
    "event_id": "evt-rt-1",
    "install_hash": "5604b28faf3f277eff8e3f611e4f85c590e98cf2d3ef4ecc9010adb569ab2993",
    "is_subagent": false,
    "kind": "reply",
    "sealed": "q83vEjRWeJq83vEjRWeJq83vEjRWeJq83vA==",
    "sent_at": 1700000000,
    "session_id": "session-rt-1",
    "source": "bot",
    "v": 1
  },
  "environment": "sandbox",
  "install_hash": "5604b28faf3f277eff8e3f611e4f85c590e98cf2d3ef4ecc9010adb569ab2993",
  "platform": "android",
  "provenance": "fcm",
  "token": "<redacted>"
}
```

**5. Revoke**, twice:

```bash
$ curl -sS -w 'HTTP %{http_code}\n' -X DELETE "$BASE/installs/$KEY/devices/$TOKEN"
HTTP 200
{"removed": true, "revoked": true}

$ curl -sS -w 'HTTP %{http_code}\n' -X DELETE "$BASE/installs/$KEY/devices/$TOKEN"
HTTP 200
{"removed": false, "revoked": true}
```

**6. State after revoke** — the install hash remains, the device does not:

```json
{
  "installs": {
    "5604b28faf3f277eff8e3f611e4f85c590e98cf2d3ef4ecc9010adb569ab2993": {
      "created_at": "2026-12-02T08:25:16Z",
      "devices": {}
    }
  },
  "version": 1
}
```

**7. Push after revoke** — nothing to forward, honest `404` rather than a fake `202`:

```bash
$ curl -sS -w 'HTTP %{http_code}\n' -X POST "$BASE/installs/$KEY/push" ...
HTTP 404
{"detail": "no device is registered for this install", "error": "unknown_install"}
```

The raw install key appears nowhere in the state file or the outbox (`grep -c` returned 0
for both). Server logging never prints the raw path: an accepted request logs
`<METHOD> -> <status>`, and a refused one adds the path with its install segment replaced by
`install:<sha256>`, the machine-readable `error` code and the peer (`X-Forwarded-For` when
present, else the TCP address) — one line, no body, no query string. That line is what
attributes a rejected caller (#275).

## Files

| File | What it is |
|---|---|
| `hermes_relay.py` | The service: routes, validation, JSON store, sender seam, CLI |
| `test_relay.py` | Contract tests (`python3 -m unittest discover -s relay`) |
| `README.md` | This page: run, test, observed round trip |

Nothing in `relay/` is imported by the Android app. The app's contract is the source of
truth; this service is the other side of it.
