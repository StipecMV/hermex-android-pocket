#!/usr/bin/env python3
"""Tests for ci/endpoint_parity.py (run: python3 ci/endpoint_parity_test.py).

Mirrors ci/check_android_ui_copy_test.py: the test lives next to the script it
covers and needs nothing beyond the standard library. The negative cases are the
gate's contract — a path one client drops must fail it, and a route builder the
gate cannot read must fail it too, rather than shrink the reference set.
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

import endpoint_parity as gate  # noqa: E402


SCREEN_PLUGIN = '''enum HermexScreenPlugin {
    static let name = "hermex-screen"
}
'''

ROUTES = '''struct HermesREST {
    static func request(base: URL) -> URLRequest {
        switch self {
        case .status: return Self.get(Self.screenRoute(base, "status"))
        case .observe: return try Self.send("POST", Self.screenRoute(base, "observe"), [:])
        case .pluginGitFetch: return try Self.pluginGit(base, "fetch", repository: repository, [:])
        }
    }

    static func screenUpgrade(base: URL, ticket: String) throws -> URLRequest {
        var parts = URLComponents(url: screenRoute(base, "stream"), resolvingAgainstBaseURL: false)!
        parts.scheme = base.scheme == "https" ? "wss" : "ws"
        return URLRequest(url: parts.url!)
    }

    private static func screenRoute(_ base: URL, _ path: String) -> URL {
        base.appendingPathComponent("api/plugins/\\(HermexScreenPlugin.name)/\\(path)")
    }

    private static func pluginGit(_ base: URL, _ route: String, repository: String,
                                  _ fields: [String: BotJSON]) throws -> URLRequest {
        return try send("POST", base.appendingPathComponent("api/plugins/hermex-push/git").appendingPathComponent(route), fields)
    }

    private static func get(_ url: URL) -> URLRequest { URLRequest(url: url) }
}
'''

CATALOGUE = '''enum Endpoint {
    var path: String {
        switch self {
        case .health: return "/health"
        case .sessions: return "/api/sessions"
        }
    }
}
'''

ANDROID = '''sealed class Endpoint(val value: String) {
    data object Health : Endpoint("/health")
    data object Sessions : Endpoint("/api/sessions")
    data object ScreenStatus : Endpoint("/api/plugins/hermex-screen/status")
    data object ScreenObserve : Endpoint("/api/plugins/hermex-screen/observe")
}
'''


def make_tree(root: Path, *, catalogue: str = CATALOGUE, routes: str = ROUTES,
              android: str = ANDROID, baseline: dict | None = None) -> Path:
    (root / "HermesMobile" / "Networking" / "Hermes").mkdir(parents=True, exist_ok=True)
    (root / "HermesMobile" / "Features" / "Screen").mkdir(parents=True, exist_ok=True)
    android_dir = root / gate.ANDROID_ENDPOINTS.parent
    android_dir.mkdir(parents=True, exist_ok=True)
    (root / "ci").mkdir(parents=True, exist_ok=True)
    (root / gate.IOS_CATALOGUE).write_text(catalogue, encoding="utf-8")
    (root / gate.IOS_ROUTES).write_text(routes, encoding="utf-8")
    (root / gate.IOS_SCREEN_PLUGIN).write_text(SCREEN_PLUGIN, encoding="utf-8")
    (root / gate.ANDROID_ENDPOINTS).write_text(android, encoding="utf-8")
    (root / "ci" / "endpoint_parity_baseline.json").write_text(
        json.dumps(baseline or {"android_only": {}, "ios_pending_port": {}}), encoding="utf-8"
    )
    return root


def run(root: Path) -> tuple[int, str]:
    buffer = io.StringIO()
    with redirect_stdout(buffer):
        code = gate.main(root)
    return code, buffer.getvalue()


class RouteBuilderTests(unittest.TestCase):
    def test_screen_route_calls_become_paths(self) -> None:
        builders, problems = gate.discover_route_builders(
            ROUTES, gate.plugin_constants_from(SCREEN_PLUGIN)
        )
        self.assertEqual(problems, [])
        paths, problems = gate.expanded_route_paths(ROUTES, builders)
        self.assertEqual(problems, [])
        self.assertIn("/api/plugins/hermex-screen/status", paths)
        self.assertIn("/api/plugins/hermex-screen/observe", paths)

    def test_websocket_upgrade_call_is_excluded(self) -> None:
        builders, _ = gate.discover_route_builders(
            ROUTES, gate.plugin_constants_from(SCREEN_PLUGIN)
        )
        paths, _ = gate.expanded_route_paths(ROUTES, builders)
        self.assertNotIn("/api/plugins/hermex-screen/stream", paths)

    def test_builder_outside_the_registry_is_reported(self) -> None:
        text = ROUTES.replace("screenRoute", "mysteryRoute")
        builders, problems = gate.discover_route_builders(
            text, gate.plugin_constants_from(SCREEN_PLUGIN)
        )
        self.assertEqual(builders, {})
        self.assertEqual(len(problems), 1)
        self.assertIn("ROUTE_BUILDERS", problems[0])

    def test_unresolved_interpolation_is_reported(self) -> None:
        text = ROUTES.replace("HermexScreenPlugin.name", "SomePlugin.name")
        builders, problems = gate.discover_route_builders(
            text, gate.plugin_constants_from(SCREEN_PLUGIN)
        )
        self.assertEqual(builders, {})
        self.assertTrue(any("SomePlugin.name" in problem for problem in problems))

    def test_non_literal_call_argument_is_reported(self) -> None:
        builders, _ = gate.discover_route_builders(
            ROUTES, gate.plugin_constants_from(SCREEN_PLUGIN)
        )
        text = ROUTES.replace('Self.screenRoute(base, "observe")', "Self.screenRoute(base, route)")
        paths, problems = gate.expanded_route_paths(text, builders)
        self.assertNotIn("/api/plugins/hermex-screen/{param}", paths)
        self.assertEqual(len(problems), 1)
        self.assertIn("no string literal", problems[0])

    def test_skipped_builder_adds_no_path(self) -> None:
        builders, _ = gate.discover_route_builders(
            ROUTES, gate.plugin_constants_from(SCREEN_PLUGIN)
        )
        self.assertNotIn("pluginGit", builders)


class GateTests(unittest.TestCase):
    def test_parity_passes_when_paths_match(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            code, output = run(make_tree(Path(directory)))
        self.assertEqual(code, 0, output)
        self.assertIn("4 iOS paths, 4 Android paths", output)

    def test_removed_android_endpoint_fails(self) -> None:
        """The #231 acceptance negative check: a dropped Android path must fail."""
        android = ANDROID.replace(
            '    data object ScreenObserve : Endpoint("/api/plugins/hermex-screen/observe")\n', ""
        )
        with tempfile.TemporaryDirectory() as directory:
            code, output = run(make_tree(Path(directory), android=android))
        self.assertEqual(code, 1, output)
        self.assertIn("Android is missing paths from iOS", output)
        self.assertIn("  - /api/plugins/hermex-screen/observe", output)

    def test_baseline_entry_that_stopped_differing_is_only_a_note(self) -> None:
        baseline = {"android_only": {}, "ios_pending_port": {}}
        with tempfile.TemporaryDirectory() as directory:
            code, output = run(make_tree(Path(directory), baseline=baseline))
        self.assertEqual(code, 0, output)
        self.assertNotIn("prune them", output)

    def test_stale_baseline_entry_does_not_fail(self) -> None:
        baseline = {"android_only": {"/api/plugins/hermex-screen/status": "ported already"}}
        with tempfile.TemporaryDirectory() as directory:
            code, output = run(make_tree(Path(directory), baseline=baseline))
        self.assertEqual(code, 0, output)
        self.assertIn("prune them", output)

    def test_baseline_path_its_client_does_not_send_fails(self) -> None:
        baseline = {"android_only": {"/api/nowhere": "typo"}}
        with tempfile.TemporaryDirectory() as directory:
            code, output = run(make_tree(Path(directory), baseline=baseline))
        self.assertEqual(code, 1, output)
        self.assertIn("its own client does not send", output)


class ReferenceTreeTests(unittest.TestCase):
    def test_screen_routes_are_in_the_real_reference_set(self) -> None:
        paths = gate.paths_from_ios(gate.ROOT)
        for route in ("capabilities", "status", "observe", "lease/acquire", "lease/release"):
            self.assertIn(f"/api/plugins/hermex-screen/{route}", paths)
        self.assertNotIn("/api/plugins/hermex-screen/stream", paths)

    def test_real_tree_matches_its_baseline(self) -> None:
        with redirect_stdout(io.StringIO()):
            self.assertEqual(gate.main(gate.ROOT), 0)


if __name__ == "__main__":
    unittest.main()
