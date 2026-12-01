# Parity gates — runbook pre testera B

Kanonický záznam brán (gates) medzi iOS referenciou (`HermesMobile/`, pin `v2.2.0` v súbore
`UPSTREAM_PARITY_TAG`) a Android portom. Issue: **#11 — Tests: parity gates on every PR**.

Tento dokument je **jediný zdroj pravdy** pre to, čo sa kontroluje, ako vyzerá zelený výstup a čo
tester B podpíše v PR. Skripty v `ci/` sa **neupravujú** (výnimka: check je preukázateľne rozbitý —
potom to patrí ako `BLOCKED:` do issue, nie ako tichá oprava).

Overené: **2026-12-01 23:08 CET**, commit `db60e7a` (`origin/master` = `HEAD` worktree
`wt-parity`, vetva `sprint/parity-11`), Python 3.14.9, `aapt2` 2.20-13193326 (build-tools 36.0.0).

---

## 1. Tri príkazy, ktoré tvoria gate

Všetky sa púšťajú **z koreňa repozitára** (nie z `android/`). Sú to čisté read-only kontroly
(`--check` nikdy nezapisuje), takže sa dajú pustiť na ľubovoľnom commite aj na špinavom stromе.

```bash
python3 ci/endpoint_parity.py
python3 ci/generate_android_localization_catalog.py --check
python3 ci/migrate_android_compose_literals.py --check
```

Exit kód `0` = zelené, `1` = červené (`SystemExit` v skriptoch). Trvanie namerané na Z6:
`endpoint_parity` < 1 s, `generate…--check` < 1 s, `migrate…--check` ~4–7 s (skenuje všetky
`ui/**/*.kt`). Celý gate teda do 10 s — nemá výhovorku "bežalo dlho".

### 1.1 `ci/endpoint_parity.py` — endpoint parity

| | |
|---|---|
| číta | `HermesMobile/Networking/Endpoints.swift` (iOS, read-only) a `android/app/src/main/java/com/uzairansar/hermex/core/network/Endpoint.kt` |
| extrahuje | iOS: `return "/..."`; Android: `Endpoint("/...")` |
| normalizuje | dynamické segmenty `\(…)`, `${…}`, `$var` → `{param}` |
| porovnáva | obojsmerne: chýbajúce cesty v Androide aj cesty navyše v Androide |
| zelený výstup | `Endpoint parity OK: 122 paths` |
| červený výstup (nameraný) | viď nižšie |

Červená (sandbox: z kópie `Endpoint.kt` odstránené dva deklaračné riadky, repo nedotknuté):

```text
Android is missing paths from iOS:
  - /api/auth/status
  - /health
iOS has paths not present in Android:
  - /api/auth/status
  - /health
```

Pozn. k čítaniu výstupu: skript reportuje obe strany, takže **tá istá cesta sa objaví dvakrát**
(raz ako "missing", raz ako "extra"). Červený endpoint gate znamená vždy jeden z dvoch prípadov:
Android endpoint pribudol bez iOS predlohy, alebo iOS predloha existuje a Android ju nemá.
Oprava = doplniť/odobrať deklaráciu v `Endpoint.kt` (nikdy nie upraviť `Endpoints.swift` —
vendored strom je read-only).

### 1.2 `ci/generate_android_localization_catalog.py --check` — katalóg je pregenerovaný

| | |
|---|---|
| vstup | `HermesMobile/Resources/Localizable.xcstrings`, `ci/android_localization_aliases.json`, `ci/android_supplemental_localizations.json` |
| generuje do | `android/app/src/main/res/values*/localization_catalog.xml` (18 locale adresárov) + `android/.../ui/localization/AndroidLocalizationCatalog.kt` |
| `--check` overuje | (a) žiadne aliasy neukazujú na neexistujúci iOS kľúč, (b) supplemental lokalizácie sú kompletné pre všetkých 18 locale, (c) **vygenerovaný obsah bajt-po-bajte sedí s tým, čo je v repe** |
| zelený výstup | `Verified 1288 Android localization keys from 1179 iOS entries for 18 locales.` |

Červené vetvy (presné hlášky zo skriptu):

```text
Generated localization file is stale: android/app/src/main/res/values-de/localization_catalog.xml
Localization aliases reference missing iOS keys: ['…']
Supplemental Android localizations are incomplete: {'…': ['ja', 'ko']}
No strings found in HermesMobile/Resources/Localizable.xcstrings
```

Prvé tri sa opravujú **pregenerovaním**, nie ručným editom XML:

```bash
python3 ci/generate_android_localization_catalog.py   # bez --check zapisuje súbory
git add android/app/src/main/res android/app/src/main/java/com/uzairansar/hermex/ui/localization
```

### 1.3 `ci/migrate_android_compose_literals.py --check` — žiadny nepreložený UI text

