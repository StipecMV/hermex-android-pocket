package com.uzairansar.hermex.data.transport

import com.uzairansar.hermex.data.repository.HermesRosterResult
import com.uzairansar.hermex.transport.HermesMethod
import com.uzairansar.hermex.transport.HermesServerFrame
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Test

class HermesSocketSessionRosterTest {
    @Test
    fun sendsSubagentRosterForTheProfileAndReadsLiveWork() = runTest {
        val fake = FakeChatHostTransport()
        fake.answer = { method, id ->
            if (method == HermesMethod.SubagentRoster) {
                HermesServerFrame.Response(
                    id = id,
                    result = buildJsonObject {
                        put(
                            "sessions",
                            kotlinx.serialization.json.JsonArray(
                                listOf(
                                    buildJsonObject {
                                        put("session_id", "a")
                                        put("subagents", 1)
                                        put("background", 0)
                                    },
                                    buildJsonObject {
                                        put("session_id", "b")
                                        put("subagents", 0)
                                        put("background", 2)
                                    },
                                ),
                            ),
                        )
                    },
                )
            } else {
                null
            }
        }
        val roster = HermesSocketSessionRoster(openTransport = { fake }, timeoutMillis = 5_000)
        val deferred = async { roster.read("work") }
        runCurrent()
        fake.ready()

        assertEquals(HermesRosterResult.Ready(setOf("a", "b")), deferred.await())
        val sent = fake.sentOf(HermesMethod.SubagentRoster)
        assertEquals("work", (sent?.params?.get("profile") as? JsonPrimitive)?.content)
        assertEquals(1, fake.closed)
    }

    @Test
    fun aHostWithoutTheMethodReportsUnsupported() = runTest {
        val fake = FakeChatHostTransport()
        fake.answer = { method, id ->
            if (method == HermesMethod.SubagentRoster) {
                HermesServerFrame.Failure(
                    id = id,
                    error = buildJsonObject { put("code", -32601); put("message", "Method not found") },
                )
            } else {
                null
            }
        }
        val roster = HermesSocketSessionRoster(openTransport = { fake }, timeoutMillis = 5_000)
        val deferred = async { roster.read("work") }
        runCurrent()
        fake.ready()

        assertEquals(HermesRosterResult.Unsupported, deferred.await())
        assertEquals(1, fake.closed)
    }
}
