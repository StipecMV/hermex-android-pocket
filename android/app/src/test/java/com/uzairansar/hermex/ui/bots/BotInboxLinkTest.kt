package com.uzairansar.hermex.ui.bots

import com.uzairansar.hermex.core.network.ApiError
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Bots inbox's link state (iOS `BotInbox.Link`, `BotInbox.drop`, `BotConnectionAdvice` and
 * `BotsInboxView`'s error/route advice rows, `BotInbox.swift:368-376,744-766`).
 */
class BotInboxLinkTest {
    @Test
    fun nonRetryableFailuresStopTheLinkAndAskForTheRightFix() {
        val signIn = BotInboxLinkPolicy.afterFailure(
            current = BotInboxLinkState(),
            failure = BotInboxLinkPolicy.failureOf(ApiError.Unauthorized),
            hasRows = false,
            address = "https://hermes.example:9119",
            routeFailures = 0,
        )
        assertEquals(BotInboxLink.Disconnected, signIn.state.link)
        assertTrue(signIn.state.needsSignIn)
        assertFalse(signIn.state.isReconnecting)
        assertEquals("Hermes didn't accept the username or password.", signIn.state.errorMessage)
        assertNull(signIn.state.routeAdvice)

        val blocked = BotInboxLinkPolicy.afterFailure(
            current = BotInboxLinkState(),
            failure = BotInboxLinkPolicy.failureOf(ApiError.Http(403, null)),
            hasRows = false,
            address = "https://hermes.example:9119",
            routeFailures = 0,
        )
        assertFalse(blocked.state.isReconnecting)
        assertEquals(
            "Something in front of Hermes, such as Cloudflare Access, blocked the request.",
            blocked.state.errorMessage,
        )
    }

    @Test
    fun retryableFailuresReconnectAndKeepRows() {
        val update = BotInboxLinkPolicy.afterFailure(
            current = BotInboxLinkState(link = BotInboxLink.Live),
            failure = BotInboxLinkPolicy.failureOf(ApiError.Network(java.io.IOException("timeout"))),
            hasRows = true,
            address = "https://hermes.example:9119",
            routeFailures = 0,
        )
        assertEquals(BotInboxLink.Disconnected, update.state.link)
        assertTrue(update.state.isReconnecting)
        assertNull(update.state.errorMessage)
        assertNull(update.state.routeAdvice)
        assertEquals(1, update.routeFailures)
    }

    @Test
    fun routeAdviceAppearsOnlyAfterThreeRouteFailuresWithoutRows() {
        val failure = BotInboxLinkPolicy.failureOf(ApiError.Http(502, null))
        val address = "https://hermes.example:9119"
        var state = BotInboxLinkState()
        var failures = 0
        repeat(2) {
            val next = BotInboxLinkPolicy.afterFailure(state, failure, hasRows = false, address = address, routeFailures = failures)
            state = next.state
            failures = next.routeFailures
        }
        assertNull(state.routeAdvice)
        assertEquals(2, failures)

        val third = BotInboxLinkPolicy.afterFailure(state, failure, hasRows = false, address = address, routeFailures = failures)
        assertEquals(3, third.routeFailures)
        assertEquals(
            "Your proxy answered, but Hermes didn't. Check that the dashboard is running on the host.",
            third.state.routeAdvice,
        )
        assertEquals(BotInboxLinkAction.Reconnect, third.state.action)

        // A row already on screen never gets route advice: it reconnects over its rows instead.
        val withRows = BotInboxLinkPolicy.afterFailure(
            BotInboxLinkState(),
            failure,
            hasRows = true,
            address = address,
            routeFailures = 2,
        )
        assertNull(withRows.state.routeAdvice)
        assertTrue(withRows.state.isReconnecting)
    }

    @Test
    fun aNonRouteFailureResetsTheRouteFailureCountAndClearsOldAdvice() {
        val before = BotInboxLinkState(routeAdvice = "old advice")
        val next = BotInboxLinkPolicy.afterFailure(
            current = before,
            failure = BotInboxLinkPolicy.failureOf(ApiError.Http(500, null)),
            hasRows = true,
            address = "https://hermes.example:9119",
            routeFailures = 2,
        )
        assertEquals(0, next.routeFailures)
        assertNull(next.state.routeAdvice)
        assertTrue(next.state.isReconnecting)
    }

    @Test
    fun successAndStartDriveTheLinkAndClearAdvice() {
        val connecting = BotInboxLinkPolicy.afterStart(
            BotInboxLinkState(link = BotInboxLink.Disconnected, errorMessage = "boom"),
        )
        assertEquals(BotInboxLink.Connecting, connecting.link)
        assertNull(connecting.errorMessage)

        val live = BotInboxLinkPolicy.afterSuccess()
        assertEquals(BotInboxLink.Live, live.link)
        assertNull(live.errorMessage)
        assertNull(live.routeAdvice)
        assertFalse(live.needsSignIn)
        assertFalse(live.isReconnecting)

        val advice = BotInboxLinkPolicy.afterFailure(
            BotInboxLinkState(link = BotInboxLink.Live),
            BotInboxLinkPolicy.failureOf(ApiError.Http(520, null)),
            hasRows = false,
            address = "https://hermes.example:9119",
            routeFailures = 2,
        )
        assertEquals(
            "Cloudflare can't reach your tunnel. Check that cloudflared and the dashboard are running on the host.",
            advice.state.routeAdvice,
        )
    }

    @Test
    fun statusesMapToTheIosRetryAndRouteRules() {
        assertFalse(BotInboxLinkPolicy.isRetryable(BotInboxFailure.Http(400)))
        assertFalse(BotInboxLinkPolicy.isRetryable(BotInboxFailure.Http(401)))
        assertFalse(BotInboxLinkPolicy.isRetryable(BotInboxFailure.Http(404)))
        assertFalse(BotInboxLinkPolicy.isRetryable(BotInboxFailure.Http(-32601)))
        assertTrue(BotInboxLinkPolicy.isRetryable(BotInboxFailure.Http(408)))
        assertTrue(BotInboxLinkPolicy.isRetryable(BotInboxFailure.Http(429)))
        assertTrue(BotInboxLinkPolicy.isRetryable(BotInboxFailure.Http(502)))
        assertTrue(BotInboxLinkPolicy.isRetryable(BotInboxFailure.Transport()))

        assertTrue(BotInboxLinkPolicy.isRouteFailure(BotInboxFailure.Transport()))
        assertTrue(BotInboxLinkPolicy.isRouteFailure(BotInboxFailure.Http(503)))
        assertTrue(BotInboxLinkPolicy.isRouteFailure(BotInboxFailure.Http(525)))
        assertFalse(BotInboxLinkPolicy.isRouteFailure(BotInboxFailure.Http(500)))
        assertFalse(BotInboxLinkPolicy.isRouteFailure(BotInboxFailure.Http(401)))
    }
}
