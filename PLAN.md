# PLAN — cesta do 2.2.0 (Hermex Pocket)

Stav k 2026-12-14. Cieľ: funkčná parita Androidu s iOS v2.2.0 (`UPSTREAM_PARITY_TAG`),
finálny release `android-v2.2.0`. Práca ide cez GitHub Issues (jeden issue → jedna vetva → jeden PR),
bez tímových cronov. Pravidlá portu: `AGENTS.android.md`, `PORTING.md`.

## Kde sme

- F0–F7 hotové a vydané (posledný release `android-v1.1.25`, versionCode 56, 2026-12-14).
- F8 (parity/adaptácie) a F9 (hardening/release) in progress.
- Otvorených issues: 83.
- Ledger: 649 riadkov (done 40 · port-1to1 187 · port-topic 256 · skip-platform 32 ·
  already-present 6 · blocked-transport 3 · todo 125 — väčšina `todo` je chore/docs/test/refactor).
- Vetvy: len `master` (remote aj lokálne); finish vetvy sa po merge mažu hneď.
- **Bez Macu/iOS zariadenia** (rozhodnutie Miroslava, #416): vendornutý iOS strom je read-only
  referencii pripnutá na `v2.2.0`; `pr-ci.yml` macOS suite sa nikdy nespúšťa — iOS-tree zmeny sa
  klasifikujú ako explicitný skip s dôvodom v logu (`docs/porting/ci-gate.md` §9). Reálny gate je
  Android CI (`Kotlin, Lint, Build And Parity`).

## Vlny do 2.2.0

### Vlna 1 — doraziť rozrobené epiky F8 (najväčší blok)
Epiky so zostávajúcimi checkboxmi: #160 chat, #161 sessions/tasks/kanban, #162 settings/onboarding,
#163 push, #157 Screen, #223 bots requests, #225 group chats, #266 editor.
Hotovo v tejto vlne (1.1.22): #399 group rooms (PR #418), #400 stalled-scheduler (PR #419),
#224 section order (PR #420), #416 no-Mac CI politika (PR #421), #411 neutral error copy (PR #422).
Hotovo v tejto vlne (1.1.23): #403 `/workspace` + `/interrupt` v Hermes chate (PR #423),
#413 draft per folder (PR #424), #402 `/rollback` routing (PR #425), #408 theme requests (PR #426),
#404 fotky ako `prompt.submit` attachments (PR #427), #414 share sheet z lightboxu (PR #428),
#415 reflow anchor (PR #429).
Hotovo v tejto vlne (1.1.24): #306 Screen input testy (PR #430), #305 Screen pinch-zoom/pan
viewport (PR #431), #405 Bot widget (RemoteViews, snapshot+publisher, config activity,
bot-widget deep link; PR #432) — follow-up #433 Provider limits widget.
Hotovo v tejto vlne (1.1.25): #435 dôvera user CA (network_security_config, PR #436),
#434 onboarding Connect vie dashboard sign-in (PR #437).
Každý bod epiku má vlastný slice issue; epic sa zatvára, až keď sú všetky jeho slicey hotové
**a** overené v produkčnom kóde (volajúci existuje, nie len testy).

Ďalšie kroky:
1. #433 Provider limits widget; zvyšné slice issues epík #160/#161/#162/#163/#223/#225/#266 podľa checkboxov.

### Vlna 2 — F7 dotiahnuť naživo
- #275: live relay musí prijať registráciu zariadenia zo S26 (teraz `404 unknown_install`, 0 devices) → sealed-push acceptance.
- #113: end-to-end push test na reálnom hostiteľovi (hardvér + live kľúč).

### Vlna 3 — F9 hardening a release 2.2.0
- #62 checklist + #396 rozhodnutia 0.2–0.5 (full release vs prerelease, versionCode strop, push scope, store title).
- #406: verification sweep + finálny device smoke na 2.2.0 builde (checklist 5.6/5.7).
- Bump `versionName=2.2.0`, nový versionCode, tag `android-v2.2.0`, gates zelené na release commite
  (`ci/endpoint_parity.py`, katalóg, lint-copy, `:app:testDebugUnitTest`, `:app:lintDebug`).
- #53/#391–#394 i18n zvyšok a #407 `ci/preflight.py` pred týmto krokom zjednodušia, nie sú blokery.
  (#53: katalóg generuje 3 386 kľúčov z 3 269 iOS záznamov, 18 locales, gate zelený.)

### Vlna 4 — CI hygiena (priebežne)
- #416 hotové (PR #421): no-Mac politika; vendornutý strom sa nikdy nestavia, skip je explicitný.
- #407 preflight skráti čas na zelenú pri každom PR.

## Pravidlá uzatvárania

- Issue zatváraj len s dôkazom v masteri (commit/PR + produkčný volajúci), nie podľa checkboxu.
- Epik ostáva otvorený, kým má nezaškrtnuté body alebo otvorené slicey.
- Chyba nájdená pri review nad uzavretou prácou = nové issue, nie reopen.
- `status:done` label len na uzavretých issue; otvorené niesu `doing`, ak na nich nikto nepracuje.
