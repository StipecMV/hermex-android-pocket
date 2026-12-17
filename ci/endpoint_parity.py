#!/usr/bin/env python3
"""Verify native iOS and Android endpoint path sets stay aligned.

The reference is the vendored ``HermesMobile/`` tree: the endpoint catalogue in
``Networking/Endpoints.swift`` plus the paths ``Networking/Hermes/HermesREST.swift``
composes at request-build time. The Android side is ``Endpoint.kt``. A
difference the baseline does not name fails the gate in both directions, so
neither client can gain or lose a path silently.
``ci/endpoint_parity_baseline.json`` names the known debt the v2.2.0 reference
refresh created — an iOS path Android has not ported, or an Android path iOS has
dropped — so the refresh could land without app-code changes. Every baseline
entry is removed by the work that closes it; an entry that is no longer a
difference is reported as stale and can be pruned.

Route builders
--------------
``Endpoints.swift`` is a catalogue: it lists the paths its cases return, and the
gate reads those literals. iOS 2.2.0 also builds some paths dynamically, from a
constant mount plus a route argument, e.g. ``HermesREST.screenRoute(base, "status")``
composes ``/api/plugins/hermex-screen/status``. Reading only the catalogue
understates the iOS reference by every such path, so the gate expands the route
builders it knows about from their call sites.

Every path-composing helper in ``HermesREST.swift`` is listed in
``ROUTE_BUILDERS`` with its disposition; the gate fails when it finds one that is
not listed, so a new helper cannot silently widen the blind spot again. The
IPv4 literal in ``android/`` is not read here: only ``Endpoint.kt`` paths count.

WebSocket upgrades (``*Upgrade`` functions) are excluded: those build ``ws``/
``wss`` URLs, and neither client's HTTP endpoint set carries them.
"""

from __future__ import annotations

import json
import re
import sys
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
BASELINE = ROOT / "ci" / "endpoint_parity_baseline.json"

IOS_CATALOGUE = Path("HermesMobile") / "Networking" / "Endpoints.swift"
IOS_ROUTES = Path("HermesMobile") / "Networking" / "Hermes" / "HermesREST.swift"
IOS_SCREEN_PLUGIN = Path("HermesMobile") / "Features" / "Screen" / "ScreenSession.swift"
ANDROID_ENDPOINTS = (
    Path("android")
    / "app"
    / "src"
    / "main"
    / "java"
    / "com"
    / "uzairansar"
    / "hermex"
    / "core"
    / "network"
    / "Endpoint.kt"
)

#: Route-building helpers in ``HermesREST.swift``, by name, and what the gate
#: does with each. ``expand`` composes a path the endpoint catalogue does not
#: list; ``skip:<why>`` is a helper whose output is deliberately outside the
#: catalogue comparison. A helper missing from this map fails the gate.
ROUTE_BUILDERS: dict[str, str] = {
    "screenRoute": "expand",
    "pluginGit": (
        "skip: builds /api/plugins/hermex-push/git/<route>, a second mount for the "
        "operations both catalogues already list at /api/git/<route>; Android has no "
        "hermex-push git surface, so expanding it would report the catalogue as missing "
        "a family neither client enumerates"
    ),
    "analytics": (
        "skip: builds /api/analytics/<route>, which neither catalogue lists and Android "
        "has no counterpart for; recording it is porting work (#231 follow-up), not a "
        "gate read"
    ),
}

WS_UPGRADE = re.compile(r'parts\.scheme\s*=\s*[^\n]*"(?:ws|wss)"')

#: Helper-built routes whose call sites iOS v2.5.0 added without adding them to
#: Endpoints.swift: `cronJob(base, id, "cancel")` and `kanban(base, [...])` compose
#: the paths directly from their helper mounts. Reading every `cronJob` action would
#: report legacy `/api/cron/jobs/<id>/pause|resume|trigger` calls Android sends under
#: `/api/crons/...`, so only the cancel action is read; `kanban` calls are read whole
#: because their segments are literal (a non-literal id/runID becomes `{param}`).
CRON_JOB_ACTIONS_READ = {"cancel"}
KANBAN_HELPER_MOUNT = "/api/kanban"

