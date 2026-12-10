#!/usr/bin/env python3
"""Contract tests for ``relay/hermes_relay.py``.

Run with ``python3 -m unittest discover -s relay`` from the repository root. The bodies
mirror what the Kotlin client actually sends (``PushRelayDeviceApi.registrationBody`` and
``PushRelayClientTest``), not an invented schema.
"""

from __future__ import annotations

import json
import os
import re
import base64
import contextlib
import io
import shutil
import subprocess
import sys
import tempfile
import threading
import unittest
import urllib.error
import urllib.parse
import urllib.request

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

import hermes_relay  # noqa: E402

ANDROID_BUNDLE = "sk.stipecmv.hermex.pocket"
INSTALL_KEY = "0123456789abcdef" * 4
IOS_BUNDLE = "com.example.hermes"
DEVICE_TOKEN = "fcm-token-abc123"
SEALED = "bm9uY2UxMjM0NTY3ODkwMTIz" + "AaBbCcDdEeFfGgHh=="


def registration_body(
    token: str = DEVICE_TOKEN,
    *,
    bundle_id: str = ANDROID_BUNDLE,
    environment: str = "sandbox",
    prefs: dict | None = None,
) -> dict:
    """Exactly ``PushRelayDeviceApi.registrationBody`` with ``PushPreferences()``."""
    return {
        "device_token": token,
        "bundle_id": bundle_id,
        "environment": environment,
        "prefs": prefs
        if prefs is not None
        else {
            "replies": True,
            "mute_subagents": True,
            "previews": True,
            "presence_suppression": True,
        },
    }


class FakeSender(hermes_relay.FcmSender):
    def __init__(self, fail: bool = False) -> None:
        self.sent: list[dict] = []
        self.fail = fail

    def send(self, message):
        if self.fail:
            raise RuntimeError("provider down")
        self.sent.append(json.loads(json.dumps(message)))
        return "fake-%d" % len(self.sent)


def plugin_result(payload) -> str:
    """``hermex_push.relay._result`` (0.7.0) applied to the decoded relay body.

    The plugin reads only the ``result`` key of the raw body and hands that word to
    ``on_result`` on a 2xx; anything else decodes to ``""``. Mirrored here so the
    tests assert against the decoder's contract, not a hand-written expectation.
    """
    try:
        result = payload.get("result")
    except AttributeError:
        return ""
    return result if isinstance(result, str) else ""


class RelayTestCase(unittest.TestCase):
    def setUp(self) -> None:
        self._directory = tempfile.TemporaryDirectory()
        self.addCleanup(self._directory.cleanup)
        self.state_path = os.path.join(self._directory.name, "state.json")
        self.outbox_path = os.path.join(self._directory.name, "outbox.jsonl")
        self.sender = FakeSender()
        self.start(device_limit=32)

    def start(self, *, device_limit: int) -> None:
        self.server = hermes_relay.build_server(
            "127.0.0.1",
            0,
            state_path=self.state_path,
            outbox_path=self.outbox_path,
            device_limit=device_limit,
            sender=self.sender,
        )
        self.thread = threading.Thread(target=self.server.serve_forever, daemon=True)
        self.thread.start()
        self.addCleanup(self._close)
        self.base = "http://127.0.0.1:%d" % self.server.server_address[1]

    def _close(self) -> None:
        self.server.shutdown()
        self.server.server_close()
        self.thread.join(timeout=5)

    # -- helpers ---------------------------------------------------------------

    def call(
        self,
        method: str,
        path: str,
        body: dict | str | None = None,
        headers: dict | None = None,
    ):
        data = None
        outgoing = dict(headers or {})
        if body is not None:
            data = body.encode("utf-8") if isinstance(body, str) else json.dumps(body).encode()
            outgoing["Content-Type"] = "application/json"
        request = urllib.request.Request(
            self.base + path, data=data, headers=outgoing, method=method
        )
        try:
            with urllib.request.urlopen(request, timeout=5) as response:
                raw = response.read()
                return response.status, json.loads(raw) if raw else None
        except urllib.error.HTTPError as error:
            raw = error.read()
            return error.code, json.loads(raw) if raw else None

    def devices_path(self, key: str = INSTALL_KEY) -> str:
        return "/installs/%s/devices" % key

    def device_path(self, token: str = DEVICE_TOKEN, key: str = INSTALL_KEY) -> str:
        encoded = urllib.parse.quote(token, safe="-._~")
        return "/installs/%s/devices/%s" % (key, encoded)

    def push_path(self, key: str = INSTALL_KEY) -> str:
        return "/installs/%s/push" % key

    def register(self, body: dict | None = None, key: str = INSTALL_KEY):
        return self.call("POST", self.devices_path(key), body or registration_body())

    def state_text(self) -> str:
        with open(self.state_path, "r", encoding="utf-8") as handle:
            return handle.read()

    def stored_devices(self) -> dict:
        with open(self.state_path, "r", encoding="utf-8") as handle:
            state = json.load(handle)
        install = hermes_relay.install_hash(INSTALL_KEY)
        return state["installs"][install]["devices"]


class RegistrationShapeTest(RelayTestCase):
    def test_accepts_the_exact_body_the_kotlin_client_sends(self) -> None:
        status, body = self.register()
        self.assertEqual(201, status, body)
        device = self.stored_devices()[DEVICE_TOKEN]
        self.assertEqual(
            {"token", "bundle_id", "environment", "platform", "provenance", "prefs",
             "registered_at", "updated_at"},
            set(device),
        )
        self.assertEqual(ANDROID_BUNDLE, device["bundle_id"])
        self.assertEqual("sandbox", device["environment"])
        self.assertEqual("android", device["platform"])
        self.assertEqual("fcm", device["provenance"])
        self.assertEqual(
            {"replies", "mute_subagents", "previews", "presence_suppression"},
            set(device["prefs"]),
        )

    def test_production_is_the_other_wire_value(self) -> None:
        status, body = self.register(registration_body(environment="production"))
        self.assertEqual(201, status, body)
        self.assertEqual("production", self.stored_devices()[DEVICE_TOKEN]["environment"])

    def test_an_ios_bundle_id_is_refused_while_there_is_no_apns_sender(self) -> None:
        # The relay's only sender is FCM: accepting an APNs token would store a device
        # the first push then retires, so the registration is refused up front.
        self.assertEqual(201, self.register()[0])
        status, body = self.register(
            registration_body(token="apns-token", bundle_id=IOS_BUNDLE)
        )
        self.assertEqual(400, status, body)
        self.assertEqual("unprovenanced_token", body["error"])
        text = self.state_text()
        self.assertNotIn("apns-token", text)
        self.assertNotIn(IOS_BUNDLE, text)

    def test_the_install_key_itself_is_never_stored(self) -> None:
        self.register()
        text = self.state_text()
        self.assertNotIn(INSTALL_KEY, text)
        self.assertIn(hermes_relay.install_hash(INSTALL_KEY), text)


