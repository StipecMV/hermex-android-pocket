# Architecture review — tick 73

Base: `origin/master` `d9b5f383` (merge of #279). iOS reference: the vendored
`v2.2.0` tree at `HermesMobile/` (read-only per `AGENTS.android.md:8-10`); the
`.codex-tmp/ios-2.2/` path in older briefs resolves to the same tree.
Docs-only; no feature code was written or edited.

## 1. #279 / #266 S3 (capabilities) — **verified 1:1, no gap filed**

The slice was reviewed claim by claim against `Features/Bots/BotProfileEditor.swift`
and its iOS call shapes. Every claim holds; the call chain is real, not a seam.

| Claim | iOS | Android | Verdict |
|---|---|---|---|
| Three lists decoded from `profiles.describe` | `BotProfileEditor.swift:28-34` (`skills`, `toolsets`, `mcp_servers`; labels `name`/`label`/`name`) | `HermesProfileCalls.kt:70-79` | holds |
| Row shape: id from `name`, trim, blank skipped, first id wins, `enabled != false` | `:37-48` | `HermesProfileCalls.kt:88-106` | holds (`flag() != false` on a missing/`null` key is `true`) |
| Toolset detail `description · tool_count` | `:29-33` | `HermesProfileCalls.kt:71-77` | holds; one cosmetic delta — iOS yields `""` where Android yields `null` when both halves are missing, hidden by both pickers |
| Save keys exactly `disabled_skills` / `enabled_toolsets` / `enabled_mcp_servers` | `HermesCall.swift:1023-1025` | `HermesProfileCalls.kt:292-294` | holds, key for key, incl. admissibility (`HermesCall.swift:1005-1011` ← `:271-280`) |
| `enabled_toolsets: []` when every toolset is on | `BotProfileEditor.swift:385-388` | `BotProfileEditorState.kt:391-393` | holds |
| The last enabled toolset cannot be switched off | `:285-287` | `:296-298` | holds (`count{enabled} <= 1` refuses) |
| Per-list Saved/Failed outcome from `applied[key]` | `:393-417` | `BotProfileEditorState.kt:415-445` | holds (`Field.wireKey` = `skills`/`toolsets`/`mcp_servers`) |
| Baseline advances only on an applied section | `:419-436` | `:452-463` | holds |

**Call sites (`grep -rn` over `android/`, 2 hits for the composable, both real):**

| Hop | Location |
|---|---|
| `BotCapabilitiesSection(` | `ui/bots/BotProfileEditorScreen.kt:225` (inside `EditorFields`, `:146-235`) |
| `EditorFields` rendered | `BotProfileEditorScreen.kt:140`, only in `Status.Loaded` |
| `BotProfileEditorSheet(` | `SessionListRoute.kt:709` |
| state constructed | `SessionListRoute.kt:702` (`rememberBotProfileEditorState`, `BotProfileEditorScreen.kt:57`) |

No composable is literally named `BotProfileEditorScreen`; the file exports
`BotProfileEditorSheet`. That name drift is pre-existing and already recorded in
`verification-tick-51.md:66` — not a finding.

Dead-code rule (remediation plan §3.1): `BotCapabilitiesSection` has one production
caller and that caller is reachable from the roster; `HermesProfileCapability` has
three decode producers plus the UI. Nothing new is orphaned. Tests reproduce locally:
`./gradlew :core:hermes-transport:test --tests "*HermesProfileCallsTest*"
:app:testDebugUnitTest --tests "*BotProfileEditorStateTest*"` → BUILD SUCCESSFUL (exit 0),
and `python3 ci/check_android_ui_copy.py` → 0 new unregistered strings (41/41 baselined).

Remaining epic scope is S2 (the photo asset, `profiles.set_asset`), still unticked in
#266 — the only open box, so #266 must stay open.

## 2. Relay logging (#276 / #275) and the 400 path — **#280–#283 hold; one new gap (#287)**

#276 is a correct, contract-neutral instrumentation slice: `log_request` gains the
rejection line `relay: POST <path> -> <code> <error> peer=<ip>` (`hermes_relay.py:1083-1096`),
the install segment is hashed (`:1098-1111`), `_log_error` is reset by `_send_json`
(`:1137-1151`), accepted requests keep the old line. `python3 -m unittest relay.test_relay`
→ 51 tests OK.

Verified against the live plugin (`~/.hermes/profiles/personal/plugins/hermex-push`,
v0.7.3) and the relay:

- **#280** — correct. `progress_event()` (`hermex_push/payload.py:167-188`) posts
  `{v, kind:"progress", event_id, thread_id, session_id, source, is_subagent, sent_at,
  status, tool, tool_calls, started_at}` with no `sealed`; `parse_push` refuses the four
  unknown keys (`hermes_relay.py:1030-1032`) and `_notify` is a bare alias of `_push`
  (`:1259-1266`). The plugin treats a 4xx as final and retries nothing for a replaceable
  progress event (`hermex_push/relay.py:131-148`). Commented on the issue: `tool` is
  **nullable** (`tool or None`), so "accept `tool`" must mean string-or-null, and the
  issue's `_notify`/`_push` line numbers predate #276 by ~50 lines.
- **#281** — correct. `_result` decodes only `result` (`relay.py:54-60`), 2xx hands it to
  `on_result`, and only `no_activity` quiets the cadence (`hooks.py:237-245`). `_notify`
  answers `{install_hash, accepted, message_ids}` with 202 (`hermes_relay.py:1301-1308`)
  while its own docstring claims it returns the plugin's word.
- **#282** — correct, and it is a dead-code finding on master: `relayMessagingIntake()`
  (`HermexApplication.kt:450-456`, shared `pushRegistrar`) has no caller, while the
  `context:` overload (`:379-386`) builds a fresh `PushDeviceRegistrar` per callback
  (`grep` confirms: `:78` resolves to the `context:` one, `RelayMessagingService.kt:38`
  goes through it).
- **#283** — correct. `transport_for` (`:143-156`) returns `("ios","apns")` for any valid
  bundle id, `build_message` only ever emits an `android` block (`:776-794`), and
  `FcmHttpSender.send` retires on `404`/`UNREGISTERED` (`:806-820`).

**New: #287 — the rejection line can still log the raw install key.** `_segments()`
unquotes before routing (`:1172-1174`) while `_loggable_path()` splits the raw path
(`:1098-1111`), so `/%69nstalls/<key>/push` is served normally and the hash branch is
skipped. Measured on a scratch instance: the journal line carries the 64-hex key verbatim
(`RAW KEY LEAKED: True`); `/INSTALLS/<key>/push` and `/installs%2f/<key>/push` leak it on a
404 as well. That falsifies #276's own invariant and `docs/porting/push-relay-service.md:227-229`.
Filed as #287 with the probe output, the fix (build the logged path from the decoded
segments; belt-and-braces hash of any 64-hex segment) and the regression test.

