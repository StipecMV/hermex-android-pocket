#!/usr/bin/env python3
"""Tests for ci/check_android_ui_copy.py (run: python3 ci/check_android_ui_copy_test.py).

Mirrors ci/select_testflight_build_number_test.rb: the test lives next to the
script it covers and needs nothing beyond the standard library.
"""

from __future__ import annotations

import io
import json
import sys
import tempfile
import unittest
from contextlib import redirect_stdout
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

import check_android_ui_copy as gate  # noqa: E402
from android_compose_strings import first_argument_strings, named_argument_strings  # noqa: E402

COMPOSE_HEADER = "@Composable\nfun Screen() {\n"


def compose(body: str) -> str:
    return COMPOSE_HEADER + body + "\n}\n"


class ScanSourceTests(unittest.TestCase):
    def test_registered_key_passes(self) -> None:
        findings = gate.scan_source(compose('    Text("Save")'), "Screen.kt", {"Save"})
        self.assertEqual(findings, [])

    def test_unregistered_literal_fails(self) -> None:
        findings = gate.scan_source(compose('    Text("Save changes")'), "Screen.kt", {"Save"})
        self.assertEqual(len(findings), 1)
        self.assertEqual(findings[0].value, "Save changes")
        self.assertEqual(findings[0].callee, "Text")
        self.assertEqual(findings[0].line, 3)

    def test_new_literal_in_a_modified_file_still_fails(self) -> None:
        """A baselined literal in a file must not whitelist the rest of that file."""
        source = compose('    Text("Save changes")\n    Text("Delete board")')
        baseline = {"Save changes"}
        findings = gate.scan_source(source, "Screen.kt", set())
        new = gate.new_findings(findings, baseline)
        self.assertEqual([finding.value for finding in new], ["Delete board"])

    def test_baseline_entry_passes(self) -> None:
        findings = gate.scan_source(compose('    Text("Save changes")'), "Screen.kt", set())
        self.assertEqual(gate.new_findings(findings, {"Save changes"}), [])
        self.assertEqual(gate.baselined_keys(findings, {"Save changes"}), {"Save changes"})

    def test_named_copy_argument_fails(self) -> None:
        source = compose('    MediaPickerSheet(subtitle = "Choose from documents")')
        findings = gate.scan_source(source, "Screen.kt", set())
        self.assertEqual([finding.value for finding in findings], ["Choose from documents"])
        self.assertEqual(findings[0].argument, "subtitle")

    def test_first_positional_copy_on_unknown_composable_fails(self) -> None:
        """New composables are not on the migrator's call list; the gate still covers them."""
        source = compose('    SettingsFootnote("Include the latest response text.")')
        findings = gate.scan_source(source, "Screen.kt", set())
        self.assertEqual([finding.value for finding in findings], ["Include the latest response text."])

    def test_commented_literal_is_ignored(self) -> None:
        source = compose('    // Text("Save changes")\n    /* Text("Delete board") */\n    Text(label)')
        self.assertEqual(gate.scan_source(source, "Screen.kt", set()), [])

    def test_interpolated_literal_is_ignored(self) -> None:
        source = compose('    Text("Hello $name")')
        self.assertEqual(gate.scan_source(source, "Screen.kt", set()), [])

    def test_non_copy_arguments_are_ignored(self) -> None:
        source = compose(
            '    val transition = rememberInfiniteTransition(label = "assistant-typing")\n'
            '    navArgument("showArchived") {}\n'
            '    Index("serverId")'
        )
        self.assertEqual(gate.scan_source(source, "Screen.kt", set()), [])

    def test_symbols_and_urls_are_ignored(self) -> None:
        source = compose('    Text("×")\n    Text("https://example.test")\n    Text("#FFD700")')
        self.assertEqual(gate.scan_source(source, "Screen.kt", set()), [])

    def test_short_but_real_copy_fails(self) -> None:
        source = compose('    Text("OK")')
        self.assertEqual([finding.value for finding in gate.scan_source(source, "Screen.kt", set())], ["OK"])

    def test_allowed_symbols_are_ignored(self) -> None:
        allowed = sorted(gate.ALLOWED_UNLOCALIZED_LITERALS)[0]
        source = compose(f'    Text("{allowed}")')
        self.assertEqual(gate.scan_source(source, "Screen.kt", set()), [])


class ScannerTests(unittest.TestCase):
    def test_named_argument_in_any_position_is_found(self) -> None:
        source = "MediaPicker(modifier = Modifier, subtitle = \"Take a new photo\")"
        values = [literal.value for literal in named_argument_strings(source, gate.COPY_ARGUMENTS)]
        self.assertEqual(values, ["Take a new photo"])

    def test_first_argument_named_text_is_found(self) -> None:
        source = 'Text(text = "Save changes", modifier = Modifier)'
        values = [literal.value for literal in first_argument_strings(source, ("Text",), ("text",))]
        self.assertEqual(values, ["Save changes"])

    def test_named_text_argument_is_reported_once(self) -> None:
        source = compose('    Text(text = "Save changes")')
        self.assertEqual(len(gate.scan_source(source, "Screen.kt", set())), 1)


