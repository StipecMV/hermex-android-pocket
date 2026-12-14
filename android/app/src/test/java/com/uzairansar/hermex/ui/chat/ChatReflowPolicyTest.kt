package com.uzairansar.hermex.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * iOS `da70c38d` (#1514/#415): a rewrap (rotation, a narrower window, a text-size change) holds
 * the reader's place as the same share of the row under the reading line. These tests fail before
 * the port: there was no anchor and a rewrap kept only the raw pixel offset.
 */
class ChatReflowPolicyTest {

    @Test
    fun `the reading line keeps the same share of its row through a rewrap`() {
        // iOS `testReflowKeepsTheReadingLineAtTheSameShareOfItsRow`: the reply is 40% into the row.
        val narrow = listOf(
            ChatReflowRow(index = 0, offset = 0f, size = 100f), // prompt
            ChatReflowRow(index = 1, offset = 108f, size = 200f), // reply
        )
        val anchor = ChatReflowPolicy.anchor(readingLinePx = 188f, isAtTop = false, rows = narrow)

        assertEquals(ChatReflowAnchor(itemIndex = 1, fractionWithinRow = 0.4f), anchor)

        // The reply doubles in height at a new offset: the line belongs 40% into it again.
        val rewrapped = ChatReflowRow(index = 1, offset = 300f, size = 400f)
        val delta = ChatReflowPolicy.deltaPx(anchor!!, rewrapped, readingLinePx = 188f)

        // Wanted offset = 188 - 0.4 * 400 = 28; the row sits at 300, so scroll back 272.
        assertEquals(272f, delta)
        assertEquals(28f, rewrapped.offset - delta)
    }

    @Test
    fun `the anchor is nil at the top and above the first row`() {
        val rows = listOf(ChatReflowRow(index = 0, offset = 16f, size = 200f))

        assertNull(ChatReflowPolicy.anchor(readingLinePx = 40f, isAtTop = true, rows = rows))
        assertNull(ChatReflowPolicy.anchor(readingLinePx = 10f, isAtTop = false, rows = rows))
    }

    @Test
    fun `a rewrap captures the anchor from the old layout and restores against the new one`() {
        val hold = ChatReflowHold()
        // Narrow: prompt then reply, the reader 40% into the reply (reading line 648).
        assertNull(
            hold.onLayout(
                width = 288,
                fontScale = 1f,
                rows = listOf(
                    ChatReflowRow(0, 0f, 400f),
                    ChatReflowRow(1, 408f, 600f),
                ),
                readingLinePx = 648f,
                isAtTop = false,
                isFollowing = false,
                isDragged = false,
            ),
        )

        val wideRows = listOf(ChatReflowRow(0, 0f, 200f), ChatReflowRow(1, 208f, 300f))
        val anchor = hold.onLayout(
            width = 768,
            fontScale = 1f,
            rows = wideRows,
            readingLinePx = 648f,
            isAtTop = false,
            isFollowing = false,
            isDragged = false,
        )

        assertNotNull(anchor)
        assertEquals(1, anchor!!.itemIndex)
        assertEquals(0.4f, anchor.fractionWithinRow, 0.0001f)
        // Wanted offset = 648 - 0.4 * 300 = 528; the row sits at 208, so scroll back 320.
        assertEquals(-320f, ChatReflowPolicy.deltaPx(anchor, wideRows[1], readingLinePx = 648f))
    }

    @Test
    fun `a rewrap yields to following, dragging and the top`() {
        val hold = ChatReflowHold()
        val rows = listOf(ChatReflowRow(0, 0f, 600f))

        hold.onLayout(288, 1f, rows, 100f, isAtTop = false, isFollowing = false, isDragged = false)
        assertNull(hold.onLayout(768, 1f, rows, 100f, isAtTop = false, isFollowing = true, isDragged = false))

        hold.onLayout(288, 1f, rows, 100f, isAtTop = false, isFollowing = false, isDragged = false)
        assertNull(hold.onLayout(768, 1f, rows, 100f, isAtTop = false, isFollowing = false, isDragged = true))

        hold.onLayout(288, 1f, rows, 100f, isAtTop = true, isFollowing = false, isDragged = false)
        assertNull(hold.onLayout(768, 1f, rows, 100f, isAtTop = true, isFollowing = false, isDragged = false))
    }
}
