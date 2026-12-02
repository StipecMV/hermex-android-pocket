# Tick 23 — master verification and host-side push round trip

2026-12-02. `master` at `be0ac0dd` (release 1.1.17). Worktree `tests/tick-23` checked out at
`5c001f62` = `be0ac0dd` + one CI-only commit (`git diff --stat be0ac0dd..HEAD` →
`.github/workflows/android-named-release.yml`, 18/6 lines). No app, relay or test source differs
from the release commit. Linux, JDK 17.0.21.1, Gradle 9.6.1. The worktree carries no
`local.properties`, so the Gradle runs exported
`ANDROID_HOME=/home/hp-z6-workstation/Android/Sdk`; nothing in the tree was edited.

## Checks

| # | Check | Command | Result | Evidence |
|---|---|---|---|---|
| 1 | App unit tests | `cd android && ./gradlew :app:testDebugUnitTest` | **PASS** — 174 classes, 1177 tests, 0 failures, 0 errors, 0 skipped | summed from `app/build/test-results/testDebugUnitTest/TEST-*.xml`, newest file 11:20 local |
| 2 | Transport unit tests | `./gradlew :core:hermes-transport:test` | **PASS** — 15 classes, 94 tests, 0 failures, 0 errors, 0 skipped | `core/hermes-transport/build/test-results/test/TEST-*.xml`, newest 11:18 local |
| 3 | Android lint | `./gradlew :app:lintDebug` | **PASS** — 0 errors; 748 issues = 747 warnings + 1 hint | `app/build/reports/lint-results-debug.xml` (868 544 B, 11:22 local). Top ids: TypographyEllipsis 495, UnusedQuantity 192, UseKtx 20, GradleDependency 13, NewerVersionAvailable 8 |
| 4 | Combined Gradle run | `./gradlew :app:testDebugUnitTest :core:hermes-transport:test :app:lintDebug` | **BUILD SUCCESSFUL in 4m 8s** — 42 actionable tasks: 29 executed, 13 from cache | Gradle console; both result trees were rewritten during this run, so neither task came from cache |
| 5 | Endpoint parity gate | `python3 ci/endpoint_parity.py --check` | **exit 0** | `Endpoint parity OK: 123 paths` |
| 6 | Localization catalog gate | `python3 ci/generate_android_localization_catalog.py --check` | **exit 0** | `Verified 1340 Android localization keys from 1223 iOS entries for 18 locales.` |
| 7 | Compose-literal gate | `python3 ci/migrate_android_compose_literals.py --check` | **exit 0** | `Verified that all catalog-backed Compose literals are localized.` |
| 8 | UI copy gate | `python3 ci/check_android_ui_copy.py` | **exit 0** | `UI copy gate: 50 literals found, 50 baselined, 0 new unregistered strings in 24 Compose files.` |
| 9 | UI copy gate self-test | `python3 ci/check_android_ui_copy_test.py` | **exit 0** | `Ran 23 tests in 0.528s` / `OK` |
| 10 | Relay contract tests | `python3 -m unittest relay.test_relay -v` | **PASS** — `Ran 27 tests in 14.890s` / `OK` | unittest stderr |
| 11 | Host-side push round trip | `relay/hermes_relay.py` + curl (below) | **PASS** — 201 → 202 → one outbox line | outbox JSONL, quoted below |

`ci/` holds five gate scripts and no others: `endpoint_parity.py`, `check_android_ui_copy.py`,
`check_android_ui_copy_test.py`, `generate_android_localization_catalog.py`,
`migrate_android_compose_literals.py` (plus `android_compose_strings.py`,
`android_localization_aliases.json`, `android_supplemental_localizations.json`,
`android_ui_copy_baseline.json`, `update_readme_release.py` and the TestFlight helpers, which are
data or tooling, not gates). `.github/workflows/android-ci.yml:85-98` invokes exactly the five
forms in rows 5–9, and all five exit 0.