class UpsertAndRevokeTest(RelayTestCase):
    def test_the_same_token_twice_is_one_device(self) -> None:
        first_status, _ = self.register()
        second_status, second = self.register(
            registration_body(prefs={"replies": False, "mute_subagents": True,
                                     "previews": False, "presence_suppression": True})
        )
        self.assertEqual(201, first_status)
        self.assertEqual(200, second_status)
        self.assertFalse(second["created"])
        devices = self.stored_devices()
        self.assertEqual([DEVICE_TOKEN], list(devices))
        self.assertFalse(devices[DEVICE_TOKEN]["prefs"]["replies"])
        self.assertFalse(devices[DEVICE_TOKEN]["prefs"]["previews"])

    def test_revoke_is_idempotent_and_re_registration_works(self) -> None:
        self.register()
        status, body = self.call("DELETE", self.device_path())
        self.assertEqual(200, status)
        self.assertTrue(body["removed"])
        self.assertEqual({}, self.stored_devices())

        status, body = self.call("DELETE", self.device_path())
        self.assertEqual(200, status, "an already-dropped token is still a 200")
        self.assertFalse(body["removed"])

        status, body = self.register()
        self.assertEqual(201, status, body)
        self.assertIn(DEVICE_TOKEN, self.stored_devices())

    def test_revoke_of_an_unknown_install_is_a_200(self) -> None:
        status, body = self.call("DELETE", self.device_path(key="f" * 64))
        self.assertEqual(200, status)
        self.assertFalse(body["removed"])

    def test_a_token_with_path_characters_round_trips(self) -> None:
        token = "tok/with+odd:chars"
        self.assertEqual(201, self.register(registration_body(token=token))[0])
        status, body = self.call("DELETE", self.device_path(token))
        self.assertEqual(200, status)
        self.assertTrue(body["removed"])
        self.assertEqual({}, self.stored_devices())


class LimitTest(RelayTestCase):
    def setUp(self) -> None:
        super().setUp()
        # A second server on the same state file, with the contract's lower ceiling.
        self._close()
        self.sender = FakeSender()
        self.start(device_limit=2)

    def test_a_new_token_at_the_limit_is_409_and_a_refresh_still_works(self) -> None:
        self.assertEqual(201, self.register(registration_body(token="one"))[0])
        self.assertEqual(201, self.register(registration_body(token="two"))[0])

        status, body = self.register(registration_body(token="three"))
        self.assertEqual(409, status)
        self.assertEqual("device_limit_reached", body["error"])
        self.assertEqual(2, len(self.stored_devices()))

        status, body = self.register(registration_body(token="one"))
        self.assertEqual(200, status, "refreshing an existing device is not a new one")


class BadRequestTest(RelayTestCase):
    def assert_refused(self, body, code: str = "malformed_body") -> None:
        status, payload = self.register(body)
        self.assertEqual(400, status, payload)
        self.assertEqual(code, payload["error"])

    def test_an_unknown_field_is_a_400(self) -> None:
        body = registration_body()
        body["app_instance_id"] = "a" * 32
        self.assert_refused(body)

    def test_a_missing_field_is_a_400(self) -> None:
        body = registration_body()
        del body["environment"]
        self.assert_refused(body)

    def test_a_missing_bundle_id_is_a_400(self) -> None:
        body = registration_body()
        del body["bundle_id"]
        self.assert_refused(body)

    def test_an_unrecognised_bundle_id_has_no_provenance(self) -> None:
        self.assert_refused(registration_body(bundle_id="not-a-bundle-id"),
                            code="unprovenanced_token")
        self.assert_refused(registration_body(bundle_id=""),
                            code="unprovenanced_token")

    def test_an_unknown_environment_is_a_400(self) -> None:
        self.assert_refused(registration_body(environment="prod"))
        self.assert_refused(registration_body(environment="Sandbox"))

    def test_prefs_must_be_the_documented_booleans(self) -> None:
        self.assert_refused(registration_body(prefs={"replies": True}))
        self.assert_refused(registration_body(prefs={**registration_body()["prefs"],
                                                     "extra": True}))
        self.assert_refused(registration_body(prefs={**registration_body()["prefs"],
                                                     "replies": "yes"}))

    def test_malformed_json_and_a_bad_install_key_are_400(self) -> None:
        status, body = self.call("POST", self.devices_path(), "{not json")
        self.assertEqual(400, status)
        self.assertEqual("malformed_body", body["error"])

        status, body = self.call("POST", self.devices_path(key="A" * 64), registration_body())
        self.assertEqual(400, status)
        self.assertEqual("invalid_install_key", body["error"])

    def test_an_empty_body_is_a_400(self) -> None:
        request = urllib.request.Request(
            self.base + self.devices_path(),
            data=b"",
            headers={"Content-Type": "application/json"},
            method="POST",
        )
        try:
            with urllib.request.urlopen(request, timeout=5) as response:
                status = response.status
        except urllib.error.HTTPError as error:
            status = error.code
            error.read()
        self.assertEqual(400, status)


