# Reference re-baseline: the vendored iOS tree vs `v2.2.0`

**Status: executed (2026-12-03, #181).** The whole tree was refreshed to the v2.2.0 checkout and
the three parity gates were re-baselined; `docs/porting/decisions.md` § Reference re-baseline —
v2.2.0 records every decision and the before/after gate output, and `PHASES.md` carries the
resulting counts. Everything below is kept as the **pre-refresh measurement**: it was taken
**2026-12-02** on `origin/master` = `8ec1cce2` against the durable v2.2.0 checkout
`.codex-tmp/ios-2.2` = `9b55fa34dee40ab8dd2759101ad70379b50eb757` (`git describe` = `v2.2.0`,
clean worktree, gitignored). Every count in §3–§5 comes from a command printed in §2; the gate
failures in §4 were produced by running the real gates against a copy of the repo whose
`HermesMobile` is the v2.2.0 tree (§2.2) — not by reasoning about them.

## 1. What the vendored tree actually is

`PHASES.md` calls it "iOS 1.4". The tree has moved since that note was written:

| Commit | Date | What it is |
|---|---|---|
| `ef7e3572` | 2026-08-04 | Merge upstream iOS 1.4 — the sync `PHASES.md` names |
| `1a218f34` | 2026-08-11 | Merge upstream iOS 1.5 |
| `6e119e35` | 2026-08-11 | Merge latest iOS parity source |
| `34cdf17d` | 2026-12-02 | `feat(push)` #51 — touched `Networking/SSEClient.swift` + 574 lines of `Localizable.xcstrings` |

So the reference is **iOS 1.5 plus one feature's reference files**, not 1.4. The headline
numbers in the `PHASES.md` note still reproduce exactly (`Endpoints.swift` = 104 changed
lines; `Localizable.xcstrings` = 1223 entries vs 3267), because 1.4→1.5 did not move the
endpoint set. What is stale is the version *label*, not the measurement.

## 2. Reproduction

### 2.1 Tree and catalogue diff

Run from the repo root of a checkout that also holds the v2.2.0 tree:

```bash
# .codex-tmp/ios-2.2 is gitignored; point at it directly, or at any clean v2.2.0 checkout
REF=.codex-tmp/ios-2.2/HermesMobile
python3 - "$REF" <<'PY'
import collections, difflib, json, os, re, sys
VENDORED, REF = "HermesMobile", sys.argv[1]

def files(root):
    out = {}
    for dirpath, _, names in os.walk(root):
        for name in names:
            out[os.path.relpath(os.path.join(dirpath, name), root)] = os.path.join(dirpath, name)
    return out

def layer(rel):
    parts = rel.split(os.sep)
    return "Features/" + parts[1] if parts[0] == "Features" and len(parts) > 1 else parts[0]

v, t = files(VENDORED), files(REF)
only_v, only_t = sorted(set(v) - set(t)), sorted(set(t) - set(v))
common = sorted(set(v) & set(t))
same = [f for f in common if open(v[f], "rb").read() == open(t[f], "rb").read()]

X = os.path.join("Resources", "Localizable.xcstrings")
rows = collections.defaultdict(collections.Counter)
for f in v:   rows[layer(f)]["v"] += 1
for f in t:   rows[layer(f)]["t"] += 1
for f in only_v: rows[layer(f)]["only_v"] += 1
for f in only_t: rows[layer(f)]["only_t"] += 1
for f in common:
    if f in same:
        continue
    a = open(v[f], encoding="utf-8", errors="replace").read().splitlines()
    b = open(t[f], encoding="utf-8", errors="replace").read().splitlines()
    plus = minus = 0
    for line in difflib.unified_diff(a, b, n=0, lineterm=""):
        if line.startswith(("+++", "---", "@@")):
            continue
        plus += line.startswith("+")
        minus += line.startswith("-")
    bucket = "xc" if f == X else "code"
    rows[layer(f)][bucket + "_chg"] += 1
    rows[layer(f)][bucket + "_plus"] += plus
    rows[layer(f)][bucket + "_minus"] += minus

print("files: vendored=%d ref=%d | only-vendored=%d only-ref=%d | common=%d identical=%d differing=%d"
      % (len(v), len(t), len(only_v), len(only_t), len(common), len(same), len(common) - len(same)))
print("%-26s %5s %5s %4s %4s %5s %8s %8s" % ("layer", "v_f", "r_f", "-v", "+r", "chg", "+lines", "-lines"))
for k in sorted(rows, key=lambda k: (-rows[k]["code_plus"] - rows[k]["code_minus"], k)):
    r = rows[k]
    print("%-26s %5d %5d %4d %4d %5d %8d %8d"
          % (k, r["v"], r["t"], r["only_v"], r["only_t"], r["code_chg"], r["code_plus"], r["code_minus"]))
tot = sum(rows.values(), collections.Counter())
print("%-26s %5d %5d %4d %4d %5d %8d %8d"
      % ("TOTAL(code)", tot["v"], tot["t"], tot["only_v"], tot["only_t"], tot["code_chg"], tot["code_plus"], tot["code_minus"]))
print("Localizable.xcstrings: +%d/-%d lines" % (tot["xc_plus"], tot["xc_minus"]))
for label in ("Localizable", "AppShortcuts"):
    a, b = (len(json.load(open(os.path.join(r, "Resources", label + ".xcstrings")))["strings"]) for r in (VENDORED, REF))
    print("%s.xcstrings: vendored=%d ref=%d" % (label, a, b))
norm = lambda s: re.sub(r"\$[A-Za-z_][A-Za-z0-9_]*", "{param}", re.sub(r"\\\([^)]*\)", "{param}", s))
paths = lambda p: {norm(x) for x in re.findall(r'return\s+"(/[^"]+)"', open(p, encoding="utf-8").read())}
vp = paths(os.path.join(VENDORED, "Networking", "Endpoints.swift"))
rp = paths(os.path.join(REF, "Networking", "Endpoints.swift"))
print("endpoint paths: vendored=%d ref=%d | only-vendored=%d only-ref=%d" % (len(vp), len(rp), len(vp - rp), len(rp - vp)))
PY
```

The path normaliser is copied from `ci/endpoint_parity.py` so the endpoint count here is the
same denominator that gate uses.

### 2.2 What the gates do against the v2.2.0 tree

A temporary copy of `ci/` plus the Android sources, with `HermesMobile` symlinked at the
v2.2.0 tree. The gate scripts are **unmodified** — only their input tree differs:

```bash
SB=$(mktemp -d)
cp -a ci "$SB/ci"
mkdir -p "$SB/android/app/src/main"
cp -a android/app/src/main/java android/app/src/main/res "$SB/android/app/src/main/"
ln -s "$PWD/.codex-tmp/ios-2.2/HermesMobile" "$SB/HermesMobile"
cd "$SB"
python3 ci/endpoint_parity.py                     # -> exit 1
python3 ci/generate_android_localization_catalog.py --check   # -> exit 1
python3 ci/check_android_ui_copy.py               # -> exit 1
python3 ci/migrate_android_compose_literals.py --check        # -> exit 0 (verified)
```

To measure the catalogue *after* the three orphan aliases are dropped (the state a refresh
would have to reach), filter the alias file against the new catalogue and regenerate:

```bash
jq --slurpfile cat "$REF/Resources/Localizable.xcstrings" '
  .aliases |= with_entries(select(.value as $v | ($cat[0].strings | has($v))))
  | .platform_aliases |= with_entries(select(.value.source as $s | ($cat[0].strings | has($s))))' \
  ci/android_localization_aliases.json > /tmp/aliases.json && mv /tmp/aliases.json ci/android_localization_aliases.json
python3 ci/generate_android_localization_catalog.py --check   # -> "stale: .../values/localization_catalog.xml"
python3 ci/generate_android_localization_catalog.py           # -> 3357 keys
```

## 3. Measured diff

**Files.** 267 vendored vs 787 at the tag; 537 files exist only at the tag, 17 only in the
vendored tree, 250 common of which 76 are byte-identical and **174 differ** (173 code/resource
files + `Localizable.xcstrings`).

Changed-line counts below **exclude** `Localizable.xcstrings` (its diff is +134,971/−57,966
pretty-printed JSON lines, which says nothing useful; its real measure is the key count).

| Layer | v files | tag files | only v | only tag | changed | + lines | − lines |
|---|---:|---:|---:|---:|---:|---:|---:|
| `Features/Chat` | 61 | 118 | 6 | 63 | 52 | 19,966 | 5,270 |
| `Features/SessionList` | 10 | 13 | 0 | 3 | 10 | 4,300 | 842 |
| `Features/Settings` | 11 | 41 | 2 | 32 | 8 | 969 | 2,958 |
| `Features/Workspace` | 16 | 37 | 1 | 22 | 14 | 2,467 | 1,006 |
| `Models` | 23 | 28 | 0 | 5 | 20 | 1,965 | 308 |
| `Features/Kanban` | 6 | 6 | 0 | 0 | 6 | 1,067 | 1,001 |
| `Features/Tasks` | 4 | 16 | 0 | 12 | 4 | 1,351 | 639 |
| `Networking` | 22 | 56 | 0 | 34 | 20 | 1,502 | 223 |
| `LiveActivities` | 3 | 3 | 0 | 0 | 3 | 1,310 | 139 |
| `Features/Onboarding` | 9 | 7 | 2 | 0 | 7 | 936 | 482 |
| `Features/Insights` | 4 | 8 | 1 | 5 | 3 | 922 | 201 |
| `ContentView.swift` | 1 | 1 | 0 | 0 | 1 | 1,092 | 27 |
| `Config` | 4 | 13 | 0 | 9 | 3 | 786 | 169 |
| `Features/Share` | 1 | 1 | 0 | 0 | 1 | 770 | 78 |
| `Resources` | 76 | 340 | 5 | 269 | 5 | 452 | 3 |
| `Auth` | 2 | 5 | 0 | 3 | 2 | 393 | 43 |
| `AppIntents` | 2 | 2 | 0 | 0 | 2 | 374 | 20 |
| `Persistence` | 3 | 6 | 0 | 3 | 3 | 276 | 115 |
| `Features/Memory` | 2 | 2 | 0 | 0 | 2 | 251 | 35 |
| `Features/Skills` | 2 | 2 | 0 | 0 | 2 | 132 | 67 |
| `Features/Shared` | 4 | 10 | 0 | 6 | 4 | 57 | 83 |
| `HermesMobileApp.swift` | 1 | 1 | 0 | 0 | 1 | 98 | 12 |
| `Features/Bots` | 0 | 44 | 0 | 44 | — | new only | |
| `Features/MoveToHermes` | 0 | 7 | 0 | 7 | — | new only | |
| `Features/Screen` | 0 | 5 | 0 | 5 | — | new only | |
| `Push` | 0 | 7 | 0 | 7 | — | new only | |
| `Widgets` | 0 | 5 | 0 | 5 | — | new only | |
| `Features/Hermes` | 0 | 3 | 0 | 3 | — | new only | |
| **TOTAL** | **267** | **787** | **17** | **537** | **173** | **41,436** | **13,721** |

Scale anchors: Swift LOC 68,080 (191 files) → 173,203 (447 files). The 537 tag-only files
carry 97,453 lines; the 17 vendored-only files carry 12,161 lines that upstream deleted.
Largest single files: `ChatViewModel.swift` (+4,448/−607), `ChatView.swift` (+3,028/−567),
`SettingsView.swift` (+107/−2,280 — upstream *shrank* Settings by moving it into 32 new
files), `SessionListViewModel.swift` (+1,946/−156).

**Localization catalogue.**

| Measure | Vendored | v2.2.0 |
|---|---:|---:|
| `Resources/Localizable.xcstrings` keys | **1,223** | **3,267** |
| `Resources/AppShortcuts.xcstrings` keys | 9 | 11 |
| keys only in one side | 72 dropped upstream | 2,116 added upstream |
| keys in both | 1,151 | 1,151 |
| languages present | 19 | 19 (no new locale) |
| Android keys generated by `ci/generate_android_localization_catalog.py` | 1,340 | **3,357** |
| generated `values/localization_catalog.xml` lines | 1,440 | 3,785 |
| generated `AndroidLocalizationCatalog.kt` lines | 1,375 | 3,433 |

`Resources` gains 269 files: 111 `Assets.xcassets/FileIcons`, 109 `Assets.xcassets/ConnectedApps`,
2 `LucideBot`, a 33-file `ProviderLogos.bundle`, four fonts (`DMSans-*`, `Lora-*`),
four `ThirdPartyNotices`, `AppIcon.icon`, four attention colorsets and `pele.global.js`.

**Endpoints.**

| Measure | Vendored | v2.2.0 |
|---|---:|---:|
| paths the gate counts (`return "/api/…"`, normalised) | **123** | **125** |
| `Endpoints.swift` lines | 613 | 661 |
| unified diff | +76 / −28 = **104 changed lines** (reproduces the `PHASES.md` number) | |

The four path deltas: **new** `/api/crons/recent`, `/api/provider/quota`,
`/api/session/duplicate`; **gone** `/api/session/usage`. The Android `Endpoint.kt` currently
matches the vendored set exactly (123 = 123), which is why the gate is green today.

## 4. What turns red

All four rows were produced by §2.2 against the real gates, not inferred. "Today" is the
same gate on master.

| Gate | Command (as CI runs it) | Today | Against v2.2.0 |
|---|---|---|---|
| Endpoint parity | `python3 ci/endpoint_parity.py` (`android-ci.yml:85`) | exit 0 — `Endpoint parity OK: 123 paths` | **exit 1** — Android missing 3, extra 1; the gate prints the delta in both directions |
| Localization catalogue | `python3 ci/generate_android_localization_catalog.py --check` (`android-ci.yml:89`) | exit 0 — `Verified 1340 Android localization keys from 1223 iOS entries for 18 locales.` | **exit 1, before staleness** — `Localization aliases reference missing iOS keys: ['Chat with your Hermes agent from iPhone', 'Wrap Code Block Lines', 'Your Hermes agent, reachable from iPhone over Tailscale.']`. After those three alias entries are dropped: **exit 1** — `Generated localization file is stale: android/app/src/main/res/values/localization_catalog.xml` |
| Literal migration | `python3 ci/migrate_android_compose_literals.py --check` (`android-ci.yml:90`) | exit 0 | exit 0 — verified; refresh does not force new literal rewrites |
| UI-copy gate | `python3 ci/check_android_ui_copy.py` (`android-ci.yml:95`) | exit 0 — `50 literals found, 50 baselined, 0 new` | **exit 1** — `41 literals found, 39 baselined, 2 new`: `OnboardingRoute.kt:426 "Tailscale ready"` and `SettingsRoute.kt:427 "Fades words in as a response streams. Turn off to show text instantly."` |
| Gate self-test | `python3 ci/check_android_ui_copy_test.py` | exit 0 (23 tests) | exit 0 — unaffected |

Notes that matter for triage:

- The catalogue gate fails **at the alias check**, before it can even report staleness. Three
  `android_localization_aliases.json` entries point at keys upstream renamed or deleted. A
  refresh is therefore not "regenerate the catalogue" — it is "remap three aliases, then
  regenerate".
- The UI-copy gate *improves* first: 9 literals that needed the baseline today resolve to real
  catalogue keys at v2.2.0. It fails only because the two strings above lost their keys.
- 33 of the 44 `ci/android_ui_copy_baseline.json` entries do not exist in the v2.2.0 catalogue
  (11 survive). The gate tolerates stale baseline entries by design, so this does **not** fail —
  but the baseline stops being evidence of anything.
- `AndroidLocalizationCatalogTest` asserts `sourceEntryCount > 0` only, so the instrumentation
  suite is safe; the generated constant moves 1223 → 3267.

## 5. Which ledger rows become visible

Refreshing the tree does not add ledger rows — the 649-row window already runs to
`v2.2.0` — it makes rows **verifiable against source** instead of against commit messages.
Measured from `docs/porting/upstream-ledger.tsv`:

| After | Rows | Where they are |
|---|---:|---|
| Wire shape (`Networking`, 34 new files) | 2 named + 1 transport-adjacent | `bf3fcc04` `feat(hermes): branch and duplicate a Hermes session` (port-topic), `6725a9b5` `chore(tasks): share pause/resume … on CronJob` (todo). `/api/provider/quota` has **0** ledger rows. The 112 `hermes`-area rows become readable against `Networking/Hermes` and `APIClient+ProviderQuota`. |
| Localization (`Localizable.xcstrings`) | 1 (`5c80fd75`, #53) | row text says "320 UI strings"; the real gap at v2.2.0 is **2,116** keys |
| Primitives (`Models`/`Config`/`Persistence`/`Auth`/`AppIntents`) | 0 direct | infrastructure for the phases below |
| Existing features (`Chat` 158 rows, `SessionList`, `Settings`, `Workspace`, `Tasks`, `Insights`, `Kanban`, `Onboarding`, `Share`) | 248 rows | already triaged; their `port-1to1` rows finally have a source diff to port from |
| Absent layers (`Bots`, `Push`, `Screen`, `Widgets`) | **127** | `bots` 103, `push` 21, `screen` 2, `widgets` 1 — split 40 `port-1to1`, 68 `port-topic`, 13 `todo`, 5 `done`, 1 `skip-platform` |
| `MoveToHermes` (7 files, 4,191 lines) | 6 | `122adb7a`, `c9efaa97`, `1e97af4e`, `1cdde9e4`, `76a08135`, `c6f65748` — visible today only via the `.codex-tmp` checkout, not through the repo |

The 127 absent-layer rows are the sharp edge: 40 of them are already stamped `port-1to1` and 5
already `done` (`6f3abb3a`, `492afe81`, `f965bd96`, `f4b4f147`, `24a739e8`) although the
reference tree has never contained `Features/Bots` or `Push/`. Those decisions were made from
commit messages; the refresh is the first time they can be checked.

## 6. Phased re-baseline plan

Order is driven by coupling, not by size: the catalogue generator and the UI-copy gate both
read the reference tree, and the endpoint gate is the only one that can be reasoned about in
isolation. Layer order for the *port* follows §3 (most-changed first) only after the
re-baseline lands.

**P0 — land the tree, fix the four gates (one PR, docs + reference only).**
1. Replace the vendored tree with the v2.2.0 tree. The repo already has an `ios` remote
   (`uzairansaruzi/hermex`) and the last sync arrived as merge commits (`Merge upstream iOS
   1.5`), but which mechanism to use is the maintainer's call — this document does not
   prescribe one.
2. Remap the 3 orphan alias entries (`Chat with your Hermes agent from iPhone`,
   `Wrap Code Block Lines`, `Your Hermes agent, reachable from iPhone over Tailscale.`).
3. Regenerate the catalogue (1,340 → 3,357 keys, 18 XML files + `AndroidLocalizationCatalog.kt`).
4. Add the 3 new endpoint paths to `Endpoint.kt`, retire `/api/session/usage`, or take the
   ledger rows for them first — either way `ci/endpoint_parity.py` must return 125 = 125.
5. Resolve the 2 UI-copy literals: catalogue entries (preferred, they exist at v2.2.0 apart
   from the tailnet copy) or baseline them.
6. Update `PHASES.md`, `UPSTREAM_TESTED_SHA`, and the reference note; bump
   `docs/release/2.2.0.md` item 0.1 from "blocked" to the chosen option.

**P1 — wire shape.** `Networking` (34 new files, 20 changed, +1,502/−223): `APIClient+ProviderQuota`,
`Networking/Bots`, `Networking/Hermes`, `Networking/Screen`, `NetworkPathMonitor`. Exposes the
duplicate-session and cron rows. Android's client transport is the riskiest single area here
(`SSEClient` is already a fork-local rewrite), so this goes before features.

**P2 — localization.** Catalogue is regenerated in P0; P2 is the *translation* work and the
#53 rebase against 2,116 keys instead of 326.

**P3 — primitives.** `Models` (20 changed files, +1,965/−308), `Config` (+9 files),
`Persistence` (+3), `Auth` (+3), `AppIntents`. No ledger rows of their own; every later phase
depends on their shapes.

**P4 — existing feature layers**, in measured order: `Chat` (52 changed / 63 new,
+19,966/−5,270), `SessionList` (10/3), `Settings` (8/32 — a rewrite into 32 files),
`Workspace` (14/22), `Tasks` (4/12), `Insights`, `Kanban`, `Onboarding` (7 changed, 2 deleted),
`Share`, `Memory`, `Skills`, `Shared`. This is the bulk of the port and belongs to the sprint
board, not to this phase.

**P5 — surfaces that do not exist today**: `Bots` (44 files, 13,297 lines, 103 rows),
`Push` (7 files, 1,658 lines, 21 rows), `Screen` (5 files, 2,435 lines, 2 rows), `Widgets`
(5 files, 663 lines, 1 row), `MoveToHermes` (7 files, 4,191 lines, 6 rows), `Features/Hermes`
(3 files, 1,130 lines).

**P6 — root.** `ContentView.swift` (+1,092/−27), `HermesMobileApp.swift`, `LiveActivities`
(3 files, +1,310/−139).

## 7. Effort (estimates — the only measured quantities above are counts)

| Item | Anchor (measured) | Estimate |
|---|---|---|
| P0 tree + 4 gate fixes | 4 gate deltas, 3 aliases, 2 literals, 3 endpoint paths, 3,433-line regenerated Kotlin + 18 XML | 2–3 focused days, one reviewable PR split into "tree", "catalogue", "gates" commits |
| Re-triage 127 absent-layer rows | 127 rows over 63 new reference files ≈ 2.0 rows/file | ~15 min/row → ~32 h ≈ 4 days |
| P1 wire | 34 new files, 1,502 added lines | 2–3 days |
| P2 translations | 2,116 new keys × 18 locales, existing pipeline | 1–2 days of engineering + translation lead time |
| P4 features | 19,966 + 4,300 + 2,467 + … added lines | not estimated here — sprint board |
| P5 new surfaces | 22,000 reference lines, 127 rows | 2–3 sprints |

Re-baseline itself (P0 + re-triage) is roughly **one to one-and-a-half weeks** before feature
porting resumes at the new denominator. Treat every number in this table as a label.

## 8. Risks

1. **The parity denominator changes.** Endpoints 123 → 125, Android catalogue keys 1,340 →
   3,357, reference Swift 68k → 173k lines. A green gate before and after the refresh are not
   the same statement; `docs/porting/PARITY-REPORT.md`'s "against the pinned `v2.2.0`" line
   becomes true only after the refresh, and its 649-row totals do not move.
2. **#53 is scoped against the wrong gap.** Its branch adds 326 keys; 319 exist at v2.2.0 and 7
   do not (`Could not save sign-in details or connect to Hermes.`, `Skip this setup`,
   `That conversation is no longer available.`, …). Landing it first bakes 7 orphan keys and
   covers 326 of 2,116. Its ledger row (`5c80fd75`) must be re-scoped, not closed.
3. **#62 / the release claim.** `docs/release/2.2.0.md` item 0.1 is this decision. A refresh
   makes the gates red for the duration of P0, so a release cut must not overlap it; and no
   `2.2.0` artefact may be cut while the gates compare against a 1.5 tree.
4. **Ledger evidence is weaker than it looks.** 5 `done` and 40 `port-1to1` rows live in layers
   the reference never contained. Expect some to be revised downward when the source appears.
5. **A partial refresh is the worst outcome.** Refreshing `Endpoints.swift` alone leaves the
   catalogue green against a tree no single upstream version produced. If (a) is chosen, take
   the whole tree in one commit.
6. **The UI-copy baseline loses its meaning.** 33/44 entries reference strings v2.2.0 does not
   have; the gate tolerates them silently.
7. **Review surface.** 537 new files / 97,453 lines land at once. No Android code changes, but
   `git log -p` and blame on the reference become useless unless the tree commit is isolated.

## 9. Verification that a refresh actually landed

Run all of these after P0; each expectation is a value measured in §3–§4.

```bash
# 1. the tree is the tag, byte for byte (only the 3 alias files below may differ)
diff -r HermesMobile .codex-tmp/ios-2.2/HermesMobile && echo "tree identical"

# 2. endpoint denominator and the file that changed
python3 ci/endpoint_parity.py                     # expect: "Endpoint parity OK: 125 paths"
grep -c 'return "/api/' HermesMobile/Networking/Endpoints.swift   # expect 127 return sites: 2 paths are
#   returned from more than one switch arm, so the gate's normalised set is 125
git diff --stat HEAD~1 -- HermesMobile/Networking/Endpoints.swift # expect 76 insertions, 28 deletions on the refresh commit

# 3. catalogue entry counts on both sides
jq '.strings | length' HermesMobile/Resources/Localizable.xcstrings        # expect 3267
jq '.strings | length' HermesMobile/Resources/AppShortcuts.xcstrings      # expect 11
python3 ci/generate_android_localization_catalog.py --check               # expect: "Verified 3357 ... from 3267 iOS entries for 18 locales."
grep -c 'const val sourceEntryCount' android/app/src/main/java/com/uzairansar/hermex/ui/localization/AndroidLocalizationCatalog.kt
#    expect 1, and the value on that line to read 3267

# 4. the other two gates
python3 ci/migrate_android_compose_literals.py --check   # expect exit 0
python3 ci/check_android_ui_copy.py                      # expect exit 0, 0 new unregistered strings
python3 ci/check_android_ui_copy_test.py                 # expect exit 0, 23 tests

# 5. Android still builds against the regenerated catalogue
cd android && ./gradlew :app:testDebugUnitTest :app:lintDebug
```

If step 1 prints anything other than nothing, the refresh is partial — that is the failure mode
§8.5 warns about. If step 3's `--check` reports "stale", the catalogue was not regenerated in
the same commit as the tree.

## 10. Recommendation and the decision

`PHASES.md` lists three options: **(a)** refresh the whole tree and re-baseline, **(b)** keep the
1.5 tree as the real baseline and stop claiming `v2.2.0`, **(c)** refresh per layer. The
measurement supports **(a)**: 436 of the 447 reference Swift files are new or changed (98%),
the two gates already compare against the wrong denominator, and (c) produces a mixed tree that
no upstream version ever had (§8.5).

But this is a **product decision for the maintainer**, not an architecture call, and this PR
does not take it. Concretely, this PR does **not**:

- modify anything under `HermesMobile/`, `Config/` or the Xcode project;
- edit `UPSTREAM_PARITY_TAG` (still `v2.2.0`) or `UPSTREAM_TESTED_SHA`;
- change `ci/`, the generated catalogue, the alias files, or the UI-copy baseline;
- touch `.codex-tmp/hermes-webui` or any other upstream working copy.

**The one decision to make:** adopt `v2.2.0` as the vendored reference and authorise the
whole-tree refresh as a dedicated phase-gate job (option a) — or keep the current tree and stop
claiming `v2.2.0` (option b). Everything else in this document is downstream of that choice.