A `--check` flag is only a real option on two of the five:
`generate_android_localization_catalog.py:284` and `migrate_android_compose_literals.py` define it.
`endpoint_parity.py` does not parse argv at all (no `argparse` import, no `argv` reference), so
`--check` is inert and the run is identical either way. `check_android_ui_copy.py` and
`check_android_ui_copy_test.py` reject it: `error: unrecognized arguments: --check`, **exit 2**.
Those two are therefore recorded in their CI form. The `--check` exits read: `endpoint_parity.py`
`0`, `generate_android_localization_catalog.py` `0`, `migrate_android_compose_literals.py` `0`,
`check_android_ui_copy.py` `2`, `check_android_ui_copy_test.py` `2`.

## Host-side push round trip (no Google, no device)

The relay was started on a free loopback port with throwaway state and outbox under the session
scratch directory. The install key is a 64-char test capability (`"a1b2c3d4" * 8`), the device
token `tick23-test-fcm-token`, the sealed blob a 26-byte test string. Nothing here is a real
credential.

```
python3 relay/hermes_relay.py --host 127.0.0.1 --port 44097 \
    --state .../tick23-relay/state.json --outbox .../tick23-relay/outbox.jsonl
relay: listening on http://127.0.0.1:44097 (state=..., outbox=..., device_limit=32)
```

Sequence and observed bodies (`-w '\nHTTP %{http_code}\n'`):

```bash
$ curl -sS http://127.0.0.1:44097/healthz
{"ok": true, "service": "hermes-relay", "version": 1}
HTTP 200

$ curl -sS -X POST "$BASE/installs/$KEY/devices" -H 'Content-Type: application/json' \
    --data-binary @register-body.json      # the exact PushRelayDeviceApi.registrationBody
HTTP 201
{"created": true, "device": {"bundle_id": "sk.stipecmv.hermex.pocket", "environment": "sandbox",
 "platform": "android", "provenance": "fcm", "token": "tick23-test-fcm-token"},
 "install_hash": "5604b28faf3f277eff8e3f611e4f85c590e98cf2d3ef4ecc9010adb569ab2993"}

$ curl -sS -X POST "$BASE/installs/$KEY/push" -H 'Content-Type: application/json' \
    --data-binary @push-body.json
HTTP 202
{"accepted": 1, "install_hash": "5604b28faf3f277eff8e3f611e4f85c590e98cf2d3ef4ecc9010adb569ab2993",
 "message_ids": ["local-c1287e15057f6e8a9eccc0a7"]}
```

`push-body.json` was
`{"v":1,"event_id":"evt-rt-23","session_id":"session-rt-23","source":"bot","kind":"reply","is_subagent":false,"sent_at":1700000000,"collapse_id":"collapse-rt-23","sealed":"q83vEjRWeJq83vEjRWeJq83vEjRWeJq83vA=="}`.

One line appeared in `outbox.jsonl` (`wc -l` → `1`), sealed value byte-identical to the request:

```json
{"data":{"collapse_id":"collapse-rt-23","event_id":"evt-rt-23","install_hash":"5604b28faf3f277eff8e3f611e4f85c590e98cf2d3ef4ecc9010adb569ab2993","is_subagent":false,"kind":"reply","sealed":"q83vEjRWeJq83vEjRWeJq83vEjRWeJq83vA==","sent_at":1700000000,"session_id":"session-rt-23","source":"bot","v":1},"environment":"sandbox","install_hash":"5604b28faf3f277eff8e3f611e4f85c590e98cf2d3ef4ecc9010adb569ab2993","platform":"android","provenance":"fcm","token":"tick23-test-fcm-token"}
```

Negative checks in the same session, all as documented:

| Request | Status | Body |
|---|---|---|
| `POST …/push` with a `title` field | `400` | `{"detail": "the relay forwards sealed previews only; refused: title", "error": "plaintext_not_accepted"}` |
| Register with a malformed install key (not 64 lowercase hex) | `400` | `{"detail": "expected 64 lowercase hex characters", "error": "invalid_install_key"}` |
| `DELETE …/devices/tick23-test-fcm-token` | `200` | `{"removed": true, "revoked": true}` |
| `POST …/push` after revoke | `404` | `{"detail": "no device is registered for this install", "error": "unknown_install"}` |