class PushTest(RelayTestCase):
    def setUp(self) -> None:
        super().setUp()
        self.assertEqual(201, self.register()[0])

    def push_body(self) -> dict:
        return {
            "v": 1,
            "event_id": "evt-1",
            "session_id": "session-1",
            "source": "bot",
            "kind": "reply",
            "is_subagent": False,
            "sent_at": 1700000000,
            "collapse_id": "collapse-1",
            "sealed": SEALED,
        }

    def test_push_forwards_the_sealed_blob_byte_identically(self) -> None:
        status, body = self.call("POST", self.push_path(), self.push_body())
        self.assertEqual(202, status, body)
        self.assertEqual(1, body["accepted"])
        self.assertEqual(1, len(self.sender.sent))

        message = self.sender.sent[0]
        self.assertEqual(DEVICE_TOKEN, message["token"])
        self.assertEqual("android", message["platform"])
        self.assertEqual("fcm", message["provenance"])
        self.assertEqual(hermes_relay.install_hash(INSTALL_KEY), message["install_hash"])
        self.assertEqual(SEALED, message["data"]["sealed"])
        self.assertEqual("session-1", message["data"]["session_id"])
        self.assertEqual("bot", message["data"]["source"])
        self.assertEqual("reply", message["data"]["kind"])
        self.assertEqual("collapse-1", message["data"]["collapse_id"])
        self.assertNotIn("title", message["data"])

    def test_push_reaches_every_device_of_the_install(self) -> None:
        self.assertEqual(201, self.register(registration_body(token="second"))[0])
        status, body = self.call("POST", self.push_path(), self.push_body())
        self.assertEqual(202, status)
        self.assertEqual(2, body["accepted"])
        self.assertEqual({DEVICE_TOKEN, "second"}, {m["token"] for m in self.sender.sent})

    def test_push_to_an_unknown_install_is_404(self) -> None:
        status, body = self.call("POST", self.push_path(key="f" * 64), self.push_body())
        self.assertEqual(404, status)
        self.assertEqual("unknown_install", body["error"])
        self.assertEqual([], self.sender.sent)

    def test_plaintext_is_refused_not_forwarded(self) -> None:
        body = self.push_body()
        body.update({"title": "Secret title", "body": "Secret body"})
        status, payload = self.call("POST", self.push_path(), body)
        self.assertEqual(400, status)
        self.assertEqual("plaintext_not_accepted", payload["error"])
        self.assertEqual([], self.sender.sent)

    def test_an_unknown_envelope_field_is_a_400(self) -> None:
        body = self.push_body()
        body["something_new"] = "x"
        status, payload = self.call("POST", self.push_path(), body)
        self.assertEqual(400, status)
        self.assertEqual("malformed_body", payload["error"])

    def test_a_push_without_a_sealed_blob_is_a_400(self) -> None:
        body = self.push_body()
        del body["sealed"]
        status, payload = self.call("POST", self.push_path(), body)
        self.assertEqual(400, status)
        self.assertEqual([], self.sender.sent)

    def test_nothing_from_a_push_is_persisted(self) -> None:
        marker = "PLAINTEXT-MARKER-do-not-store"
        body = self.push_body()
        body["sealed"] = marker
        status, _ = self.call("POST", self.push_path(), body)
        self.assertEqual(202, status)
        text = self.state_text()
        self.assertNotIn(marker, text)
        self.assertNotIn("session-1", text)
        self.assertNotIn("reply", text)
        # The device registry is all that remains on disk.
        self.assertEqual(
            {"token", "bundle_id", "environment", "platform", "provenance", "prefs",
             "registered_at", "updated_at"},
            set(self.stored_devices()[DEVICE_TOKEN]),
        )

    def test_a_provider_failure_is_503_and_nothing_else(self) -> None:
        self.sender.fail = True
        status, payload = self.call("POST", self.push_path(), self.push_body())
        self.assertEqual(503, status)
        self.assertEqual("push_unavailable", payload["error"])


class FileSenderTest(RelayTestCase):
    def test_the_default_sender_appends_readable_json_lines(self) -> None:
        server = hermes_relay.build_server(
            "127.0.0.1",
            0,
            state_path=self.state_path,
            outbox_path=self.outbox_path,
            device_limit=32,
        )
        thread = threading.Thread(target=server.serve_forever, daemon=True)
        thread.start()
        self.addCleanup(thread.join, 5)
        self.addCleanup(server.server_close)
        self.addCleanup(server.shutdown)
        base = "http://127.0.0.1:%d" % server.server_address[1]

        def post(path, body):
            request = urllib.request.Request(
                base + path, data=json.dumps(body).encode(),
                headers={"Content-Type": "application/json"}, method="POST",
            )
            with urllib.request.urlopen(request, timeout=5) as response:
                return response.status

        self.assertEqual(201, post(self.devices_path(), registration_body()))
        self.assertEqual(
            202,
            post(self.push_path(), {"session_id": "s", "source": "bot", "kind": "reply",
                                    "sealed": SEALED}),
        )
        with open(self.outbox_path, "r", encoding="utf-8") as handle:
            lines = [json.loads(line) for line in handle if line.strip()]
        self.assertEqual(1, len(lines))
        self.assertEqual(SEALED, lines[0]["data"]["sealed"])


class HealthTest(RelayTestCase):
    def test_health_is_the_only_get(self) -> None:
        status, body = self.call("GET", "/healthz")
        self.assertEqual(200, status)
        self.assertTrue(body["ok"])
        self.assertEqual(404, self.call("GET", self.devices_path())[0])


# -- FCM HTTP v1: signer, token provider, sender -------------------------------

_KEY_MATERIAL: dict = {}


def openssl_key() -> dict | None:
    """A throwaway 2048-bit RSA key, minted by openssl once per test process."""
    if "pem" in _KEY_MATERIAL:
        return _KEY_MATERIAL
    if shutil.which("openssl") is None:
        return None
    directory = tempfile.TemporaryDirectory(prefix="hermex-relay-key-")
    private = os.path.join(directory.name, "key.pem")
    public = os.path.join(directory.name, "key.pub.pem")
    subprocess.run(
        ["openssl", "genpkey", "-algorithm", "RSA", "-pkeyopt", "rsa_keygen_bits:2048",
         "-out", private],
        check=True, capture_output=True,
    )
    subprocess.run(
        ["openssl", "pkey", "-in", private, "-pubout", "-out", public],
        check=True, capture_output=True,
    )
    with open(private, "r", encoding="utf-8") as handle:
        pem = handle.read()
    _KEY_MATERIAL.update(pem=pem, private=private, public=public, directory=directory)
    return _KEY_MATERIAL


