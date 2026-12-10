#!/usr/bin/env python3
"""A minimal, stdlib-only relay for the Android ``hermex-push`` contract.

The Android app already speaks this contract (``PushRelayDeviceApi`` /
``PushRelayClient`` and ``docs/porting/push-pairing-host-api.md``); what did not exist
was a service to speak it to. This module serves the three routes issue #111 needs:

    POST   /installs/{install_key}/devices
    DELETE /installs/{install_key}/devices/{device_token}
    POST   /installs/{install_key}/push
    POST   /installs/{install_key}/notify   (the path the hermex-push plugin posts to)

It is deliberately small and dependency-free: no framework, no third-party imports, one
JSON file. There are no Firebase credentials in the repository and none are needed to run
this: the push provider is an injectable sender, and unless a service-account file is
named the default sender writes each outbound message to a local outbox file so a round
trip can be observed without Google. Naming ``--fcm-service-account`` (or
``HERMEX_RELAY_FCM_SA``) switches to :class:`FcmHttpSender`, which signs a JWT with the
key using only the standard library and posts FCM HTTP v1 messages.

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
import base64
import hashlib
import json
import os
import re
import sys
import tempfile
import threading
import time
import urllib.error
import urllib.request
import uuid
from datetime import datetime, timezone
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from typing import Any, Mapping
from urllib.parse import unquote, urlencode, urlsplit

__all__ = [
    "ANDROID_BUNDLE_ID",
    "DEVICE_LIMIT",
    "ENVELOPE_KEYS",
    "FcmAuthenticationError",
    "FcmHttpSender",
    "FileFcmSender",
    "HttpFcmSender",
    "FcmSender",
    "FcmUnregistered",
    "PLAINTEXT_KEYS",
    "PREFS_KEYS",
    "PushProviderError",
    "RelayError",
    "RelayStore",
    "RsaSha256Signer",
    "ServiceAccountTokenProvider",
    "build_server",
    "main",
    "parse_rsa_private_key",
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

#: The Live-Activity progress event ``hermex-push`` posts to the same ``/notify`` route
#: (``hermes_push.payload.progress_event``, 0.7.x). It carries no ``sealed`` blob and no
#: ``collapse_id``: the relay builds no activity because Android has none, so it only
#: recognises the shape and answers ``no_activity``.
PROGRESS_KEYS = frozenset(
    {
        "v",
        "kind",
        "event_id",
        "thread_id",
        "session_id",
        "source",
        "is_subagent",
        "sent_at",
        "status",
        "tool",
        "tool_calls",
        "started_at",
    }
)

#: ``hermes_push.payload.PROGRESS_STATUSES``.
PROGRESS_STATUSES = frozenset({"running", "waiting", "done", "failed"})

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

    There is no default: a token whose registration names anything other than this
    app's Android id has no transport we could send to, and the caller turns ``None``
    into a 400 instead of guessing ``fcm`` or ``apns``. While the relay has no APNs
    sender configured, no iOS bundle id is accepted: accepting one would store a
    token the FCM-only sender can only retire on the first push. If an ``ApnsSender``
    is ever added, gate ``("ios", "apns")`` on it being configured, not on the bundle
    id alone.
    """
    if not isinstance(bundle_id, str):
        return None
    if bundle_id == ANDROID_BUNDLE_ID:
        return ("android", "fcm")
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

    def retire_device(self, install: str, token: str, *, reason: str = "unregistered") -> bool:
        """Drop a token the provider has declared dead, leaving a token-free tombstone.

        The tombstone is a reason and a timestamp only; :meth:`devices_for_install` never
        returns the token again, so pushes stop.
        """
        with self._lock:
            entry = self._state["installs"].get(install)
            if entry is None:
                return False
            devices = entry.get("devices", {})
            if token not in devices:
                return False
            del devices[token]
            entry.setdefault("retired", []).append(
                {"reason": reason, "retired_at": _now()}
            )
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


# -- FCM HTTP v1 ---------------------------------------------------------------

#: The only scope this relay ever asks for.
FCM_SCOPE = "https://www.googleapis.com/auth/firebase.messaging"

