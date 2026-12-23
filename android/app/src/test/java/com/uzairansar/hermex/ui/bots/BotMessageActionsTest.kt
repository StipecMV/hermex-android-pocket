package com.uzairansar.hermex.ui.bots

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Room message actions (iOS `BotMessageActions.items` + `BotRoomView.actions`): Copy on any
 * non-blank message, Reply first when the reader can answer.
 */
class BotMessageActionsTest {
    @Test
    fun `a non-blank message offers Copy with the iOS title and symbol`() {
        assertEquals(
            listOf(BotMessageAction(BotMessageActionKind.Copy, "Copy", "doc.on.doc")),
            BotMessageActions.copyItems("Hello room"),
        )
    }

    @Test
    fun `an empty or whitespace-only message offers no Copy`() {
        assertTrue(BotMessageActions.copyItems(null).isEmpty())
        assertTrue(BotMessageActions.copyItems("").isEmpty())
        assertTrue(BotMessageActions.copyItems("   \n\t ").isEmpty())
    }

    @Test
    fun `the room menu puts Reply before Copy when both apply`() {
        assertEquals(
            listOf(
                BotMessageAction(BotMessageActionKind.Reply, "Reply", "arrowshape.turn.up.left"),
                BotMessageAction(BotMessageActionKind.Copy, "Copy", "doc.on.doc"),
            ),
            BotMessageActions.items("Reply text", offersReply = true),
        )
    }

    @Test
    fun `a message that cannot be replied to still offers Copy`() {
        assertEquals(
            listOf(BotMessageAction(BotMessageActionKind.Copy, "Copy", "doc.on.doc")),
            BotMessageActions.items("System text", offersReply = false),
        )
    }

    @Test
    fun `a blank non-replyable message has no menu at all`() {
        assertTrue(BotMessageActions.items("  ", offersReply = false).isEmpty())
        assertEquals(
            "Reply is still offered even when the text is blank",
            listOf(BotMessageActionKind.Reply),
            BotMessageActions.items("  ", offersReply = true).map { it.kind },
        )
    }
}