def service_account(pem: str, **overrides) -> dict:
    document = {
        "type": "service_account",
        "project_id": "hermex-pocket-test",
        "private_key_id": "kid-1",
        "private_key": pem,
        "client_email": "relay@hermex-pocket-test.iam.gserviceaccount.com",
        "token_uri": "https://oauth2.googleapis.com/token",
    }
    document.update(overrides)
    return document


def b64url_decode(segment: str) -> bytes:
    return base64.urlsafe_b64decode(segment + "=" * (-len(segment) % 4))


def token_provider(pem: str, opener=None, clock=None) -> hermes_relay.ServiceAccountTokenProvider:
    return hermes_relay.ServiceAccountTokenProvider(
        service_account(pem), opener=opener, clock=clock
    )


def relay_message(**overrides) -> dict:
    message = {
        "install_hash": "a" * 64,
        "token": DEVICE_TOKEN,
        "platform": "android",
        "provenance": "fcm",
        "environment": "sandbox",
        "data": {
            "v": 1,
            "event_id": "evt-1",
            "thread_id": "thread-1",
            "session_id": "session-1",
            "source": "bot",
            "kind": "reply",
            "is_subagent": False,
            "sent_at": 1700000000,
            "collapse_id": "collapse-1",
            "sealed": SEALED,
            "install_hash": "a" * 64,
        },
    }
    message.update(overrides)
    return message


class FakeResponse:
    def __init__(self, status: int, payload) -> None:
        self.status = status
        self._raw = payload if isinstance(payload, bytes) else json.dumps(payload).encode()

    def read(self) -> bytes:
        return self._raw

    def close(self) -> None:
        return None

    def getcode(self) -> int:
        return self.status


class RecordingOpener:
    """An ``urlopen`` stand-in: returns queued responses and records each request."""

    def __init__(self, responses) -> None:
        self.responses = list(responses)
        self.requests: list[urllib.request.Request] = []

    def __call__(self, request, timeout=None):
        self.requests.append(request)
        status, payload = self.responses.pop(0) if len(self.responses) > 1 else self.responses[0]
        return FakeResponse(status, payload)


class FakeTokenProvider:
    def __init__(self) -> None:
        self.issued = 0
        self.invalidations = 0

    def access_token(self) -> str:
        self.issued += 1
        return "t-%d" % (self.invalidations + 1)

    def invalidate(self) -> None:
        self.invalidations += 1


class ServiceAccountSigningTest(unittest.TestCase):
    def setUp(self) -> None:
        self.key = openssl_key()
        if self.key is None:
            self.skipTest("openssl is not installed: cannot mint a throwaway RSA key")
        assert self.key is not None
        self.now = 1700000000
        self.provider = token_provider(self.key["pem"], clock=lambda: self.now)

    def test_the_assertion_is_an_rs256_jwt_with_google_claims(self) -> None:
        header_segment, claims_segment, signature = self.provider.assertion(self.now).split(".")
        header = json.loads(b64url_decode(header_segment))
        claims = json.loads(b64url_decode(claims_segment))

        self.assertEqual({"alg": "RS256", "typ": "JWT", "kid": "kid-1"}, header)
        self.assertEqual("relay@hermex-pocket-test.iam.gserviceaccount.com", claims["iss"])
        self.assertEqual(hermes_relay.FCM_SCOPE, claims["scope"])
        self.assertEqual("https://oauth2.googleapis.com/token", claims["aud"])
        self.assertEqual(self.now, claims["iat"])
        self.assertEqual(self.now + 3600, claims["exp"])
        self.assertEqual(256, len(b64url_decode(signature)))

    def test_openssl_verifies_the_signature(self) -> None:
        assertion = self.provider.assertion(self.now)
        signing_input, signature = assertion.rsplit(".", 1)
        signing_path = os.path.join(self.key["directory"].name, "signing-input.bin")
        signature_path = os.path.join(self.key["directory"].name, "signature.bin")
        with open(signing_path, "wb") as handle:
            handle.write(signing_input.encode("ascii"))
        with open(signature_path, "wb") as handle:
            handle.write(b64url_decode(signature))

        result = subprocess.run(
            ["openssl", "dgst", "-sha256", "-verify", self.key["public"],
             "-signature", signature_path, signing_path],
            capture_output=True, text=True,
        )
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertIn("Verified OK", result.stdout)

    def test_the_token_is_cached_until_just_before_expiry(self) -> None:
        opener = RecordingOpener([(200, {"access_token": "ya29.one", "expires_in": 3600})])
        moment = [self.now]
        provider = token_provider(self.key["pem"], opener=opener, clock=lambda: moment[0])

        self.assertEqual("ya29.one", provider.access_token())
        self.assertEqual("ya29.one", provider.access_token())
        self.assertEqual(1, len(opener.requests), "a fresh token must not be re-fetched")

        moment[0] = self.now + 3500  # inside the 60-second skew: still cached
        self.assertEqual("ya29.one", provider.access_token())
        self.assertEqual(1, len(opener.requests))

        moment[0] = self.now + 3541  # inside the skew: refresh now
        opener.responses = [(200, {"access_token": "ya29.two", "expires_in": 3600})]
        self.assertEqual("ya29.two", provider.access_token())
        self.assertEqual(2, len(opener.requests))

    def test_the_exchange_is_a_form_post_of_the_jwt_bearer_grant(self) -> None:
        opener = RecordingOpener([(200, {"access_token": "ya29.one", "expires_in": 3600})])
        provider = token_provider(self.key["pem"], opener=opener, clock=lambda: self.now)
        provider.access_token()

        request = opener.requests[0]
        self.assertEqual("POST", request.get_method())
        self.assertEqual(provider.token_uri, request.full_url)
        self.assertEqual(
            "application/x-www-form-urlencoded", request.get_header("Content-type")
        )
        fields = urllib.parse.parse_qs(request.data.decode("ascii"))
        self.assertEqual(
            ["urn:ietf:params:oauth:grant-type:jwt-bearer"], fields["grant_type"]
        )
        self.assertEqual(self.provider.assertion(self.now), fields["assertion"][0])

    def test_a_token_endpoint_refusal_is_an_authentication_error(self) -> None:
        opener = RecordingOpener([(403, {"error": "invalid_grant"})])
        provider = token_provider(self.key["pem"], opener=opener, clock=lambda: self.now)
        with self.assertRaises(hermes_relay.FcmAuthenticationError):
            provider.access_token()