FCM_TOKEN_URI = "https://oauth2.googleapis.com/token"
FCM_SEND_URL = "https://fcm.googleapis.com/v1/projects/%s/messages:send"

#: Mint a new access token this long before Google expires it.
TOKEN_REFRESH_SKEW_SECONDS = 60.0
TOKEN_LIFETIME_SECONDS = 3600

#: Statuses worth retrying, and how many attempts a single message may take.
FCM_RETRY_STATUSES = frozenset({429, 500, 502, 503, 504})
FCM_MAX_ATTEMPTS = 3
FCM_BACKOFF_SECONDS = 0.5

#: The only keys the sender will put in an FCM ``data`` map: the envelope
#: ``parse_push`` validates plus the install hash the handler adds.
FCM_DATA_KEYS = frozenset(ENVELOPE_KEYS | {"install_hash"})


class PushProviderError(RuntimeError):
    """A provider refusal. The message carries a status or code, never a payload."""


class FcmUnregistered(PushProviderError):
    """The device token is dead; the sender has already retired it in the store."""


class FcmAuthenticationError(PushProviderError):
    """The service account could not mint an access token."""


# -- DER / RSA ----------------------------------------------------------------


def _der_read(buffer: bytes, offset: int) -> tuple[int, bytes, int]:
    """Read one DER TLV. Only what a private key needs: definite lengths, tags <= 0xFF."""
    if offset + 2 > len(buffer):
        raise ValueError("truncated DER")
    tag = buffer[offset]
    first = buffer[offset + 1]
    offset += 2
    if first & 0x80:
        count = first & 0x7F
        if count == 0 or count > 4 or offset + count > len(buffer):
            raise ValueError("unsupported DER length")
        length = int.from_bytes(buffer[offset : offset + count], "big")
        offset += count
    else:
        length = first
    if offset + length > len(buffer):
        raise ValueError("truncated DER")
    return tag, buffer[offset : offset + length], offset + length


def _der_children(content: bytes) -> list[tuple[int, bytes]]:
    children: list[tuple[int, bytes]] = []
    offset = 0
    while offset < len(content):
        tag, value, offset = _der_read(content, offset)
        children.append((tag, value))
    return children


def _der_integer(tag: int, value: bytes) -> int:
    if tag != 0x02 or not value:
        raise ValueError("expected a DER INTEGER")
    return int.from_bytes(value, "big", signed=False)


def parse_rsa_private_key(pem: str) -> tuple[int, int, int]:
    """Return ``(modulus, public_exponent, private_exponent)`` from a PEM key.

    Accepts the PKCS#8 ``BEGIN PRIVATE KEY`` form a Google service-account JSON carries
    and, for tolerance, the PKCS#1 ``BEGIN RSA PRIVATE KEY`` form. No crypto library is
    involved; this is the minimum DER walk needed to reach ``n``, ``e`` and ``d``.
    """
    if not isinstance(pem, str) or "PRIVATE KEY" not in pem:
        raise ValueError("not a PEM private key")
    body = "".join(line.strip() for line in pem.strip().splitlines() if "-----" not in line)
    try:
        raw = base64.b64decode(body, validate=True)
    except (ValueError, TypeError) as error:
        raise ValueError("the private key is not valid base64") from error

    tag, content, _ = _der_read(raw, 0)
    if tag != 0x30:
        raise ValueError("the private key is not a DER sequence")
    children = _der_children(content)
    if len(children) >= 3 and children[1][0] == 0x30:
        # PKCS#8 PrivateKeyInfo: version, AlgorithmIdentifier, OCTET STRING(RSAPrivateKey)
        inner_tag, inner, _ = _der_read(children[2][1], 0)
        if children[2][0] != 0x04 or inner_tag != 0x30:
            raise ValueError("the PKCS#8 payload is not an RSA private key")
        children = _der_children(inner)
    if len(children) < 4:
        raise ValueError("the RSA private key is truncated")
    _, modulus, exponent, private_exponent = (
        _der_integer(tag, value) for tag, value in children[:4]
    )
    if modulus <= 0 or exponent <= 0 or private_exponent <= 0:
        raise ValueError("the RSA private key has an empty component")
    return modulus, exponent, private_exponent


