#!/usr/bin/env python3
"""Recompute the parity tables in docs/porting/PARITY-REPORT.md.

The report is a snapshot: the numbers in it must come from
docs/porting/upstream-ledger.tsv, never from memory. This script reads the
ledger (and the recorded skip-platform rationales in
docs/porting/decisions.md) and rewrites the block between the
`<!-- parity:begin -->` / `<!-- parity:end -->` markers.

Usage:
    python3 scripts/parity_report.py            # print the generated block
    python3 scripts/parity_report.py --write     # replace the block in the report
    python3 scripts/parity_report.py --check     # exit 1 if the report is stale

The narrative parts of the report (phase state, release chain, known gaps)
are curated by hand; only the block below the markers is mechanical.
"""

from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
LEDGER = REPO / "docs" / "porting" / "upstream-ledger.tsv"
DECISIONS = REPO / "docs" / "porting" / "decisions.md"
REPORT = REPO / "docs" / "porting" / "PARITY-REPORT.md"

HEADER = ["sha", "date", "kind", "area", "status", "message"]
# Order matters: it is the order the report prints.
STATUSES = [
    "done",
    "already-present",
    "skip-platform",
    "blocked-transport",
    "todo",
    "port-topic",
    "port-1to1",
]
CLOSED = {"done", "already-present", "skip-platform"}
UNRECORDED = "reason not recorded — see row `{}`"


def read_ledger(path: Path = LEDGER) -> list[dict[str, str]]:
    lines = path.read_text(encoding="utf-8").splitlines()
    if not lines:
        sys.exit(f"{path}: empty ledger")
    header = lines[0].split("\t")
    if header != HEADER:
        sys.exit(f"{path}: unexpected header {header!r}, expected {HEADER!r}")
    rows = []
    for n, line in enumerate(lines[1:], start=2):
        if not line.strip():
            continue
        cells = line.split("\t")
        if len(cells) != len(HEADER):
            sys.exit(f"{path}:{n}: {len(cells)} columns, expected {len(HEADER)}")
        row = dict(zip(HEADER, cells))
        if row["status"] not in STATUSES:
            sys.exit(f"{path}:{n}: unknown status {row['status']!r}")
        rows.append(row)
    return rows


def read_skip_reasons(path: Path = DECISIONS) -> dict[str, str]:
    """`| `sha` | skip-platform | reason |` rows, keyed by sha."""
    reasons: dict[str, str] = {}
    if not path.exists():
        return reasons
    for line in path.read_text(encoding="utf-8").splitlines():
        if "skip-platform" not in line or not line.startswith("|"):
            continue
        cells = [c.strip() for c in line.strip().strip("|").split("|")]
        if len(cells) < 3:
            continue
        shas = re.findall(r"`([0-9a-f]{8})`", cells[0])
        reason = cells[-1].strip()
        if shas and reason and "skip-platform" in cells[1].lower():
            for sha in shas:
                reasons[sha] = reason
    return reasons


def clean(message: str) -> str:
    """Undo the ledger's TSV quoting (`"..."` with doubled inner quotes)."""
    text = " ".join(message.split())
    if len(text) >= 2 and text.startswith('"') and text.endswith('"'):
        text = text[1:-1].replace('""', '"')
    return text


def table(headers: list[str], rows: list[list[str]]) -> list[str]:
    out = ["| " + " | ".join(headers) + " |"]
    out.append("|" + "|".join("---" for _ in headers) + "|")
    for row in rows:
        out.append("| " + " | ".join(row) + " |")
    return out


def counts_by(rows: list[dict[str, str]], key: str) -> dict[str, dict[str, int]]:
    out: dict[str, dict[str, int]] = {}
    for row in rows:
        bucket = out.setdefault(row[key], dict.fromkeys(STATUSES, 0))
        bucket[row["status"]] += 1
    return out


