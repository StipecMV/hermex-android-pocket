package com.uzairansar.hermex.data.transport

import com.uzairansar.hermex.data.repository.HermesHostSetupReply
import com.uzairansar.hermex.data.repository.HermesHostSetupResult
import com.uzairansar.hermex.transport.HermesMethod
import com.uzairansar.hermex.transport.HermesServerFrame
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The session list's `setup.status {profile}` read (#1893). */
class HermesSocketHostSetupTest {
    @Test
    fun sendsSetupStatusForTheProfileAndReadsWhetherAProviderIsConfigured() = runTest {
        val fake = FakeChatHostTransport()
        fake.answer = { method, id ->
            if (method == HermesMethod.SetupStatus) {
                HermesServerFrame.Response(
                    id = id,
                    result = buildJsonObject { put("provider_configured", false) },
                )
            } else {
                null
            }
        }
        val setup = HermesSocketHostSetup(openTransport = { fake }, timeoutMillis = 5_000)
        val deferred = async { setup.read("empty") }
        runCurrent()
        fake.ready()

        assertEquals(HermesHostSetupResult.Ready(providerConfigured = false), deferred.await())
        val sent = fake.sentOf(HermesMethod.SetupStatus)
        assertEquals("empty", (sent?.params?.get("profile") as? JsonPrimitive)?.content)
        assertEquals(1, fake.closed)
    }

    @Test
    fun aHostWithoutTheMethodReportsUnsupported() = runTest {
        val fake = FakeChatHostTransport()
        fake.answer = { method, id ->
            if (method == HermesMethod.SetupStatus) {
                HermesServerFrame.Failure(
                    id = id,
                    error = buildJsonObject { put("code", -32601); put("message", "Method not found") },
                )
            } else {
                null
            }
        }
        val setup = HermesSocketHostSetup(openTransport = { fake }, timeoutMillis = 5_000)
        val deferred = async { setup.read("default") }
        runCurrent()
        fake.ready()

        assertEquals(HermesHostSetupResult.Unsupported, deferred.await())
        assertEquals(1, fake.closed)
    }

    @Test
    fun aReplyWithoutTheFieldReadsAsUnknownAndMissingFieldShowsNothing() {
        assertEquals(false, HermesHostSetupReply.providerConfigured(buildJsonObject { put("provider_configured", false) }))
        assertEquals(true, HermesHostSetupReply.providerConfigured(buildJsonObject { put("provider_configured", true) }))
        assertNull(HermesHostSetupReply.providerConfigured(buildJsonObject { put("ready", true) }))
    }
}
