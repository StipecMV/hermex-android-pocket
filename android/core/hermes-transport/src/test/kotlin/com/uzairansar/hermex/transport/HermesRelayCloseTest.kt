package com.uzairansar.hermex.transport

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * A relayed host's close codes (iOS `BotFailure(closeCode:reason:)`, #1907): 4513 with a lasting
 * reason is `.gatewayUnavailable` (not retried), a passing reason and every 4514 are `.transport`.
 */
class HermesRelayCloseTest {
    @Test
    fun `a 4513 with a lasting reason is gateway unavailable`() {
        assertEquals(
            HermesRelayClose.GatewayUnavailable,
            HermesCloseCodes.map(4513, "gateway_unavailable: gateway_inaccessible:profile_parked"),
        )
        assertEquals(HermesRelayClose.GatewayUnavailable, HermesCloseCodes.map(4513, ""))
        assertEquals(HermesRelayClose.GatewayUnavailable, HermesCloseCodes.map(4513, "gateway_unavailable"))
    }

    @Test
    fun `a 4513 with a passing reason reconnects like a lost socket`() {
        for (reason in listOf("dial_failed", "dial_refused", "ticket_unavailable", "gateway_starting", "gateway_draining")) {
            assertEquals(reason, HermesRelayClose.Transport, HermesCloseCodes.map(4513, "gateway_unavailable: $reason"))
            assertEquals(reason, HermesRelayClose.Transport, HermesCloseCodes.map(4513, "gateway_unavailable: $reason:deadline"))
        }
    }

    @Test
    fun `every 4514 belongs to the transport and other codes are not the relays`() {
        assertEquals(HermesRelayClose.Transport, HermesCloseCodes.map(4514, ""))
        assertNull(HermesCloseCodes.map(1000, ""))
        assertNull(HermesCloseCodes.map(1011, "server error"))
    }
}