def generate(rows: list[dict[str, str]], reasons: dict[str, str]) -> str:
    total = len(rows)
    by_status = dict.fromkeys(STATUSES, 0)
    for row in rows:
        by_status[row["status"]] += 1
    closed = sum(by_status[s] for s in CLOSED)
    open_ = total - closed

    lines: list[str] = []
    lines.append(f"Ledger rows: **{total}**. Closed (done + already-present + "
                 f"skip-platform): **{closed}** ({closed / total:.0%}). "
                 f"Still open: **{open_}** ({open_ / total:.0%}).")
    lines.append("")
    lines.extend(table(
        ["Status", "Rows", "Share", "Meaning"],
        [
            [f"`{s}`", str(by_status[s]), f"{by_status[s] / total:.0%}", meaning]
            for s, meaning in [
                ("done", "ported; the port commit is linked in the PR/issue, the row keeps the iOS sha"),
                ("already-present", "Android already implements the behaviour; evidence in `decisions.md`"),
                ("skip-platform", "Apple-only surface; a reason is required (see the table below)"),
                ("blocked-transport", "needs the Hermes-host transport (`/api/ws`); not portable on the webui/SSE path"),
                ("todo", "not triaged yet"),
                ("port-topic", "accepted for porting as a `feat` topic; not started"),
                ("port-1to1", "accepted for a one-by-one `fix`/`perf` port; not started"),
            ]
            if by_status[s] or s in CLOSED
        ],
    ))
    lines.append("")
    lines.append("`port-topic` and `port-1to1` are **not** parity: they are the two open "
                 "work queues (the F1 triage buckets them as `todo` in `buckets.md`). "
                 "Only `done`, `already-present` and `skip-platform` count as closed.")
    lines.append("")

    # Per area.
    per_area = counts_by(rows, "area")
    lines.append("### Per area")
    lines.append("")
    area_rows = []
    for area in sorted(per_area, key=lambda a: (-sum(per_area[a].values()), a)):
        c = per_area[area]
        n = sum(c.values())
        area_rows.append([
            f"`{area}`" if area != "-" else "*(none)*",
            str(n),
            *[str(c[s]) for s in STATUSES],
            f"{sum(c[s] for s in CLOSED) / n:.0%}",
        ])
    area_rows.append([
        "**Total**",
        f"**{total}**",
        *[f"**{by_status[s]}**" for s in STATUSES],
        f"**{closed / total:.0%}**",
    ])
    lines.extend(table(
        ["Area", "Rows", "done", "already-present", "skip-platform",
         "blocked-transport", "todo", "port-topic", "port-1to1", "closed"],
        area_rows,
    ))
    lines.append("")

    # Skip-platform rows, every one, with its recorded reason.
    skips = [r for r in rows if r["status"] == "skip-platform"]
    recorded = sum(1 for r in skips if r["sha"] in reasons)
    lines.append(f"### skip-platform rows ({len(skips)} rows, {recorded} with a recorded reason)")
    lines.append("")
    lines.extend(table(
        ["iOS sha", "Area", "Date", "Upstream commit", "Reason"],
        [
            [
                f"`{r['sha']}`",
                f"`{r['area']}`",
                r["date"],
                clean(r["message"])[:140],
                reasons.get(r["sha"], UNRECORDED.format(r["sha"])),
            ]
            for r in sorted(skips, key=lambda r: (r["area"], r["sha"]))
        ],
    ))
    lines.append("")
    lines.append(f"{len(skips) - recorded} of these rows have **no** decision recorded in "
                 "`docs/porting/decisions.md`. They stay `skip-platform` in the ledger, but "
                 "their rationale is not evidence — treat them as a documentation gap, not as "
                 "reviewed parity, until each one gets a row in `decisions.md`.")
    return "\n".join(lines)


BEGIN = "<!-- parity:begin -->"
END = "<!-- parity:end -->"


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--write", action="store_true", help="rewrite the report's block in place")
    ap.add_argument("--check", action="store_true", help="fail if the report's block is stale")
    args = ap.parse_args()

    block = generate(read_ledger(), read_skip_reasons())
    text = REPORT.read_text(encoding="utf-8") if REPORT.exists() else ""
    if BEGIN not in text or END not in text:
        sys.exit(f"{REPORT}: missing {BEGIN} / {END} markers")

    head, rest = text.split(BEGIN, 1)
    _, tail = rest.split(END, 1)
    current = rest.split(END, 1)[0].strip()

    if args.check:
        if current != block.strip():
            print("PARITY-REPORT.md is stale: run `python3 scripts/parity_report.py --write`.",
                  file=sys.stderr)
            return 1
        print("PARITY-REPORT.md matches the ledger.")
        return 0
    if args.write:
        REPORT.write_text(f"{head}{BEGIN}\n{block}\n{END}{tail}", encoding="utf-8")
        print(f"rewrote {REPORT.relative_to(REPO)}")
        return 0
    print(block)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