Still open on #275: the deployed unit runs the pre-#276 code — the restart is blocked in an
unattended cron session, so path/error/peer has never been observed in production, and no
device has ever registered (`~/.hermes/state/hermes-relay-state.json` absent).

## 3. #225 S1 WIP direction — **on course, four notes (commented on the issue)**

Reviewed `BotGroupRoom.kt`, `BotRoomAction.kt`, `HermesRoomCalls.kt` in
`wt-t71-225` (`1db48661` + 3 uncommitted files) against `BotGroupRoom.swift`,
`BotRoomAction.swift`, `HermesCall.swift:298-317,587-598,835-846`. The models, the
capability gate, the pager, the 12 param shapes and `RoomCreation.isAdmissible` all
match. Notes posted on #225, not applied to the dev's files:

1. `BotRoomKey` (`BotGroupRoom.swift:4-9`, server + connectionID + roomID) has no
   Android counterpart (`grep RoomKey` → 0 hits); rooms arrive as a bare `roomId` string.
   Harmless in S1, load-bearing for S2's writes — add the key before a caller exists.
2. A non-object `pending_actions` row is dropped (`BotGroupRoom.kt:150-153`) where iOS
   keeps it as visible-but-unanswerable attention (`BotGroupRoom.swift:76`).
3. `sender()` and `BotRoomFailure.message` return `null` where iOS substitutes copy; the
   S2/S3 caller has to supply it or the transcript/refusal renders empty.
4. The issue's own "retry carries a fence iOS never omits" is wrong — `HermesCall.swift:842`
   drops it; the port is right, so nobody should "fix" it.

## 4. Next three gaps by severity

| # | Gap | Evidence | Status |
|---|---|---|---|
| 1 | Relay journal can log the raw install key | this doc §2, measured | **#287** (new, this tick) |
| 2 | Relay refuses every progress event, so #275/#113 cannot close and the journal floods every 5 s | #280, verified above | tracked; fix must allow a null `tool` |
| 3 | Room identity has no connection key, so S2 writes would address a room by bare id | #225 comment, `grep RoomKey` → 0 | tracked on #225 (S1) |

No other gap was found in the three areas reviewed. #266 stays open for S2 (photo asset);
#275 stays open for the deploy plus a real 201 and a sealed push with `message_ids`.
