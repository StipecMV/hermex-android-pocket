# Architecture review — tick 71 (2026-12-03)

Reference: iOS `v2.2.0` vendored tree (`.codex-tmp/ios-2.2`, `git describe` = `v2.2.0`).
Master at review time: `98ce1226` (docs) on `1ec28e1f` (code `d0e2f75d`).

## Push relay (#275 root cause)

The live `relay: POST -> 400` flood is **not the phone**. The host `hermex-push` plugin (0.7.x)
posts its Live-Activity progress event to `POST /installs/{install_key}/notify` every few
seconds, and the relay has no progress shape:

- plugin body: `{status, tool, tool_calls, started_at, …}` with no `sealed` —
  `hermex_push/payload.py:167-188`, posted from `hooks.py:229-235`;
- relay: `ENVELOPE_KEYS` (`relay/hermes_relay.py:96-110`) excludes all four progress keys;
  `parse_push` (`:1014-1036`) refuses unknown fields and requires a non-empty `sealed`;
  `_notify` is a bare alias for `_push` (`:1210-1218`);
- journal pairing: each relay 400 is matched second-for-second by
  `hermes_push: relay rejected a progress event (HTTP 400)`; the 404s are `unknown_install`
  replies (no state file, zero devices) — the registration chicken-and-egg.

Three relay defects were filed from this review:

- **#280** — `/notify` refuses every progress event; on Android (no Live Activity) the correct
  answer is `200 {"result": "no_activity"}` with nothing forwarded.
- **#281** — 2xx bodies omit the `result` word the plugin and iOS `PushRelayClient.swift:198`
  decode, so `no_activity` can never arrive and the cadence never quiets.
- **#283** — `transport_for` accepts any iOS bundle id as `apns` while the relay has no APNs
  sender, so such a device is stored and then retired on the first FCM push.

Related: **#275** (PR #276) instruments the rejection log with path + error + peer so the
sender is attributed in production; it does not change the contract. **#282** — the relay
messaging path builds a fresh `PushDeviceRegistrar` per callback
(`HermexApplication.kt:379-386`), bypassing the shared `Mutex` that `PushDeviceRegistrar.kt:46-49`
promises; the no-arg factory `relayMessagingIntake()` (`:444-456`) has zero callers.

## Dead-code sweep (#268–#274)

Every symbol from the six merged slices has a production caller except:

- `AppContainer.relayMessagingIntake()` (`HermexApplication.kt:444-456`) — zero callers; see #282.
- `BotSummary` `pinned`/`hidden`/`sectionId`/`sectionName` (#270) — parsed but no consumer in
  `ui/bots` at review time; iOS draws all of it (`BotInbox.swift:55-105`). Covered by open #224
  (S2 roster layout landed in PR #278, which consumes these fields), so no new issue was filed.

## #53 measurement (counts only)

Against the vendored v2.2.0 catalogue, method validated by reproducing tick-64's 18:
964 literal `localizedString` sites / 578 distinct keys / **18 literal keys with no catalogue
entry**; **159 expression sites** (151 `localizedString(<expr>)` + 8
`localizedStringFormat(<expr>)`, up from 135 at tick-64), plus 27 format-literal and 1
interpolated-format site. Another team owns the sweep; no edit made.

## Notes

- `#275`'s acceptance asks for the path in the log; the install key is a bearer capability in
  the path, so PR #276 hashes it (`install:<sha256>`) — recommend keeping that.
- No service restart, no deployment and no production edit was made in this review.