| | |
|---|---|
| skenuje | `android/app/src/main/java/com/uzairansar/hermex/ui/**/*.kt` (okrem `ui/localization/`) |
| pravidlo A | ak sa literal v `Text(...)`, `HermexPillButton(...)`, `SettingsToggleRow(...)` atď. (28 lokalizovateľných callov, named args `text/label/title/message/description/contentDescription`) zhoduje s kľúčom katalógu, musí byť obalený `localizedString("…")` |
| pravidlo B | literal, ktorý v katalógu **nie je** a nie je vo whiteliste `ALLOWED_UNLOCALIZED_LITERALS`, je registrovaná UI copy bez prekladu → fail |
| zelený výstup | `Verified that all catalog-backed Compose literals are localized.` |

Červené (namerané v sandboxe):

```text
Found 1 unmigrated localizable Compose literals in: android/app/src/main/java/com/uzairansar/hermex/ui/ExportCache.kt
Found unregistered Android UI copy: android/app/src/main/java/com/uzairansar/hermex/ui/ExportCache.kt: ['Unregistered probe copy']
```

Oprava: `python3 ci/migrate_android_compose_literals.py` (bez `--check`) obalí literaly do
`localizedString(...)` a doplní import; nový text, ktorý v iOS katalógu neexistuje, ide do
`ci/android_supplemental_localizations.json` (všetkých 18 locale) — a potom znovu spustiť 1.2.

---

## 2. Release APK check (posledný publikovaný build)

Gate overuje kód, tento krok overuje **artefakt**: či to, čo je na GitHube, zodpovedá tagu.

```bash
gh release list -L 1 --repo StipecMV/hermex-android-pocket
gh release view android-v1.1.14 --repo StipecMV/hermex-android-pocket \
  --json tagName,isPrerelease,publishedAt,assets --jq '{tagName,isPrerelease,publishedAt,assets:[.assets[].name]}'
gh release download android-v1.1.14 --repo StipecMV/hermex-android-pocket --pattern app-release.apk --clobber
~/Android/Sdk/build-tools/36.0.0/aapt2 dump badging app-release.apk | head -4
```

Namerané 2026-12-01:

```text
Hermex Pocket v1.1.14 (offline composer)	Pre-release	android-v1.1.14	2026-12-01T12:51:49Z
```

```text
package: name='sk.stipecmv.hermex.pocket' versionCode='45' versionName='1.1.14' platformBuildVersionName='16' platformBuildVersionCode='36' compileSdkVersion='36'
minSdkVersion:'26'
targetSdkVersion:'36'
sha256: a8e54b2a442d64483d257e0d420fec33c012739cbf4d9db21fa98d393d09730a  (21 276 518 B)
```

Čo musí sedieť:

1. `versionName` z APK == `versionName` v tagu (`android-v1.1.14` → `1.1.14`) — release workflow
   (`android-named-release.yml`) to vynucuje pri publikovaní, takže nesúlad znamená ručne
   nahratý/nesprávny artefakt.
2. `versionCode` z APK == `versionCode` v `android/app/build.gradle.kts` na tom commite
   (dnes `45`).
3. `minSdkVersion 26`, `targetSdkVersion 36` — regresia znamená neúmyselnú zmenu v Gradle.
4. Voliteľný cross-check lokalizácie v artefakte: počet unikátnych `l10n_*` resource names v APK
   sa musí rovnať počtu kľúčov z gate 1.2:

```bash
~/Android/Sdk/build-tools/36.0.0/aapt2 dump resources app-release.apk | grep -oE 'l10n_[0-9a-f]{16}' | sort -u | wc -l
# 1288  ==  "Verified 1288 Android localization keys"
```

Nameraný stav: tag `android-v1.1.14` = commit `d038cff`, ktorý je **21 commitov za
`origin/master`** (`db60e7a`), a `versionCode`/`versionName` na masteri sú stále `45`/`1.1.14`.
To je očakávané (release sa robí z tagu, master ide ďalej bez bumpu), ale znamená to, že
"release APK zodpovedá masteru" **nie je pravda** — pri reporte vždy uveď obe revízie.

---

## 3. Kde gate beží v CI (a kde nie)

| workflow | trigger | parity kroky |
|---|---|---|
| `.github/workflows/android-ci.yml` | `pull_request` + `push` na `master`, **path-filtered** (`android/**`, `ci/*.py`, `ci/*.json`, `HermesMobile/Networking/Endpoints.swift`, `HermesMobile/Resources/Localizable.xcstrings`, sám workflow) | `Verify endpoint parity` → `python3 ci/endpoint_parity.py`; `Verify localization catalog parity` → oba `--check` skripty |
| `.github/workflows/android-named-release.yml` | tag `android-v*` (release) | tie isté tri príkazy pred podpisom a buildom |
| `.github/workflows/pr-ci.yml` | každý `pull_request` | **žiadne** — iba iOS XCTest / docs-only gate |

