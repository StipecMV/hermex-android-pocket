package com.uzairansar.hermex.ui.bots

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BotRosterNewChatTest {
    @Test
    fun bothEntriesWhenNewBotAndGroupChatAreOffered() {
        val entries = BotRosterNewChat.entries(hasNewBot = true, canCreateRoom = true)

        assertEquals(
            listOf(
                BotRosterNewChat.Entry("New Bot", "bots_new_chat_menu_new_bot"),
                BotRosterNewChat.Entry("New Group Chat", "bots_new_chat_menu_new_group_chat"),
            ),
            entries,
        )
    }

    @Test
    fun onlyNewBotWhenGroupChatIsUnavailable() {
        assertEquals(
            listOf(BotRosterNewChat.Entry("New Bot", "bots_new_chat_menu_new_bot")),
            BotRosterNewChat.entries(hasNewBot = true, canCreateRoom = false),
        )
    }

    @Test
    fun onlyNewGroupChatWhenNewBotIsUnavailable() {
        assertEquals(
            listOf(BotRosterNewChat.Entry("New Group Chat", "bots_new_chat_menu_new_group_chat")),
            BotRosterNewChat.entries(hasNewBot = false, canCreateRoom = true),
        )
    }

    @Test
    fun noEntriesWhenNeitherIsOffered() {
        assertTrue(BotRosterNewChat.entries(hasNewBot = false, canCreateRoom = false).isEmpty())
    }
}
