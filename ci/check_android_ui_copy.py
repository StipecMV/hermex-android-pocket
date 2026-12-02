#!/usr/bin/env python3
"""Fail when Compose code adds user-visible copy that the string catalog lacks.

Android port of iOS ``952c7477``: the iOS gate reads the ``.stringsdata`` files the
compiler emits and fails when a ``Localizable`` key is missing from
``Localizable.xcstrings``.  The Android app resolves copy through the catalog that
``ci/generate_android_localization_catalog.py`` generates, so the gate inspects
Compose sources instead: every literal that reaches a Composable as display copy
must be a catalogue key (iOS string, alias, platform alias or supplemental entry).

``ci/migrate_android_compose_literals.py`` already rewrites catalog-backed
``Text("...")`` calls; what was missing is a gate for *new* copy, including copy
passed to composables that are not on the migrator's fixed call list.  Both tools
share ``ci/android_compose_strings.py`` for the literal scan, so they agree on
what counts as a literal (comments, escapes, ``$`` interpolation, raw strings).

Baseline
--------
The tree already contains copy that predates this gate (curated UI text such as
table headers, settings footnotes and picker subtitles).  ``ci/android_ui_copy_baseline.json``
lists those literals, so master and every in-flight PR stay green and only *new*
unregistered copy fails.  The baseline is keyed by English text, not by file, so
moving a composable does not churn it; deleting entries is what the follow-up
migration does.  Stale baseline entries are reported but never fail the gate, the
same way stale catalog keys never fail the iOS check.

Usage
-----
    python3 ci/check_android_ui_copy.py                  # gate (CI)
    python3 ci/check_android_ui_copy.py --update-baseline # accept current tree

Scope
-----
The gate reports literals that are a call's first argument or the value of a
copy-bearing named argument.  Copy assembled inside an expression
(``Text(if (x) "A" else "B")``, concatenation, ``buildString``) is not reported:
there is no single literal to match against a catalogue key, and the migrator it
shares a scanner with has the same boundary.
"""

from __future__ import annotations

import argparse
import json
import os
import re
import sys
from dataclasses import dataclass
from pathlib import Path
from typing import Iterable, Sequence

sys.path.insert(0, str(Path(__file__).resolve().parent))

from android_compose_strings import (  # noqa: E402
    StringArgument,
    first_argument_strings,
    named_argument_strings,
)
from migrate_android_compose_literals import (  # noqa: E402
    ALIASES,
    ALLOWED_UNLOCALIZED_LITERALS,
    CATALOG,
    NAMED_TEXT_ARGUMENTS,
    SUPPLEMENTAL,
)

ROOT = Path(__file__).resolve().parents[1]
ANDROID_MAIN = ROOT / "android" / "app" / "src" / "main" / "java"
BASELINE = ROOT / "ci" / "android_ui_copy_baseline.json"

#: Named arguments that carry text a user reads (or a screen reader announces).
#: ``label``/``name`` are deliberately absent: this tree also uses them for
#: animation labels, test tags and data-model keys.
COPY_ARGUMENTS = (
    "text",
    "title",
    "subtitle",
    "message",
    "description",
    "contentDescription",
    "placeholder",
    "hint",
    "summary",
    "confirmLabel",
    "cancelLabel",
    "emptyText",
    "errorText",
    "tooltip",
)

#: Callees whose string argument is a compiler hint, test tag, pattern or key,
#: never display copy.  Only consulted for first-positional literals.
NON_COPY_CALLEES = frozenset(
    {
        "Suppress",
        "SuppressLint",
        "Regex",
        "SerialName",
        "Serializable",
        "Query",
        "Endpoint",
        "BuiltInCommand",
        "IllegalStateException",
        "IllegalArgumentException",
        "UnsupportedOperationException",
        "IOException",
        "UnknownHostException",
        "require",
        "check",
        "error",
        "stringResource",
        "pluralStringResource",
        "localizedString",
        "rememberInfiniteTransition",
        "rememberSaveable",
        "remember",
        "key",
        "testTag",
        "listOf",
        "mapOf",
        "setOf",
        "arrayOf",
        "mutableStateOf",
        "mutableStateListOf",
        "derivedStateOf",
        "tween",
        "spring",
        "keyframes",
        "animateFloat",
        "animateDp",
        "animateColor",
        # Navigation arguments, database indices, URL/query parameters, date
        # patterns and clipboard labels: strings, but not copy a translator owns.
        "Index",
        "navArgument",
        "navigateSingleTop",
        "navigate",
        "appendQueryParameter",
        "getString",
        "ofPattern",
        "newPlainText",
        "startsWith",
        "endsWith",
        "contains",
    }
)

