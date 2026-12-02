# Parity gate report — tick 4

Dátum behu: **2026-12-02 02:24–02:27 CET**
Worktree: `wt-testerB`, vetva `tests/parity-tick-4`, `origin/master` = `7a6db37`
(`Merge pull request #70 from StipecMV/sprint/sessions-42-continue`). Strom čistý pred aj po behu.
Python 3.14.9, `aapt2` 2.20-13193326 (build-tools 36.0.0).

Runbook: `docs/team/PARITY.md`. Skripty v `ci/**`, `HermesMobile/**` ani produkčný kód sa nemenili —
jediný zmenený súbor v tomto PR je tento report.

---

## 1. Parity gates (tri príkazy z koreňa repa)

| gate | príkaz | výsledok | exit |
|---|---|---|---|
| endpoint parity | `python3 ci/endpoint_parity.py` | **PASS** | `0` |
| lokalizácia – katalóg | `python3 ci/generate_android_localization_catalog.py --check` | **PASS** | `0` |
| lokalizácia – literaly | `python3 ci/migrate_android_compose_literals.py --check` | **PASS** | `0` |

Presné výstupné riadky (verbatim):

```text
$ python3 ci/endpoint_parity.py
Endpoint parity OK: 123 paths

$ python3 ci/generate_android_localization_catalog.py --check
Verified 1288 Android localization keys from 1179 iOS entries for 18 locales.

$ python3 ci/migrate_android_compose_literals.py --check
Verified that all catalog-backed Compose literals are localized.
```

Pozn.: počet ciest stúpol z `122` (tick 3) na `123` — nová cesta je prítomná na oboch stranách
(iOS `Endpoints.swift` aj Android `Endpoint.kt`), takže gate je zelený; nejde o regresiu.

## 2. Release APK

```text
$ gh release list -L 1
Hermex Pocket v1.1.15 (F3 transport complete)	Pre-release	android-v1.1.15	2026-12-01T22:42:10Z
```

```text
$ gh release download android-v1.1.15 -R StipecMV/hermex-android-pocket --pattern app-release.apk
$ aapt2 dump badging app-release.apk | head -3
package: name='sk.stipecmv.hermex.pocket' versionCode='46' versionName='1.1.15' platformBuildVersionName='16' platformBuildVersionCode='36' compileSdkVersion='36' compileSdkVersionCodename='16'
minSdkVersion:'26'
targetSdkVersion:'36'
```

`sha256sum app-release.apk` = `36c52258f06d869b8a590d6b6d77694e7403f076eff6fd455aad086f28658e51`
(21 276 522 B) — rovnaký artefakt ako pri tick 3.

### Kontroly zhody

| kontrola | očakávané | namerané | verdikt |
|---|---|---|---|
| `versionName` == tag `android-v1.1.15` | `1.1.15` | `1.1.15` | PASS |
| `versionCode` == `android/app/build.gradle.kts` na masteri (`7a6db37`) | `46` | `46` | PASS |
| `minSdkVersion` / `targetSdkVersion` | `26` / `36` | `26` / `36` | PASS |

Tag `android-v1.1.15` ukazuje na commit `5b43757`, ktorý je **pred** `origin/master` o 79 commitov
(`git rev-list --count android-v1.1.15..HEAD` = `79`, `HEAD..android-v1.1.15` = `0`, tag je
ancestor HEAD). Release sa robí z tagu, master ide ďalej bez bumpu — `versionCode`/`versionName`
na masteri sú stále `46`/`1.1.15`, takže identita artefaktu sedí s tagom aj s masterom, ale
**obsahovo nie je totožný s masterom**.

## 3. Checklist

```text
Parity gates @ 7a6db37 (worktree wt-testerB, vetva tests/parity-tick-4)
[x] python3 ci/endpoint_parity.py                                  -> Endpoint parity OK: 123 paths
[x] python3 ci/generate_android_localization_catalog.py --check    -> Verified 1288 Android localization keys from 1179 iOS entries for 18 locales.
[x] python3 ci/migrate_android_compose_literals.py --check         -> Verified that all catalog-backed Compose literals are localized.
[x] gh release list -L 1                                           -> android-v1.1.15 (1.1.15)
[x] aapt2 dump badging app-release.apk                             -> versionCode=46 versionName=1.1.15 matches tag
[x] žiadne zmeny v ci/ ani v produkčnom kóde (jediný zmenený súbor: tento report)
Verdict: GREEN
```

CI: tento beh **nečaká** na `android-ci.yml`. Ak workflow na PR nereaguje (fork je
`workflow_dispatch` only), je to vec samostatného dispatchu, nie výsledku týchto brán.
