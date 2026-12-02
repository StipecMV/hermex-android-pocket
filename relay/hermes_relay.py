#!/usr/bin/env python3
"""A minimal, stdlib-only relay for the Android ``hermex-push`` contract.

The Android app already speaks this contract (``PushRelayDeviceApi`` /
``PushRelayClient`` and ``docs/porting/push-pairing-host-api.md``); what did not exist
was a service to speak it to. This module serves the three routes issue #111 needs:

    POST   /installs/{install_key}/devices
    DELETE /installs/{install_key}/devices/{device_token}
    POST   /installs/{install_key}/push

It is deliberately small and dependency-free: no framework, no third-party imports, one
JSON file. It is also deliberately not a production push service. There are no Firebase
credentials in the repository and none are needed to run this: the push provider is an
injectable sender, and the default sender writes each outbound message to a local outbox
file so a round trip can be observed without Google. Wiring a real FCM HTTP v1 sender is
the only code change real credentials would require.

Privacy shape (same as iOS, and the reason this file never imports a cipher):

  * the install key is a bearer capability, so only ``sha256(install_key)`` is stored,
    and no request path is ever logged;
  * ``POST /push`` accepts the sealed blob and the cleartext envelope fields only
    (``v``, ``event_id``, ``thread_id``, ``session_id``, ``source``, ``kind``,
    ``is_subagent``, ``sent_at``, ``collapse_id``, ``sealed``). Plaintext preview fields
    (``title``, ``subtitle``, ``body``, ``profile``, ``request_id``) are refused with a
    400 rather than silently ignored, and nothing from a push is persisted;
  * the seal key is never a parameter, an environment variable or a field: the relay
    cannot open a preview because it never has the key.

Run it::

    python3 relay/hermes_relay.py --port 8787 --state /tmp/hermes-relay.json

See ``relay/README.md`` for the observed curl round trip and
``docs/porting/push-relay-service.md`` for the contract table.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import re
import sys
import tempfile
import threading
import time
import uuid
from datetime import datetime, timezone
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from typing import Any, Mapping
import urllib.error
import urllib.request
from urllib.parse import unquote, urlsplit

__all__ = [
    "ANDROID_BUNDLE_ID",
    "DEVICE_LIMIT",
    "ENVELOPE_KEYS",
    "FileFcmSender",
    "HttpFcmSender",
    "FcmSender",
    "PLAINTEXT_KEYS",
    "PREFS_KEYS",
    "RelayError",
    "RelayStore",
    "build_server",
    "main",
    "transport_for",
]

#: The Gradle ``applicationId`` this repository ships (android/app/build.gradle.kts).
#: ``bundle_id`` values other than this one are APNs registrations.
ANDROID_BUNDLE_ID = "sk.stipecmv.hermex.pocket"

#: The two ``environment`` strings ``PushRelayEnvironment.wireValue`` actually sends.
ENVIRONMENTS = ("sandbox", "production")

#: ``PushPreferences.toJson()``, and nothing else.
PREFS_KEYS = ("replies", "mute_subagents", "previews", "presence_suppression")

#: Everything ``RelayPushPayload`` reads from the FCM ``data`` map, plus the envelope
#: fields the host plugin sends in cleartext (docs/porting/decisions.md, ADR-15).
ENVELOPE_KEYS = frozenset(
    {
        "v",
        "event_id",
        "thread_id",
        "session_id",
        "source",
        "kind",
        "is_subagent",
        "sent_at",
        "collapse_id",
        "sealed",
    }
)

#: Names that would carry preview plaintext. A push naming one is refused, not dropped:
#: a host that tries to send plaintext should learn that the relay will not take it.
PLAINTEXT_KEYS = frozenset(
    {"title", "subtitle", "body", "profile", "request_id", "bot_name", "text", "preview"}
)

#: The contract's 32-device ceiling, unless the deployment says otherwise.
DEVICE_LIMIT = 32

MAX_BODY_BYTES = 256 * 1024
MAX_TOKEN_LENGTH = 4096
MAX_SEALED_LENGTH = 128 * 1024
MAX_STRING_FIELD = 512

_INSTALL_KEY_RE = re.compile(r"^[0-9a-f]{64}$")
_BUNDLE_ID_RE = re.compile(r"^[A-Za-z0-9][A-Za-z0-9-]*(\.[A-Za-z0-9][A-Za-z0-9-]*)+$")
_SEALED_RE = re.compile(r"^[A-Za-z0-9+/=_-]+$")
_CONTROL_RE = re.compile(r"[\x00-\x1f\x7f]")

STATE_VERSION = 1


def _now() -> str:
    """UTC seconds precision, the only timestamp shape this file writes."""
    return datetime.now(timezone.utc).isoformat(timespec="seconds").replace("+00:00", "Z")


def install_hash(install_key: str) -> str:
    """The only form of an install key that is allowed to exist outside the request."""
    return hashlib.sha256(install_key.encode("utf-8")).hexdigest()


def transport_for(bundle_id: str) -> tuple[str, str] | None:
    """Map a registration's ``bundle_id`` to ``(platform, provenance)``.

    There is no default: a token whose registration names neither this app's Android id
    nor a syntactically valid iOS bundle id has no transport we could send to, and the
    caller turns ``None`` into a 400 instead of guessing ``fcm`` or ``apns``.
    """
    if not isinstance(bundle_id, str):
        return None
    if bundle_id == ANDROID_BUNDLE_ID:
        return ("android", "fcm")
    if _BUNDLE_ID_RE.match(bundle_id):
        return ("ios", "apns")
    return None


class RelayError(Exception):
    """A refusal with the status and machine-readable code the HTTP layer returns."""

    def __init__(self, status: int, code: str, detail: str = "") -> None:
        super().__init__(code)
        self.status = status
        self.code = code
        self.detail = detail


class RelayStore:
    """Install/device state in one JSON file, written atomically.

    Keys are always ``sha256(install_key)``; the key itself never reaches this class.
    """

    def __init__(self, path: str, device_limit: int = DEVICE_LIMIT) -> None:
        self.path = os.path.abspath(path)
        self.device_limit = int(device_limit)
        self._lock = threading.RLock()
        self._state = self._load()

    # -- persistence -----------------------------------------------------------

    def _load(self) -> dict[str, Any]:
        try:
            with open(self.path, "r", encoding="utf-8") as handle:
                loaded = json.load(handle)
        except FileNotFoundError:
            return {"version": STATE_VERSION, "installs": {}}
        except (OSError, ValueError) as error:
            raise RelayError(503, "storage_unavailable", str(error)) from error
        if not isinstance(loaded, dict) or not isinstance(loaded.get("installs"), dict):
            raise RelayError(503, "storage_unavailable", "state file has an unknown shape")
        loaded.setdefault("version", STATE_VERSION)
        return loaded

    def _flush_locked(self) -> None:
        directory = os.path.dirname(self.path) or "."
        os.makedirs(directory, exist_ok=True)
        text = json.dumps(self._state, indent=2, sort_keys=True) + "\n"
        descriptor, temporary = tempfile.mkstemp(
            dir=directory, prefix=".hermes-relay-", suffix=".tmp"
        )
        try:
            with os.fdopen(descriptor, "w", encoding="utf-8") as handle:
                handle.write(text)
                handle.flush()
                os.fsync(handle.fileno())
            os.replace(temporary, self.path)
        except BaseException:
            try:
                os.unlink(temporary)
            except OSError:
                pass
            raise
        try:  # make the rename durable too, where the platform allows it
            directory_fd = os.open(directory, os.O_RDONLY)
        except OSError:
            return
        try:
            os.fsync(directory_fd)
        except OSError:
            pass
        finally:
            os.close(directory_fd)

    def _write(self) -> None:
        try:
            self._flush_locked()
        except OSError as error:
            raise RelayError(503, "storage_unavailable", str(error)) from error

    # -- devices ---------------------------------------------------------------

    def upsert_device(
        self,
        install: str,
        *,
        token: str,
        bundle_id: str,
        environment: str,
        platform: str,
        provenance: str,
        prefs: Mapping[str, bool],
    ) -> tuple[dict[str, Any], bool]:
        """Insert or refresh ``(install, token)``. Returns ``(device, created)``.

        A refresh replaces the device's preferences and keeps ``registered_at``; it is
        the launch refresh as well as the first pairing, so it must not add a device.
        """
        with self._lock:
            installs = self._state["installs"]
            entry = installs.get(install)
            if entry is None:
                entry = {"created_at": _now(), "devices": {}}
                installs[install] = entry
            devices = entry.setdefault("devices", {})
            created = token not in devices
            if created and len(devices) >= self.device_limit:
                raise RelayError(
                    409,
                    "device_limit_reached",
                    "this install already holds %d devices" % self.device_limit,
                )
            previous = devices.get(token, {})
            device = {
                "token": token,
                "bundle_id": bundle_id,
                "environment": environment,
                "platform": platform,
                "provenance": provenance,
                "prefs": dict(prefs),
                "registered_at": previous.get("registered_at", _now()),
                "updated_at": _now(),
            }
            devices[token] = device
            self._write()
            return device, created

    def delete_device(self, install: str, token: str) -> bool:
        """Drop the device if it is there. Unknown install or token is not an error."""
        with self._lock:
            entry = self._state["installs"].get(install)
            if entry is None:
                return False
            devices = entry.get("devices", {})
            if token not in devices:
                return False
            del devices[token]
            self._write()
            return True

    def devices_for_install(self, install: str) -> list[dict[str, Any]]:
        with self._lock:
            entry = self._state["installs"].get(install)
            if entry is None:
                return []
            return [dict(device) for device in entry.get("devices", {}).values()]

    def has_install(self, install: str) -> bool:
        with self._lock:
            return install in self._state["installs"]

    def snapshot(self) -> dict[str, Any]:
        """A copy, for tests and operators; still contains no install key."""
        with self._lock:
            return json.loads(json.dumps(self._state))


class FcmSender:
    """The seam a real FCM HTTP v1 client plugs into.

    A message is the whole outbound unit: the install hash, the device token, the
    derived platform/provenance, and the ``data`` map the app will receive. No plaintext
    is ever part of it.
    """

    def send(self, message: Mapping[str, Any]) -> str:
        raise NotImplementedError


class FileFcmSender(FcmSender):
    """Local stand-in for FCM: appends each message to an outbox JSONL file.

    This is what makes the round trip observable without Firebase credentials. It is
    single-writer (a lock per instance) and returns a deterministic local message id;
    the file is test evidence, not a queue, and is safe to delete between runs.
    """

    def __init__(self, path: str) -> None:
        self.path = os.path.abspath(path)
        self._lock = threading.Lock()
        directory = os.path.dirname(self.path) or "."
        os.makedirs(directory, exist_ok=True)

    def send(self, message: Mapping[str, Any]) -> str:
        line = json.dumps(message, sort_keys=True, separators=(",", ":"))
        with self._lock:
            with open(self.path, "a", encoding="utf-8") as handle:
                handle.write(line + "\n")
                handle.flush()
                os.fsync(handle.fileno())
        return "local-" + hashlib.sha256(line.encode("utf-8")).hexdigest()[:24]


class HttpFcmSender(FcmSender):
    """Real FCM HTTP v1 delivery with a service-account key.

    The relay stays dependency-free by default; this sender is the one place that needs
    `google-auth`, imported lazily so a local run (and the test suite) never requires it.
    Credentials are read once, the OAuth token is cached until shortly before it expires,
    and only `data` plus the device token leave the process — the same privacy shape as the
    file sender, which is why the sealed preview is all FCM ever sees.
    """

    ENDPOINT = "https://fcm.googleapis.com/v1/projects/%s/messages:send"
    SCOPE = "https://www.googleapis.com/auth/firebase.messaging"

    def __init__(self, credentials_path: str, timeout: float = 15.0) -> None:
        try:
            from google.oauth2 import service_account  # type: ignore[import-not-found]
        except ImportError as error:  # pragma: no cover - depends on the host
            raise RuntimeError(
                "HttpFcmSender needs google-auth: python3 -m pip install google-auth"
            ) from error
        with open(credentials_path, encoding="utf-8") as handle:
            info = json.load(handle)
        project = info.get("project_id")
        if not project:
            raise RuntimeError("service-account file has no project_id")
        self.project = str(project)
        self._timeout = timeout
        self._lock = threading.Lock()
        self._credentials = service_account.Credentials.from_service_account_file(
            credentials_path, scopes=[self.SCOPE]
        )
        self._token: str | None = None
        self._expires_at = 0.0

    def _access_token(self) -> str:
        from google.auth.transport.requests import Request  # type: ignore[import-not-found]

        with self._lock:
            now = time.time()
            if self._token is None or now > self._expires_at - 60:
                self._credentials.refresh(Request())
                self._token = str(self._credentials.token)
                expiry = self._credentials.expiry
                self._expires_at = expiry.timestamp() if expiry else now + 3000
            return self._token

    def build_body(self, message: Mapping[str, Any]) -> dict[str, Any]:
        """The FCM request body for one stored device. Separated so a test can assert it."""
        data = {str(key): str(value) for key, value in dict(message.get("data") or {}).items()}
        return {
            "message": {
                "token": message["token"],
                "data": data,
                "android": {"priority": "HIGH"},
            }
        }

    def send(self, message: Mapping[str, Any]) -> str:
        platform = message.get("platform")
        if platform not in (None, "android"):
            # An APNs token belongs to the iOS relay; sending it here would fail opaquely.
            raise ValueError("HttpFcmSender only delivers android tokens")
        body = json.dumps(self.build_body(message)).encode("utf-8")
        request = urllib.request.Request(
            self.ENDPOINT % self.project,
            data=body,
            headers={
                "Authorization": "Bearer " + self._access_token(),
                "Content-Type": "application/json",
            },
            method="POST",
        )
        with urllib.request.urlopen(request, timeout=self._timeout) as response:
            payload = json.loads(response.read() or b"{}")
        return str(payload.get("name") or "fcm")


# -- request validation --------------------------------------------------------


def _malformed(detail: str) -> RelayError:
    return RelayError(400, "malformed_body", detail)


def _require_object(value: Any) -> dict[str, Any]:
    if not isinstance(value, dict):
        raise _malformed("the body must be a JSON object")
    return value


def _string_field(body: Mapping[str, Any], name: str, *, max_length: int) -> str:
    value = body.get(name)
    if not isinstance(value, str) or not value.strip():
        raise _malformed("'%s' must be a non-empty string" % name)
    if len(value) > max_length:
        raise _malformed("'%s' is too long" % name)
    return value


def parse_registration(body: Any) -> dict[str, Any]:
    """Validate the exact four-key body ``PushRelayDeviceApi.registrationBody`` sends."""
    body = _require_object(body)
    expected = {"device_token", "bundle_id", "environment", "prefs"}
    unknown = sorted(set(body) - expected)
    missing = sorted(expected - set(body))
    if unknown:
        # Field names only: values may be a token.
        raise _malformed("unknown field(s): %s" % ", ".join(unknown))
    if missing:
        raise _malformed("missing field(s): %s" % ", ".join(missing))

    token = _string_field(body, "device_token", max_length=MAX_TOKEN_LENGTH)
    if _CONTROL_RE.search(token):
        raise _malformed("'device_token' contains control characters")

    bundle_id = body.get("bundle_id")
    if not isinstance(bundle_id, str):
        raise _malformed("'bundle_id' must be a string")
    transport = transport_for(bundle_id)
    if transport is None:
        # No default transport: an unrecognised id could name neither FCM nor APNs.
        raise RelayError(
            400,
            "unprovenanced_token",
            "'bundle_id' does not name an Android or iOS app",
        )
    platform, provenance = transport

    environment = body.get("environment")
    if environment not in ENVIRONMENTS:
        raise _malformed("'environment' must be one of: %s" % ", ".join(ENVIRONMENTS))

    prefs_body = body.get("prefs")
    if not isinstance(prefs_body, dict):
        raise _malformed("'prefs' must be an object")
    unknown_prefs = sorted(set(prefs_body) - set(PREFS_KEYS))
    missing_prefs = sorted(set(PREFS_KEYS) - set(prefs_body))
    if unknown_prefs:
        raise _malformed("unknown prefs field(s): %s" % ", ".join(unknown_prefs))
    if missing_prefs:
        raise _malformed("missing prefs field(s): %s" % ", ".join(missing_prefs))
    prefs: dict[str, bool] = {}
    for key in PREFS_KEYS:
        value = prefs_body[key]
        if not isinstance(value, bool):
            raise _malformed("'prefs.%s' must be a boolean" % key)
        prefs[key] = value

    return {
        "token": token,
        "bundle_id": bundle_id,
        "environment": environment,
        "platform": platform,
        "provenance": provenance,
        "prefs": prefs,
    }


def parse_push(body: Any) -> dict[str, Any]:
    """Validate a host ingress body: sealed blob plus the cleartext envelope.

    Unknown keys are refused so a future field cannot silently reach a device, and
    plaintext names get their own error because accepting them would break the promise
    that the relay never carries preview text.
    """
    body = _require_object(body)
    names = set(body)
    plaintext = sorted(names & PLAINTEXT_KEYS)
    if plaintext:
        raise RelayError(
            400,
            "plaintext_not_accepted",
            "the relay forwards sealed previews only; refused: %s" % ", ".join(plaintext),
        )
    unknown = sorted(names - ENVELOPE_KEYS)
    if unknown:
        raise _malformed("unknown field(s): %s" % ", ".join(unknown))

    sealed = body.get("sealed")
    if not isinstance(sealed, str) or not sealed:
        raise _malformed("'sealed' must be a non-empty string")
    if len(sealed) > MAX_SEALED_LENGTH:
        raise _malformed("'sealed' is too long")
    if not _SEALED_RE.match(sealed):
        raise _malformed("'sealed' must be base64")

    payload: dict[str, Any] = {"sealed": sealed}
    for name in ("session_id", "source", "kind", "event_id", "thread_id", "collapse_id"):
        value = body.get(name)
        if value is None:
            continue
        if not isinstance(value, str) or not value.strip():
            raise _malformed("'%s' must be a non-empty string" % name)
        if len(value) > MAX_STRING_FIELD:
            raise _malformed("'%s' is too long" % name)
        payload[name] = value
    if "is_subagent" in body:
        if not isinstance(body["is_subagent"], bool):
            raise _malformed("'is_subagent' must be a boolean")
        payload["is_subagent"] = body["is_subagent"]
    if "v" in body:
        if not isinstance(body["v"], int) or isinstance(body["v"], bool):
            raise _malformed("'v' must be an integer")
        payload["v"] = body["v"]
    if "sent_at" in body:
        value = body["sent_at"]
        if isinstance(value, bool) or not isinstance(value, (int, float)):
            raise _malformed("'sent_at' must be a number")
        payload["sent_at"] = value
    return payload


# -- HTTP ----------------------------------------------------------------------


class RelayHandler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    server_version = "hermes-relay/0.1"
    sys_version = ""

    # Never log the path: it carries the install key, which is a bearer capability.
    def log_message(self, format: str, *args: Any) -> None:  # noqa: A002 - stdlib name
        return

    def log_request(self, code: int | str = "-", size: int | str = "-") -> None:
        sys.stderr.write("relay: %s -> %s\n" % (self.command or "-", code))

    # -- plumbing --------------------------------------------------------------

    @property
    def store(self) -> RelayStore:
        return self.server.relay_store  # type: ignore[attr-defined]

    @property
    def sender(self) -> FcmSender:
        return self.server.relay_sender  # type: ignore[attr-defined]

    def _send_json(self, status: int, payload: Mapping[str, Any]) -> None:
        body = json.dumps(payload, sort_keys=True).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        if self.command != "HEAD":
            self.wfile.write(body)

    def _read_json(self) -> Any:
        raw_length = self.headers.get("Content-Length")
        if raw_length is None:
            raise RelayError(411, "length_required", "Content-Length is required")
        try:
            length = int(raw_length)
        except ValueError as error:
            raise _malformed("Content-Length is not a number") from error
        if length < 0 or length > MAX_BODY_BYTES:
            raise RelayError(413, "body_too_large", "the body exceeds %d bytes" % MAX_BODY_BYTES)
        raw = self.rfile.read(length)
        try:
            text = raw.decode("utf-8")
        except UnicodeDecodeError as error:
            raise _malformed("the body is not UTF-8") from error
        try:
            return json.loads(text)
        except ValueError as error:
            raise _malformed("the body is not JSON") from error

    def _segments(self) -> list[str]:
        path = urlsplit(self.path).path
        return [unquote(segment) for segment in path.split("/") if segment]

    def _install_key(self, segments: list[str]) -> str:
        """The path's capability, validated and hashed before it reaches the store."""
        key = segments[1]
        if not _INSTALL_KEY_RE.match(key):
            raise RelayError(400, "invalid_install_key", "expected 64 lowercase hex characters")
        return install_hash(key)

    # -- routes ----------------------------------------------------------------

    def do_GET(self) -> None:  # noqa: N802 - stdlib name
        segments = self._segments()
        if segments == ["healthz"]:
            self._send_json(200, {"ok": True, "service": "hermes-relay", "version": STATE_VERSION})
            return
        self._send_json(404, {"error": "not_found"})

    def do_POST(self) -> None:  # noqa: N802 - stdlib name
        try:
            segments = self._segments()
            if len(segments) < 2 or segments[0] != "installs":
                return self._send_json(404, {"error": "not_found"})
            install = self._install_key(segments)
            if len(segments) == 3 and segments[2] == "devices":
                return self._register(install)
            if len(segments) == 3 and segments[2] == "push":
                return self._push(install)
            if len(segments) == 3 and segments[2] == "notify":
                return self._notify(install)
            return self._send_json(404, {"error": "not_found"})
        except RelayError as error:
            self._fail(error)
        except Exception as error:  # never leak a traceback (or a path) to a client
            sys.stderr.write("relay: internal error: %s\n" % type(error).__name__)
            self._send_json(503, {"error": "storage_unavailable"})

    def do_DELETE(self) -> None:  # noqa: N802 - stdlib name
        try:
            segments = self._segments()
            if len(segments) != 4 or segments[0] != "installs" or segments[2] != "devices":
                if len(segments) >= 3 and segments[0] == "installs" and segments[2] == "devices":
                    raise RelayError(400, "malformed_body", "a device token is required")
                return self._send_json(404, {"error": "not_found"})
            install = self._install_key(segments)
            token = segments[3]
            if not token.strip():
                raise RelayError(400, "malformed_body", "a device token is required")
            removed = self.store.delete_device(install, token)
            self._send_json(200, {"revoked": True, "removed": removed})
        except RelayError as error:
            self._fail(error)
        except Exception as error:
            sys.stderr.write("relay: internal error: %s\n" % type(error).__name__)
            self._send_json(503, {"error": "storage_unavailable"})

    def do_HEAD(self) -> None:  # noqa: N802 - stdlib name
        self.do_GET()

    def _register(self, install: str) -> None:
        device = parse_registration(self._read_json())
        stored, created = self.store.upsert_device(
            install,
            token=device["token"],
            bundle_id=device["bundle_id"],
            environment=device["environment"],
            platform=device["platform"],
            provenance=device["provenance"],
            prefs=device["prefs"],
        )
        self._send_json(
            200 if not created else 201,
            {
                "install_hash": install,
                "device": {
                    "token": stored["token"],
                    "bundle_id": stored["bundle_id"],
                    "environment": stored["environment"],
                    "platform": stored["platform"],
                    "provenance": stored["provenance"],
                },
                "created": created,
            },
        )

    def _notify(self, install: str) -> None:
        """The host plugin's path for the same event: `POST /installs/{key}/notify`.

        Its body is exactly what `/push` already accepts (both mirror the documented
        contract), so the two paths share one implementation instead of drifting apart.
        The plugin reads an optional `result` word back, which `/push` does not send.
        """
        self._push(install)

    def _push(self, install: str) -> None:
        payload = parse_push(self._read_json())
        devices = self.store.devices_for_install(install)
        if not devices:
            # The install hash is deterministic, so "no devices" is the only honest
            # answer: this relay has never seen a device for that key.
            raise RelayError(404, "unknown_install", "no device is registered for this install")

        message_ids: list[str] = []
        for device in devices:
            message = {
                "install_hash": install,
                "token": device["token"],
                "platform": device["platform"],
                "provenance": device["provenance"],
                "environment": device["environment"],
                "data": dict(payload, install_hash=install),
            }
            try:
                message_ids.append(self.sender.send(message))
            except Exception as error:
                sys.stderr.write("relay: push provider failed: %s\n" % type(error).__name__)
                raise RelayError(503, "push_unavailable", "the push provider is unavailable")
        self._send_json(
            202,
            {
                "install_hash": install,
                "accepted": len(devices),
                "message_ids": message_ids,
            },
        )

    def _fail(self, error: RelayError) -> None:
        payload: dict[str, Any] = {"error": error.code}
        if error.detail:
            payload["detail"] = error.detail
        self._send_json(error.status, payload)


