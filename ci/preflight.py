#!/usr/bin/env python3
"""The pre-push gate (#407): the fast checks a PR runs, runnable locally before pushing.

Runs, in order: endpoint parity and its test, localization catalog parity, the compose literal
migration check, the localizedString key check and its test, the UI copy gate and its test, then a
compile smoke (`:app:compileDebugKotlin`) unless `--skip-compile` is given. Exits 0 when everything
passes, non-zero at the first failure with the failing step named. It is not the full suite: the
unit tests, lint and the APK build stay in Android CI.

Usage: python3 ci/preflight.py [--skip-compile] [--root PATH]
"""

from __future__ import annotations

import argparse
import subprocess
import sys
from pathlib import Path
from typing import Callable, Sequence

ROOT = Path(__file__).resolve().parents[1]

# (name, command, working directory relative to the repo root; None for the root).
Step = tuple[str, list[str], str | None]


def steps(include_compile: bool = True) -> list[Step]:
    checks: list[Step] = [
        ("endpoint parity", [sys.executable, "ci/endpoint_parity.py"], None),
        ("endpoint parity test", [sys.executable, "ci/endpoint_parity_test.py"], None),
        ("localization catalog", [sys.executable, "ci/generate_android_localization_catalog.py", "--check"], None),
        ("localization catalog test", [sys.executable, "ci/generate_android_localization_catalog_test.py"], None),
        ("compose literal migration", [sys.executable, "ci/migrate_android_compose_literals.py", "--check"], None),
        ("localizedString key check", [sys.executable, "ci/check_localized_string_keys.py"], None),
        ("localizedString key check test", [sys.executable, "ci/check_localized_string_keys_test.py"], None),
        ("UI copy gate", [sys.executable, "ci/check_android_ui_copy.py"], None),
        ("UI copy gate test", [sys.executable, "ci/check_android_ui_copy_test.py"], None),
    ]
    if include_compile:
        checks.append(("compile smoke (:app:compileDebugKotlin)", ["./gradlew", ":app:compileDebugKotlin"], "android"))
    return checks


def runner(command: Sequence[str], cwd: Path) -> int:
    """Runs one step with its output streaming to the terminal; its exit code."""
    return subprocess.run(list(command), cwd=str(cwd)).returncode


def run(
    checks: Sequence[Step],
    root: Path,
    run_step: Callable[[Sequence[str], Path], int] = runner,
) -> int:
    """Runs every step in order; stops at the first non-zero code and returns it."""
    for index, (name, command, directory) in enumerate(checks, start=1):
        cwd = root / directory if directory else root
        print(f"\n==> [{index}/{len(checks)}] {name}", flush=True)
        code = run_step(command, cwd)
        if code != 0:
            print(f"\nPreflight failed at step {index}/{len(checks)}: {name} (exit {code}).", flush=True)
            return code if code > 0 else 1
    print(f"\nPreflight passed: {len(checks)} steps.", flush=True)
    return 0


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--skip-compile", action="store_true", help="skip the gradle compile smoke")
    parser.add_argument("--root", default=str(ROOT), help="repository root")
    args = parser.parse_args(argv)
    return run(steps(include_compile=not args.skip_compile), Path(args.root))


if __name__ == "__main__":
    raise SystemExit(main())
