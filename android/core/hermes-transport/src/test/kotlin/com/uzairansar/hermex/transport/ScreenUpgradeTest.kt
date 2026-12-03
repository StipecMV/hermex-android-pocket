package com.uzairansar.hermex.transport

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * The two screen sockets. A bot's own desktop rides `/api/display/ws?display_ticket=`, not
 * `?ticket=` (iOS `HermesREST.swift:861-869`); hermex-screen's rides the dashboard pass as
 * `?ticket=` or `?token=` followed by `?stream_ticket=` (`:872-882`), so the order of the two
 * query items is part of the contract here.
 */
class ScreenUpgradeTest {
    @Test
    fun aBotScreenIsAWssStreamCarryingItsTicketAsDisplayTicket() {
        assertEquals(
            "wss://hp-z6.long-notothen.ts.net:9443/api/display/ws?display_ticket=t-1",
            HermesUpgrade.screenUrl("https://hp-z6.long-notothen.ts.net:9443", "t-1"),
        )
    }

    @Test
    fun aPlainHttpHostGetsAWsSocketAndTheTrailingSlashIsIgnored() {
        assertEquals(
            "ws://192.168.10.20:8787/api/display/ws?display_ticket=t-1",
            HermesUpgrade.screenUrl("http://192.168.10.20:8787/", "t-1"),
        )
    }

    @Test
    fun theBotScreenTicketIsEncodedAndNeverRidesAsBareTicket() {
        val url = HermesUpgrade.screenUrl("https://host", "t 1&2")

        assertEquals("wss://host/api/display/ws?display_ticket=t%201%262", url)
        assertFalse(url.contains("?ticket="))
    }

    @Test
    fun aPluginStreamPutsTheDashboardTicketFirstAndTheStreamTicketSecond() {
        val url = HermesUpgrade.screenPluginUrl("https://host:9443/", HermesUpgradePass.Ticket("dk-1"), "st-1")

        assertEquals(
            "wss://host:9443/api/plugins/hermex-screen/stream?ticket=dk-1&stream_ticket=st-1",
            url,
        )
    }

    @Test
    fun aPageTokenPassRidesAsTokenInTheSameOrder() {
        val url = HermesUpgrade.screenPluginUrl("https://host", HermesUpgradePass.PageToken("p 1"), "st-1")

        assertEquals(
            "wss://host/api/plugins/hermex-screen/stream?token=p%201&stream_ticket=st-1",
            url,
        )
    }

    @Test
    fun bothPluginCredentialsAreEncoded() {
        val url = HermesUpgrade.screenPluginUrl(
            "http://host",
            HermesUpgradePass.Ticket("a b&c"),
            "s t/1",
        )

        assertEquals(
            "ws://host/api/plugins/hermex-screen/stream?ticket=a%20b%26c&stream_ticket=s%20t%2F1",
            url,
        )
    }

    @Test
    fun theQueryNamesAndPathsAreTheHostsOwn() {
        assertEquals("/api/display/ws", HermesUpgrade.SCREEN_PATH)
        assertEquals("/api/plugins/hermex-screen/stream", HermesUpgrade.SCREEN_PLUGIN_PATH)
        assertEquals("display_ticket", HermesUpgrade.SCREEN_TICKET_PARAM)
        assertEquals("stream_ticket", HermesUpgrade.SCREEN_STREAM_TICKET_PARAM)
        assertEquals("ticket", HermesUpgrade.PLUGIN_TICKET_PARAM)
        assertEquals("token", HermesUpgrade.PAGE_TOKEN_PARAM)
    }
}
