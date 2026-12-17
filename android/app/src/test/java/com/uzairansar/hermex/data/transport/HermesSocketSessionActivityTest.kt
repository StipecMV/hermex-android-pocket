package com.uzairansar.hermex.data.transport

import com.uzairansar.hermex.data.repository.HermesActiveWaiting
import com.uzairansar.hermex.data.repository.HermesLiveStatus
import com.uzairansar.hermex.data.repository.HermesSessionActivityResult
import com.uzairansar.hermex.transport.HermesMethod
import com.uzairansar.hermex.transport.HermesServerFrame
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Test

class HermesSocketSessionActivityTest {
    @Test
    fun sendsActiveListAndReadsWorkingAndWaitingStates() = runTest {
        val fake = FakeChatHostTransport()
        fake.answer = { method, id ->
            if (method == HermesMethod.SessionActiveList) {
                HermesServerFrame.Response(
                    id = id,
                    result = buildJsonObject {
                        put(
                            "sessions",
                            JsonArray(
                                listOf(
                                    buildJsonObject {
                                        put("id", "rt-1")
                                        put("session_key", "open")
                                        put("status", "working")
                                    },
                                    buildJsonObject {
                                        put("id", "rt-2")
                                        put("session_key", "other")
                                        put("status", "waiting")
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
        val activity = HermesSocketSessionActivity(openTransport = { fake }, timeoutMillis = 5_000)
        val deferred = async { activity.read() }
        runCurrent()
        fake.ready()

        assertEquals(
            HermesSessionActivityResult.Ready(
                states = mapOf("open" to HermesLiveStatus.Working, "other" to HermesLiveStatus.Waiting),
                waiting = listOf(HermesActiveWaiting("other", "rt-2")),
            ),
            deferred.await(),
        )
        assertEquals(HermesMethod.SessionActiveList, fake.sentOf(HermesMethod.SessionActiveList)?.method)
        assertEquals(1, fake.closed)
    }

    @Test
    fun aHostWithoutTheMethodReportsUnsupported() = runTest {
        val fake = FakeChatHostTransport()
        fake.answer = { method, id ->
            if (method == HermesMethod.SessionActiveList) {
                HermesServerFrame.Failure(
                    id = id,
                    error = buildJsonObject { put("code", -32601); put("message", "Method not found") },
                )
            } else {
                null
            }
        }
        val activity = HermesSocketSessionActivity(openTransport = { fake }, timeoutMillis = 5_000)
        val deferred = async { activity.read() }
        runCurrent()
        fake.ready()

        assertEquals(HermesSessionActivityResult.Unsupported, deferred.await())
        assertEquals(1, fake.closed)
    }
}
