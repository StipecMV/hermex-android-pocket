package com.uzairansar.hermex.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ports `BotConnectionVersionTests.testOnlyAReadableReleaseOlderThanTheMinimumIsUnsupported` (iOS `HermesCompatibility`, #626/#380). */
class HermesCompatibilityTest {
    @Test
    fun onlyAReadableReleaseOlderThanTheMinimumIsUnsupported() {
        val rows = listOf(
            "0.21.2" to false, "0.21.2+canary.20260928T071354Z" to false, "0.9.99" to false, "0.20.10" to false,
            "0.21.3" to true, "0.21.10" to true, "0.22.0" to true, "1.0.0" to true, "0.21.3.1" to true,
            null to true, "" to true, "dev" to true, "0.21" to true,
        )
        for ((version, supported) in rows) {
            assertEquals(version ?: "missing", supported, HermesCompatibility.isSupported(version))
        }
    }

    @Test
    fun releaseReadsTheLeadingThreeNumbersOnly() {
        assertEquals(listOf(0, 21, 4), HermesCompatibility.release("0.21.4+canary"))
        assertEquals(listOf(0, 21, 3), HermesCompatibility.release("0.21.3.1"))
        assertEquals(null, HermesCompatibility.release("0.21"))
        assertEquals(null, HermesCompatibility.release("dev"))
        assertEquals(null, HermesCompatibility.release(null))
    }

    @Test
    fun theMinimumIsSupported() {
        assertTrue(HermesCompatibility.isSupported(HermesCompatibility.minimumVersion))
    }
}
