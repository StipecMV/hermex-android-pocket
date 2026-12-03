package com.uzairansar.hermex.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ForkOriginTest {
    @Test
    fun aForkNamesItsParent() {
        val origin = requireNotNull(
            ForkOrigin.resolve(
                sessionSource = "fork",
                parentSessionId = "s-parent",
                parent = ForkOrigin.Parent("Release checklist"),
            ),
        )

        assertEquals("s-parent", origin.parentSessionId)
        assertEquals("Release checklist", origin.parent?.title)
    }

    @Test
    fun theSourceIsTrimmedAndLowercased() {
        assertEquals(
            "s-parent",
            ForkOrigin.parentSessionIdOf(sessionSource = "  FoRk\n", parentSessionId = " s-parent "),
        )
    }

    @Test
    fun agentChildSessionsAreNotForks() {
        // Subagents, cron and CLI /new share a parent id but never stamped "fork".
        assertNull(ForkOrigin.parentSessionIdOf(sessionSource = "subagent", parentSessionId = "s-parent"))
        assertNull(ForkOrigin.resolve(sessionSource = "subagent", parentSessionId = "s-parent", parent = null))
        assertNull(ForkOrigin.parentSessionIdOf(sessionSource = null, parentSessionId = "s-parent"))
    }

    @Test
    fun aForkWithoutAParentIdHasNoRow() {
        assertNull(ForkOrigin.parentSessionIdOf(sessionSource = "fork", parentSessionId = null))
        assertNull(ForkOrigin.parentSessionIdOf(sessionSource = "fork", parentSessionId = "   "))
    }

    @Test
    fun anUncachedParentStillGetsARow() {
        val origin = requireNotNull(
            ForkOrigin.resolve(sessionSource = "fork", parentSessionId = "s-parent", parent = null),
        )

        assertEquals("s-parent", origin.parentSessionId)
        assertNull(origin.parent)
    }
}