class CatalogTests(unittest.TestCase):
    def test_catalog_keys_include_ios_alias_and_supplemental_entries(self) -> None:
        keys = gate.catalog_keys()
        aliases = json.loads(gate.ALIASES.read_text(encoding="utf-8"))
        supplemental = json.loads(gate.SUPPLEMENTAL.read_text(encoding="utf-8"))
        self.assertTrue(set(aliases["aliases"]) <= keys)
        self.assertTrue(set(aliases["platform_aliases"]) <= keys)
        self.assertTrue(set(supplemental) <= keys)
        self.assertGreater(len(keys), 1000)


class CommandLineTests(unittest.TestCase):
    def setUp(self) -> None:
        self.temporary = tempfile.TemporaryDirectory()
        self.addCleanup(self.temporary.cleanup)
        self.root = Path(self.temporary.name) / "src"
        self.root.mkdir()
        self.baseline = Path(self.temporary.name) / "baseline.json"

    def write_source(self, name: str, body: str) -> None:
        (self.root / name).write_text(compose(body), encoding="utf-8")

    def run_gate(self, *extra: str) -> tuple[int, str]:
        output = io.StringIO()
        with redirect_stdout(output):
            code = gate.main(["--root", str(self.root), "--baseline", str(self.baseline), *extra])
        return code, output.getvalue()

    def test_gate_passes_once_the_baseline_covers_the_tree(self) -> None:
        self.write_source("Screen.kt", '    Text("Save changes")')
        code, output = self.run_gate("--update-baseline")
        self.assertEqual(code, 0)
        self.assertEqual(json.loads(self.baseline.read_text(encoding="utf-8"))["strings"], ["Save changes"])
        code, output = self.run_gate()
        self.assertEqual(code, 0)
        self.assertIn("0 new unregistered", output)

    def test_gate_fails_on_new_copy_and_names_the_line(self) -> None:
        self.write_source("Screen.kt", '    Text("Save changes")')
        self.run_gate("--update-baseline")
        self.write_source("Screen.kt", '    Text("Save changes")\n    Text("Delete board")')
        code, output = self.run_gate()
        self.assertEqual(code, 1)
        self.assertIn("Screen.kt:4", output)
        self.assertIn("Delete board", output)
        self.assertIn("1 new unregistered string", output)

    def test_gate_prints_a_one_line_summary(self) -> None:
        self.write_source("Screen.kt", '    Text("Save changes")')
        self.run_gate("--update-baseline")
        _, output = self.run_gate()
        summary = [line for line in output.splitlines() if line.startswith("UI copy gate:")]
        self.assertEqual(len(summary), 1)
        self.assertRegex(
            summary[0],
            r"^UI copy gate: \d+ literals found, \d+ baselined, 0 new unregistered strings in 1 Compose files\.$",
        )

    def test_non_compose_files_are_not_scanned(self) -> None:
        (self.root / "Model.kt").write_text('val label = "Save changes"\n', encoding="utf-8")
        code, output = self.run_gate("--update-baseline")
        self.assertEqual(code, 0)
        self.assertIn("0 literals found", output)
        self.assertEqual(json.loads(self.baseline.read_text(encoding="utf-8"))["strings"], [])

    def test_stale_baseline_entries_do_not_fail(self) -> None:
        self.write_source("Screen.kt", '    Text("Save")')
        self.baseline.write_text(json.dumps({"strings": ["Old copy", "Save"]}), encoding="utf-8")
        code, output = self.run_gate()
        self.assertEqual(code, 0)
        self.assertIn("no longer used", output)

    def test_missing_baseline_is_a_clear_error(self) -> None:
        self.write_source("Screen.kt", '    Text("Save changes")')
        with self.assertRaises(SystemExit) as raised:
            self.run_gate()
        self.assertIn("baseline is missing", str(raised.exception))

    def test_github_actions_annotations(self) -> None:
        self.write_source("Screen.kt", '    Text("Delete board")')
        self.baseline.write_text(json.dumps({"strings": []}), encoding="utf-8")
        import os

        os.environ["GITHUB_ACTIONS"] = "true"
        self.addCleanup(os.environ.pop, "GITHUB_ACTIONS", None)
        code, output = self.run_gate()
        self.assertEqual(code, 1)
        self.assertIn("::error file=Screen.kt,line=3::", output)


if __name__ == "__main__":
    unittest.main(verbosity=2)
