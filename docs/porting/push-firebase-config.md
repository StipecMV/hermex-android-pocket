# Firebase config: how it reaches the build

Push on Android needs a Firebase project. Its `google-services.json` contains the project's
API key, so it is **never committed** — the repository carries the wiring, the file arrives at
build time.

## Where it lives

| place | what |
|---|---|
| GitHub secret `GOOGLE_SERVICES_JSON` | base64 of the file; both CI workflows decode it into `android/app/google-services.json` before Gradle runs |
| `android/app/google-services.json` (local) | the same file for a developer machine, ignored by `.gitignore` |
| project | `hermex-pocket`, project number `843441558186`, client package `sk.stipecmv.hermex.pocket` |

The package in the JSON must match `applicationId`, otherwise Firebase issues no token and
push fails silently. If the applicationId ever changes, generate a new file.

## Why the plugin is conditional

`android/app/build.gradle.kts` reads:

```kotlin
val hasFirebaseConfig = file("google-services.json").exists()
if (hasFirebaseConfig) apply(plugin = "com.google.gms.google-services")
```

The Google services plugin fails the build when the file is missing. Applying it
unconditionally would break every clone without the secret — including the agents' worktrees
and any contributor's first build. With the guard, a machine without the file still builds and
tests; only FCM stays out of that APK. `libs.firebase.*` dependencies are added under the same
condition.

## Rotating or replacing the project

```bash
base64 -w0 google-services.json | gh secret set GOOGLE_SERVICES_JSON --repo StipecMV/hermex-android-pocket
cp google-services.json /path/to/repo/android/app/google-services.json
```

Never paste the file into an issue, a commit, a PR body or a chat log.
