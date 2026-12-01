package com.uzairansar.hermex.transport

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HermesReconnectPolicyTest {
    @Test
    fun theFirstAttemptWaitsTheBaseDelay() {
        assertEquals(500L, HermesReconnectPolicy.delayMillis(1))
    }

    @Test
    fun theDelayDoubles() {
        assertEquals(1_000L, HermesReconnectPolicy.delayMillis(2))
        assertEquals(2_000L, HermesReconnectPolicy.delayMillis(3))
        assertEquals(4_000L, HermesReconnectPolicy.delayMillis(4))
    }

    @Test
    fun theDelayIsCapped() {
        assertEquals(30_000L, HermesReconnectPolicy.delayMillis(20))
    }

    @Test
    fun attemptsAreBounded() {
        assertTrue(HermesReconnectPolicy.shouldRetry(1))
        assertTrue(HermesReconnectPolicy.shouldRetry(8))
        assertFalse(HermesReconnectPolicy.shouldRetry(9))
        assertFalse(HermesReconnectPolicy.shouldRetry(0))
    }

    @Test
    fun aForegroundReturnResetsTheBudget() {
        assertEquals(1, HermesReconnectPolicy.attemptAfterForeground())
    }
}
