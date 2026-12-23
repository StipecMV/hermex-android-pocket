#!/usr/bin/env python3
"""Tests for ci/preflight.py (run: python3 ci/preflight_test.py)."""

from __future__ import annotations

import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

import preflight  # noqa: E402


class StepsTests(unittest.TestCase):
    def test_checks_cover_the_pr_gates(self) -> None:
        names = [name for name, _, _ in preflight.steps(include_compile=False)]
        self.assertEqual(
            names,
            [
                "endpoint parity",
                "endpoint parity test",
                "localization catalog",
                "localization catalog test",
                "compose literal migration",
                "localizedString key check",
                "localizedString key check test",
                "UI copy gate",
                "UI copy gate test",
            ],
        )

    def test_compile_smoke_runs_in_android(self) -> None:
        name, command, cwd = preflight.steps(include_compile=True)[-1]
        self.assertIn("compile", name)
        self.assertEqual(cwd, "android")
        self.assertIn(":app:compileDebugKotlin", command)

    def test_skip_compile_leaves_the_compile_smoke_out(self) -> None:
        self.assertEqual(len(preflight.steps(include_compile=True)), len(preflight.steps(include_compile=False)) + 1)


class RunTests(unittest.TestCase):
    def test_runs_every_step_and_passes(self) -> None:
        calls: list[tuple[list[str], str]] = []

        def fake(command, cwd):
            calls.append((list(command), str(cwd)))
            return 0

        code = preflight.run([("a", ["x"], None), ("b", ["y"], "android")], Path("/tmp/repo"), fake)
        self.assertEqual(code, 0)
        self.assertEqual(calls, [(["x"], "/tmp/repo"), (["y"], "/tmp/repo/android")])

    def test_stops_at_the_first_failure(self) -> None:
        calls: list[list[str]] = []

        def fake(command, cwd):
            calls.append(list(command))
            return 0 if list(command) == ["ok"] else 7

        code = preflight.run(
            [("first", ["ok"], None), ("second", ["bad"], None), ("third", ["later"], None)],
            Path("/tmp/repo"),
            fake,
        )
        self.assertEqual(code, 7)
        self.assertEqual(calls, [["ok"], ["bad"]])


if __name__ == "__main__":
    unittest.main()