IDENTIFIER_LIKE = re.compile(r"[a-z][a-z0-9_.\-/]*")
CAMEL_CASE_TOKEN = re.compile(r"[A-Za-z][A-Za-z0-9_]*")
HEX_COLOR = re.compile(r"#[0-9A-Fa-f]{3,8}")


@dataclass(frozen=True)
class Finding:
    """One piece of unregistered UI copy."""

    path: str
    line: int
    value: str
    callee: str | None
    argument: str | None

    def describe(self) -> str:
        location = f"{self.path}:{self.line}"
        where = f"{self.argument}=" if self.argument else f"{self.callee}(...)"
        return f'  {location}  {where} "{self.value}"'


def is_user_visible_copy(value: str) -> bool:
    """True when a literal reads as copy rather than an identifier or pattern."""
    if value in ALLOWED_UNLOCALIZED_LITERALS:
        return False
    stripped = value.strip()
    if len(stripped) < 2:
        return False
    if not any(character.isalpha() for character in stripped):
        return False
    if IDENTIFIER_LIKE.fullmatch(stripped):
        return False
    # A single camelCase/PascalCase token with no space is a route, key or name
    # (``showArchived``, ``openSessionId``), never copy a translator owns.
    if (
        CAMEL_CASE_TOKEN.fullmatch(stripped)
        and re.search(r"[a-z]", stripped)
        and any(character.isupper() for character in stripped[1:])
    ):
        return False
    if stripped.startswith(("http://", "https://")):
        return False
    if HEX_COLOR.fullmatch(stripped):
        return False
    return True


def catalog_keys() -> set[str]:
    """Every English string the Android catalog can resolve."""
    keys = set(json.loads(CATALOG.read_text(encoding="utf-8")).get("strings", {}))
    alias_catalog = json.loads(ALIASES.read_text(encoding="utf-8"))
    keys.update(alias_catalog.get("aliases", {}))
    keys.update(alias_catalog.get("platform_aliases", {}))
    keys.update(json.loads(SUPPLEMENTAL.read_text(encoding="utf-8")))
    return keys


def compose_sources(root: Path) -> Iterable[Path]:
    """Kotlin files under ``root`` that declare Compose UI."""
    for path in sorted(root.rglob("*.kt")):
        if "localization" in path.parts:
            # Generated catalog plus the localizedString helper, not UI code.
            continue
        if "@Composable" not in path.read_text(encoding="utf-8"):
            continue
        yield path


def scan_source(source: str, name: str, keys: set[str]) -> list[Finding]:
    """Return unregistered UI copy in one Kotlin source string."""
    findings: list[Finding] = []
    seen: set[tuple[int, str]] = set()

    def record(literal: StringArgument) -> None:
        if literal.value in keys or not is_user_visible_copy(literal.value):
            return
        # A first-argument named literal (`Text(text = "Save")`) is reported by both
        # scans; keep one finding per line and string.
        if (literal.line, literal.value) in seen:
            return
        seen.add((literal.line, literal.value))
        findings.append(
            Finding(
                path=name,
                line=literal.line,
                value=literal.value,
                callee=literal.callee,
                argument=literal.argument,
            )
        )

    for literal in first_argument_strings(source, None, NAMED_TEXT_ARGUMENTS):
        if literal.callee in NON_COPY_CALLEES:
            continue
        record(literal)
    for literal in named_argument_strings(source, COPY_ARGUMENTS):
        record(literal)
    return findings


def resolve(path: Path, root: Path) -> str:
    try:
        return str(path.relative_to(root))
    except ValueError:
        return str(path)


