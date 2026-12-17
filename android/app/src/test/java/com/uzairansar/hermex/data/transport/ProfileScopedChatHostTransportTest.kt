package com.uzairansar.hermex.data.transport

import com.uzairansar.hermex.transport.HermesTransportState
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Each Profile's chat gets its own socket (iOS `HermesConnection.gateway(profile:)`, #1907): the
 * Profile binds the transport the session opens, and a second Profile replaces the first.
 */
class ProfileScopedChatHostTransportTest {

    private val built = mutableListOf<Pair<String, FakeChatHostTransport>>()
    private val transport = ProfileScopedChatHostTransport { profile ->
        FakeChatHostTransport().also { built += profile to it }
    }

    private class Listener : ChatHostTransport.Listener {
        val states = mutableListOf<HermesTransportState>()

        override fun onState(state: HermesTransportState) {
            states += state
        }

        override fun onFrame(frame: com.uzairansar.hermex.transport.HermesServerFrame) = Unit

        override fun onFailure(message: String) = Unit
    }

    @Test
    fun bindingAProfileBuildsAndOpensThatProfilesSocket() {
        transport.bind("work")

        assertEquals(listOf("work"), built.map { it.first })
        assertEquals(HermesTransportState.Disconnected, transport.state)

        transport.open(Listener())

        assertEquals(1, built.single().second.opened)
        assertEquals(HermesTransportState.Connecting, transport.state)
    }

    @Test
    fun theSameProfileKeepsItsSocketAndAnotherProfileReplacesIt() {
        transport.bind("work")
        val listener = Listener()
        transport.open(listener)
        val work = built.single().second

        transport.bind("work")
        assertEquals("the same Profile must not be rebuilt", 1, built.size)
        assertEquals(1, work.opened)

        transport.bind("home")
        assertEquals(listOf("work", "home"), built.map { it.first })
        assertEquals("the replaced Profile's socket must be closed", 1, work.closed)
        assertEquals("profile changed", work.closeReason)
    }

    @Test
    fun theSessionBindsTheProfileBeforeOpening() {
        val scope = kotlinx.coroutines.CoroutineScope(
            kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.test.UnconfinedTestDispatcher(),
        )
        try {
            val session = HostChatSession(transport, scope, retryDelay = {})
            scope.launch { session.open("session-1", "work") }

            assertEquals(listOf("work"), built.map { it.first })
            assertEquals(1, built.single().second.opened)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun callsReachTheBoundProfilesSocket() {
        transport.bind("work")
        val listener = Listener()
        transport.open(listener)
        val work = built.single().second
        work.ready()

        transport.send("session.resume", JsonObject(emptyMap()), null)
        transport.ping()
        transport.probe(1_000)

        assertEquals(listOf("session.resume", "gateway.ping"), work.methods())
        assertEquals(1, work.probes)
        assertTrue(listener.states.contains(HermesTransportState.Ready("epoch-1", true)))
    }
}
