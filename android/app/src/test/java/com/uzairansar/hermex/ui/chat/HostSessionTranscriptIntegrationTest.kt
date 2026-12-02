package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.data.transport.FakeChatHostTransport
import com.uzairansar.hermex.data.transport.HostChatSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The two halves of F4 joined the way production joins them (#19 feeds #20): a session's events
 * go straight into the transcript, so a mid-turn reconnect has to survive both replay filters
 * without the row growing a second copy of what it already streamed.
 */
class HostSessionTranscriptIntegrationTest {

    private val scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher())
    private val transport = FakeChatHostTransport()
    private val session = HostChatSession(transport, scope, retryDelay = {})
    private val transcript = HostTranscriptStream()
    private val appended = mutableListOf<String>()

    init {
        scope.launch {
            session.events.collect { event ->
                transcript.apply(event).forEach { change ->
                    if (change is HostTranscriptChange.Append) appended += change.text
                }
            }
        }
        scope.launch { session.open("session-1", "personal") }
        transport.ready(canonical = true)
    }

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun aReconnectMidTurnDoesNotDoubleTheStreamedText() {
        transport.emphasisDelta("Hel", seq = 1)
        transport.emphasisDelta("lo", seq = 2)
        assertEquals("Hello", transcript.liveText)

        transport.drop("socket failure")
        transport.ready(epoch = "epoch-2")

        // The host answers the resumed stream with the events the transcript already applied.
        transport.emphasisDelta("Hel", seq = 1)
        transport.emphasisDelta("lo", seq = 2)
        transport.emphasisDelta(" world", seq = 3)

        assertEquals("Hello world", transcript.liveText)
        assertEquals(listOf("Hel", "lo", " world"), appended)
        assertEquals(3, transcript.lastSeen)
    }
}