class RsaSha256Signer:
    """RSASSA-PKCS1-v1_5 over SHA-256, in pure Python.

    Kept deliberately small and separate from the sender: replacing it with
    ``cryptography``'s ``padding.PKCS1v15`` later touches only this class. It is not
    constant-time and is not meant to sign anything but a short-lived JWT.
    """

    #: DER ``DigestInfo`` prefix for SHA-256 (RFC 8017, section 9.2, note 1).
    DIGEST_INFO_PREFIX = bytes.fromhex("3031300d060960864801650304020105000420")

    def __init__(self, modulus: int, private_exponent: int) -> None:
        self._modulus = modulus
        self._private_exponent = private_exponent
        self._size = (modulus.bit_length() + 7) // 8
        if self._size < 64:
            raise ValueError("the RSA key is too small to sign with")

    @classmethod
    def from_pkcs8_pem(cls, pem: str) -> "RsaSha256Signer":
        modulus, _, private_exponent = parse_rsa_private_key(pem)
        return cls(modulus, private_exponent)

    @property
    def size(self) -> int:
        return self._size

    def sign_sha256(self, message: bytes) -> bytes:
        digest_info = self.DIGEST_INFO_PREFIX + hashlib.sha256(message).digest()
        padding_length = self._size - len(digest_info) - 3
        if padding_length < 8:
            raise ValueError("the RSA key cannot hold a SHA-256 signature")
        encoded = b"\x00\x01" + b"\xff" * padding_length + b"\x00" + digest_info
        signature = pow(
            int.from_bytes(encoded, "big"), self._private_exponent, self._modulus
        )
        return signature.to_bytes(self._size, "big")


def _b64url(raw: bytes) -> str:
    return base64.urlsafe_b64encode(raw).rstrip(b"=").decode("ascii")


def _json_segment(value: Mapping[str, Any]) -> str:
    return _b64url(json.dumps(value, separators=(",", ":"), sort_keys=True).encode("utf-8"))


# -- HTTP plumbing -------------------------------------------------------------


def _decode_json(raw: bytes) -> Any:
    try:
        return json.loads(raw.decode("utf-8"))
    except (UnicodeDecodeError, ValueError):
        return None


def _perform(
    opener: Any, request: urllib.request.Request, timeout: float
) -> tuple[int, Any]:
    """Run one request through an injectable opener; return ``(status, json|None)``.

    The opener has ``urlopen``'s shape (``opener(request, timeout=...)``) so tests can
    pass a plain function; an HTTP error status is returned, not raised.
    """
    try:
        response = opener(request, timeout=timeout)
    except urllib.error.HTTPError as error:
        try:
            return int(error.code), _decode_json(error.read())
        finally:
            error.close()
    status = getattr(response, "status", None)
    try:
        if status is None:
            status = response.getcode()
        raw = response.read()
    finally:
        close = getattr(response, "close", None)
        if close is not None:
            close()
    return int(status), _decode_json(raw)


def _post_json(
    opener: Any,
    url: str,
    payload: Mapping[str, Any],
    headers: Mapping[str, str],
    timeout: float,
) -> tuple[int, Any]:
    data = json.dumps(payload, separators=(",", ":")).encode("utf-8")
    request = urllib.request.Request(
        url,
        data=data,
        headers={"Content-Type": "application/json; charset=utf-8", **headers},
        method="POST",
    )
    return _perform(opener, request, timeout)


def _post_form(
    opener: Any, url: str, fields: Mapping[str, str], timeout: float
) -> tuple[int, Any]:
    request = urllib.request.Request(
        url,
        data=urlencode(fields).encode("ascii"),
        headers={"Content-Type": "application/x-www-form-urlencoded"},
        method="POST",
    )
    return _perform(opener, request, timeout)


