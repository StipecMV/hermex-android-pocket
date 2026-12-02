#!/usr/bin/env python3
"""Contract tests for ``relay/hermes_relay.py``.

Run with ``python3 -m unittest discover -s relay`` from the repository root. The bodies
mirror what the Kotlin client actually sends (``PushRelayDeviceApi.registrationBody`` and
``PushRelayClientTest``), not an invented schema.
"""

from __future__ import annotations

import json
import os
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

    def call(self, method: str, path: str, body: dict | str | None = None):
        data = None
        headers = {}
        if body is not None:
            data = body.encode("utf-8") if isinstance(body, str) else json.dumps(body).encode()
            headers["Content-Type"] = "application/json"
        request = urllib.request.Request(self.base + path, data=data, headers=headers, method=method)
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

    def test_an_ios_bundle_id_derives_apns_without_a_hint(self) -> None:
        status, body = self.register(registration_body(token="apns-token", bundle_id=IOS_BUNDLE))
        self.assertEqual(201, status, body)
        device = self.stored_devices()["apns-token"]
        self.assertEqual("ios", device["platform"])
        self.assertEqual("apns", device["provenance"])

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
        self.assertEqual(202, status, response)
        self.assertEqual(1, response["accepted"])
        message = self.sender.sent[0]
        self.assertEqual(DEVICE_TOKEN, message["token"])
        self.assertEqual(SEALED, message["data"]["sealed"])
        self.assertEqual("reply", message["data"]["kind"])
        self.assertEqual("s1", message["data"]["session_id"])

    def test_notify_without_a_registered_device_is_unknown_install(self) -> None:
        status, response = self.call(
            "POST",
            "/installs/%s/notify" % ("f" * 64),
            {"kind": "reply", "session_id": "s", "sealed": SEALED},
        )
        self.assertEqual(404, status, response)
        self.assertEqual("unknown_install", response["error"])


if __name__ == "__main__":
    unittest.main()

