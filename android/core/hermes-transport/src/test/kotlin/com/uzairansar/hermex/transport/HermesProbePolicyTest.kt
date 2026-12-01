package com.uzairansar.hermex.transport

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The probe's frame and deadline, as iOS `HermesGateway.probe()` sends them (#1372). */
class HermesProbePolicyTest {
    @Test
    fun theDeadlineIsIosEightSeconds() {
        assertEquals(8_000L, HermesProbePolicy.DEADLINE_MILLIS)
    }

    @Test
    fun theProbeFrameCarriesTheStringIdAndEmptyParams() {
        val frame = HermesProbePolicy.probeFrame()

        assertEquals(
            """{"jsonrpc":"2.0","id":"probe","method":"gateway.ping","params":{}}""",
            frame,
        )
    }

    @Test
    fun onlyAHandshakenSocketMayBeProbed() {
        assertTrue(HermesProbePolicy.mayProbe(HermesTransportState.Ready("epoch", canonicalSessions = false)))
        assertTrue(HermesProbePolicy.mayProbe(HermesTransportState.Attached("work", "s-1")))
        assertFalse(HermesProbePolicy.mayProbe(HermesTransportState.Connecting))
        assertFalse(HermesProbePolicy.mayProbe(HermesTransportState.Disconnected))
    }
}
