package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.core.model.ProfileSummary
import com.uzairansar.hermex.ui.bots.HermesChatPolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Issue #641: a Bot Chat must not show the composer's Profile chip or the message sheet's
 * history actions (Regenerate / Edit / Fork); a normal session keeps all of them.
 */
class BotChatPolicyGatesTest {

    @Test
    fun aBotChatHidesTheProfileControlWhileANormalChatKeepsIt() {
        val profiles = listOf(
            ProfileSummary(name = "personal"),
            ProfileSummary(name = "work"),
        )

        val botChat = ChatUiState(
            sessionTitle = "Bot Chat",
            isHostSessionCanonical = true,
            profileOptions = profiles,
        )
        assertFalse("a Bot Chat picks no profile", botChat.showsProfileControl)
        assertEqualsPolicy(HermesChatPolicy.BotChat, botChat.chatPolicy)

        val botChatWithProfileSuffix = ChatUiState(
            sessionTitle = "Bot Chat \u00b7 personal",
            isHostSessionCanonical = true,
            profileOptions = profiles,
        )
        assertFalse("a Bot Chat · <profile> title is a Bot Chat too", botChatWithProfileSuffix.showsProfileControl)

        val normalChat = ChatUiState(
            sessionTitle = "Overiť CI po bug fixoch",
            isHostSessionCanonical = false,
            profileOptions = profiles,
        )
        assertTrue("a normal chat with more than one profile keeps the Profile chip", normalChat.showsProfileControl)
        assertEqualsPolicy(HermesChatPolicy.Session, normalChat.chatPolicy)
    }

    @Test
    fun aBotChatOffersNoHistoryActionsWhileANormalChatOffersAllThree() {
        val botChat = MessageActionPolicy.rows(HermesChatPolicy.BotChat)
        assertFalse("no Regenerate in a Bot Chat", botChat.regenerate)
        assertFalse("no Edit in a Bot Chat", botChat.edit)
        assertFalse("no Fork in a Bot Chat", botChat.fork)

        val session = MessageActionPolicy.rows(HermesChatPolicy.Session)
        assertTrue("Regenerate in a normal chat", session.regenerate)
        assertTrue("Edit in a normal chat", session.edit)
        assertTrue("Fork in a normal chat", session.fork)
    }

    private fun assertEqualsPolicy(expected: HermesChatPolicy, actual: HermesChatPolicy) {
        assertTrue("expected $expected but was $actual", expected == actual)
    }
}