`grep -c "$KEY" state.json` → `0` and `grep -c "$KEY" outbox.jsonl` → `0`: the capability is not
persisted, only its SHA-256. Server log printed method and status only (`relay: POST -> 202`),
never a path.

The same round trip is written up in `relay/README.md` §"Observed round trip";
`docs/porting/push-relay-service.md:6-7` links to it. `docs/porting/push-relay.md` covers the
Android intake only and carries no curl sequence.

## Source audit — what the receive/send paths actually are

**(a) A real `FirebaseMessagingService` subclass: no.** `grep -rn FirebaseMessagingService` over
`android/` (excluding build trees) returns exactly one hit, a comment:
`android/app/src/main/java/com/uzairansar/hermex/push/RelayMessagingIntake.kt:11` —
`* TODO(#110): add \`RelayMessagingService : com.google.firebase.messaging.FirebaseMessagingService\``.
`AndroidManifest.xml` declares one service (`:34`, `.ui.chat.StreamRecoveryService`) and no
`com.google.firebase.MESSAGING_EVENT` filter anywhere; the only occurrence of that string is the
same TODO comment at `RelayMessagingIntake.kt:14`. `RelayMessagingIntake` itself has **no
production call site** — `grep -rn RelayMessagingIntake android/app/src/main` matches only its own
file. The library is not absent, only conditionally present:
`android/app/build.gradle.kts:11` computes `hasFirebaseConfig` and `:110-113` adds
`firebase-bom` + `firebase-messaging` only when `google-services.json` exists, so this worktree's
build (no such file) compiled without the vendor classes. The receive path is a seam.

**(b) A real FCM HTTP v1 sender in `relay/hermes_relay.py`: no.** `:296` declares `class
FcmSender` and `:304-305` is `def send(...): raise NotImplementedError` — the base class is the
interface, not an implementation. The only concrete sender is `:308 class FileFcmSender(FcmSender)`,
which appends a JSON line to `--outbox` (`:322-329`), and it is what the CLI wires when no sender is
injected (`:660`). `grep -rn "messages:send\|fcm.googleapis\|oauth\|service_account" relay/`
returns nothing outside `relay/test_relay.py`; the CLI (`:682-700`) exposes only `--host`, `--port`, `--state`,
`--outbox`, `--device-limit` — no service-account path, no environment variable for one.

## Gaps (what this evidence shows)

- **F7 is not down to hardware and credentials alone.** Two code pieces are still missing, measured
  above: the `FirebaseMessagingService` subclass plus its manifest entry (a), and any sender that
  speaks FCM HTTP v1 (b). A service-account key would currently have nothing to authorise — the
  relay validates and forwards to `FileFcmSender` and would do so unchanged with a key in hand.
- **The 1.1.17 commit body overstates the relay.** `be0ac0dd` states "the service-account key held
  by the relay"; no relay code path reads such a key (CLI args `:682-700`, sender `:296-329`).
- **Doc drift in `docs/porting/push-relay.md`.** `:18` still says "This repository ships no relay"
  while `relay/hermes_relay.py` has been tracked since #115; `:67-69` says "No Firebase dependency.
  `android/app/build.gradle.kts` is unchanged", but `build.gradle.kts:110-113` declares
  `firebase-messaging` conditionally; the status table at `:154-155` still lists PR #118 and #115 as
  "in review" though both merged into 1.1.17.
- **Not proven by this tick, and not claimed:** no device or emulator instrumentation, no real FCM
  delivery (no `google-services.json` on this host, and no sender to deliver with), no relay
  round trip against a real host plugin. The inherited `PR CI` macOS job is not exercised here; it
  fails for every non-docs PR by design (`docs/porting/ci-gate.md`).
