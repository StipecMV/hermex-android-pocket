package com.uzairansar.hermex.data.screen

import com.uzairansar.hermex.core.network.HermesApiClient
import com.uzairansar.hermex.data.transport.ChatHostTransport
import com.uzairansar.hermex.transport.HermesCapabilities
import com.uzairansar.hermex.transport.HermesMethod
import com.uzairansar.hermex.transport.HermesProbeOutcome
import com.uzairansar.hermex.transport.HermesServerFrame
import com.uzairansar.hermex.transport.HermesTransportState
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The host calls a Screen makes over the gateway: one socket per screen, dialled before the first
 * call, and a fresh one after it closes — iOS `BotClient` dials per attempt, and every ticket is
 * single-use.
 *
 * The transport is scripted, so no socket or server is involved; only `display.*` is exercised
 * here, which is the half a status read needs.
 */
class ScreenHostClientTest {

    @Test
    fun `a status read dials one socket and asks display status`() = runTest {
        val transport = ScriptedHostTransport()
        val client = newClient(transport)

        val status = client.status(ScreenSource.BotDesktop)

        assertTrue(status.supported)
        assertEquals(listOf(HermesMethod.DisplayStatus), transport.sent)
        assertEquals("one connection per Screen", 1, transport.opens)
    }

    @Test
    fun `a read after the screen left the foreground dials a new socket`() = runTest {
        val transport = ScriptedHostTransport()
        val client = newClient(transport)
        client.status(ScreenSource.BotDesktop)

        client.close()
        val again = client.status(ScreenSource.BotDesktop)

        assertTrue(again.supported)
        assertEquals("a closed socket is not reused", 2, transport.opens)
        assertEquals(listOf(HermesMethod.DisplayStatus, HermesMethod.DisplayStatus), transport.sent)
    }

    @Test
    fun `a call the closed socket cannot carry is written again on a new one`() = runTest {
        val transport = ScriptedHostTransport()
        val client = newClient(transport)
        client.status(ScreenSource.BotDesktop)

        // The delegate was replaced under an in-flight call, so this write returns null before
        // `close()` is what ended it — the same shape as leaving the foreground mid-read.
        transport.refuseNextWrite = true
        val status = client.status(ScreenSource.BotDesktop)

        assertTrue(status.supported)
        assertEquals("the call is written once more on a freshly dialled socket", 2, transport.opens)
        assertEquals(listOf(HermesMethod.DisplayStatus, HermesMethod.DisplayStatus), transport.sent)
    }

    @Test
    fun `a mint that fails is not trusted by the next read`() = runTest {
        val transport = ScriptedHostTransport(failingMints = 1)
        val client = newClient(transport)

        val first = runCatching { client.status(ScreenSource.BotDesktop) }
        assertTrue("a screen whose socket never opened has no status", first.isFailure)

        val second = client.status(ScreenSource.BotDesktop)

        assertTrue(second.supported)
        assertEquals(
            "the failed gate is forgotten, so a new socket is dialled",
            2,
            transport.opens,
        )
    }

    @Test
    fun `a plugin release that has gone clears every profile's stock lease`() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            // The plugin route is gone, as after a removal; stock still holds what it left behind.
            server.enqueue(MockResponse.Builder().code(404).body("""{"detail":"Not Found"}""").build())
            val transport = ScriptedHostTransport()
            transport.answers[HermesMethod.ProfilesList] = buildJsonObject {
                put(
                    "profiles",
                    buildJsonArray {
                        add(buildJsonObject { put("name", PROFILE) })
                        add(buildJsonObject { put("name", "other") })
                    },
                )
            }
            val client = ScreenHostClient(
                transport = transport,
                api = HermesApiClient(server.url("/"), OkHttpClient()),
                baseUrl = server.url("/").toString(),
                profile = PROFILE,
                jpegDecoder = RfbJpegDecoder { null },
            )

            val lease = client.releaseAny(ScreenSource.HostDesktop)

