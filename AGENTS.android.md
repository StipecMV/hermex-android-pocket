# AGENTS.md — Hermex Pocket (Android)

Android port of [Hermex](https://github.com/uzairansaruzi/hermex) (SwiftUI, iOS),
continued from [Hungbocluaqua/hermex-android-port-hermes](https://github.com/Hungbocluaqua/hermex-android-port-hermes).
The app is native **Kotlin + Jetpack Compose** — not Kotlin Multiplatform; there is
no shared code with iOS.

> The repo root also contains the vendored iOS tree (`HermesMobile/`, `Config/`,
> `PROJECT_SPEC.md`, iOS `AGENTS.md`). It is the **read-only parity reference** used by
> `ci/endpoint_parity.py` — never edit it, never build it.

## Layout

| Path | What it is |
|---|---|
| `android/` | the Android app (Gradle, `:app`) |
| `ci/endpoint_parity.py` | compares `android/.../core/network/Endpoint.kt` with `HermesMobile/Networking/Endpoints.swift` |
| `docs/porting/upstream-ledger.tsv` | 649-row ledger of upstream iOS commits for the parity window |
| `docs/porting/android-notes.md` | Android-only knowledge (SSE/WS, Doze, cookies, notifications) |
| `PORTING.md` | ledger conventions, statuses, commit format |
| `PHASES.md` | F0–F9 phase status |
| `UPSTREAM_PARITY_TAG` | pinned iOS tag for parity (`v2.2.0`) |

## Build & test

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk
export ANDROID_HOME="$HOME/Android/Sdk"
cd android && ./gradlew :app:testDebugUnitTest :app:lintDebug
./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

`android/local.properties` holds `sdk.dir` and is not committed.

Before pushing, run the pre-push gate (#407) — endpoint parity, the localization catalog and literal
checks, the localizedString key check and the UI copy gate, then a compile smoke, in a few minutes:

```bash
python3 ci/preflight.py             # add --skip-compile for the script-only checks
```

## Rules

1. **Functional parity, not pixel parity.** Reproduce what a feature does; use the
   Android idiom (bottom navigation, predictive back, Material 3, Glance). Record each
   deviation in `docs/porting/android-notes.md`.
2. **Never invent endpoints or JSON shapes.** Ground truth order: the running server
   (`curl`) → official docs (`https://get-hermes.ai/api-docs/`) → the vendored
   `HermesMobile/Networking/Endpoints.swift`. If a shape is unknown, stop and ask.
3. **Pin the parity target.** Bump `UPSTREAM_PARITY_TAG` deliberately; do not chase
   `upstream/master` — the iOS repo lands several commits a day.
4. **Ledger or it didn't happen.** Every port commit carries the upstream sha:
   `port(chat): … [ios 5667e376 #1787]`, and its row in
   `docs/porting/upstream-ledger.tsv` moves to `done` with the Android sha.
5. **Fixes 1:1, features by topic.** One branch/PR per feature area, several commits
   inside; never replay a feature commit-by-commit.
6. **No new third-party dependencies** without asking. Current stack: Compose BOM,
   OkHttp, kotlinx-serialization, Room, DataStore, Navigation, Haze, Markwon, Prism4j.
7. **No secrets in the repo.** Keystore and its passwords live in GitHub Secrets
   (`HERMEX_ANDROID_KEYSTORE_BASE64`, `HERMEX_ANDROID_KEYSTORE_PASSWORD`,
   `HERMEX_ANDROID_KEY_ALIAS`, `HERMEX_ANDROID_KEY_PASSWORD`).
8. **Never commit personal data** — real names, LAN IPs, server URLs, tokens.
9. **Destructive git operations** (force-push, history rewrite, branch deletion) and
   **publishing a release** need explicit approval from the maintainer.
10. **Don't commit a broken build.** Fix the failure first; `:app:testDebugUnitTest`
    and `:app:lintDebug` must pass before a port commit.

## App identity

- `applicationId`: `sk.stipecmv.hermex.pocket` (installs alongside upstream Hermex)
- Label: **Hermex Pocket**
- Signing: released through `.github/workflows/android-named-release.yml`
  (`workflow_dispatch`; tag must equal `android-v<versionName>`)

## Upstream remotes

| remote | repo |
|---|---|
| `origin` | `StipecMV/hermex-android-pocket` (this fork) |
| `upstream` | `Hungbocluaqua/hermex-android-port-hermes` (port source, unmaintained) |
| `ios` | `uzairansaruzi/hermex` (parity reference) |
