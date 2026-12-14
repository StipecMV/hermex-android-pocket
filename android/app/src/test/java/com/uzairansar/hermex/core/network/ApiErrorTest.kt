package com.uzairansar.hermex.core.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ApiErrorTest {
    @Test
    fun forbiddenShowsTheServerReasonInsteadOfPasswordCopy() {
        val message = ApiError.Http(
            403,
            """{"error":"Read-only imported sessions cannot be continued from WebUI"}""",
        ).message.orEmpty()

        assertTrue(message.contains("Read-only imported sessions cannot be continued"))
        assertFalse(message.contains("password", ignoreCase = true))
    }

    @Test
    fun forbiddenWithoutABodyStillExplainsPermissions() {
        val message = ApiError.Http(403, null).message.orEmpty()

        assertTrue(message.contains("permissions", ignoreCase = true))
        assertFalse(message.contains("password", ignoreCase = true))
    }

    @Test
    fun oversizedServerMessageIsBoundedWithAnEllipsis() {
        val body = """{"error":"${"x".repeat(400)}"}"""

        val message = ApiError.Http(400, body).message.orEmpty()

        assertTrue(message.endsWith("…"))
        assertTrue(message.length < 260)
    }

    @Test
    fun explainsTheStaleRuntimeConflictInsteadOfAGenericStatus() {
        val body = """{"type":"agent_runtime_stale","agent_update_state":"updated"}"""

        val message = ApiError.Http(409, body).message.orEmpty()

        assertTrue(message.contains("Restart Hermes WebUI"))
        assertFalse(message.contains("HTTP 409"))
    }

    @Test
    fun distinguishesAnUpdateThatIsStillRunning() {
        val body = """{"type":"agent_runtime_stale","agent_update_state":"active"}"""

        assertTrue(ApiError.Http(409, body).message.orEmpty().contains("still updating"))
    }

    @Test
    fun otherConflictsKeepTheirServerMessage() {
        val message = ApiError.Http(409, """{"error":"Session is locked"}""").message.orEmpty()

        assertTrue(message.contains("Session is locked"))
    }

    @Test
    fun aRefusalInFrontOfTheServerIsReportedAsSuchInsteadOfAGenericStatus() {
        // iOS `BotFailure.blocked`: a 401 that is not this app's session comes from something such
        // as Cloudflare Access in front of Hermes, so the copy says so (#170).
        val message = ApiError.Http(401, "<html><body>Access denied</body></html>").message.orEmpty()

        assertTrue(message.contains("in front of the server", ignoreCase = true))
        assertTrue(message.contains("Cloudflare Access"))
        assertFalse(message.contains("HTTP 401"))
    }

    @Test
    fun unauthorizedStatusKeepsItsOwnCopy() {
        assertEquals("Unauthorized.", ApiError.Unauthorized.message)
    }

    @Test
    fun gatewayAndNotFoundErrorsAreServerNeutral() {
        // iOS a8cb5b67 (#1445): Hermes users don't run hermes-webui, so the generic
        // 404/502-504 copy must not name it (nor this port's older Web UI phrasing).
        val notFound = ApiError.Http(404, null).message.orEmpty()
        assertEquals(
            "The server endpoint was not found. Check that the URL points to your configured server.",
            notFound,
        )
        for (code in listOf(502, 503, 504)) {
            val message = ApiError.Http(code, null).message.orEmpty()
            assertEquals(
                "Could not connect to the server. Check that it is running and your network connection is available.",
                message,
            )
            assertFalse(message.contains("hermes-webui", ignoreCase = true))
            assertFalse(message.contains("Web UI", ignoreCase = true))
        }
    }
}
