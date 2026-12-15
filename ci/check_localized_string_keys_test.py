#!/usr/bin/env python3
"""Tests for ci/check_localized_string_keys.py (run: python3 ci/check_localized_string_keys_test.py)."""

from __future__ import annotations

import io
import json
import sys
import tempfile
import unittest
from contextlib import redirect_stdout
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

import check_localized_string_keys as gate  # noqa: E402

CATALOG = """package com.uzairansar.hermex.ui.localization

internal object AndroidLocalizationCatalog {
    private val stringsByEnglishText: Map<String, Int> = mapOf(
        "Save" to R.string.l10n_0123456789abcdef,
        "%lld chats" to R.plurals.l10n_fedcba9876543210,
        "Say \\"hi\\"" to R.string.l10n_aaaaaaaaaaaaaaaa,
        "Update available \\u00b7 %lld behind" to R.string.l10n_bbbbbbbbbbbbbbbb,
    )
}
"""
SOURCE_DIR = Path("android/app/src/main/java/com/uzairansar/hermex/ui/chat")


def make_root(sources: dict[str, str], baseline: list[str] | None = None) -> Path:
    root = Path(tempfile.mkdtemp())
    (root / gate.CATALOG_PATH).parent.mkdir(parents=True)
    (root / gate.CATALOG_PATH).write_text(CATALOG, encoding="utf-8")
    (root / SOURCE_DIR).mkdir(parents=True)
    for name, text in sources.items():
        (root / SOURCE_DIR / name).write_text(text, encoding="utf-8")
    if baseline is not None:
        (root / gate.BASELINE_PATH).parent.mkdir(parents=True, exist_ok=True)
        (root / gate.BASELINE_PATH).write_text(
            json.dumps({"missingByDesign": baseline}, ensure_ascii=False),
            encoding="utf-8",
        )
    return root


class CatalogKeysTests(unittest.TestCase):
    def test_reads_string_plural_and_escaped_keys(self) -> None:
        root = make_root({})
        self.assertEqual(
            gate.catalog_keys(root),
            {"Save", "%lld chats", 'Say "hi"', "Update available \u00b7 %lld behind"},
        )


class LiteralKeysTests(unittest.TestCase):
    def test_finds_all_three_calls_with_lines(self) -> None:
        source = (
            'val a = localizedString("Save")\n'
            'val b = localizedStringFormat("Greeting %@", name)\n'
            'val c = localizedPluralString("%lld chats", count)\n'
        )
        self.assertEqual(
            gate.literal_keys(source),
            [(1, "Save"), (2, "Greeting %@"), (3, "%lld chats")],
        )

    def test_ignores_expression_keys(self) -> None:
        self.assertEqual(gate.literal_keys("val a = localizedString(title)\n"), [])

    def test_unescapes_quotes_dollars_and_unicode(self) -> None:
        source = (
            'localizedString("Say \\"hi\\"") '
            'localizedString("Page %1\\$lld of %2\\$lld") '
            'localizedString("Update available \\u00b7 %lld behind")'
        )
        self.assertEqual(
            [key for _, key in gate.literal_keys(source)],
            ['Say "hi"', "Page %1$lld of %2$lld", "Update available \u00b7 %lld behind"],
        )


class ScanTests(unittest.TestCase):
    def test_reports_missing_keys_by_file(self) -> None:
        root = make_root(
            {
                "Screen.kt": 'val a = localizedString("Save")\nval b = localizedString("Save changes")\n',
                "Other.kt": 'val c = localizedString("Save changes")\n',
            },
        )
        missing, literal_count, file_count = gate.scan(root)
        self.assertEqual(missing, {"Save changes": ["Other.kt", "Screen.kt"]})
        self.assertEqual(literal_count, 3)
        self.assertEqual(file_count, 2)

    def test_resolved_keys_pass(self) -> None:
        root = make_root({"Screen.kt": 'val a = localizedString("Save")\nval b = localizedPluralString("%lld chats", 2)\n'})
        missing, literal_count, _ = gate.scan(root)
        self.assertEqual(missing, {})
        self.assertEqual(literal_count, 2)


class MainTests(unittest.TestCase):
    def test_exit_zero_when_every_key_resolves(self) -> None:
        root = make_root({"Screen.kt": 'val a = localizedString("Save")\n'})
        out = io.StringIO()
        with redirect_stdout(out):
            code = gate.main(["--root", str(root)])
        self.assertEqual(code, 0)
        self.assertIn("resolve or are baselined", out.getvalue())

    def test_exit_one_when_a_key_is_missing(self) -> None:
        root = make_root({"Screen.kt": 'val a = localizedString("Save changes")\n'})
        out = io.StringIO()
        with redirect_stdout(out):
            code = gate.main(["--root", str(root)])
        self.assertEqual(code, 1)
        self.assertIn("Save changes", out.getvalue())

    def test_baselined_key_passes_and_a_new_one_fails(self) -> None:
        root = make_root({"Screen.kt": 'val a = localizedString("Save changes")\n'}, baseline=["Save changes"])
        out = io.StringIO()
        with redirect_stdout(out):
            self.assertEqual(gate.main(["--root", str(root)]), 0)
        self.assertIn("1 baselined", out.getvalue())

        (root / SOURCE_DIR / "Screen.kt").write_text(
            'val a = localizedString("Save changes")\nval b = localizedString("Delete board")\n',
            encoding="utf-8",
        )
        out = io.StringIO()
        with redirect_stdout(out):
            self.assertEqual(gate.main(["--root", str(root)]), 1)
        self.assertIn("Delete board", out.getvalue())

    def test_update_baseline_writes_the_missing_keys(self) -> None:
        root = make_root({"Screen.kt": 'val a = localizedString("Save changes")\n'})
        out = io.StringIO()
        with redirect_stdout(out):
            self.assertEqual(gate.main(["--root", str(root), "--update-baseline"]), 0)
        self.assertEqual(gate.load_baseline(root), {"Save changes"})


if __name__ == "__main__":
    unittest.main()
