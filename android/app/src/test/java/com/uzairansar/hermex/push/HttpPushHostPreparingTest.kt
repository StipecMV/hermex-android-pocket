package com.uzairansar.hermex.push

import com.uzairansar.hermex.core.network.CustomHeader
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * [HttpPushHostPreparing] against a recording host: the routes, the verbs and the bodies are
 * the ones iOS `HermesREST` sends, and a host that never answers is reported as unreachable
 * (`0`) rather than as a status the screen would print as a code.
 */
class HttpPushHostPreparingTest {
    private val server = MockWebServer()
    private val client = OkHttpClient()

    @Before
    fun setUp() {
        server.start()
    }

    @After
    fun tearDown() {
        server.close()
    }

    private fun preparing(headers: List<CustomHeader> = emptyList()) = HttpPushHostPreparing(
        baseUrl = server.url("/"),
        client = client,
        customHeaders = { headers },
    )

    private fun enqueue(code: Int = 202, body: String = "{}") {
        server.enqueue(MockResponse.Builder().code(code).body(body).build())
    }

    @Test
    fun theRelayAddressIsPutAtTheDashboardsEnvironmentRoute() = runBlocking {
        enqueue()

        val status = preparing().setRelayAddress("https://relay.example.test")

        assertEquals(202, status)
        val request = server.takeRequest()
        assertEquals("PUT", request.method)
        assertEquals("/api/env", request.url.encodedPath)
        assertEquals(
            """{"key":"HERMEX_PUSH_RELAY_URL","value":"https://relay.example.test"}""",
            request.body?.utf8(),
        )
        assertTrue(request.headers["Content-Type"].orEmpty().startsWith("application/json"))
    }

    @Test
    fun theInstallEnablesTheRepositoryPluginFolder() = runBlocking {
        enqueue()

        preparing().installPlugin()

        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/api/dashboard/agent-plugins/install", request.url.encodedPath)
        assertTrue(request.body?.utf8().orEmpty().contains("hermex-push.git/plugin"))
        assertTrue(request.body?.utf8().orEmpty().contains("\"force\":true"))
    }

    @Test
    fun enablingAndDisablingArePathOnlyPostsUnderThePluginName() = runBlocking {
        enqueue()
        enqueue()

        preparing().setPluginEnabled(true)
        preparing().setPluginEnabled(false)

        val enabled = server.takeRequest()
        val disabled = server.takeRequest()
        assertEquals("POST", enabled.method)
        assertEquals("/api/dashboard/agent-plugins/hermex-push/enable", enabled.url.encodedPath)
        assertEquals("POST", disabled.method)
        assertEquals("/api/dashboard/agent-plugins/hermex-push/disable", disabled.url.encodedPath)
    }

    @Test
    fun theRestartIsTheDashboardsOwnGatewayRoute() = runBlocking {
        enqueue()

        preparing().restartGateway()

        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/api/gateway/restart", request.url.encodedPath)
    }

    @Test
    fun aPathPrefixOnTheServerKeyIsKept() = runBlocking {
        enqueue()

        HttpPushHostPreparing(
            baseUrl = server.url("/hermes/"),
            client = client,
        ).restartGateway()

        assertEquals("/hermes/api/gateway/restart", server.takeRequest().url.encodedPath)
    }

    @Test
    fun thePairingAnswerIsClassifiedBeforeAnythingIsWritten() = runBlocking {
        enqueue(code = 409)
        enqueue(code = 404, body = """{"detail":"Plugin not found"}""")

        assertEquals(PushPairingRead.RelayUrlUnset, preparing().readPairing())
        assertEquals(
            PushPairingRead.RouteMissing(PushRouteMissing.PluginOff),
            preparing().readPairing(),
        )
    }

    @Test
    fun theHubsListSaysWhetherThePluginIsOnDisk() = runBlocking {
        enqueue(body = """{"plugins":[{"name":"hermex-push","version":"0.7.0"}]}""")
        enqueue(code = 401, body = """{"detail":"Not signed in"}""")

        assertEquals(true, preparing().pluginOnDisk())
        assertNull("a refusal says nothing either way", preparing().pluginOnDisk())
    }

    @Test
    fun aRefusalIsTheStatusTheHostSent() = runBlocking {
        enqueue(code = 500)

        assertEquals(500, preparing().installPlugin())
    }

    @Test
    fun aHostThatNeverAnswersIsUnreachedNotACode() = runBlocking {
        server.close()

        assertEquals(PushHostState.UNREACHED, preparing().setRelayAddress("https://relay.example.test"))
        assertEquals(
            PushPairingRead.Refused(PushHostState.UNREACHED),
            preparing().readPairing(),
        )
    }

    @Test
    fun theServersCustomHeadersRideOnEveryPrepareCall() = runBlocking {
        enqueue()

        preparing(headers = listOf(CustomHeader("CF-Access-Client-Id", "id"))).installPlugin()

        assertEquals("id", server.takeRequest().headers["CF-Access-Client-Id"])
    }

    @Test
    fun anExistingRelayAddressIsReadFromTheEnvironmentRoute() = runBlocking {
        enqueue(
            body = """{"HERMEX_PUSH_RELAY_URL":{"is_set":true,"redacted_value":"https://hp…:18788","category":"custom"}}""",
        )
        enqueue(body = """{"HERMEX_PUSH_RELAY_URL":{"is_set":false}}""")
        enqueue(code = 401, body = """{"detail":"Not signed in"}""")

        assertEquals(true, preparing().hasRelayAddress())
        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/api/env", request.url.encodedPath)
        assertEquals(false, preparing().hasRelayAddress())
        assertEquals("a refusal says nothing either way", null, preparing().hasRelayAddress())
    }
}
