#!/usr/bin/env python3
"""Wrap direct Compose Text literals that exist in the iOS localization catalog.

The literal scanning itself lives in ``ci/android_compose_strings.py`` so this
migrator and ``ci/check_android_ui_copy.py`` share one definition of a literal.
"""

from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

from android_compose_strings import (  # noqa: E402
    decode_kotlin_string,
    first_argument_strings,
    string_end,
)

ROOT = Path(__file__).resolve().parents[1]
UI_ROOT = ROOT / "android" / "app" / "src" / "main" / "java" / "com" / "uzairansar" / "hermex" / "ui"
CATALOG = ROOT / "HermesMobile" / "Resources" / "Localizable.xcstrings"
ALIASES = ROOT / "ci" / "android_localization_aliases.json"
SUPPLEMENTAL = ROOT / "ci" / "android_supplemental_localizations.json"
IMPORT = "import com.uzairansar.hermex.ui.localization.localizedString"
LOCALIZABLE_CALLS = (
    "Text",
    "HermexPillButton",
    "HermexSelectorPill",
    "HermexIconButton",
    "SelectorRow",
    "OnboardingActionButton",
    "OnboardingTextField",
    "OnboardingStatusBanner",
    "AttachmentPreviewUnavailable",
    "ComposerInlineIconButton",
    "TranscriptStatusPill",
    "PanelHeaderIconAction",
    "SettingsAccessoryRow",
    "SettingsPickerRow",
    "SettingsPickerSummaryRow",
    "SettingsToggleRow",
    "SettingsInfoRow",
    "SettingsActionRow",
    "DetailLine",
    "SwipeAction",
    "SessionStateBadge",
    "PanelEmptyCard",
    "PanelSectionLabel",
    "PanelSubsection",
    "AnalyticsMetricRow",
    "ActivityPanelRow",
    "ToolDetailSection",
    "MessageActionSheetRow",
)
NAMED_TEXT_ARGUMENTS = ("text", "label", "title", "message", "description", "contentDescription")
ALLOWED_UNLOCALIZED_LITERALS = {
    "!", "#FFD700", "+", "-", "100.64.0.1:8787", ">", "CF-Access-Client-Id: ...",
    "IMG", "REMOTE\nHTTP blocked", "REMOTE\nTap to load", "X", "doc", "●", "✎", "✓", "✦",
}

# Re-exported for callers and tests that used the pre-split module layout.
__all__ = [
    "ALLOWED_UNLOCALIZED_LITERALS",
    "LOCALIZABLE_CALLS",
    "NAMED_TEXT_ARGUMENTS",
    "decode_kotlin_string",
    "string_end",
    "text_literal_edits",
    "unknown_ui_copy_literals",
]


def text_literal_edits(source: str, catalog_keys: set[str]) -> list[tuple[int, int, str]]:
    """Return ``(start, end, replacement)`` edits for catalog-backed Compose literals."""
    edits: list[tuple[int, int, str]] = []
    for literal in first_argument_strings(source, LOCALIZABLE_CALLS, NAMED_TEXT_ARGUMENTS):
        if literal.value not in catalog_keys:
            continue
        edits.append((literal.start, literal.end, f'localizedString("{literal.value}")'))
    return edits


def add_import(source: str) -> str:
    if IMPORT in source:
        return source
    lines = source.splitlines(keepends=True)
    import_indices = [index for index, line in enumerate(lines) if line.startswith("import ")]
    insert_at = import_indices[-1] + 1 if import_indices else 1
    lines.insert(insert_at, IMPORT + "\n")
    return "".join(lines)


def unknown_ui_copy_literals(source: str, catalog_keys: set[str]) -> set[str]:
    """Return first-argument UI copy literals of localizable calls that have no key."""
    missing: set[str] = set()
    for literal in first_argument_strings(source, LOCALIZABLE_CALLS, NAMED_TEXT_ARGUMENTS):
        if literal.value in catalog_keys or literal.value in ALLOWED_UNLOCALIZED_LITERALS:
            continue
        missing.add(literal.value)
    return missing


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--check", action="store_true", help="Fail if localizable Compose literals remain.")
    args = parser.parse_args()
    catalog = json.loads(CATALOG.read_text(encoding="utf-8"))
    catalog_keys = set(catalog.get("strings", {}))
    alias_catalog = json.loads(ALIASES.read_text(encoding="utf-8"))
    catalog_keys.update(alias_catalog.get("aliases", {}))
    catalog_keys.update(alias_catalog.get("platform_aliases", {}))
    catalog_keys.update(json.loads(SUPPLEMENTAL.read_text(encoding="utf-8")))
    changed_files = 0
    changed_literals = 0
    stale_files: list[Path] = []
    unknown_literals: dict[Path, set[str]] = {}
    for path in sorted(UI_ROOT.rglob("*.kt")):
        if "localization" in path.parts:
            continue
        source = path.read_text(encoding="utf-8")
        if args.check:
            missing = unknown_ui_copy_literals(source, catalog_keys)
            if missing:
                unknown_literals[path] = missing
        edits = text_literal_edits(source, catalog_keys)
        if not edits:
            continue
        if args.check:
            stale_files.append(path)
            changed_literals += len(edits)
            continue
        for start, end, replacement in reversed(edits):
            source = source[:start] + replacement + source[end:]
        source = add_import(source)
        path.write_text(source, encoding="utf-8")
        changed_files += 1
        changed_literals += len(edits)
    if args.check and stale_files:
        relative = ", ".join(str(path.relative_to(ROOT)) for path in stale_files)
        raise SystemExit(f"Found {changed_literals} unmigrated localizable Compose literals in: {relative}")
    if args.check and unknown_literals:
        details = "; ".join(
            f"{path.relative_to(ROOT)}: {sorted(values)}" for path, values in unknown_literals.items()
        )
        raise SystemExit(f"Found unregistered Android UI copy: {details}")
    if args.check:
        print("Verified that all catalog-backed Compose literals are localized.")
    else:
        print(f"Localized {changed_literals} direct Text literals across {changed_files} Kotlin files.")


if __name__ == "__main__":
    main()
