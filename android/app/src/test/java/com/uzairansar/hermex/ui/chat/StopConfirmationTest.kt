package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.core.model.PendingApproval
import com.uzairansar.hermex.core.model.PendingClarification
import com.uzairansar.hermex.ui.bots.BotCredentialRequest
import com.uzairansar.hermex.ui.bots.BotDesktopTaskRequest
import com.uzairansar.hermex.ui.bots.BotPendingRequest
import com.uzairansar.hermex.ui.bots.BotServerRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The iOS stop-confirmation trigger: Stop asks first only when it would lose something
 * (`ChatView.cancelStream` → `ChatViewModel.stopNeedsConfirmation` → the host turn's
 * `stopNeedsConfirmation`, `HermesChatTurnCoordinator.swift:459`: the host's queued prompt or
 * an open request the stop would deny). A webui session has no host turn, and a Desktop task is
 * carried on by the host anyway, so neither asks.
 */
class StopConfirmationTest {
    private fun serverRequest(pending: BotPendingRequest?) = BotServerRequest(
        id = "req-1",
        method = "approval",
        sessionId = "session-1",
        executionGeneration = null,
        pending = pending,
    )

    @Test
    fun aWebuiSessionNeverAsks() {
        val state = ChatUiState(isHostSessionCanonical = false, pendingApproval = PendingApproval())
        assertFalse(state.stopNeedsConfirmation)
    }

    @Test
    fun aCanonicalSessionWithNoQueuedPromptAndNoRequestStopsImmediately() {
        assertFalse(ChatUiState(isHostSessionCanonical = true).stopNeedsConfirmation)
    }

    @Test
    fun aQueuedPromptAsksFirst() {
        val state = ChatUiState(
            isHostSessionCanonical = true,
            queuedPrompts = listOf(QueuedPrompt(admissionId = "a1", text = "next")),
        )
        assertTrue(state.stopNeedsConfirmation)
        assertTrue(state.stopDiscardsQueuedPrompts)
    }

    @Test
    fun aHostThatHoldsTheQueueStopsWithoutDiscardingTheQueuedPrompt() {
        val state = ChatUiState(
            isHostSessionCanonical = true,
            queuedPrompts = listOf(QueuedPrompt(admissionId = "a1", text = "next")),
            queueHold = false,
        )
        assertFalse(state.stopDiscardsQueuedPrompts)
        assertFalse(state.stopNeedsConfirmation)
    }

    @Test
    fun aHeldQueueShowsThePausedRowWithResume() {
        val state = ChatUiState(isHostSessionCanonical = true, queueHold = true)
        assertEquals(QueuePause(isResuming = false), state.queuePause)
        assertTrue(state.queueHeld)
        assertEquals(QueuePause.ROW_ID, state.queuePause?.id)

        val resuming = state.copy(isResumingQueue = true)
        assertEquals(QueuePause(isResuming = true), resuming.queuePause)
        assertEquals(null, state.copy(queueHold = false).queuePause)
    }

    @Test
    fun anOpenApprovalAsksFirst() {
        val state = ChatUiState(isHostSessionCanonical = true, pendingApproval = PendingApproval())
        assertTrue(state.stopNeedsConfirmation)
    }

    @Test
    fun anOpenClarificationAsksFirst() {
        val state = ChatUiState(isHostSessionCanonical = true, pendingClarification = PendingClarification())
        assertTrue(state.stopNeedsConfirmation)
    }

    @Test
    fun anOpenCredentialRequestAsksFirst() {
        val state = ChatUiState(
            isHostSessionCanonical = true,
            pendingServerRequest = serverRequest(
                BotPendingRequest.Credential(
                    BotCredentialRequest(
                        kind = BotCredentialRequest.Kind.Sudo,
                        requestId = "req-1",
                        envVar = null,
                        prompt = null,
                    ),
                ),
            ),
        )
        assertTrue(state.stopNeedsConfirmation)
    }

    @Test
    fun aDesktopTaskDoesNotAsk() {
        val state = ChatUiState(
            isHostSessionCanonical = true,
            pendingServerRequest = serverRequest(
                BotPendingRequest.DesktopTask(
                    BotDesktopTaskRequest(
                        kind = BotDesktopTaskRequest.Kind.Tour,
                        requestId = "req-1",
                    ),
                ),
            ),
        )
        assertFalse(state.stopNeedsConfirmation)
    }
}
