# PLAN — cesta do 2.2.0 (Hermex Pocket)

Stav k 2026-12-14. Cieľ: funkčná parita Androidu s iOS v2.2.0 (`UPSTREAM_PARITY_TAG`),
finálny release `android-v2.2.0`. Práca ide cez GitHub Issues (jeden issue → jedna vetva → jeden PR),
bez tímových cronov. Pravidlá portu: `AGENTS.android.md`, `PORTING.md`.

## Kde sme

- F0–F7 hotové a vydané (posledný release `android-v1.1.21`, versionCode 52, 2026-12-14).
- F8 (parity/adaptácie) a F9 (hardening/release) in progress.
- Otvorených issues: 97 (F8 väčšina, F9: #53/#62/#391–#396/#406/#407, F7: #113/#275).
- Ledger: 649 riadkov (done 33 · port-1to1 187 · port-topic 257 · skip-platform 32 ·
  already-present 6 · blocked-transport 6 · todo 128 — väčšina `todo` je chore/docs/test/refactor).
- Vetvy vyčistené 2026-12-14: remote aj lokálne je len `master` (27 remote + 345 lokálnych
  zmazaných; rozrobené WIP buď zmergované — #307 cez PR #417 — alebo superseded novšou cestou
  v masteri, patche v `/tmp/hermex-branches-backup-20261213/` na tejto mašine).

## Vlny do 2.2.0

### Vlna 1 — doraziť rozrobené epiky F8 (najväčší blok)
Epiky so zostávajúcimi checkboxmi: #160 chat, #161 sessions/tasks/kanban, #162 settings/onboarding,
#163 push, #157 Screen, #223 bots requests, #225 group chats, #266 editor.
#224 je zúžené: S3 + S4 delete polovica hotová v masteri (S3 `6f8f6fc9`, delete wiring `f1e82db5`,
#410 uzavreté s dôkazom v kóde); zostáva len device-local section order / „Reorder Sections…“.
Každý bod epiku má vlastný slice issue; epic sa zatvára, až keď sú všetky jeho slicey hotové
**a** overené v produkčnom kóde (volajúci existuje, nie len testy).

Konkrétne prvé kroky:
1. #399 — roster musí renderovať group rooms (už má `rooms`/`onOpenRoom`, telo ich ignoruje).
2. #400 — už len stalled-scheduler warning (Ran Recently hotové v #318).
3. #224 zvyšok — section order („Reorder Sections…“; v masteri zatiaľ len katalógový kľúč).
4. #402/#403/#404/#408 + #411/#413/#414/#415 — transport/chat fixy z ledgera (blocked-transport + fix todo).
5. #405 Glance widget; #305/#306 Screen doladenie (#307 hotové v PR #417 / 1.1.21).

### Vlna 2 — F7 dotiahnuť naživo
- #275: live relay musí prijať registráciu zariadenia zo S26 (teraz `404 unknown_install`, 0 devices) → sealed-push acceptance.
- #113: end-to-end push test na reálnom hostiteľovi (hardvér + live kľúč).

### Vlna 3 — F9 hardening a release 2.2.0
- #62 checklist + #396 rozhodnutia 0.2–0.5 (full release vs prerelease, versionCode strop, push scope, store title).
- #406: verification sweep + finálny device smoke na 2.2.0 builde (checklist 5.6/5.7).
- Bump `versionName=2.2.0`, nový versionCode, tag `android-v2.2.0`, gates zelené na release commite
  (`ci/endpoint_parity.py`, katalóg, lint-copy, `:app:testDebugUnitTest`, `:app:lintDebug`).
- #53/#391–#394 i18n zvyšok a #407 `ci/preflight.py` pred týmto krokom zjednodušia, nie sú blokery.
  (#53: katalóg generuje 3 386 kľúčov z 3 269 iOS záznamov, 18 locales, gate zelený — zostáva
  zvyšok call-site literalov podľa tick-47 merania.)

### Vlna 4 — CI hygiena (priebežne)
- #416: vendornutý iOS strom sa na macos-26 (Xcode 26.6) nekompiluje (iOS 27.1 `toolbarVerticalEdge`)
  — rozhodnutie zaznamenať do `docs/porting/ci-gate.md`. Android PR tým netrpí od #409 (xcstrings classifier).
- #407 preflight skráti čas na zelenú pri každom PR.

## Pravidlá uzatvárania

- Issue zatváraj len s dôkazom v masteri (commit/PR + produkčný volajúci), nie podľa checkboxu.
- Epik (#160–#163, #223–#225, #224-zúžený) ostáva otvorený, kým má nezaškrtnuté body alebo otvorené slicey.
- Chyba nájdená pri review nad uzavretou prácou = nové issue, nie reopen.
- `status:done` label len na uzavretých issue; otvorené niesu `doing`, ak na nich nikto nepracuje.
