#!/usr/bin/env python3
"""Fail when a literal localizedString key does not resolve in the string catalog (#394).

The Android UI passes English keys to `localizedString("…")`, `localizedStringFormat("…", …)` and
`localizedPluralString("…", quantity)`; they are looked up in `AndroidLocalizationCatalog`, which
`ci/generate_android_localization_catalog.py` builds from the iOS String Catalog plus
`ci/android_supplemental_localizations.json`. A literal key that the catalog does not carry falls
back to English at runtime — a silently untranslated string. This gate reads every literal key in
`android/app/src/main/**/*.kt` and fails when one is missing, so a new missing key fails the PR
instead of shipping untranslated. The committed baseline keeps the keys that predate the gate
(`#391` localises them); prune it with `--update-baseline`.
"""

from __future__ import annotations

import argparse
import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
DEFAULT_ROOT = ROOT
CATALOG_PATH = (
    Path("android/app/src/main/java/com/uzairansar/hermex/ui/localization/AndroidLocalizationCatalog.kt")
)
BASELINE_PATH = Path("ci/android_localized_string_keys_baseline.json")
SOURCE_DIR = Path("android/app/src/main/java")

# `localizedString("Key")`, `localizedStringFormat("Key %@", arg)` and
# `localizedPluralString("%lld things", count)` — the literal key is the first argument.
CALL = re.compile(r'\blocalized(?:String|StringFormat|PluralString)\(\s*"((?:[^"\\]|\\.)*)"')
CATALOG_ENTRY = re.compile(
    r'^\s*"((?:[^"\\]|\\.)*)"\s+to\s+R\.(?:string|plurals)\.l10n_[0-9a-f]+\s*,',
    re.MULTILINE,
)

_SIMPLE_ESCAPES = {'"': '"', "\\": "\\", "$": "$", "n": "\n", "t": "\t", "r": "\r"}


def unescape(key: str) -> str:
    """The Kotlin string literal's value: `\\"`, `\\\\`, `\\$` and `\\uXXXX` escapes resolved."""
    if "\\" not in key:
        return key
    out: list[str] = []
    index = 0
    while index < len(key):
        char = key[index]
        if char == "\\" and index + 1 < len(key):
            nxt = key[index + 1]
            if nxt == "u" and index + 5 < len(key) + 1:
                digits = key[index + 2:index + 6]
                if len(digits) == 4:
                    try:
                        out.append(chr(int(digits, 16)))
                        index += 6
                        continue
                    except ValueError:
                        pass
            if nxt in _SIMPLE_ESCAPES:
                out.append(_SIMPLE_ESCAPES[nxt])
                index += 2
                continue
            out.append(nxt)
            index += 2
            continue
        out.append(char)
        index += 1
    return "".join(out)


def catalog_keys(root: Path) -> set[str]:
    """The English keys the generated catalog resolves (strings and plurals)."""
    text = (root / CATALOG_PATH).read_text(encoding="utf-8")
    return {unescape(match.group(1)) for match in CATALOG_ENTRY.finditer(text) if match.groups()}


def literal_keys(source: str) -> list[tuple[int, str]]:
    """Every literal localizedString key in `source`, with its 1-based line."""
    keys: list[tuple[int, str]] = []
    for match in CALL.finditer(source):
        line = source.count("\n", 0, match.start()) + 1
        keys.append((line, unescape(match.group(1))))
    return keys


def scan(root: Path) -> tuple[dict[str, list[str]], int, int]:
    """Missing keys mapped to the files that name them, plus literal and file counts."""
    keys = catalog_keys(root)
    missing: dict[str, list[str]] = {}
    literal_count = 0
    file_count = 0
    for path in sorted((root / SOURCE_DIR).rglob("*.kt")):
        if "/localization/" in path.as_posix():
            continue
        file_count += 1
        for _, key in literal_keys(path.read_text(encoding="utf-8")):
            literal_count += 1
            if key not in keys:
                missing.setdefault(key, [])
                if path.name not in missing[key]:
                    missing[key].append(path.name)
    return missing, literal_count, file_count


def load_baseline(root: Path) -> set[str]:
    path = root / BASELINE_PATH
    if not path.exists():
        return set()
    return set(json.loads(path.read_text(encoding="utf-8")).get("missingByDesign", []))


def write_baseline(root: Path, keys: list[str]) -> int:
    path = root / BASELINE_PATH
    path.parent.mkdir(parents=True, exist_ok=True)
    payload = {
        "comment": (
            "literal localizedString keys that the catalog does not carry; #391 localises them. "
            "Prune with: python3 ci/check_localized_string_keys.py --update-baseline"
        ),
        "missingByDesign": sorted(set(keys)),
    }
    path.write_text(json.dumps(payload, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    return len(payload["missingByDesign"])


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", default=str(DEFAULT_ROOT), help="repository root")
    parser.add_argument("--update-baseline", action="store_true", help="write the missing keys as the baseline")
    args = parser.parse_args(argv)
    root = Path(args.root)

    missing, literal_count, file_count = scan(root)
    if args.update_baseline:
        total = write_baseline(root, list(missing))
        print(f"Wrote {total} baselined missing keys to {root / BASELINE_PATH}.")
        print(f"{total} missing of {literal_count} literal keys in {file_count} files.")
        return 0

    baseline = load_baseline(root)
    new = {key: files for key, files in missing.items() if key not in baseline}
    stale = len(baseline - set(missing))
    if new:
        print("localizedString keys missing from the Android string catalog:")
        for key in sorted(new):
            print(f'  "{key}" — {", ".join(new[key])}')
        print(
            "Fix: add the English key with its translations to ci/android_supplemental_localizations.json "
            "(Android-only copy) or to HermesMobile/Resources/Localizable.xcstrings, then run "
            "python3 ci/generate_android_localization_catalog.py."
        )
        print(f"{len(new)} new missing of {literal_count} literal keys in {file_count} files.")
        return 1

    if stale:
        print(f"Note: {stale} baseline entries are no longer missing; prune with --update-baseline.")
    print(
        f"All literal localizedString keys resolve or are baselined "
        f"({literal_count} literal keys, {len(missing)} baselined, {file_count} files)."
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