def scan_tree(root: Path, keys: set[str]) -> tuple[list[Finding], int]:
    """Scan every Compose file under ``root``; returns findings and file count."""
    findings: list[Finding] = []
    files = 0
    for path in compose_sources(root):
        files += 1
        findings.extend(scan_source(path.read_text(encoding="utf-8"), resolve(path, root), keys))
    findings.sort(key=lambda finding: (finding.path, finding.line, finding.value))
    return findings, files


def load_baseline(path: Path) -> set[str]:
    if not path.exists():
        raise SystemExit(
            f"Localization copy baseline is missing: {path}\n"
            "Regenerate it with: python3 ci/check_android_ui_copy.py --update-baseline"
        )
    payload = json.loads(path.read_text(encoding="utf-8"))
    strings = payload.get("strings")
    if not isinstance(strings, list) or not all(isinstance(value, str) for value in strings):
        raise SystemExit(f"Baseline has no `strings` list: {path}")
    return set(strings)


def write_baseline(path: Path, values: Iterable[str]) -> int:
    strings = sorted(set(values))
    payload = {
        "comment": (
            "UI copy already in the tree when the gate landed; only new unregistered copy fails. "
            "Prune entries with: python3 ci/check_android_ui_copy.py --update-baseline"
        ),
        "strings": strings,
    }
    path.write_text(json.dumps(payload, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    return len(strings)


def new_findings(findings: Sequence[Finding], baseline: set[str]) -> list[Finding]:
    """Findings whose English text is not already baselined."""
    return [finding for finding in findings if finding.value not in baseline]


def baselined_keys(findings: Sequence[Finding], baseline: set[str]) -> set[str]:
    return {finding.value for finding in findings if finding.value in baseline}


def emit_annotations(findings: Sequence[Finding]) -> None:
    if os.environ.get("GITHUB_ACTIONS") != "true":
        return
    for finding in findings:
        message = (
            f'New UI copy "{finding.value}" is missing from the string catalog. '
            "Add it to HermesMobile/Resources/Localizable.xcstrings with translations, "
            "or use a non-localized form for debug-only copy."
        )
        escaped = message.replace("%", "%25").replace("\r", "%0D").replace("\n", "%0A")
        print(f"::error file={finding.path},line={finding.line}::{escaped}")


def summarize(total: int, baselined: int, new: int, files: int) -> str:
    plural = "" if new == 1 else "s"
    return (
        f"UI copy gate: {total} literals found, {baselined} baselined, "
        f"{new} new unregistered string{plural} in {files} Compose files."
    )


def main(argv: Sequence[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=(__doc__ or "").splitlines()[0])
    parser.add_argument(
        "--update-baseline",
        action="store_true",
        help="Rewrite the baseline from the current tree instead of failing.",
    )
    parser.add_argument("--root", type=Path, default=ANDROID_MAIN, help="Kotlin source root to scan.")
    parser.add_argument("--baseline", type=Path, default=BASELINE, help="Baseline JSON file.")
    args = parser.parse_args(argv)

    keys = catalog_keys()
    findings, files = scan_tree(args.root, keys)
    if args.update_baseline:
        total = write_baseline(args.baseline, (finding.value for finding in findings))
        print(f"Wrote {total} baselined UI copy literals to {resolve(args.baseline, ROOT)}.")
        print(summarize(len(findings), total, 0, files))
        return 0

    baseline = load_baseline(args.baseline)
    unregistered = new_findings(findings, baseline)
    stale = len(baseline - baselined_keys(findings, baseline))
    if unregistered:
        print("New UI copy that the string catalog cannot translate:")
        for finding in unregistered:
            print(finding.describe())
        print(
            "Fix: add the English string to HermesMobile/Resources/Localizable.xcstrings "
            "(and its translations), or use a non-localized form for debug-only copy. "
            "If the copy predates this gate, run: python3 ci/check_android_ui_copy.py --update-baseline"
        )
        emit_annotations(unregistered)
        print(summarize(len(findings), len(findings) - len(unregistered), len(unregistered), files))
        return 1

    if stale:
        print(f"Note: {stale} baseline entries are no longer used; prune with --update-baseline.")
    print(summarize(len(findings), len(findings), 0, files))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
