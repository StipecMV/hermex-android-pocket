package com.uzairansar.hermex.transport

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HermesUpgradeTest {
    @Test
    fun anHttpsHostGetsAWssSocket() {
        assertEquals(
            "wss://hp-z6.long-notothen.ts.net:9443/api/ws",
            HermesUpgrade.gatewayUrl("https://hp-z6.long-notothen.ts.net:9443", HermesUpgradePass.Ticket("t")),
        )
    }

    @Test
    fun aTrailingSlashIsIgnored() {
        assertEquals(
            "ws://192.168.10.20:8787/api/ws",
            HermesUpgrade.gatewayUrl("http://192.168.10.20:8787/", HermesUpgradePass.Ticket("t")),
        )
    }

    @Test
    fun aTicketRidesAsASubprotocol() {
        val headers = HermesUpgrade.gatewayHeaders(HermesUpgradePass.Ticket("abc"))

        assertEquals("hermes-gateway-v1, hermes-gateway-ticket.abc", headers["Sec-WebSocket-Protocol"])
    }

    @Test
    fun aPageTokenRidesInTheQueryAndOffersNoSubprotocol() {
        val url = HermesUpgrade.gatewayUrl("https://host", HermesUpgradePass.PageToken("p 1"))
        val headers = HermesUpgrade.gatewayHeaders(HermesUpgradePass.PageToken("p 1"))

        assertTrue(url.endsWith("/api/ws?token=p%201"))
        assertTrue(headers.isEmpty())
    }

    @Test
    fun aTicketUrlCarriesNoQuery() {
        val url = HermesUpgrade.gatewayUrl("https://host", HermesUpgradePass.Ticket("abc"))

        assertFalse(url.contains("?"))
    }

    @Test
    fun theTwoTicketEndpointsMatchTheHost() {
        assertEquals("/api/auth/ws-ticket", HermesUpgrade.ticketPath())
        assertEquals(
            "/api/webapp/socket-ticket?socket=gateway&profile=work",
            HermesUpgrade.webappTicketPath("work"),
        )
    }
}