class ServiceAccountTokenProvider:
    """Mints and caches FCM access tokens from a Google service-account JSON.

    The assertion is a plain RS256 JWT (``iss``/``scope``/``aud``/``iat``/``exp``) signed
    by :class:`RsaSha256Signer`; the token endpoint is exchangeable and the clock and
    opener are injected, so no test needs Google or a clock.
    """

    def __init__(
        self,
        service_account: Mapping[str, Any],
        *,
        opener: Any = None,
        clock: Any = None,
        timeout: float = 15.0,
    ) -> None:
        if not isinstance(service_account, Mapping):
            raise ValueError("the service account must be a JSON object")
        email = service_account.get("client_email")
        private_key = service_account.get("private_key")
        if not isinstance(email, str) or not email.strip():
            raise ValueError("the service account has no client_email")
        if not isinstance(private_key, str) or "PRIVATE KEY" not in private_key:
            raise ValueError("the service account has no private_key")
        self.client_email = email
        self.project_id = service_account.get("project_id") or None
        self._key_id = service_account.get("private_key_id") or None
        token_uri = service_account.get("token_uri")
        self.token_uri = token_uri if isinstance(token_uri, str) and token_uri else FCM_TOKEN_URI
        self._signer = RsaSha256Signer.from_pkcs8_pem(private_key)
        self._opener = opener or urllib.request.urlopen
        self._clock = clock or time.time
        self._timeout = timeout
        self._lock = threading.Lock()
        self._token: str | None = None
        self._expires_at = 0.0

    @classmethod
    def from_file(cls, path: str, **kwargs: Any) -> "ServiceAccountTokenProvider":
        try:
            with open(path, "r", encoding="utf-8") as handle:
                document = json.load(handle)
        except (OSError, ValueError) as error:
            raise PushProviderError(
                "cannot read the FCM service account: %s" % error
            ) from error
        return cls(document, **kwargs)

    def assertion(self, now: float | None = None) -> str:
        """The signed JWT for one token exchange. Public so a test can inspect it."""
        issued = int(now if now is not None else self._clock())
        header: dict[str, Any] = {"alg": "RS256", "typ": "JWT"}
        if self._key_id:
            header["kid"] = self._key_id
        claims = {
            "iss": self.client_email,
            "scope": FCM_SCOPE,
            "aud": self.token_uri,
            "iat": issued,
            "exp": issued + TOKEN_LIFETIME_SECONDS,
        }
        signing_input = ("%s.%s" % (_json_segment(header), _json_segment(claims))).encode(
            "ascii"
        )
        return "%s.%s" % (
            signing_input.decode("ascii"),
            _b64url(self._signer.sign_sha256(signing_input)),
        )

    def invalidate(self) -> None:
        """Forget the cached token; the next ``access_token`` call mints a new one."""
        with self._lock:
            self._token = None
            self._expires_at = 0.0

    def access_token(self) -> str:
        with self._lock:
            now = self._clock()
            if self._token is not None and now < self._expires_at - TOKEN_REFRESH_SKEW_SECONDS:
                return self._token
            status, payload = _post_form(
                self._opener,
                self.token_uri,
                {
                    "grant_type": "urn:ietf:params:oauth:grant-type:jwt-bearer",
                    "assertion": self.assertion(now),
                },
                timeout=self._timeout,
            )
            if status != 200:
                raise FcmAuthenticationError(
                    "the token endpoint answered %d" % status
                )
            if not isinstance(payload, Mapping) or not isinstance(
                payload.get("access_token"), str
            ):
                raise FcmAuthenticationError("the token endpoint returned no access_token")
            try:
                lifetime = float(payload.get("expires_in", TOKEN_LIFETIME_SECONDS))
            except (TypeError, ValueError):
                lifetime = float(TOKEN_LIFETIME_SECONDS)
            token = payload["access_token"]
            self._token = token
            self._expires_at = now + max(lifetime, 0.0)
            return token


def _wire_value(value: Any) -> str:
    """FCM ``data`` values are strings; booleans and numbers get the obvious spelling."""
    if isinstance(value, bool):
        return "true" if value else "false"
    if isinstance(value, int):
        return str(value)
    if isinstance(value, float):
        return str(int(value)) if value.is_integer() else repr(value)
    if isinstance(value, str):
        return value
    raise PushProviderError("a push data field has an unsupported type")


