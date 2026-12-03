package com.uzairansar.hermex.ui.chat

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The failure half of a `session.resume` reply, iOS 2.2.0 `HermesChatActivity.readSnapshot`
 * (`:268-281`) and `HermesTurnOutcome(inflight:)` (`HermesTurnOutcome.swift:36-42`): a reattach
 * rebuilds the outcome row and its Retry from `inflight`, clears both when the host keeps no
 * error, and never carries the live-only notice.
 */
class HermesTurnOutcomeReattachTest {

    @Test
    fun aReattachRebuildsTheOutcomeRowAndItsRetryFromInflight() {
        val reply = obj(
            """
            {"session_id":"session-1","subscription_id":"sub-1","running":false,
             "turn_started_at":1772530000.5,
             "inflight":{"user":"run the tests","started_at":1772530000.5,
                         "error":"429 from provider",
                         "error_surface":{"layer":"provider","code":"rate_limit","retryable":true,
                                          "provider":"anthropic"}}}
            """.trimIndent(),
        )

        val state = ChatUiState().withRetainedFailure(reply)

        assertTrue("the card draws again after the reattach", state.showsTurnOutcome)
        assertEquals("429 from provider", state.turnOutcome?.error)
        assertEquals("anthropic", state.turnOutcome?.surface?.provider)
        assertEquals("The model provider is rate-limiting requests", state.turnOutcome?.titleKey)
        assertEquals("run the tests", state.retryPrompt)
        assertTrue(state.offersTurnRetry)
    }

    @Test
    fun aSnapshotWithNoInflightClearsTheRowTheHostDropped() {
        val stale = ChatUiState().withRetainedFailure(
            obj("""{"inflight":{"user":"try again","error":"boom","recoverable":true}}"""),
        )
        assertNotNull(stale.turnOutcome)

        // A success, a Stop, or a turn the host has since cleared: no `inflight` at all.
        val cleared = stale.withRetainedFailure(obj("""{"session_id":"session-1","running":false}"""))

        assertNull(cleared.turnOutcome)
        assertNull(cleared.retryPrompt)
        assertFalse(cleared.showsTurnOutcome)
        assertFalse(cleared.offersTurnRetry)
    }

    @Test
    fun anInflightWithoutAnErrorIsNoFailure() {
        // Present-but-null is not a failure: `inflight` exists, its `error` is JSON null.
        val explicitNull = ChatUiState()
            .copy(turnOutcome = HermesTurnOutcome(error = "boom"), retryPrompt = "try again")
            .withRetainedFailure(
                obj("""{"inflight":{"user":"try again","started_at":1772530000.5,"error":null}}"""),
            )

        assertNull(explicitNull.turnOutcome)
        assertNull(explicitNull.retryPrompt)

        // The same null without the `user` key beside it, and a JSON null for `inflight` itself.
        assertNull(ChatUiState().withRetainedFailure(obj("""{"inflight":{"error":null}}""")).turnOutcome)
        assertNull(ChatUiState().withRetainedFailure(obj("""{"inflight":null}""")).turnOutcome)
        assertNull(ChatUiState().withRetainedFailure(null).turnOutcome)
    }

    @Test
    fun aRetainedFailureWithoutThePromptOffersNoRetryButton() {
        // The host kept the failure but no `inflight.user`: iOS has no `retryTarget`, so the
        // card shows the error alone rather than a button that would fail on tap.
        val state = ChatUiState().withRetainedFailure(
            obj("""{"inflight":{"user":"   ","error":"boom","recoverable":true}}"""),
        )

        assertTrue(state.showsTurnOutcome)
        assertNull(state.retryPrompt)
        assertFalse(state.offersTurnRetry)
        assertFalse(state.mayRetryTurn)
    }

    @Test
    fun aFreshOutcomeOffersNoRetryWhenTheHostSaysRetryingCannotHelp() {
        val state = ChatUiState().withRetainedFailure(
            obj(
                """
                {"inflight":{"user":"run the tests","error":"context overflow",
                             "error_surface":{"layer":"provider","code":"context_overflow","retryable":false}}}
                """.trimIndent(),
            ),
        )

        assertEquals("The conversation is too long for this model", state.turnOutcome?.titleKey)
        assertFalse(state.offersTurnRetry)
        assertFalse(state.mayRetryTurn)
    }

    @Test
    fun retryActsOnlyWhileTheSocketIsAttached() {
        val retained = ChatUiState().withRetainedFailure(
            obj("""{"inflight":{"user":"run the tests","error":"boom","recoverable":true}}"""),
        )

        // iOS `mayRetryHermesTurn` needs `connectionState == .connected` as well as a target.
        assertTrue(retained.offersTurnRetry)
        assertFalse(retained.mayRetryTurn)
        assertFalse(retained.copy(hostAttached = true, isStreaming = true).mayRetryTurn)
        assertFalse(retained.copy(hostAttached = true, isViewingCachedData = true).mayRetryTurn)
        assertFalse(retained.copy(hostAttached = true, isRunningSessionAction = true).mayRetryTurn)
        assertTrue(retained.copy(hostAttached = true).mayRetryTurn)
    }

    @Test
    fun theLiveOnlyNoticeSurvivesTheSnapshotAndTheNextTurnClearsIt() {
        val live = ChatUiState().copy(
            turnOutcome = HermesTurnOutcome(error = "boom"),
            turnNotice = HermesTurnOutcome(billingUrl = "https://billing.example.com/pay"),
            retryPrompt = "run the tests",
        )

        // A continuous reattach keeps the notice (iOS `HermesChatActivity.notice`): it is not
        // in the snapshot, and `withRetainedFailure` must leave it alone.
        val reattached = live.withRetainedFailure(
            obj("""{"inflight":{"user":"run the tests","error":"boom","recoverable":true}}"""),
        )

        assertEquals("https://billing.example.com/pay", reattached.turnNotice?.billingUrl)
        assertEquals("run the tests", reattached.retryPrompt)
    }

    private fun obj(json: String): JsonObject = Json.parseToJsonElement(json) as JsonObject
}
