# Porting buckets (F1 triage)

Zdroj: `docs/porting/upstream-ledger.tsv` — 649 riadkov (24. 8.–17. 11.), z toho 501 pre-2.0 a 148 po 2.0.

| Bucket | Riadkov | Stav | Fáza |
|---|---|---|---|
| B1 – transport, auth a sieť | 10 | todo | F2 |
| B2 – chat na webui (stream, approvals, prílohy) | 73 | todo | F2 |
| B3 – sessions, workspace, kanban, settings | 25 | todo | F2 |
| B4 – push, share, privacy, i18n, voice | 22 | todo | F2 |
| B5 – bots a hermes-host fixy (po F3) | 50 | todo | F4/F5 |
| Port-1to1 spolu | 180 | — | — |
| Feat (port-topic) pre-2.0 | 202 | — | F4–F8 |
| Po 2.0 (blocked-transport) | 148 | — | F3+ |

## Acceptance criteria

- Každý portnutý riadok: iOS sha v commit message, riadok v ledgeri `done` + Android sha.
- Testy: unit test pre každú zmenu správania, ktorá sa dá testovať na JVM; device test pre UI.
- Bucket je hotový, keď sú všetky jeho riadky `done` alebo `skip-platform` s dôvodom.

## B1 zoznam (transport, auth, sieť)

- `a8cb5b67` 2026-10-29 fix(networking): fix(networking): stop telling Hermes users to check hermes-webui (#1445)
- `f1ab1186` 2026-10-16 fix(networking): fix(networking): stop a redirect from carrying a sign-in password to another host (#1282)
- `b5900d19` 2026-10-14 fix(networking): fix(networking): report a dropped SSE connection to the stream's consumer (#1206)
- `f56f4df8` 2026-10-05 fix(auth): fix(auth): offer to replace a saved webui server with a Hermes dashboard (#1032)
- `46a34d6c` 2026-09-25 fix(networking): fix(networking): let plain HTTP reach .local, single-label and Tailscale ts.net names (#783)
- `b1d2edfa` 2026-09-24 perf(networking): perf(networking): share URLSessions across APIClient instances (#731)
- `11726d7b` 2026-09-24 perf(cache): perf(cache): stop full-table scans and per-row fetches on cache writes (#724)
- `52326039` 2026-09-01 fix(networking): fix(networking): show the server's reason on HTTP 403 (#338)
- `ce911562` 2026-08-29 fix(streaming): fix(streaming): ignore late events after response completion
- `99c19151` 2026-08-28 perf(cache): perf(cache): batch cached-message lookups during transcript upsert (#309)

## Poznámka k dátumu

Dátum 2.0 (30. 10.) je len hrubý filter: `feat(hermes)` a časť `fix(bots)` existovali už pred ním. Preto sa pri každom riadku pred portom overuje diff — či mení webui cestu alebo už Hermes-host cestu.