#: Inline literals a `send(...)` branch builds straight off `base`, e.g.
#: ``base.appendingPathComponent("api/chat/image-upload")`` (HermesREST.swift
#: `.uploadImage`, #1644/#404). They are not in the catalogue, not a route
#: helper, and not the chained form below, so they are named here; each is read
#: only when the literal is still in HermesREST.swift. Keeping the list explicit
#: leaves the other inline literals unread rather than widening the gate.
INLINE_REST_LITERALS: dict[str, str] = {
    "api/chat/image-upload": "HermesREST.swift `.uploadImage`, a canonical send's photos (#1644/#404)",
    "api/git/review/create-pr": "HermesREST.swift `.gitCreatePullRequest`, creating a PR from the Git menu (#1873)",
}


def normalize_dynamic_path(path: str) -> str:
    path = re.sub(r"\\\([^)]*\)", "{param}", path)
    return re.sub(r"\$\{[^}]*\}|\$[A-Za-z_][A-Za-z0-9_]*", "{param}", path)


def read(root: Path, relative: Path) -> str:
    return (root / relative).read_text(encoding="utf-8")


def _balanced_body(text: str, brace: int) -> str:
    """The substring after `brace`, up to its matching `}`, ignoring strings/comments."""
    depth = 0
    index = brace
    in_string = False
    while index < len(text):
        char = text[index]
        if in_string:
            if char == "\\":
                index += 2
                continue
            if char == '"':
                in_string = False
            index += 1
            continue
        if text.startswith("//", index):
            newline = text.find("\n", index)
            index = newline if newline >= 0 else len(text)
            continue
        if text.startswith("/*", index):
            close = text.find("*/", index + 2)
            index = close + 2 if close >= 0 else len(text)
            continue
        if char == '"':
            in_string = True
        elif char == "{":
            depth += 1
        elif char == "}":
            depth -= 1
            if depth == 0:
                return text[brace + 1 : index]
        index += 1
    return text[brace + 1 :]


def swift_functions(text: str) -> list[tuple[str, str, str, int]]:
    """(name, parameters, body, body_offset) for every `func` in ``text``."""
    functions: list[tuple[str, str, str, int]] = []
    for match in re.finditer(r"\bfunc\s+(\w+)\s*\(", text):
        cursor = match.end()
        depth = 1
        while cursor < len(text) and depth:
            char = text[cursor]
            depth += char == "("
            depth -= char == ")"
            cursor += 1
        parameters = text[match.end() : cursor - 1]
        brace = text.find("{", cursor)
        if brace < 0:
            continue
        functions.append((match.group(1), parameters, _balanced_body(text, brace), brace + 1))
    return functions


def split_parameters(parameters: str) -> list[str]:
    parts: list[str] = []
    depth = 0
    current = ""
    for char in parameters:
        if char in "([<":
            depth += 1
        elif char in ")]>":
            depth -= 1
        if char == "," and depth == 0:
            parts.append(current.strip())
            current = ""
            continue
        current += char
    if current.strip():
        parts.append(current.strip())
    return parts


def plugin_constants_from(text: str) -> dict[str, str]:
    """`enum X { static let name = "..." }` values, for interpolated mounts."""
    constants: dict[str, str] = {}
    for enum in re.finditer(r"enum\s+(\w+)\s*\{(.*?)\n\}", text, re.S):
        name = re.search(r'static let name = "([^"]+)"', enum.group(2))
        if name:
            constants[enum.group(1)] = name.group(1)
    return constants


def plugin_constants(root: Path = ROOT) -> dict[str, str]:
    return plugin_constants_from(read(root, IOS_SCREEN_PLUGIN))


