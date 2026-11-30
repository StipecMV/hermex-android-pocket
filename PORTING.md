# PORTING — Hermex Pocket

Ledger of upstream iOS commits for the parity target pinned in
[`UPSTREAM_PARITY_TAG`](UPSTREAM_PARITY_TAG) (`v2.2.0`).

- **Upstream:** `uzairansaruzi/hermex` (SwiftUI, iPhone/iPad/Mac/Watch)
- **Port source:** `Hungbocluaqua/hermex-android-port-hermes` (Kotlin/Compose)
- **Window:** 2026-08-24 → 2026-11-17 (last fork release 1.1.3 → iOS v2.2.0)
- **Rows:** 649 commits — `port-1to1` 231 · `port-topic` 260 · `skip-platform` 28 · `todo` 130
- **Split:** 501 commits pre-2.0, 148 post-2.0 (the 2.0 pivot moved the app from
  `hermes-webui` to the Hermes host: `/api/ws` JSON-RPC + REST)

Full machine-readable ledger: [`docs/porting/upstream-ledger.tsv`](docs/porting/upstream-ledger.tsv)
(columns: `sha  date  kind  area  status  message`).

## Statuses

| status | meaning |
|---|---|
| `port-1to1` | `fix`/`perf` commit — port one-by-one; carries a transferable lesson |
| `port-topic` | `feat` commit — port grouped by topic (one branch/PR per area) |
| `skip-platform` | Apple-only surface (WidgetKit, Live Activities, Watch, TestFlight…) |
| `already-present` | the Android port already implements this behaviour — evidence recorded in `docs/porting/decisions.md` |
| `todo` | not triaged yet |
| `done` | ported; Android commit sha recorded in the ledger's `android_sha` column |

## Commit convention

```
port(chat): keep custom headers per origin            [ios 5667e376 #1787]
port-topic(bots): Bot Screen card + takeover          [ios 9f8e2c1a..4b3d20ee]
phase(f2): webui fixes + polish                       [ios d4e5f6ab..a1b2c3d4]
```

Every port commit references the upstream sha (and PR when present) so the ledger
stays greppable and regenerable.

## Android-only knowledge

Behaviour the other platform never had is recorded as `android-note` rows in
`docs/porting/android-notes.md` (SSE reconnect across network changes, cookie
persistence, Doze/background limits, notification permission, foreground-service
timeouts). Upstream can never supply these.

## Regenerate the ledger

```bash
bash scripts/upstream_commit_ledger.sh uzairansaruzi/hermex 2026-08-24T00:00:00Z 2026-11-17T23:59:59Z > docs/porting/upstream-ledger.tsv
```

`scripts/upstream_commit_ledger.sh` is copied from the `mobile-app-port-parity` skill.
