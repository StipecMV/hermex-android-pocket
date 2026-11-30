package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.core.network.SseEvent
import com.uzairansar.hermex.core.network.ToolStreamEvent
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatStreamContentFenceTest {
    private val done = SseEvent.Done(sessionId = "s1", usage = null, session = null)
    private val title = SseEvent.Title(sessionId = "s1", title = "Post-done title")

    @Test
    fun allowsEveryEventBeforeTerminal() {
        val fence = ChatStreamContentFence()

        assertTrue(fence.allows(SseEvent.Token("hello")))
        fence.observe(SseEvent.Token("hello"))
        assertTrue(fence.allows(SseEvent.Reasoning("thinking")))
    }

    @Test
    fun dropsContentQueuedAfterDone() {
        val fence = ChatStreamContentFence()
        fence.observe(done)

        assertFalse(fence.allows(SseEvent.Token("late")))
        assertFalse(fence.allows(SseEvent.InterimAssistant("late", null)))
        assertFalse(fence.allows(SseEvent.Reasoning("late")))
        assertFalse(
            fence.allows(SseEvent.ToolStarted(ToolStreamEvent(name = "terminal"))),
        )
    }

    @Test
    fun keepsMetadataAfterDone() {
        val fence = ChatStreamContentFence()
        fence.observe(done)

        assertTrue(fence.allows(title))
        assertTrue(fence.allows(SseEvent.Heartbeat))
    }

    @Test
    fun streamEndAlsoClosesTheFence() {
        val fence = ChatStreamContentFence()
        fence.observe(SseEvent.StreamEnd)

        assertFalse(fence.allows(SseEvent.Token("late")))
    }
}
