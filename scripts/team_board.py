#!/usr/bin/env python3
"""Generate docs/team/BOARD.md from GitHub Issues.

The snapshot is what an agent reads when it cannot reach GitHub (or when the API is
rate-limited). Never edit BOARD.md by hand; run this script instead.
"""
from __future__ import annotations

import json
import subprocess
import sys
from collections import defaultdict
from pathlib import Path

REPO = "StipecMV/hermex-android-pocket"
OUT = Path(__file__).resolve().parent.parent / "docs" / "team" / "BOARD.md"
ORDER = ["status:doing", "status:review", "status:todo", "status:done"]


def gh(*args: str) -> str:
    result = subprocess.run(["gh", *args], capture_output=True, text=True)
    if result.returncode != 0:
        sys.exit(f"gh failed: {result.stderr.strip()}")
    return result.stdout


def main() -> None:
    raw = gh(
        "issue", "list", "--repo", REPO, "--state", "all", "--limit", "500",
        "--json", "number,title,labels,assignees,state,url",
    )
    issues = json.loads(raw or "[]")

    buckets: dict[str, list[dict]] = defaultdict(list)
    for issue in issues:
        names = [label["name"] for label in issue.get("labels", [])]
        status = next((n for n in names if n.startswith("status:")), "status:todo")
        area = next((n for n in names if n.startswith("area:")), "area:?")
        issue["_area"] = area.replace("area:", "")
        issue["_assignee"] = ", ".join(a["login"] for a in issue.get("assignees", [])) or "—"
        buckets[status].append(issue)

    lines = ["# BOARD — Hermex Pocket", "", f"Generated from {REPO} issues. Do not edit by hand.", ""]
    for status in ORDER:
        entries = sorted(buckets.get(status, []), key=lambda i: i["number"])
        title = status.split(":", 1)[1].upper()
        lines.append(f"## {title} ({len(entries)})")
        lines.append("")
        if not entries:
            lines.append("_empty_")
        else:
            lines.append("| # | area | title | assignee |")
            lines.append("|---|---|---|---|")
            for issue in entries:
                title_text = issue["title"].replace("|", "\\|")
                lines.append(
                    f"| [#{issue['number']}]({issue['url']}) | {issue['_area']} | {title_text} | {issue['_assignee']} |"
                )
        lines.append("")

    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text("\n".join(lines), encoding="utf-8")
    print(f"wrote {OUT} ({len(issues)} issues)")


if __name__ == "__main__":
    main()
