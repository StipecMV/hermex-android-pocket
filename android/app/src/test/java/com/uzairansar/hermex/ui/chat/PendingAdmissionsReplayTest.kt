package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.data.transport.FakeChatHostTransport
import com.uzairansar.hermex.data.transport.HostChatSession
import com.uzairansar.hermex.transport.HermesMethod
import com.uzairansar.hermex.transport.HermesServerFrame
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The `pending` projection's replay path (#235): the attach snapshot is the only thing that
 * carries a host's queue and a turn it lost across a restart, so a reattach must hand the chat
 * a fresh one — including after an app kill, when no event ever reached this process.
 */
class PendingAdmissionsReplayTest {

    private val scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher())
    private val transport = FakeChatHostTransport()
    private val session = HostChatSession(transport, scope, retryDelay = {})
    private val snapshots = mutableListOf<JsonObject>()

    init {
        // The collector starts before the attach so the resume reply's snapshot is not missed.
        scope.launch { session.attachSnapshots.collect { snapshot -> snapshots += snapshot } }
        transport.answer = { method, id ->
            when (method) {
                HermesMethod.SessionResume -> HermesServerFrame.Response(
                    id = id,
                    result = buildJsonObject {
                        put("session_id", FakeChatHostTransport.SESSION_ID)
                        put("subscription_id", FakeChatHostTransport.SUBSCRIPTION_ID)
                        put(
                            "pending",
                            buildJsonArray {
                                add(
                                    buildJsonObject {
                                        put("status", "queued")
                                        put("admission_id", "adm-queued")
                                        put("text", "queued on the dashboard")
                                    },
                                )
                                add(
                                    buildJsonObject {
                                        put("status", "unknown")
                                        put("admission_id", "adm-lost")
                                        put("execution_generation", 4)
                                        put("text", "lost across the restart")
                                    },
                                )
                            },
                        )
                    },
                )

                else -> null
            }
        }
        scope.launch { session.open(FakeChatHostTransport.SESSION_ID, "personal") }
        transport.ready(canonical = true)
    }

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun `the attach snapshot carries the queued and lost admissions`() {
        assertEquals(1, snapshots.size)

        val projection = HermesPendingAdmissions.read(snapshots.single()["pending"])

        assertEquals(listOf(QueuedPrompt("adm-queued", "queued on the dashboard")), projection?.queuedPrompts)
        assertEquals(HostLostAdmission("adm-lost", 4, "lost across the restart"), projection?.lostTurn)
    }

    @Test
    fun `a reconnect reads the host's changed pending again`() {
        assertEquals(1, snapshots.size)

        // The host restarted and dropped the socket: its replacement snapshot answers again.
        transport.answer = { method, id ->
            when (method) {
                HermesMethod.SessionResume -> HermesServerFrame.Response(
                    id = id,
                    result = buildJsonObject {
                        put("session_id", FakeChatHostTransport.SESSION_ID)
                        put("subscription_id", FakeChatHostTransport.SUBSCRIPTION_ID)
                        put("pending", buildJsonArray { })
                    },
                )

                else -> null
            }
        }
        transport.drop("socket failure")
        transport.ready(epoch = "epoch-2", canonical = true)

        assertEquals(2, snapshots.size)
        val projection = HermesPendingAdmissions.read(snapshots.last()["pending"])
        assertEquals(emptyList<QueuedPrompt>(), projection?.queuedPrompts)
        assertNull(projection?.lostTurn)
    }
}