class FcmHttpSenderTest(unittest.TestCase):
    """The sender itself: request shape, 401 refresh, dead tokens, bounded retries."""

    def sender(self, opener, token_provider=None, **kwargs) -> hermes_relay.FcmHttpSender:
        return hermes_relay.FcmHttpSender(
            "hermex-pocket-test",
            token_provider or FakeTokenProvider(),
            opener=opener,
            **kwargs,
        )

    def test_the_message_is_a_data_only_high_priority_android_push(self) -> None:
        opener = RecordingOpener([(200, {"name": "projects/hermex-pocket-test/messages/42"})])
        sender = self.sender(opener)

        self.assertEqual(
            "projects/hermex-pocket-test/messages/42", sender.send(relay_message())
        )
        request = opener.requests[0]
        self.assertEqual("POST", request.get_method())
        self.assertEqual(
            "https://fcm.googleapis.com/v1/projects/hermex-pocket-test/messages:send",
            request.full_url,
        )
        self.assertEqual("Bearer t-1", request.get_header("Authorization"))

        body = json.loads(request.data)
        self.assertEqual({"message"}, set(body))
        message = body["message"]
        self.assertEqual(DEVICE_TOKEN, message["token"])
        self.assertEqual(
            {"priority": "high", "collapse_key": "collapse-1"}, message["android"]
        )
        self.assertNotIn("notification", message)
        self.assertEqual(
            {
                "v": "1",
                "event_id": "evt-1",
                "thread_id": "thread-1",
                "session_id": "session-1",
                "source": "bot",
                "kind": "reply",
                "is_subagent": "false",
                "sent_at": "1700000000",
                "collapse_id": "collapse-1",
                "sealed": SEALED,
                "install_hash": "a" * 64,
            },
            message["data"],
        )
        self.assertTrue(all(isinstance(value, str) for value in message["data"].values()))

    def test_a_401_mints_one_fresh_token_and_retries(self) -> None:
        opener = RecordingOpener(
            [
                (401, {"error": {"status": "UNAUTHENTICATED"}}),
                (200, {"name": "projects/p/messages/1"}),
            ]
        )
        tokens = FakeTokenProvider()
        sender = self.sender(opener, tokens)

        self.assertEqual("projects/p/messages/1", sender.send(relay_message()))
        self.assertEqual(2, len(opener.requests))
        self.assertEqual(1, tokens.invalidations)
        self.assertEqual(
            ["Bearer t-1", "Bearer t-2"],
            [request.get_header("Authorization") for request in opener.requests],
        )

    def test_a_second_401_is_a_failure_not_a_loop(self) -> None:
        opener = RecordingOpener([(401, {"error": {"status": "UNAUTHENTICATED"}})])
        tokens = FakeTokenProvider()
        with self.assertRaises(hermes_relay.PushProviderError):
            self.sender(opener, tokens).send(relay_message())
        self.assertEqual(2, len(opener.requests))
        self.assertEqual(1, tokens.invalidations)

    def test_unregistered_retires_the_token_so_pushes_stop(self) -> None:
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        store = hermes_relay.RelayStore(os.path.join(directory.name, "state.json"))
        store.upsert_device(
            "a" * 64,
            token=DEVICE_TOKEN,
            bundle_id=ANDROID_BUNDLE,
            environment="sandbox",
            platform="android",
            provenance="fcm",
            prefs={"replies": True, "mute_subagents": True, "previews": True,
                   "presence_suppression": True},
        )
        opener = RecordingOpener(
            [
                (
                    404,
                    {
                        "error": {
                            "status": "NOT_FOUND",
                            "details": [{"errorCode": "UNREGISTERED"}],
                        }
                    },
                )
            ]
        )
        sender = self.sender(opener, store=store)
        with self.assertRaises(hermes_relay.FcmUnregistered):
            sender.send(relay_message())

        self.assertEqual([], store.devices_for_install("a" * 64))
        state = store.snapshot()["installs"]["a" * 64]
        self.assertEqual("UNREGISTERED", state["retired"][-1]["reason"])
        self.assertNotIn(DEVICE_TOKEN, json.dumps(state), "the tombstone keeps no token")

    def test_429_and_5xx_are_retried_with_bounded_backoff(self) -> None:
        opener = RecordingOpener(
            [
                (429, {"error": {"status": "RESOURCE_EXHAUSTED"}}),
                (503, {"error": {"status": "UNAVAILABLE"}}),
                (200, {"name": "projects/p/messages/7"}),
            ]
        )
        sleeps: list[float] = []
        sender = self.sender(opener, sleep=sleeps.append)

        self.assertEqual("projects/p/messages/7", sender.send(relay_message()))
        self.assertEqual(3, len(opener.requests))
        self.assertEqual([0.5, 1.0], sleeps)

    def test_a_persistent_5xx_stops_after_the_attempt_limit(self) -> None:
        opener = RecordingOpener([(503, {"error": {"status": "UNAVAILABLE"}})])
        sleeps: list[float] = []
        sender = self.sender(opener, sleep=sleeps.append)

        with self.assertRaises(hermes_relay.PushProviderError):
            sender.send(relay_message())
        self.assertEqual(3, len(opener.requests), "FCM_MAX_ATTEMPTS bounds the retries")
        self.assertEqual([0.5, 1.0], sleeps)

    def test_a_plaintext_field_is_refused_before_any_request(self) -> None:
        opener = RecordingOpener([(200, {"name": "projects/p/messages/1"})])
        message = relay_message()
        message["data"] = dict(message["data"], title="secret")
        with self.assertRaises(hermes_relay.PushProviderError):
            self.sender(opener).send(message)
        self.assertEqual([], opener.requests)