def _fcm_error(payload: Any) -> tuple[str | None, str | None]:
    """Read ``(error.status, UNREGISTERED|...)`` out of an FCM error body, if any."""
    if not isinstance(payload, Mapping):
        return (None, None)
    error = payload.get("error")
    if not isinstance(error, Mapping):
        return (None, None)
    status = error.get("status")
    code: str | None = None
    details = error.get("details")
    if isinstance(details, list):
        for detail in details:
            if isinstance(detail, Mapping) and isinstance(detail.get("errorCode"), str):
                code = detail["errorCode"]
                break
    return (status if isinstance(status, str) else None, code)


class FcmHttpSender(FcmSender):
    """FCM HTTP v1: a data-only Android message per registered device token.

    The HTTP opener, clock, sleep and token provider are all injectable, so the whole
    sender is exercised offline. It logs nothing: a refusal reaches the handler as a
    :class:`PushProviderError`, whose message never contains the sealed blob, the device
    token or the install key.
    """

    def __init__(
        self,
        project_id: str,
        token_provider: Any,
        *,
        opener: Any = None,
        clock: Any = None,
        sleep: Any = None,
        store: RelayStore | None = None,
        max_attempts: int = FCM_MAX_ATTEMPTS,
        timeout: float = 15.0,
    ) -> None:
        if not isinstance(project_id, str) or not project_id.strip():
            raise ValueError("an FCM project id is required")
        self.project_id = project_id.strip()
        self.url = FCM_SEND_URL % self.project_id
        self._tokens = token_provider
        self._opener = opener or urllib.request.urlopen
        self._clock = clock or time.time
        self._sleep = sleep or time.sleep
        self._store = store
        self._max_attempts = max(1, int(max_attempts))
        self._timeout = timeout

    @classmethod
    def from_service_account(
        cls,
        path: str,
        *,
        store: RelayStore | None = None,
        project_id: str | None = None,
        **kwargs: Any,
    ) -> "FcmHttpSender":
        provider = ServiceAccountTokenProvider.from_file(
            path,
            opener=kwargs.get("opener"),
            clock=kwargs.get("clock"),
            timeout=kwargs.get("timeout", 15.0),
        )
        resolved = project_id or provider.project_id
        if not resolved:
            raise PushProviderError("the service account has no project_id")
        return cls(resolved, provider, store=store, **kwargs)

    def build_message(self, message: Mapping[str, Any]) -> dict[str, Any]:
        """The exact FCM body for one relay message; raises before leaking anything."""
        token = message.get("token")
        if not isinstance(token, str) or not token:
            raise PushProviderError("the message has no device token")
        data_in = message.get("data")
        if not isinstance(data_in, Mapping):
            raise PushProviderError("the message has no data map")
        unknown = sorted(set(data_in) - FCM_DATA_KEYS)
        if unknown:
            raise PushProviderError(
                "the relay would not forward field(s): %s" % ", ".join(unknown)
            )
        data = {str(name): _wire_value(value) for name, value in data_in.items()}
        android: dict[str, Any] = {"priority": "high"}
        collapse = data.get("collapse_id")
        if collapse:
            android["collapse_key"] = collapse
        return {"message": {"token": token, "data": data, "android": android}}

    def send(self, message: Mapping[str, Any]) -> str:
        body = self.build_message(message)
        refreshed = False
        attempt = 0
        while True:
            token = self._tokens.access_token()
            status, payload = _post_json(
                self._opener,
                self.url,
                body,
                {"Authorization": "Bearer %s" % token},
                self._timeout,
            )
            if status == 200:
                return self._message_id(payload)

            error_status, error_code = _fcm_error(payload)
            if status == 401 and not refreshed:
                refreshed = True
                self._tokens.invalidate()
                continue
            if status == 404 or error_code == "UNREGISTERED":
                self._retire(message, error_code or error_status or "NOT_FOUND")
                raise FcmUnregistered("the device token is not registered")
            if status in FCM_RETRY_STATUSES and attempt + 1 < self._max_attempts:
                self._sleep(FCM_BACKOFF_SECONDS * (2**attempt))
                attempt += 1
                continue
            raise PushProviderError(
                "FCM answered %d%s"
                % (status, " (%s)" % error_status if error_status else "")
            )

    def _message_id(self, payload: Any) -> str:
        if isinstance(payload, Mapping) and isinstance(payload.get("name"), str):
            if payload["name"]:
                return payload["name"]
        digest = hashlib.sha256(
            json.dumps(payload, sort_keys=True, default=str).encode("utf-8")
        ).hexdigest()
        return "fcm-" + digest[:24]

    def _retire(self, message: Mapping[str, Any], reason: str) -> None:
        if self._store is None:
            return
        install = message.get("install_hash")
        token = message.get("token")
        if isinstance(install, str) and isinstance(token, str):
            try:
                self._store.retire_device(install, token, reason=reason)
            except RelayError:
                # The token is dead either way; losing the tombstone must not mask the
                # provider's answer with a storage error.
                pass


