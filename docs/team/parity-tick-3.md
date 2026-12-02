# Parity gate report — tick 3

Dátum behu: **2026-12-02 01:32–01:33 CET**
Worktree: `wt-testerB`, vetva `tests/parity-tick-3`, `origin/master` = `f98dc1d`
(`Merge pull request #28 from StipecMV/tests/tick-2`). Strom čistý pred aj po behu.
Python 3.14.9, `aapt2`/`apksigner` z build-tools 36.0.0.

Runbook: `docs/team/PARITY.md`. Skripty v `ci/**` ani `HermesMobile/**` sa nemenili.

---

## 1. Parity gates (tri príkazy z koreňa repa)

| gate | príkaz | výsledok | exit |
|---|---|---|---|
| endpoint parity | `python3 ci/endpoint_parity.py` | **PASS** | `0` |
| lokalizácia – katalóg | `python3 ci/generate_android_localization_catalog.py --check` | **PASS** | `0` |
| lokalizácia – literaly | `python3 ci/migrate_android_compose_literals.py --check` | **PASS** | `0` |

Presné zelené riadky (verbatim):

```text
Endpoint parity OK: 122 paths
Verified 1288 Android localization keys from 1179 iOS entries for 18 locales.
Verified that all catalog-backed Compose literals are localized.
```

## 2. Release APK

```text
gh release list -L 1
Hermex Pocket v1.1.15 (F3 transport complete)	Pre-release	android-v1.1.15	2026-12-01T22:42:10Z
```

Artefakt stiahnutý cez `gh release download android-v1.1.15 --pattern '*.apk'` do `/tmp/tb-apk`.

```text
aapt2 dump badging app-release.apk | head -1
package: name='sk.stipecmv.hermex.pocket' versionCode='46' versionName='1.1.15' platformBuildVersionName='16' platformBuildVersionCode='36' compileSdkVersion='36' compileSdkVersionCodename='16'
minSdkVersion:'26'
targetSdkVersion:'36'
```

```text
apksigner verify --print-certs app-release.apk
Signer #1 certificate DN: CN=Hermex Pocket, O=StipecMV, C=SK
Signer #1 certificate SHA-256 digest: c0d4be2fcbf82ed34a6bba408228fa8b6d92a12ddd5996a9a99dc6154f903da8
Signer #1 certificate SHA-1 digest: 92f61dd9df42bfaa23d05127d98441c7170ea116
```

`apksigner verify` (bez `--print-certs`) → exit `0`, podpis platný.
`sha256 app-release.apk` = `36c52258f06d869b8a590d6b6d77694e7403f076eff6fd455aad086f28658e51` (21 276 522 B).

### Kontroly zhody

| kontrola | očakávané | namerané | verdikt |
|---|---|---|---|
| `versionName` == tag `android-v1.1.15` | `1.1.15` | `1.1.15` | PASS |
| `versionCode` == `android/app/build.gradle.kts` na masteri (`f98dc1d`) | `46` | `46` | PASS |
| `minSdkVersion` / `targetSdkVersion` | `26` / `36` | `26` / `36` | PASS |
| počet unikátnych `l10n_*` v APK == kľúče z gate 1.2 | `1288` | `1288` | PASS |

### Revízie

Tag `android-v1.1.15` ukazuje na commit `5b43757`, ktorý je **61 commitov pred** `origin/master`
(`f98dc1d`, `compare` → `ahead_by: 61`, `behind_by: 0`). Release sa robí z tagu, master ide ďalej
bez bumpu — `versionCode`/`versionName` na masteri sú stále `46`/`1.1.15`, takže artefakt v
verzii zodpovedá masteru, ale **obsahovo nie je totožný s masterom**.

## 3. Checklist

```text
Parity gates @ f98dc1d (worktree wt-testerB)
[x] python3 ci/endpoint_parity.py                                  -> Endpoint parity OK: 122 paths
[x] python3 ci/generate_android_localization_catalog.py --check    -> Verified 1288 keys from 1179 iOS entries for 18 locales
[x] python3 ci/migrate_android_compose_literals.py --check         -> Verified that all catalog-backed Compose literals are localized.
[x] gh release list -L 1                                           -> android-v1.1.15 (1.1.15)
[x] aapt2 dump badging app-release.apk                             -> versionCode=46 versionName=1.1.15 matches tag
[ ] android-ci.yml na PR: dispatchnutý workflow_dispatch pre tests/parity-tick-3 (viď PR)
[x] žiadne zmeny v ci/ ani v HermesMobile/ (read-only referencia)
Verdict: GREEN
```

Pozn.: `android-ci.yml` je na tomto forku `workflow_dispatch` only, takže PR sám o sebe CI
nespustí — beh je vyžiadaný manuálne nad vetvou `tests/parity-tick-3`.