class SenderSelectionTest(unittest.TestCase):
    def setUp(self) -> None:
        self.key = openssl_key()
        if self.key is None:
            self.skipTest("openssl is not installed: cannot mint a throwaway RSA key")
        assert self.key is not None
        self.directory = tempfile.TemporaryDirectory()
        self.addCleanup(self.directory.cleanup)
        self.state_path = os.path.join(self.directory.name, "state.json")
        self.outbox_path = os.path.join(self.directory.name, "outbox.jsonl")
        self.path = os.path.join(self.directory.name, "service-account.json")
        with open(self.path, "w", encoding="utf-8") as handle:
            json.dump(service_account(self.key["pem"]), handle)

    def test_no_flag_keeps_the_local_outbox_sender(self) -> None:
        server = hermes_relay.build_server(
            "127.0.0.1", 0, state_path=self.state_path, outbox_path=self.outbox_path
        )
        self.addCleanup(server.server_close)
        self.assertIsInstance(server.relay_sender, hermes_relay.FileFcmSender)

    def test_the_service_account_flag_selects_the_http_sender_with_the_store(self) -> None:
        server = hermes_relay.build_server(
            "127.0.0.1",
            0,
            state_path=self.state_path,
            outbox_path=self.outbox_path,
            fcm_service_account=self.path,
        )
        self.addCleanup(server.server_close)
        self.assertIsInstance(server.relay_sender, hermes_relay.FcmHttpSender)
        self.assertEqual("hermex-pocket-test", server.relay_sender.project_id)
        self.assertIs(server.relay_store, server.relay_sender._store)

    def test_the_flag_and_the_environment_both_name_the_file(self) -> None:
        args = hermes_relay.parse_args(["--fcm-service-account", self.path])
        self.assertEqual(self.path, args.fcm_service_account)

        previous = os.environ.get("HERMEX_RELAY_FCM_SA")
        os.environ["HERMEX_RELAY_FCM_SA"] = self.path
        try:
            args = hermes_relay.parse_args([])
        finally:
            if previous is None:
                del os.environ["HERMEX_RELAY_FCM_SA"]
            else:
                os.environ["HERMEX_RELAY_FCM_SA"] = previous
        self.assertEqual(self.path, args.fcm_service_account)

    def test_the_legacy_credentials_flag_survives_as_an_alias(self) -> None:
        """#139 shipped `--fcm-credentials`; the merge keeps it, and the stdlib flag wins."""
        args = hermes_relay.parse_args(["--fcm-credentials", self.path])
        self.assertEqual(self.path, args.fcm_credentials)
        self.assertIsNone(args.fcm_service_account)

        previous = os.environ.get("HERMES_RELAY_FCM_CREDENTIALS")
        os.environ["HERMES_RELAY_FCM_CREDENTIALS"] = self.path
        try:
            args = hermes_relay.parse_args([])
        finally:
            if previous is None:
                del os.environ["HERMES_RELAY_FCM_CREDENTIALS"]
            else:
                os.environ["HERMES_RELAY_FCM_CREDENTIALS"] = previous
        self.assertEqual(self.path, args.fcm_credentials)


class FcmRelayIntegrationTest(RelayTestCase):
    """One dead token must not fail the whole install's push."""

    def setUp(self) -> None:
        super().setUp()
        self._close()
        self.sender = FakeSender()
        self.start(device_limit=32)
        # The server owns the store; point the real sender at that same instance.
        self.fcm = hermes_relay.FcmHttpSender(
            "hermex-pocket-test",
            FakeTokenProvider(),
            opener=RecordingOpener(
                [
                    (
                        404,
                        {
                            "error": {
                                "status": "NOT_FOUND",
                                "details": [{"errorCode": "UNREGISTERED"}],
                            }
                        },
                    )
                ]
            ),
            store=self.server.relay_store,
        )
        self.server.relay_sender = self.fcm

    def test_a_retired_device_is_dropped_from_the_response_and_the_store(self) -> None:
        self.assertEqual(201, self.register()[0])
        status, body = self.call(
            "POST",
            self.push_path(),
            {"v": 1, "event_id": "e", "session_id": "s", "source": "bot", "kind": "reply",
             "sealed": SEALED},
        )
        self.assertEqual(202, status, body)
        self.assertEqual(0, body["accepted"])
        self.assertEqual(1, body["retired"])
        self.assertNotIn(DEVICE_TOKEN, json.dumps(self.server.relay_store.snapshot()))
        self.assertEqual({}, self.stored_devices())