class HttpFcmSender(FcmSender):
    """Real FCM HTTP v1 delivery with a service-account key.

    Kept from #139 for compatibility: the same deliver-through-FCM capability, but
    depending on ``google-auth``. It is the legacy path (``--fcm-credentials`` /
    ``HERMES_RELAY_FCM_CREDENTIALS``); :class:`FcmHttpSender` is the stdlib equivalent
    and the default when ``--fcm-service-account`` is named.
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
        # No default transport: anything but this app's Android id names no sender
        # this relay has (it is FCM-only; there is no APNs sender).
        raise RelayError(
            400,
            "unprovenanced_token",
            "'bundle_id' does not name this app",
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


def parse_progress(body: Any) -> dict[str, Any]:
    """Validate one Live-Activity progress event from ``hermex-push``.

    This is the plugin's ``progress_event`` shape, not the notification envelope: it
    has no ``sealed`` blob and no ``collapse_id``, and every key it does carry is
    required (``tool`` may be null). Unknown keys and plaintext names are refused for
    the same reason ``parse_push`` refuses them: the relay never carries preview text,
    and a host that sends more than the contract should learn so rather than have it
    silently dropped. Nothing is forwarded; the return value only proves the body is
    the one the plugin sends.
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
    unknown = sorted(names - PROGRESS_KEYS)
    if unknown:
        raise _malformed("unknown field(s): %s" % ", ".join(unknown))
    missing = sorted(PROGRESS_KEYS - names)
    if missing:
        raise _malformed("missing field(s): %s" % ", ".join(missing))

    if body["kind"] != "progress":
        raise _malformed("'kind' must be 'progress'")

    if not isinstance(body["v"], int) or isinstance(body["v"], bool):
        raise _malformed("'v' must be an integer")

    for name in ("event_id", "thread_id", "session_id", "source"):
        _string_field(body, name, max_length=MAX_STRING_FIELD)

    if not isinstance(body["is_subagent"], bool):
        raise _malformed("'is_subagent' must be a boolean")

    for name in ("sent_at", "started_at"):
        value = body[name]
        if isinstance(value, bool) or not isinstance(value, (int, float)):
            raise _malformed("'%s' must be a number" % name)

    status = body["status"]
    if not isinstance(status, str) or status not in PROGRESS_STATUSES:
        raise _malformed(
            "'status' must be one of: %s" % ", ".join(sorted(PROGRESS_STATUSES))
        )

    tool = body["tool"]
    if tool is not None:
        if not isinstance(tool, str) or not tool.strip():
            raise _malformed("'tool' must be a non-empty string or null")
        if len(tool) > MAX_STRING_FIELD:
            raise _malformed("'tool' is too long")

    tool_calls = body["tool_calls"]
    if isinstance(tool_calls, bool) or not isinstance(tool_calls, int):
        raise _malformed("'tool_calls' must be an integer")
    if tool_calls < 0:
        raise _malformed("'tool_calls' must not be negative")

    return {
        "kind": "progress",
        "event_id": body["event_id"],
        "thread_id": body["thread_id"],
        "session_id": body["session_id"],
        "source": body["source"],
        "is_subagent": body["is_subagent"],
        "sent_at": body["sent_at"],
        "status": status,
        "tool": tool,
        "tool_calls": tool_calls,
        "started_at": body["started_at"],
        "v": body["v"],
    }


