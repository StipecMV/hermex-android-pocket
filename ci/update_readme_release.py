#!/usr/bin/env python3
"""Point the README at the newest release, without hand edits.

Run by `.github/workflows/android-named-release.yml` after a release is published:

    python3 ci/update_readme_release.py android-v1.1.16 "Hermex Pocket v1.1.16 (…)" .release-name

It rewrites two things:

1. `docs/release.json` — the tiny document the README badge reads through
   shields.io's dynamic JSON endpoint. GitHub's own `/releases/latest` answers 404
   for this repository because every candidate is published as a prerelease, which is
   why a `github/v/release` badge kept showing an old version.
2. every block between `<!-- release-block:start -->` and `<!-- release-block:end -->`
   in `README.md`, so links never drift from the published tag.
"""
from __future__ import annotations

import json
import re
import sys
from pathlib import Path

MARKER = re.compile(
    r"(<!-- release-block:start -->)(.*?)(<!-- release-block:end -->)",
    re.DOTALL,
)


def block(tag: str) -> str:
    base = "https://github.com/StipecMV/hermex-android-pocket"
    return (
        f"[![Download APK](https://img.shields.io/badge/Download-signed%20APK-2F6B4F?style=for-the-badge&logo=android&logoColor=white)]"
        f"({base}/releases/download/{tag}/app-release.apk)\n\n"
        f"[Latest release]({base}/releases/tag/{tag}) · "
        f"[Android source](android/) · "
        f"[Report a bug]({base}/issues) · "
        f"[Contributing](CONTRIBUTING.md)"
    )


def apk_link(tag: str) -> str:
    return (
        "1. Download the latest signed "
        f"[`app-release.apk`](https://github.com/StipecMV/hermex-android-pocket/releases/download/{tag}/app-release.apk)"
        " on your Android device."
    )


def notes_link(tag: str) -> str:
    return (
        "The matching AAB and version-specific notes are available on the "
        f"[latest release page](https://github.com/StipecMV/hermex-android-pocket/releases/tag/{tag}) "
        "for store distribution and release verification; Android users should install the APK instead."
    )


def main() -> None:
    if len(sys.argv) < 2:
        sys.exit("usage: update_readme_release.py <tag> [release name]")
    tag = sys.argv[1].strip()
    name = sys.argv[2].strip() if len(sys.argv) > 2 else tag

    root = Path(__file__).resolve().parent.parent
    release_json = root / "docs" / "release.json"
    release_json.parent.mkdir(parents=True, exist_ok=True)
    release_json.write_text(
        json.dumps({"tag": tag, "name": name}, indent=2) + "\n", encoding="utf-8"
    )

    readme = root / "README.md"
    text = readme.read_text(encoding="utf-8")

    def replace(match: re.Match[str]) -> str:
        return f"{match.group(1)}\n{block(tag)}\n{match.group(3)}"

    updated, count = MARKER.subn(replace, text)
    if count == 0:
        sys.exit("README has no release-block markers")
    updated = re.sub(r"^(1\. Download the latest signed .*)$", apk_link(tag), updated, flags=re.MULTILINE)
    updated = re.sub(
        r"^The matching AAB and version-specific notes are available on the .*$",
        notes_link(tag),
        updated,
        flags=re.MULTILINE,
    )

    readme.write_text(updated, encoding="utf-8")
    print(f"README and docs/release.json now point at {tag} ({count} block(s) replaced)")


if __name__ == "__main__":
    main()
