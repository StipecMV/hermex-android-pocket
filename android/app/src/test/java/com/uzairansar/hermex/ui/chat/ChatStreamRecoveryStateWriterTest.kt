package com.uzairansar.hermex.ui.chat

import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * iOS `setRecoveryStateIfChanged` (cf0e59ce / #296): a write that would not change what the UI
 * shows must not invalidate the view. Android's observation write is a [ChatUiState] emission, so
 * the guard is a dropped update.
 */
class ChatStreamRecoveryStateWriterTest {
    private fun writer(state: ChatUiState): Pair<ChatStreamRecoveryStateWriter, MutableStateFlow<ChatUiState>> {
        val flow = MutableStateFlow(state)
        return ChatStreamRecoveryStateWriter(flow) to flow
    }

    @Test
    fun identicalWriteIsDropped() {
        val (writer, flow) = writer(
            ChatUiState(
                activeStreamRecoveryState = ActiveStreamRecoveryState.Checking,
                notice = ActiveStreamRecoveryState.Checking.label,
            )
        )
        val before = flow.value

        assertFalse(writer.set(ActiveStreamRecoveryState.Checking))

        assertTrue("no emission expected for an unchanged chip", before === flow.value)
        assertEquals(ActiveStreamRecoveryState.Checking, flow.value.activeStreamRecoveryState)
    }

    @Test
    fun meaningfulTransitionEmitsWithItsBanner() {
        val (writer, flow) = writer(ChatUiState())

        assertTrue(writer.set(ActiveStreamRecoveryState.Checking))

        assertEquals(ActiveStreamRecoveryState.Checking, flow.value.activeStreamRecoveryState)
        assertEquals(ActiveStreamRecoveryState.Checking.label, flow.value.notice)
    }

    @Test
    fun clearingTheChipClearsOnlyItsOwnBanner() {
        val (writer, flow) = writer(
            ChatUiState(
                activeStreamRecoveryState = ActiveStreamRecoveryState.Reconnecting,
                notice = ActiveStreamRecoveryState.Reconnecting.label,
            )
        )

        assertTrue(writer.set(ActiveStreamRecoveryState.Idle))

        assertEquals(ActiveStreamRecoveryState.Idle, flow.value.activeStreamRecoveryState)
        assertNull(flow.value.notice)
    }

    @Test
    fun clearingTheChipKeepsAComposerNotice() {
        val (writer, flow) = writer(
            ChatUiState(
                activeStreamRecoveryState = ActiveStreamRecoveryState.Checking,
                notice = "Message failed to send",
            )
        )

        assertTrue(writer.set(ActiveStreamRecoveryState.Idle))

        assertEquals(ActiveStreamRecoveryState.Idle, flow.value.activeStreamRecoveryState)
        assertEquals("Message failed to send", flow.value.notice)
    }

    @Test
    fun alsoBlockThatChangesStateStillEmits() {
        val (writer, flow) = writer(ChatUiState(activeStreamRecoveryState = ActiveStreamRecoveryState.Checking))

        assertTrue(
            writer.set(ActiveStreamRecoveryState.Checking) { it.copy(isStreaming = true) }
        )

        assertTrue(flow.value.isStreaming)
        assertEquals(ActiveStreamRecoveryState.Checking, flow.value.activeStreamRecoveryState)
    }

    @Test
    fun alsoBlockThatChangesNothingDoesNotEmit() {
        val (writer, flow) = writer(
            ChatUiState(
                activeStreamRecoveryState = ActiveStreamRecoveryState.Checking,
                notice = ActiveStreamRecoveryState.Checking.label,
            )
        )

        assertFalse(writer.set(ActiveStreamRecoveryState.Checking) { it })
    }

    @Test
    fun aChipWithoutItsBannerIsNormalizedOnce() {
        val (writer, flow) = writer(ChatUiState(activeStreamRecoveryState = ActiveStreamRecoveryState.Checking))

        assertTrue(writer.set(ActiveStreamRecoveryState.Checking))

        assertEquals(ActiveStreamRecoveryState.Checking.label, flow.value.notice)
        assertFalse(writer.set(ActiveStreamRecoveryState.Checking))
    }

    @Test
    fun repeatedIdleWritesDoNotEmit() {
        val (writer, flow) = writer(ChatUiState())
        val before = flow.value

        assertFalse(writer.set(ActiveStreamRecoveryState.Idle))

        assertTrue(before === flow.value)
    }
}
