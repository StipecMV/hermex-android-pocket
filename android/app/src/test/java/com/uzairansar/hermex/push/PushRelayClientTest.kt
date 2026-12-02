package com.uzairansar.hermex.push

import com.uzairansar.hermex.core.network.HermesJson
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The wire half of device registration (iOS `PushRelayClient`): the two documented device
 * routes, the strict body, and the rule that a refusal is a number and nothing more.
 */
class PushRelayClientTest {
    private val installKey = "0123456789abcdef".repeat(4)
    private val previewKey = "a2tra2tra2tra2tra2tra2tra2tra2tra2tra2tra2s="
    private val identity = PushDeviceIdentity(
        applicationId = "sk.stipecmv.hermex.pocket",
        environment = PushRelayEnvironment.Sandbox,
        appInstanceId = "a".repeat(32),
    )

    private fun pairing(url: String, install: String = installKey) =
        PushPairing(relayUrl = url, installKey = install, previewKey = previewKey)

    private fun client() = OkHttpPushRelayClient(OkHttpClient())

    private fun ok() = MockResponse.Builder().code(200).body("{}").build()

    private fun refusal(status: Int) = MockResponse.Builder().code(status).body("""{"result":"no"}""").build()

    @Test
    fun registrationPostsTheStrictBodyToTheDevicesRoute() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(ok())
            val pairing = pairing(server.url("/").toString(), install = installKey)
                .copy(preferences = PushPreferences(replies = false, previews = false))

            val call = client().registerDevice("tok-1", identity, pairing)

            assertEquals(PushRelayCall.Ok, call)
            val sent = server.takeRequest(5, TimeUnit.SECONDS)!!
            assertEquals("POST", sent.method)
            assertEquals("/installs/$installKey/devices", sent.url.encodedPath)
            assertTrue(sent.headers["Content-Type"]!!.startsWith("application/json"))

            val body = HermesJson.parseToJsonElement(sent.body!!.utf8()).jsonObject
            assertEquals(
                "exactly the relay's four keys — an unknown one is a 400",
                setOf("device_token", "bundle_id", "environment", "prefs"),
                body.keys,
            )
            assertEquals("tok-1", body["device_token"]!!.jsonPrimitive.content)
            assertEquals("sk.stipecmv.hermex.pocket", body["bundle_id"]!!.jsonPrimitive.content)
            assertEquals("sandbox", body["environment"]!!.jsonPrimitive.content)
            val prefs = body["prefs"]!!.jsonObject
            assertEquals(setOf("replies", "mute_subagents", "previews", "presence_suppression"), prefs.keys)
            assertEquals("false", prefs["replies"]!!.jsonPrimitive.content)
            assertEquals("false", prefs["previews"]!!.jsonPrimitive.content)
        } finally {
            server.close()
        }
    }

    @Test
    fun aReleaseBuildNamesTheProductionEnvironment() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(ok())
            client().registerDevice(
                token = "tok-1",
                identity = identity.copy(environment = PushRelayEnvironment.Production),
                pairing = pairing(server.url("/").toString()),
            )
            val body = HermesJson.parseToJsonElement(server.takeRequest(5, TimeUnit.SECONDS)!!.body!!.utf8())
                .jsonObject
            assertEquals("production", body["environment"]!!.jsonPrimitive.content)
        } finally {
            server.close()
        }
    }

    @Test
    fun aRefusalIsOnlyItsStatus() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(refusal(400))
            server.enqueue(refusal(409))
            server.enqueue(refusal(503))

            assertEquals(PushRelayCall.Refused(400), client().registerDevice("tok", identity, pairing(server.url("/").toString())))
            assertEquals(PushRelayCall.Refused(409), client().registerDevice("tok", identity, pairing(server.url("/").toString())))
            assertEquals(PushRelayCall.Refused(503), client().registerDevice("tok", identity, pairing(server.url("/").toString())))
        } finally {
            server.close()
        }
    }

    @Test
    fun aRedirectIsNotFollowedSoTheInstallKeyCannotLeaveTheRelay() = runBlocking {
        val relay = MockWebServer()
        val elsewhere = MockWebServer()
        try {
            relay.start()
            elsewhere.start()
            relay.enqueue(
                MockResponse.Builder()
                    .code(307)
                    .addHeader("Location", elsewhere.url("/installs/$installKey/devices").toString())
                    .build(),
            )

            val call = client().registerDevice("tok", identity, pairing(relay.url("/").toString()))

            assertEquals(PushRelayCall.Refused(307), call)
            assertNull(
                "the install key must not be replayed to another host",
                elsewhere.takeRequest(1, TimeUnit.SECONDS),
            )
        } finally {
            relay.close()
            elsewhere.close()
        }
    }

    @Test
    fun anUnreachableRelayIsUnreachable() = runBlocking {
        val server = MockWebServer()
        server.start()
        val url = server.url("/").toString()
        server.close()

        assertEquals(PushRelayCall.Unreachable, client().registerDevice("tok", identity, pairing(url)))
    }

    @Test
    fun aMalformedInstallKeySendsNothing() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()

            assertEquals(
                PushRelayCall.UnusableRequest,
                client().registerDevice("tok", identity, pairing(server.url("/").toString(), install = "A".repeat(64))),
            )
            assertEquals(
                "nothing that could not be addressed was sent",
                PushRelayCall.UnusableRequest,
                client().registerDevice("", identity, pairing(server.url("/").toString())),
            )
            assertNull(server.takeRequest(1, TimeUnit.SECONDS))
        } finally {
            server.close()
        }
    }

    @Test
    fun revokingDeletesTheEncodedTokenSegment() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(ok())

            val call = client().deleteDevice("tok/with+odd:chars", pairing(server.url("/").toString()))

            assertEquals(PushRelayCall.Ok, call)
            val sent = server.takeRequest(5, TimeUnit.SECONDS)!!
            assertEquals("DELETE", sent.method)
            assertEquals(
                "/installs/$installKey/devices/tok%2Fwith%2Bodd%3Achars",
                sent.url.encodedPath,
            )
        } finally {
            server.close()
        }
    }

    @Test
    fun aRefusedRevokeKeepsItsStatus() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(refusal(500))

            assertEquals(
                PushRelayCall.Refused(500),
                client().deleteDevice("tok", pairing(server.url("/").toString())),
            )
        } finally {
            server.close()
        }
    }

    @Test
    fun noUrlBuiltForTheRelayCarriesAQueryOrCredentials() {
        val url = PushRelayDeviceApi.devicesUrl("https://relay.example.test/", installKey)!!
        assertEquals("https://relay.example.test/installs/$installKey/devices", url)
        assertNull(PushRelayDeviceApi.devicesUrl("https://user:secret@relay.example.test", installKey))
        assertNull(PushRelayDeviceApi.devicesUrl("http://relay.example.test", installKey))
        assertNull(PushRelayDeviceApi.deviceUrl("https://relay.example.test", installKey, " "))
    }

    @Test
    fun theRegistrationBodyIsExactlyTheDocumentedShape() {
        val body: JsonObject = PushRelayDeviceApi.registrationBody(
            token = "tok",
            identity = identity,
            preferences = PushPreferences(),
        )
        assertEquals(setOf("device_token", "bundle_id", "environment", "prefs"), body.keys)
    }
}