def build_server(
    host: str,
    port: int,
    *,
    state_path: str,
    outbox_path: str | None = None,
    device_limit: int = DEVICE_LIMIT,
    sender: FcmSender | None = None,
) -> ThreadingHTTPServer:
    """A ready-to-serve server; the sender is a parameter so tests can observe it."""
    store = RelayStore(state_path, device_limit=device_limit)
    if sender is None:
        if outbox_path is None:
            raise ValueError("outbox_path or sender is required")
        sender = FileFcmSender(outbox_path)
    server = ThreadingHTTPServer((host, port), RelayHandler)
    server.daemon_threads = True
    server.relay_store = store  # type: ignore[attr-defined]
    server.relay_sender = sender  # type: ignore[attr-defined]
    return server


def _env_int(name: str, default: int) -> int:
    raw = os.environ.get(name)
    if raw is None or not raw.strip():
        return default
    try:
        return int(raw)
    except ValueError as error:
        raise SystemExit("%s must be a whole number" % name) from error


def parse_args(argv: list[str] | None = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="Minimal relay for the Android hermex-push contract (stdlib only).",
    )
    parser.add_argument(
        "--host",
        default=os.environ.get("HERMES_RELAY_HOST", "127.0.0.1"),
        help="bind address (env HERMES_RELAY_HOST; default 127.0.0.1)",
    )
    parser.add_argument(
        "--port",
        type=int,
        default=_env_int("HERMES_RELAY_PORT", 8787),
        help="bind port, 0 picks a free one (env HERMES_RELAY_PORT; default 8787)",
    )
    parser.add_argument(
        "--state",
        default=os.environ.get("HERMES_RELAY_STATE", "hermes-relay-state.json"),
        help="JSON state file (env HERMES_RELAY_STATE)",
    )
    parser.add_argument(
        "--outbox",
        default=os.environ.get("HERMES_RELAY_OUTBOX", "hermes-relay-outbox.jsonl"),
        help="where the local sender writes messages (env HERMES_RELAY_OUTBOX)",
    )
    parser.add_argument(
        "--fcm-credentials",
        default=os.environ.get("HERMES_RELAY_FCM_CREDENTIALS"),
        help=(
            "service-account JSON; when set the relay delivers through FCM HTTP v1 "
            "(env HERMES_RELAY_FCM_CREDENTIALS), otherwise it writes to the outbox"
        ),
    )
    parser.add_argument(
        "--device-limit",
        type=int,
        default=_env_int("HERMES_RELAY_DEVICE_LIMIT", DEVICE_LIMIT),
        help="devices per install before 409 (env HERMES_RELAY_DEVICE_LIMIT; default 32)",
    )
    return parser.parse_args(argv)


def main(argv: list[str] | None = None) -> int:
    args = parse_args(argv)
    if args.device_limit < 1:
        raise SystemExit("--device-limit must be at least 1")
    sender = None
    if args.fcm_credentials:
        try:
            sender = HttpFcmSender(args.fcm_credentials)
        except (OSError, RuntimeError, ValueError) as error:
            sys.stderr.write("relay: cannot use FCM credentials: %s\n" % error)
            return 1
    try:
        server = build_server(
            args.host,
            args.port,
            state_path=args.state,
            outbox_path=args.outbox,
            device_limit=args.device_limit,
            sender=sender,
        )
    except (OSError, RelayError) as error:
        sys.stderr.write("relay: cannot start: %s\n" % error)
        return 1
    host, port = server.server_address[:2]
    sys.stderr.write(
        "relay: listening on http://%s:%d (state=%s, outbox=%s, device_limit=%d)\n"
        % (host, port, os.path.abspath(args.state), os.path.abspath(args.outbox), args.device_limit)
    )
    sys.stderr.flush()
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        server.server_close()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
