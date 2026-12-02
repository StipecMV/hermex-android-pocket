package com.uzairansar.hermex.move

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The host's own title cleaning, ported from `hermes_state_titles.sanitize_title` through
 * `MoveToHermesReconcile.fillTitle` / `suffixed`: whitespace runs collapse to one space, control
 * and invisible characters drop, ends trim, `Untitled` counts as no title, and the cap is 100
 * Unicode scalars.
 */
class MoveToHermesTitleTest {

    @Test
    fun `whitespace runs collapse and ends trim`() {
        assertEquals("Plan the move", MoveToHermesReconcile.sanitized("  Plan \n\t the   move  "))
    }

    @Test
    fun `control and invisible characters drop`() {
        assertEquals("Move to Hermes", MoveToHermesReconcile.sanitized("Move\u0000 to\u200b Hermes\uFEFF"))
    }

    @Test
    fun `a title of only whitespace is none`() {
        assertNull(MoveToHermesReconcile.sanitized("   \n\t "))
    }

    @Test
    fun `the webui's Untitled placeholder is no title`() {
        assertNull(MoveToHermesReconcile.fillTitle("Untitled"))
        assertEquals("Untitled chat", MoveToHermesReconcile.fillTitle("Untitled chat"))
    }

    @Test
    fun `a title over the cap is cut at 100 scalars`() {
        val title = "a".repeat(150)

        val filled = MoveToHermesReconcile.fillTitle(title)

        assertEquals(100, filled?.codePointCount(0, filled.length))
    }

    @Test
    fun `the cap counts scalars, not surrogate pairs`() {
        val emoji = "\uD83D\uDE00"
        val title = emoji.repeat(150)

        val filled = MoveToHermesReconcile.fillTitle(title)

        assertEquals(100, filled?.codePointCount(0, filled.length))
        assertEquals(emoji.repeat(100), filled)
    }

    @Test
    fun `the suffix keeps the whole title under the cap`() {
        val title = "b".repeat(120)

        val suffixed = MoveToHermesReconcile.suffixed(title, "a1b2c3d4")

        assertEquals(100, suffixed.codePointCount(0, suffixed.length))
        assertEquals(true, suffixed.endsWith(" (b2c3d4)"))
    }

    @Test
    fun `the suffix names the last six characters of the id`() {
        assertEquals("Chat (b2c3d4)", MoveToHermesReconcile.suffixed("Chat", "a1b2c3d4"))
    }

    @Test
    fun `a short title keeps its whole text before the suffix`() {
        assertEquals("Chat (b2c3d4)", MoveToHermesReconcile.suffixed("  Chat  ", "a1b2c3d4"))
    }
}