def resolve_interpolations(template: str, constants: dict[str, str]) -> tuple[str, list[str]]:
    """Substitute `\\(Type.name)` in a path template; return (path, unresolved)."""
    unresolved: list[str] = []

    def substitute(match: re.Match[str]) -> str:
        expression = match.group(1).strip()
        constant = re.fullmatch(r"(\w+)\.name", expression)
        if constant and constant.group(1) in constants:
            return constants[constant.group(1)]
        unresolved.append(expression)
        return "{param}"

    return re.sub(r"\\\(([^)]*)\)", substitute, template), unresolved


def builder_prefix(body: str, path_parameter: str) -> str | None:
    """The literal prefix a builder puts before ``path_parameter``, or None."""
    inline = re.search(
        r'appendingPathComponent\(\s*"([^"]*)\\\(' + re.escape(path_parameter) + r'\)"\s*\)',
        body,
    )
    if inline:
        return inline.group(1)
    chained = re.search(
        r'appendingPathComponent\(\s*"([^"]+)"\s*\)\s*\.\s*appendingPathComponent\(\s*'
        + re.escape(path_parameter)
        + r"\s*\)",
        body,
    )
    if chained:
        return chained.group(1).rstrip("/") + "/"
    return None


def discover_route_builders(
    text: str, constants: dict[str, str]
) -> tuple[dict[str, tuple[str, str]], list[str]]:
    """Map of builder name -> (path parameter, prefix), plus problems found."""
    builders: dict[str, tuple[str, str]] = {}
    problems: list[str] = []
    for name, parameters, body, _ in swift_functions(text):
        parts = split_parameters(parameters)
        if len(parts) < 2 or "URL" not in parts[0]:
            continue
        second = parts[1].split("=")[0].strip()
        path_parameter = re.fullmatch(r"_?\s*(\w+)\s*:\s*String", second)
        if not path_parameter:
            continue
        prefix = builder_prefix(body, path_parameter.group(1))
        if prefix is None:
            # Not a route-fragment builder: the argument is a complete path, an id,
            # or a socket ticket (``url``, ``cronJob``, ``gitWrite``, ``*Upgrade``).
            continue
        resolved, unresolved = resolve_interpolations(prefix, constants)
        if unresolved:
            problems.append(
                f"the path prefix `{prefix}` in `{name}(...)` interpolates "
                f"{', '.join(sorted(set(unresolved)))}, which the gate cannot resolve"
            )
            continue
        if name not in ROUTE_BUILDERS:
            problems.append(
                f"`{name}(...)` builds paths the gate does not know; add it to "
                "ROUTE_BUILDERS in ci/endpoint_parity.py with how it is read"
            )
            continue
        if ROUTE_BUILDERS[name] == "expand":
            builders[name] = (path_parameter.group(1), resolved)
    return builders, problems


def enclosing_function(text: str, position: int) -> str:
    functions = swift_functions(text)
    best = ""
    best_offset = -1
    for _, _, body, offset in functions:
        if offset <= position < offset + len(body) and offset > best_offset:
            best, best_offset = body, offset
    return best


def expanded_route_paths(text: str, builders: dict[str, tuple[str, str]]) -> tuple[set[str], list[str]]:
    paths: set[str] = set()
    problems: list[str] = []
    for name, (parameter, prefix) in builders.items():
        call = re.compile(r"(?:Self\.)?" + re.escape(name) + r"\(\s*base\s*,\s*([^,)]*)")
        for match in call.finditer(text):
            argument = match.group(1).strip()
            if not re.fullmatch(r'"(/[^"]*|[^"]*)"', argument):
                problems.append(
                    f"`{name}(base, {argument})` passes no string literal for `{parameter}`; "
                    "the gate cannot read the route it builds"
                )
                continue
            if WS_UPGRADE.search(enclosing_function(text, match.start())):
                continue
            paths.add(normalize_dynamic_path("/" + prefix + argument.strip('"')))
    return paths, problems


