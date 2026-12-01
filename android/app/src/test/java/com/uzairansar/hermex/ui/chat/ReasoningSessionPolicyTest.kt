package com.uzairansar.hermex.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReasoningSessionPolicyTest {
    @Test
    fun aBlankSessionIsNotSendable() {
        assertNull(ReasoningSessionPolicy.normalized(null))
        assertNull(ReasoningSessionPolicy.normalized(""))
        assertNull(ReasoningSessionPolicy.normalized("   "))
    }

    @Test
    fun aSessionIsTrimmed() {
        assertEquals("session-abc", ReasoningSessionPolicy.normalized("  session-abc "))
    }

    @Test
    fun theLocalMessageMirrorsTheIOSCopy() {
        assertEquals("The server did not provide a session ID.", ReasoningSessionPolicy.MISSING_SESSION_MESSAGE)
    }
}