class NotifyPathTest(RelayTestCase):
    """The host plugin posts to `/installs/{key}/notify`; same body as `/push`."""

    def setUp(self) -> None:
        super().setUp()
        self.assertEqual(201, self.register()[0])

    def test_notify_is_the_push_path_the_plugin_calls(self) -> None:
        body = {
            "v": 1,
            "kind": "reply",
            "event_id": "e1",
            "thread_id": "t1",
            "collapse_id": "c1",
            "session_id": "s1",
            "source": "webui",
            "is_subagent": False,
            "sent_at": 1700000000,
            "sealed": SEALED,
        }
        status, response = self.call(
            "POST", "/installs/%s/notify" % INSTALL_KEY, body
        )
        self.assertEqual(200, status, response)
        self.assertIsNotNone(response)
        assert response is not None
        self.assertEqual("accepted", plugin_result(response))
        self.assertEqual(1, response["accepted"])
        self.assertEqual(["fake-1"], response["message_ids"])
        message = self.sender.sent[0]
        self.assertEqual(DEVICE_TOKEN, message["token"])
        self.assertEqual(SEALED, message["data"]["sealed"])
        self.assertEqual("reply", message["data"]["kind"])
        self.assertEqual("s1", message["data"]["session_id"])

    def test_notify_sealed_body_stays_the_push_body(self) -> None:
        """#281: `/notify` answers in the plugin's shape, `/push` keeps its 202 one.

        Same sealed body, both routes: `/notify` is the plugin's path, so it answers
        the `result` word with 200; `/push` is the Android client's path, so it keeps
        the documented 202 body with no word at all.
        """
        body = {
            "v": 1,
            "kind": "reply",
            "event_id": "e1",
            "thread_id": "t1",
            "collapse_id": "c1",
            "session_id": "s1",
            "source": "webui",
            "is_subagent": False,
            "sent_at": 1700000000,
            "sealed": SEALED,
        }
        notify_status, notify_response = self.call(
            "POST", "/installs/%s/notify" % INSTALL_KEY, body
        )
        push_status, push_response = self.call("POST", self.push_path(), body)
        self.assertEqual(200, notify_status, notify_response)
        self.assertIsNotNone(notify_response)
        assert notify_response is not None
        self.assertEqual("accepted", plugin_result(notify_response))
        self.assertEqual(1, notify_response["accepted"])
        self.assertEqual(1, len(notify_response["message_ids"]))
        self.assertEqual(202, push_status, push_response)
        self.assertIsNotNone(push_response)
        assert push_response is not None
        self.assertEqual("", plugin_result(push_response))
        self.assertNotIn("result", push_response)
        self.assertEqual(1, push_response["accepted"])
        self.assertEqual(1, len(push_response["message_ids"]))

    def test_notify_without_a_registered_device_is_unknown_install(self) -> None:
        status, response = self.call(
            "POST",
            "/installs/%s/notify" % ("f" * 64),
            {"kind": "reply", "session_id": "s", "sealed": SEALED},
        )
        self.assertEqual(404, status, response)
        self.assertIsNotNone(response)
        assert response is not None
        self.assertEqual("unknown_install", response["error"])
        self.assertEqual("unknown_install", plugin_result(response))

    def test_notify_sender_failure_is_delivery_retry(self) -> None:
        self.sender.fail = True
        status, response = self.call(
            "POST",
            "/installs/%s/notify" % INSTALL_KEY,
            {"kind": "reply", "session_id": "s", "sealed": SEALED},
        )
        self.assertEqual(503, status, response)
        self.assertIsNotNone(response)
        assert response is not None
        self.assertEqual("push_unavailable", response["error"])
        self.assertEqual("delivery_retry", plugin_result(response))


class ProgressNotifyTest(RelayTestCase):
    """#280: the plugin's Live-Activity progress event on `/notify`.

    The body is ``hermes_push.payload.progress_event`` (0.7.x): twelve keys, no
    ``sealed`` and no ``collapse_id``. Android has no Live Activity, so the relay
    validates it and answers ``no_activity`` without writing a message.
    """

    def setUp(self) -> None:
        super().setUp()
        self.assertEqual(201, self.register()[0])

    def progress_body(self, **overrides) -> dict:
        body = {
            "v": 1,
            "kind": "progress",
            "event_id": "0123456789abcdef0123456789abcdef",
            "thread_id": "fedcba9876543210fedcba9876543210",
            "session_id": "session-progress",
            "source": "bot",
            "is_subagent": False,
            "sent_at": 1700000005,
            "status": "running",
            "tool": "terminal",
            "tool_calls": 2,
            "started_at": 1700000000,
        }
        body.update(overrides)
        return body

    def notify(self, body):
        return self.call("POST", "/installs/%s/notify" % INSTALL_KEY, body)

    def test_the_plugins_progress_event_is_accepted_with_no_activity(self) -> None:
        status, response = self.notify(self.progress_body())
        self.assertEqual(200, status, response)
        self.assertEqual({"result": "no_activity"}, response)
        # Nothing reaches a device, and nothing is persisted.
        self.assertEqual([], self.sender.sent)
        text = self.state_text()
        self.assertNotIn("session-progress", text)
        self.assertNotIn("terminal", text)
        self.assertFalse(os.path.exists(self.outbox_path))

    def test_every_status_the_plugin_can_send_is_accepted(self) -> None:
        for value in ("running", "waiting", "done", "failed"):
            with self.subTest(status=value):
                status, response = self.notify(self.progress_body(status=value))
                self.assertEqual(200, status, response)
                self.assertEqual("no_activity", response["result"])
        self.assertEqual([], self.sender.sent)

    def test_a_null_tool_is_the_plugin_shape_and_is_accepted(self) -> None:
        status, response = self.notify(self.progress_body(tool=None, tool_calls=0))
        self.assertEqual(200, status, response)
        self.assertEqual("no_activity", response["result"])

    def test_progress_needs_no_registered_device(self) -> None:
        # The plugin may post before any phone pairs; there is still nothing to forward.
        status, response = self.call(
            "POST", "/installs/%s/notify" % ("f" * 64), self.progress_body()
        )
        self.assertEqual(200, status, response)
        self.assertEqual("no_activity", response["result"])
        self.assertEqual([], self.sender.sent)

    def test_progress_writes_no_outbox_line(self) -> None:
        """The strongest form of "forward nothing": the real file sender gets no call."""
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        outbox = os.path.join(directory.name, "outbox.jsonl")
        server = hermes_relay.build_server(
            "127.0.0.1",
            0,
            state_path=os.path.join(directory.name, "state.json"),
            outbox_path=outbox,
            device_limit=32,
        )
        thread = threading.Thread(target=server.serve_forever, daemon=True)
        thread.start()
        try:
            data = json.dumps(self.progress_body()).encode("utf-8")
            request = urllib.request.Request(
                "http://127.0.0.1:%d/installs/%s/notify"
                % (server.server_address[1], INSTALL_KEY),
                data=data,
                headers={"Content-Type": "application/json"},
                method="POST",
            )
            with urllib.request.urlopen(request, timeout=5) as response:
                self.assertEqual(200, response.status)
                self.assertEqual({"result": "no_activity"}, json.loads(response.read()))
        finally:
            server.shutdown()
            server.server_close()
            thread.join(timeout=5)
        self.assertFalse(os.path.exists(outbox))

    def test_a_progress_body_on_push_stays_a_400(self) -> None:
        status, response = self.call("POST", self.push_path(), self.progress_body())
        self.assertEqual(400, status, response)
        self.assertEqual("malformed_body", response["error"])
        self.assertEqual([], self.sender.sent)

    def test_progress_refuses_sealed_and_collapse_id(self) -> None:
        for extra in ({"sealed": SEALED}, {"collapse_id": "c1"}):
            with self.subTest(extra=sorted(extra)):
                body = self.progress_body()
                body.update(extra)
                status, response = self.notify(body)
                self.assertEqual(400, status, response)
                self.assertEqual("malformed_body", response["error"])
        self.assertEqual([], self.sender.sent)

    def test_progress_refuses_plaintext_names(self) -> None:
        body = self.progress_body()
        body["title"] = "Secret"
        status, response = self.notify(body)
        self.assertEqual(400, status, response)
        self.assertEqual("plaintext_not_accepted", response["error"])
        self.assertEqual([], self.sender.sent)

    def test_malformed_progress_bodies_are_still_400(self) -> None:
        cases = {
            "missing started_at": {k: v for k, v in self.progress_body().items()
                                   if k != "started_at"},
            "missing session_id": {k: v for k, v in self.progress_body().items()
                                   if k != "session_id"},
            "unknown status": self.progress_body(status="paused"),
            "non-string status": self.progress_body(status=3),
            "string tool_calls": self.progress_body(tool_calls="2"),
            "boolean sent_at": self.progress_body(sent_at=True),
            "boolean v": self.progress_body(v=True),
            "integer tool": self.progress_body(tool=3),
            "empty session_id": self.progress_body(session_id=" "),
        }
        for name, body in cases.items():
            with self.subTest(case=name):
                status, response = self.notify(body)
                self.assertEqual(400, status, response)
                self.assertEqual("malformed_body", response["error"])
        self.assertEqual([], self.sender.sent)