Dôsledky, ktoré musí tester B poznať:

- **Docs-only PR** (`docs/**`, `*.md`) nespustí `android-ci.yml` vôbec — v PR sa neobjaví žiadny
  parity check. To nie je zelená, to je "nespustené"; gate treba pustiť lokálne a výsledok
  napísať do PR komentára.
- Vetva `master` **nemá branch protection** (`gh api repos/StipecMV/hermex-android-pocket/branches/master/protection` → `Branch not protected`), takže parity gate je dnes **advisory**, nie
  vynútený. Preto existuje tento runbook: jediná skutočná brána je ten, kto gate pustí a napíše
  výsledok.
- **Namerané 2026-12-01:** v histórii Actions tohoto repa je **0 behov s eventom `pull_request`**
  (`gh api 'repos/StipecMV/hermex-android-pocket/actions/runs?event=pull_request' --jq .total_count`
  → `0`); všetkých 14 behov je `Android Named Release` (`workflow_dispatch`). Čiže tvrdenie
  "CI runs both parity checks on every PR" z issue #11 v tomto repe **neplatí pre PR** — parity
  kroky reálne odbehli len v release pipeline. Dôkaz, že tam fungujú: run `46648748460`
  (master `d038cff` = tag `android-v1.1.14`, 2026-12-01T12:42:05Z, `success`), job
  `Android Artifacts`, kroky `Verify endpoint parity` = success a
  `Verify localization catalog parity` = success. Do doby, kým sa PR trigger naozaj nespustí,
  je lokálny beh jediný dôkaz — a tomu zodpovedá aj formulácia v checkliste nižšie.


---

## 4. Checklist pre PR (tester B)

Skopíruj do PR komentára / popisu a doplň namerané hodnoty:

```text
Parity gates @ <commit sha> (worktree wt-parity)
[ ] python3 ci/endpoint_parity.py                                  -> Endpoint parity OK: <n> paths
[ ] python3 ci/generate_android_localization_catalog.py --check    -> Verified <n> keys from <n> iOS entries for 18 locales
[ ] python3 ci/migrate_android_compose_literals.py --check         -> all catalog-backed Compose literals localized
[ ] gh release list -L 1                                           -> <tag> (<versionName>)
[ ] aapt2 dump badging app-release.apk                             -> versionCode=<n> versionName=<x.y.z> matches tag
[ ] android-ci.yml: "Verify endpoint parity" + "Verify localization catalog parity" green na PR; ak sa PR trigger nespustil (docs-only, alebo nameraná 0-run história), napíš to explicitne a uveď lokálny beh ako dôkaz
[ ] žiadne zmeny v ci/ ani v HermesMobile/ (read-only referencia)
Verdict: GREEN / RED: <presná chybová veta + súbor:riadok>
```

Pravidlá reportu:

- **Zelené = zelené.** Neuvádzaj "should pass" ani "CI to overí" — uveď presnú vetu z výstupu.
- **Červené = presná veta.** Nie "localization check failed", ale
  `Found 1 unmigrated localizable Compose literals in: android/.../ExportCache.kt`.
- Gate, ktorý sa nedá pustiť (chýba `aapt2`, nedostupný `gh`), je **nespustený**, nie zelený —
  napíš to ako `SKIPPED: <dôvod>`.
- Keď gate padne na kóde, ktorý nie je tvoj (cudzia oblasť podľa `docs/team/ROLES.md`), neopravuj
  ho: PR komentár pre PM + `BLOCKED:` do issue.

## 5. Záznam behu (baseline)

| gate | príkaz | výsledok | trvanie |
|---|---|---|---|
| endpoint | `python3 ci/endpoint_parity.py` | `Endpoint parity OK: 122 paths` | < 1 s |
| localizácia – katalóg | `python3 ci/generate_android_localization_catalog.py --check` | `Verified 1288 Android localization keys from 1179 iOS entries for 18 locales.` | < 1 s |
| localizácia – literaly | `python3 ci/migrate_android_compose_literals.py --check` | `Verified that all catalog-backed Compose literals are localized.` | 4–7 s |
| release | `gh release list -L 1` + `aapt2 dump badging` | `android-v1.1.14`, `versionCode=45 versionName=1.1.14`, sha256 `a8e54b2a…d09730a` | ~2 s (download 21 MB) |

Commit: `db60e7a`; práca prebiehala vo worktree `wt-parity` (hlavný klon nedotknutý), vetva
`sprint/parity-11`. Produkčný kód ani `ci/` skripty sa nemenili — všetky červené výstupy v tomto
dokumente boli namerané v sandbox kópii (`…/cache/scratch/parity11/sandbox`), nie v repe.
