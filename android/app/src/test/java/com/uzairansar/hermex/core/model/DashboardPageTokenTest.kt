package com.uzairansar.hermex.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The open dashboard's page-token parser, ported from iOS `HermesREST.pageToken(in:)` (#1314). */
class DashboardPageTokenTest {
    @Test
    fun readsTheSessionTokenTheDashboardPageCarries() {
        val page = """<html><script>window.__HERMES_SESSION_TOKEN__="abc123_XYZ";</script></html>"""

        assertEquals("abc123_XYZ", DashboardPageToken.tokenIn(page))
        assertFalse(DashboardPageToken.withholdsToken(page))
    }

    @Test
    fun aPageWithoutATokenHasNone() {
        assertNull(DashboardPageToken.tokenIn("<html><body>sign in</body></html>"))
        assertNull(DashboardPageToken.tokenIn("""window.__HERMES_SESSION_TOKEN__ = "";"""))
    }

    @Test
    fun aGatewayListenerPageWithholdingItsTokenIsRecognised() {
        val page = """<script>window.__HERMES_AUTH_REQUIRED__=false;</script>"""

        assertNull(DashboardPageToken.tokenIn(page))
        assertTrue(DashboardPageToken.withholdsToken(page))
        assertFalse(DashboardPageToken.withholdsToken("<html>not a dashboard</html>"))
    }
}
