package com.uzairansar.hermex.transport

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HermesReplayWindowTest {
    @Test
    fun aFreshEventIsNotADuplicate() {
        val window = HermesReplayWindow()

        assertFalse(window.isDuplicate(1))
        assertEquals(1, window.adopt(1))
    }

    @Test
    fun aReplayedEventIsDropped() {
        val window = HermesReplayWindow()
        window.adopt(7)

        assertTrue(window.isDuplicate(7))
        assertTrue(window.isDuplicate(6))
        assertFalse(window.isDuplicate(8))
    }

    @Test
    fun theWatermarkOnlyMovesForward() {
        val window = HermesReplayWindow(10)

        assertEquals(10, window.adopt(4))
        assertEquals(12, window.adopt(12))
    }

    @Test
    fun anUnnumberedEventIsNeverDropped() {
        val window = HermesReplayWindow(5)

        assertFalse(window.isDuplicate(null))
        assertEquals(5, window.adopt(null))
    }

    @Test
    fun aRebuildStartsFromZero() {
        val window = HermesReplayWindow()
        window.adopt(9)
        window.reset()

        assertEquals(0, window.lastSeen)
        assertFalse(window.isDuplicate(1))
    }
}
