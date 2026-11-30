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
    fun unauthorizedStatusKeepsItsOwnCopy() {
        assertEquals("Unauthorized.", ApiError.Unauthorized.message)
    }
}