def helper_built_paths(routes: str) -> set[str]:
    """Routes composed by the `cronJob` and `kanban` helpers in `HermesREST.swift`."""
    paths: set[str] = set()
    for match in re.finditer(
        r'(?:Self\.)?cronJob\(\s*base\s*,\s*[^,]+,\s*"([^"]+)"', routes
    ):
        if match.group(1) in CRON_JOB_ACTIONS_READ:
            paths.add(f"/api/cron/jobs/{{param}}/{match.group(1)}")
    for match in re.finditer(r'(?:Self\.)?kanban\(\s*base\s*,\s*\[([^\]]*)\]', routes):
        parts: list[str] = []
        for raw in match.group(1).split(","):
            part = raw.strip()
            if not part:
                continue
            if part.startswith('"') and part.endswith('"'):
                parts.append(part[1:-1])
            else:
                parts.append("{param}")
        if parts:
            paths.add(KANBAN_HELPER_MOUNT + "/" + "/".join(parts))
    return paths


def ios_paths(root: Path = ROOT) -> tuple[set[str], list[str]]:
    catalogue = read(root, IOS_CATALOGUE)
    routes = read(root, IOS_ROUTES)
    constants = plugin_constants(root)
    builders, problems = discover_route_builders(routes, constants)
    expanded, call_problems = expanded_route_paths(routes, builders)
    paths = {normalize_dynamic_path(path) for path in re.findall(r'return\s+"(/[^"]+)"', catalogue)}
    # Dynamic REST literals built inside HermesREST.send(...) via
    # ``Self.pathQuery(base, "<route>", ...)`` never appear in Endpoints.swift.
    # e.g. gitShipInfo -> "api/git/review/ship-info" (HermesREST.swift:708).
    # Reading only the catalogue understates the iOS set by every such path.
    dynamic = {
        normalize_dynamic_path("/" + route)
        for route in re.findall(r'Self\.pathQuery\(\s*base\s*,\s*"([^"]+)"', routes)
    }
    # Inline chained mounts inside send(...) branches, e.g.
    # deleteProfile -> base.appendingPathComponent("api/profiles")
    #     .appendingPathComponent(name)  (HermesREST.swift deleteProfile case).
    # Neither catalogue nor builder expansion reads these, and the Android
    # DELETE /api/profiles/{name} endpoint (S4) needs the iOS reference side
    # to see the path or parity fails in both directions.
    builder_ranges = [
        (offset, offset + len(body))
        for name, _, body, offset in swift_functions(routes)
        if name in ROUTE_BUILDERS
    ]
    chained = {
        normalize_dynamic_path("/" + match.group(1).rstrip("/") + "/{param}")
        for match in re.finditer(
            r'appendingPathComponent\(\s*"([^"]+)"\s*\)\s*\.\s*appendingPathComponent\(\s*[A-Za-z_]\w*\s*\)',
            routes,
        )
        if not any(start <= match.start() < end for start, end in builder_ranges)
    }
    inline = {
        normalize_dynamic_path("/" + literal)
        for literal in INLINE_REST_LITERALS
        if f'appendingPathComponent("{literal}")' in routes
    }
    return paths | expanded | dynamic | chained | inline | helper_built_paths(routes), problems + call_problems


def paths_from_ios(root: Path = ROOT) -> set[str]:
    return ios_paths(root)[0]


def paths_from_android(root: Path = ROOT) -> set[str]:
    text = read(root, ANDROID_ENDPOINTS)
    return {normalize_dynamic_path(path) for path in re.findall(r'Endpoint\(\s*"(/[^"]+)"', text)}


def load_baseline(path: Path = BASELINE) -> tuple[set[str], set[str]]:
    if not path.exists():
        return set(), set()
    payload = json.loads(path.read_text(encoding="utf-8"))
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


def main(root: Path = ROOT, baseline: Path | None = None) -> int:
    ios, problems = ios_paths(root)
    android = paths_from_android(root)
    android_only, ios_pending = load_baseline(baseline if baseline is not None else root / "ci" / "endpoint_parity_baseline.json")

    ok = True
    for problem in problems:
        ok = False
        print(f"Endpoint reference set is incomplete: {problem}")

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
        # A stale entry names a path both clients send: keeping it in the
        # subtraction would fault the client that no longer differs.
        android_only -= set(stale)
        ios_pending -= set(stale)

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