            assertEquals(ScreenLease.Holder.Agent, lease.holder)
            assertEquals(
                "every other Profile first, then this one last: its lease is the answer",
                listOf("other", PROFILE),
                transport.releasedProfiles,
            )
            val request = server.takeRequest()
            assertEquals("POST", request.method)
            assertEquals("/api/plugins/hermex-screen/lease/release", request.url.encodedPath)
        } finally {
            server.close()
        }
    }

    @Test
    fun `a start sends display start for this profile`() = runTest {
        val transport = ScriptedHostTransport()
        val client = newClient(transport)

        client.start(ScreenSource.BotDesktop)

        assertEquals(listOf(HermesMethod.DisplayStart), transport.sent)
        assertEquals("{\"profile\":\"work\"}", transport.callParams.single().toString())
    }

    @Test
    fun `a refused start carries the host's own words`() = runTest {
        val transport = ScriptedHostTransport()
        transport.failures[HermesMethod.DisplayStart] = buildJsonObject {
            put("code", 5300)
            put("message", "Not enough memory to start the desktop")
            put("data", buildJsonObject { put("code", "start_refused") })
        }
        val client = newClient(transport)

        val failure = runCatching { client.start(ScreenSource.BotDesktop) }.exceptionOrNull()

        val refusal = failure as? ScreenRefusal
        assertEquals("5300", refusal?.failure?.code?.toString())
        assertEquals("start_refused", refusal?.failure?.refusal)
        assertEquals("Not enough memory to start the desktop", refusal?.failure?.message)
    }

    @Test
    fun `a stop sends display stop with force only when forced`() = runTest {
        val transport = ScriptedHostTransport()
        val client = newClient(transport)

        client.stop(ScreenSource.BotDesktop, force = false)
        client.stop(ScreenSource.BotDesktop, force = true)

        assertEquals(listOf(HermesMethod.DisplayStop, HermesMethod.DisplayStop), transport.sent)
        assertEquals("{\"profile\":\"work\"}", transport.callParams[0].toString())
        assertEquals(
            "{\"profile\":\"work\",\"force\":true}",
            transport.callParams[1].toString(),
        )
    }

    @Test
    fun `a removal asks plugins manage to remove hermex-screen from this profile`() = runTest {
        val transport = ScriptedHostTransport()
        val client = newClient(transport)

        client.removePlugin()

        assertEquals(listOf(HermesMethod.PluginsManage), transport.sent)
        assertEquals(
            "{\"action\":\"remove\",\"profile\":\"work\",\"name\":\"hermex-screen\"}",
            transport.lastParams[HermesMethod.PluginsManage]?.toString(),
        )
    }

    private fun newClient(transport: ChatHostTransport) = ScreenHostClient(
        transport = transport,
        api = HermesApiClient(baseUrl = SERVER.toHttpUrl(), client = OkHttpClient()),
        baseUrl = SERVER,
        profile = PROFILE,
        jpegDecoder = RfbJpegDecoder { null },
    )

    /**
     * A host socket that answers `display.status` with a running screen, and can be told to fail
     * its next mint or to refuse the next write, as a socket that has just closed does.
     */
    private class ScriptedHostTransport(
        private var failingMints: Int = 0,
    ) : ChatHostTransport {
        var opens: Int = 0
            private set
        var refuseNextWrite: Boolean = false
        val sent = mutableListOf<String>()

        /** The last params each method carried, and every call's, in order. */
        val lastParams = mutableMapOf<String, JsonObject>()
        val callParams = mutableListOf<JsonObject>()

        /** What a call answers, when the default status reply is not what it is. */
        val answers = mutableMapOf<String, JsonObject>()

        /** What a call refuses with, as the host's JSON-RPC `error` object, keyed by method. */
        val failures = mutableMapOf<String, JsonObject>()

        /** The Profile each `display.lease.release` named, in the order the calls went. */
        val releasedProfiles = mutableListOf<String>()

        override val state: HermesTransportState = HermesTransportState.Disconnected
        override val capabilities: HermesCapabilities = HermesCapabilities.Unknown
        override val lastFrameAtMillis: Long = 0L

        override fun open(listener: ChatHostTransport.Listener) {
            opens += 1
            if (failingMints > 0) {
                failingMints -= 1
                listener.onFailure("the server did not hand out a socket ticket.")
                return
            }
            listener.onState(
                HermesTransportState.Ready(replayEpoch = "epoch-1", canonicalSessions = false),
            )
        }

        override fun send(
            method: String,
            params: JsonObject,
            onResponse: ((HermesServerFrame) -> Unit)?,
        ): Long? {
            if (refuseNextWrite) {
                refuseNextWrite = false
                return null
            }
            sent += method
            lastParams[method] = params
            callParams += params
            if (method == HermesMethod.DisplayLeaseRelease) {
                releasedProfiles += params["profile"]?.jsonPrimitive?.content.orEmpty()
            }
            onResponse?.invoke(
                failures[method]?.let { error -> HermesServerFrame.Failure(id = 1, error = error) }
                    ?: HermesServerFrame.Response(
                        id = 1,
                        result = answers[method] ?: buildJsonObject {
                            put("supported", true)
                            put("installed", true)
                            put("running", true)
                        },
                    ),
            )
            return 1
        }

        override fun ping(onResponse: ((HermesServerFrame) -> Unit)?): Long? = null

        override fun probe(deadlineMillis: Long): HermesProbeOutcome = HermesProbeOutcome.NOT_OPEN

        override fun close(reason: String) = Unit
    }

    private companion object {
        const val PROFILE = "work"
        const val SERVER = "http://127.0.0.1:9/"
    }
}
