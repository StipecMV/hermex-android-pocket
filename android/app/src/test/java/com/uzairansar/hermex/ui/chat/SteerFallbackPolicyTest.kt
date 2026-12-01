package com.uzairansar.hermex.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Test

class SteerFallbackPolicyTest {
    @Test
    fun theReasonIsKeptAndTheQueueExplained() {
        assertEquals(
            "steering unsupported Queued for the next turn; the run keeps going.",
            SteerFallbackPolicy.notice("steering unsupported"),
        )
    }

    @Test
    fun aBlankReasonFallsBackToTheDefaultCopy() {
        assertEquals(
            "The active response could not be steered. Queued for the next turn; the run keeps going.",
            SteerFallbackPolicy.notice("   "),
        )
        assertEquals(
            "The active response could not be steered. Queued for the next turn; the run keeps going.",
            SteerFallbackPolicy.notice(null),
        )
    }
}