# -- HTTP ----------------------------------------------------------------------


class RelayHandler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    server_version = "hermes-relay/0.1"
    sys_version = ""
    _log_error: str | None = None

    # Never log the raw path: its install segment is a bearer capability. The rejection
    # line below logs that segment only as ``install:<sha256>``, the identifier the store
    # and every response already carry.
    def log_message(self, format: str, *args: Any) -> None:  # noqa: A002 - stdlib name
        return

    def log_request(self, code: int | str = "-", size: int | str = "-") -> None:
        if isinstance(code, int) and code >= 400:
            sys.stderr.write(
                "relay: %s %s -> %s %s peer=%s\n"
                % (
                    self.command or "-",
                    self._loggable_path(),
                    code,
                    getattr(self, "_log_error", None) or "-",
                    self._loggable_peer(),
                )
            )
            return
        sys.stderr.write("relay: %s -> %s\n" % (self.command or "-", code))

    def _loggable_path(self) -> str:
        """The request path with the install key replaced by its hash.

        Nothing from the query string is kept. The path is rebuilt from the decoded
        segments the router used (see ``_segments``), so a percent-encoded or
        differently-cased ``installs`` segment cannot slip the key past the hash: the
        second segment is hashed whenever the first lowercases to ``installs``, even
        when it is not a valid key, so a malformed key cannot reach the journal in any
        recoverable form. As belt and braces, any remaining segment that is exactly 64
        hex characters (either case) is hashed too, wherever it appears.
        """
        segments: list[str] = []
        for segment in self._segments():
            # A decoded "/" (%2f) is a separator again in the logged path, and control
            # characters are stripped before the hex check so they cannot disguise a key.
            segments.extend(
                part
                for part in _CONTROL_RE.sub("", segment).split("/")
                if part
            )
        if len(segments) >= 2 and segments[0].lower() == "installs":
            segments[1] = "install:" + install_hash(segments[1])
        segments = [
            "install:" + install_hash(segment)
            if re.fullmatch(r"[0-9a-fA-F]{64}", segment)
            else segment
            for segment in segments
        ]
        logged = "/" + "/".join(segments)
        logged = _CONTROL_RE.sub("", logged)
        return logged[:512]

    def _loggable_peer(self) -> str:
        """The forwarding peer's own address: ``X-Forwarded-For`` first, else TCP peer."""
        forwarded = self.headers.get("X-Forwarded-For") if self.headers else None
        peer = ""
        if forwarded:
            peer = forwarded.split(",")[0].strip()
        if not peer:
            try:
                peer = self.client_address[0]
            except (IndexError, TypeError):
                peer = "-"
        peer = _CONTROL_RE.sub("", peer)
        return peer[:64] or "-"

    # -- plumbing --------------------------------------------------------------

    @property
    def store(self) -> RelayStore:
        return self.server.relay_store  # type: ignore[attr-defined]

    @property
    def sender(self) -> FcmSender:
        return self.server.relay_sender  # type: ignore[attr-defined]

    def _send_json(self, status: int, payload: Mapping[str, Any]) -> None:
        body = json.dumps(payload, sort_keys=True).encode("utf-8")
        # The rejection line in `log_request` needs the machine-readable code, and the
        # body is the only place it exists. Remember it before the status is logged so a
        # caller cannot be diagnosed without the code; the body itself is never logged.
        code = payload.get("error")
        self._log_error = code if isinstance(code, str) else None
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
        """The host plugin's path for both event kinds: `POST /installs/{key}/notify`.

        Every `/notify` answer carries the ``result`` word the plugin decodes
        (``hermex_push.relay._result``) and iOS reads back: a progress event is
        validated, writes nothing, and answers ``no_activity`` — the word that tells
        the plugin to quiet this session's routine updates; a sealed event forwarded
        to at least one device answers ``accepted``; no device answers
        ``unknown_install``; a failed sender answers ``delivery_retry``. `/push`
        keeps its documented 202 shape without the word, so only `/notify` grows it.
        """
        body = self._read_json()
        if isinstance(body, dict) and body.get("kind") == "progress":
            parse_progress(body)
            self._send_json(200, {"result": "no_activity"})
            return
        try:
            self._push_body(install, body, plugin_answer=True)
        except RelayError as error:
            result = {
                "unknown_install": "unknown_install",
                "push_unavailable": "delivery_retry",
            }.get(error.code)
            if result is None:
                raise
            self._send_json(error.status, {"error": error.code, "result": result})

    def _push(self, install: str) -> None:
        self._push_body(install, self._read_json())

    def _push_body(self, install: str, body: Any, *, plugin_answer: bool = False) -> None:
        payload = parse_push(body)
        devices = self.store.devices_for_install(install)
        if not devices:
            # The install hash is deterministic, so "no devices" is the only honest
            # answer: this relay has never seen a device for that key.
            raise RelayError(404, "unknown_install", "no device is registered for this install")

        message_ids: list[str] = []
        retired = 0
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
            except FcmUnregistered:
                # Retire here too, so a sender built without the store cannot leave a
                # dead token behind. Idempotent: the sender's retirement already won.
                retired += 1
                try:
                    self.store.retire_device(install, device["token"], reason="unregistered")
                except RelayError:
                    pass
                continue
            except Exception as error:
                sys.stderr.write("relay: push provider failed: %s\n" % type(error).__name__)
                raise RelayError(503, "push_unavailable", "the push provider is unavailable")
        response: dict[str, Any] = {
            "install_hash": install,
            "accepted": len(message_ids),
            "message_ids": message_ids,
        }
        if retired:
            response["retired"] = retired
        if plugin_answer:
            response["result"] = "accepted"
            self._send_json(200, response)
            return
        self._send_json(202, response)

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
    fcm_service_account: str | None = None,
) -> ThreadingHTTPServer:
    """A ready-to-serve server; the sender is a parameter so tests can observe it.

    With no explicit ``sender``, a service-account path selects the real FCM sender and
    no path keeps :class:`FileFcmSender`, so the relay still runs with no credentials.
    """
    store = RelayStore(state_path, device_limit=device_limit)
    if sender is None:
        if fcm_service_account:
            sender = FcmHttpSender.from_service_account(fcm_service_account, store=store)
        else:
            if outbox_path is None:
                raise ValueError("outbox_path, fcm_service_account or sender is required")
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
        "--fcm-service-account",
        default=os.environ.get("HERMEX_RELAY_FCM_SA") or None,
        help=(
            "Google service-account JSON; enables the real FCM HTTP v1 sender using only "
            "the standard library (env HERMEX_RELAY_FCM_SA; default: the local outbox)"
        ),
    )
    parser.add_argument(
        "--fcm-credentials",
        default=os.environ.get("HERMES_RELAY_FCM_CREDENTIALS"),
        help=(
            "legacy alias for --fcm-service-account: same file, delivered through the "
            "google-auth sender (env HERMES_RELAY_FCM_CREDENTIALS); ignored when "
            "--fcm-service-account is set"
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
    # --fcm-service-account wins: it is the stdlib sender this PR adds. The legacy
    # --fcm-credentials path (google-auth) is kept for the #139 callers.
    if args.fcm_credentials and not args.fcm_service_account:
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
            fcm_service_account=args.fcm_service_account,
        )
    except (OSError, RelayError, PushProviderError, ValueError) as error:
        sys.stderr.write("relay: cannot start: %s\n" % error)
        return 1
    host, port = server.server_address[:2]
    sender = server.relay_sender  # type: ignore[attr-defined]
    if isinstance(sender, FcmHttpSender):
        detail = "fcm_project=%s" % sender.project_id
    elif isinstance(sender, HttpFcmSender):
        detail = "fcm_project=%s (google-auth)" % sender.project
    else:
        detail = "outbox=%s" % os.path.abspath(args.outbox)
    sys.stderr.write(
        "relay: listening on http://%s:%d (state=%s, %s, device_limit=%d)\n"
        % (host, port, os.path.abspath(args.state), detail, args.device_limit)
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