class RejectionLogTest(RelayTestCase):
    """#275: a refused request names its path, machine-readable code and peer.

    The log line is the only way to attribute the live 400s, so these tests pin what it
    must carry and what it must never carry: the raw install key, a query string or any
    part of the body.
    """

    def request_with_log(self, method, path, body=None, headers=None):
        stream = io.StringIO()
        with contextlib.redirect_stderr(stream):
            status, payload = self.call(method, path, body, headers=headers)
        return status, payload, stream.getvalue()

    def push_body(self) -> dict:
        return {
            "v": 1,
            "event_id": "evt-log-1",
            "session_id": "session-log-1",
            "source": "bot",
            "kind": "reply",
            "sealed": SEALED,
        }

    def test_a_refused_push_logs_path_error_code_and_peer(self) -> None:
        body = self.push_body()
        body.update({"title": "Secret title", "body": "Secret body"})
        status, payload, log = self.request_with_log("POST", self.push_path(), body)
        self.assertEqual(400, status)
        self.assertEqual(
            {
                "error": "plaintext_not_accepted",
                "detail": "the relay forwards sealed previews only; refused: body, title",
            },
            payload,
        )
        expected = "relay: POST /installs/install:%s/push" % hermes_relay.install_hash(INSTALL_KEY)
        self.assertIn(expected + " -> 400 plaintext_not_accepted peer=127.0.0.1", log)
        self.assertEqual(1, len(log.splitlines()))
        self.assertNotIn("Secret", log)
        self.assertNotIn(INSTALL_KEY, log)

    def test_the_forwarded_for_header_is_the_logged_peer(self) -> None:
        body = self.push_body()
        body["title"] = "x"
        _, _, log = self.request_with_log(
            "POST",
            self.push_path(),
            body,
            headers={"X-Forwarded-For": "203.0.113.9, 10.1.1.1"},
        )
        self.assertIn("peer=203.0.113.9\n", log)
        self.assertNotIn("10.1.1.1", log)

    def test_an_invalid_install_key_is_hashed_before_it_is_logged(self) -> None:
        status, payload, log = self.request_with_log(
            "POST", "/installs/not-a-key/notify?token=leak", self.push_body()
        )
        self.assertEqual(400, status)
        self.assertEqual("invalid_install_key", payload["error"])
        self.assertIn(
            "relay: POST /installs/install:%s/notify -> 400 invalid_install_key peer=127.0.0.1"
            % hermes_relay.install_hash("not-a-key"),
            log,
        )
        self.assertNotIn("not-a-key", log)
        self.assertNotIn("token=leak", log)

    def test_an_unknown_install_is_named_with_its_code(self) -> None:
        status, payload, log = self.request_with_log(
            "POST", "/installs/%s/notify" % ("f" * 64), self.push_body()
        )
        self.assertEqual(404, status)
        self.assertEqual("unknown_install", payload["error"])
        self.assertIn("-> 404 unknown_install peer=127.0.0.1", log)

    def test_an_accepted_request_keeps_the_existing_line(self) -> None:
        status, _, log = self.request_with_log(
            "POST", self.devices_path(), registration_body()
        )
        self.assertEqual(201, status)
        self.assertEqual(["relay: POST -> 201"], log.splitlines())
        self.assertNotIn(INSTALL_KEY, log)

    def test_a_percent_encoded_installs_segment_is_hashed_when_logged(self) -> None:
        status, payload, log = self.request_with_log(
            "POST", "/%69nstalls/" + "a" * 64 + "/push", self.push_body()
        )
        self.assertEqual(404, status, payload)
        self.assertEqual(
            {
                "error": "unknown_install",
                "detail": "no device is registered for this install",
            },
            payload,
        )
        self.assertNotIn("a" * 64, log)
        self.assertIn(
            "/installs/install:%s/push" % hermes_relay.install_hash("a" * 64), log
        )

    def test_a_slash_encoded_installs_segment_leaks_no_hex_run(self) -> None:
        status, payload, log = self.request_with_log(
            "POST", "/installs%2f/" + "a" * 64 + "/push", self.push_body()
        )
        self.assertEqual(404, status, payload)
        self.assertEqual({"error": "not_found"}, payload)
        self.assertNotIn("a" * 64, log)
        self.assertIn(
            "/installs/install:%s/push" % hermes_relay.install_hash("a" * 64), log
        )

    def test_an_uppercased_installs_segment_is_hashed_when_logged(self) -> None:
        status, payload, log = self.request_with_log(
            "POST", "/INSTALLS/" + "A" * 64 + "/push", self.push_body()
        )
        self.assertEqual(404, status, payload)
        self.assertEqual({"error": "not_found"}, payload)
        self.assertNotIn("A" * 64, log)
        self.assertIn(
            "/INSTALLS/install:%s/push" % hermes_relay.install_hash("A" * 64), log
        )


if __name__ == "__main__":
    unittest.main()
