#!/usr/bin/env python3
"""Verify native iOS and Android endpoint path sets stay aligned.

The reference is the vendored ``HermesMobile/Networking/Endpoints.swift``; the
Android side is ``Endpoint.kt``. A difference the baseline does not name fails
the gate in both directions, so neither client can gain or lose a path
silently. ``ci/endpoint_parity_baseline.json`` names the known debt the v2.2.0
reference refresh created — an iOS path Android has not ported, or an Android
path iOS has dropped — so the refresh could land without app-code changes.
Every baseline entry is removed by the work that closes it; an entry that is no
longer a difference is reported as stale and can be pruned.
"""

from __future__ import annotations

import json
import re
import sys
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
BASELINE = ROOT / "ci" / "endpoint_parity_baseline.json"


def normalize_dynamic_path(path: str) -> str:
    path = re.sub(r"\\\([^)]*\)", "{param}", path)
    return re.sub(r"\$\{[^}]*\}|\$[A-Za-z_][A-Za-z0-9_]*", "{param}", path)


def paths_from_ios() -> set[str]:
    text = (ROOT / "HermesMobile" / "Networking" / "Endpoints.swift").read_text(encoding="utf-8")
    return {normalize_dynamic_path(path) for path in re.findall(r'return\s+"(/[^"]+)"', text)}


def paths_from_android() -> set[str]:
    text = (ROOT / "android" / "app" / "src" / "main" / "java" / "com" / "uzairansar" / "hermex" / "core" / "network" / "Endpoint.kt").read_text(encoding="utf-8")
    return {normalize_dynamic_path(path) for path in re.findall(r'Endpoint\(\s*"(/[^"]+)"', text)}


def load_baseline() -> tuple[set[str], set[str]]:
    if not BASELINE.exists():
        return set(), set()
    payload = json.loads(BASELINE.read_text(encoding="utf-8"))
    return set(payload.get("android_only", {})), set(payload.get("ios_pending_port", {}))


def report_delta(left_name: str, left: set[str], right_name: str, right: set[str]) -> bool:
    ok = True
    missing = sorted(left - right)
    extra = sorted(right - left)
    if missing:
        ok = False
        print(f"{right_name} is missing paths from {left_name}:")
        for path in missing:
            print(f"  - {path}")
    if extra:
        ok = False
        print(f"{right_name} has paths not present in {left_name}:")
        for path in extra:
            print(f"  - {path}")
    return ok


def main() -> int:
    ios = paths_from_ios()
    android = paths_from_android()
    android_only, ios_pending = load_baseline()

    ok = True
    unknown = sorted((android_only - android) | (ios_pending - ios))
    if unknown:
        ok = False
        print("The endpoint baseline names paths its own client does not send:")
        for path in unknown:
            print(f"  - {path}")
    stale = sorted((android_only & ios) | (ios_pending & android))
    if stale:
        print("Note: baseline paths are no longer a difference; prune them:")
        for path in stale:
            print(f"  - {path}")

    ok &= report_delta("iOS", ios - ios_pending, "Android", android - android_only)
    ok &= report_delta("Android", android - android_only, "iOS", ios - ios_pending)

    for path in sorted(android_only):
        print(f"Accepted Android-only path: {path}")
    for path in sorted(ios_pending):
        print(f"Accepted iOS path pending port: {path}")

    if ok:
        print(
            f"Endpoint parity OK: {len(ios)} iOS paths, {len(android)} Android paths "
            f"({len(android_only)} android-only, {len(ios_pending)} iOS pending port)."
        )
        return 0
    return 1


if __name__ == "__main__":
    sys.exit(main())
