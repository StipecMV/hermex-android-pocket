# PLAN — cesta do 2.2.0 (Hermex Pocket)

Stav k 2026-12-13. Cieľ: funkčná parita Androidu s iOS v2.2.0 (`UPSTREAM_PARITY_TAG`),
finálny release `android-v2.2.0`. Práca ide cez GitHub Issues (jeden issue → jedna vetva → jeden PR),
bez tímových cronov. Pravidlá portu: `AGENTS.android.md`, `PORTING.md`.

## Kde sme

- F0–F7 hotové a vydané (posledný release `android-v1.1.20`, versionCode 51).
- F8 (parity/adaptácie) a F9 (hardening/release) in progress.
- Otvorených issues: 99 (F8: 94, F9: 3, F7: 2). Ledger: 649 riadkov
  (done 33 · port-1to1 187 · port-topic 257 · skip-platform 32 · already-present 6 ·
  blocked-transport 6 · todo 128 — väčšina `todo` je chore/docs/test/refactor, nie funkcie).

## Vlny do 2.2.0

### Vlna 1 — doraziť rozrobené epiky F8 (najväčší blok)
Epiky so zostávajúcimi checkboxmi: #160 chat (18), #161 sessions/tasks/kanban (16),
#162 settings/onboarding (14), #163 push (7), #157 Screen (2), #223 bots requests,
#224 roster (S3/S4), #225 group chats, #266 editor. Každý bod epiku má vlastný slice issue;
epic sa zatvára, až keď sú všetky jeho slicey hotové **a** overené v produkčnom kóde
(volajúci existuje, nie len testy).

Konkrétne prvé kroky:
1. #410 — zapojiť roster Delete (endpoint z #397 už je v masteri, caller stále `deleteAvailable=false`).
2. #399 — roster musí renderovať group rooms (už má `rooms`/`onOpenRoom`, telo ich ignoruje).
3. #400 — už len stalled-scheduler warning (Ran Recently hotové v #318).
4. #402/#403/#404/#408 + #411/#413/#414/#415 — transport/chat fixy z ledgera (blocked-transport + fix todo).
5. #405 Glance widget; #305/#306/#307 Screen doladenie.

### Vlna 2 — F7 dotiahnuť naživo
- #275: live relay musí prijať registráciu zariadenia zo S26 (teraz `404 unknown_install`, 0 devices) → sealed-push acceptance.
- #113: end-to-end push test na reálnom hostiteľovi (hardvér + live kľúč).

### Vlna 3 — F9 hardening a release 2.2.0
- #62 checklist + #396 rozhodnutia 0.2–0.5 (full release vs prerelease, versionCode strop, push scope, store title).
- #406: verification sweep + finálny device smoke na 2.2.0 builde (checklist 5.6/5.7).
- Bump `versionName=2.2.0`, nový versionCode, tag `android-v2.2.0`, gates zelené na release commite
  (`ci/endpoint_parity.py`, katalóg, lint-copy, `:app:testDebugUnitTest`, `:app:lintDebug`).
- #53/#391–#394 i18n zvyšok a #407 `ci/preflight.py` pred týmto krokom zjednodušia, nie sú blokery.

### Vlna 4 — CI hygiena (priebežne)
- #416: vendornutý iOS strom sa na macos-26 (Xcode 26.6) nekompiluje (iOS 27.1 `toolbarVerticalEdge`)
  — rozhodnutie zaznamenať do `docs/porting/ci-gate.md`. Android PR tým netrpí od #409 (xcstrings classifier).
- #407 preflight skráti čas na zelenú pri každom PR.

## Pravidlá uzatvárania

- Issue zatváraj len s dôkazom v masteri (commit/PR + produkčný volajúci), nie podľa checkboxu.
- Epik (#160–#163, #223–#225) ostáva otvorený, kým má nezaškrtnuté body alebo otvorené slicey.
- Chyba nájdená pri review nad uzavretou prácou = nové issue, nie reopen.
- `status:done` label len na uzavretých issue; otvorené niesu `doing`, ak na nich nikto nepracuje.
