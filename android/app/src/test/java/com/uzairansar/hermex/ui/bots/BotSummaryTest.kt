package com.uzairansar.hermex.ui.bots

import com.uzairansar.hermex.core.model.ProfilesResponse
import com.uzairansar.hermex.core.network.HermesJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BotSummaryTest {
    @Test
    fun profilePayloadWithoutDescriptionDecodesAndLeavesTheBlurbUnset() {
        val roster = HermesJson.decodeFromString<ProfilesResponse>(
            """{"profiles":[{"name":"review","display_name":"Review","model":"gpt"}]}""",
        )

        val bot = BotRoster.fromProfiles(roster.profiles).single()

        assertEquals("review", bot.id)
        assertEquals("Review", bot.name)
        assertNull(bot.description)
    }

    @Test
    fun profilePayloadWithDescriptionCarriesTheTextToTheRoster() {
        val roster = HermesJson.decodeFromString<ProfilesResponse>(
            """{"profiles":[{"name":"review","display_name":"Review","description":"  Reviews pull requests.  "}]}""",
        )

        val bot = BotRoster.fromProfiles(roster.profiles).single()

        assertEquals("Reviews pull requests.", bot.description)
    }

    @Test
    fun blankDescriptionIsDroppedRatherThanShown() {
        val roster = HermesJson.decodeFromString<ProfilesResponse>(
            """{"profiles":[{"name":"review","description":"   "}]}""",
        )

        assertNull(BotRoster.fromProfiles(roster.profiles).single().description)
    }

    @Test
    fun theRosterCarriesTheProfilesCanonicalChat() {
        val roster = HermesJson.decodeFromString<ProfilesResponse>(
            """
            {"profiles":[{"name":"review","canonical_session":{
              "id":"bot-chat-root","resolved_id":"compressed-tip","last_active":1730000000.5
            }}]}
            """.trimIndent(),
        )

        val bot = BotRoster.fromProfiles(roster.profiles).single()

        assertEquals("bot-chat-root", bot.canonicalChatRoot)
        assertEquals("compressed-tip", bot.canonicalChatTip)
        assertEquals(1730000000.5, requireNotNull(bot.lastActiveAt), 0.001)
    }

    @Test
    fun aProfileWithoutACanonicalChatLeavesTheChatFieldsUnset() {
        val roster = HermesJson.decodeFromString<ProfilesResponse>(
            """{"profiles":[{"name":"review","canonical_session":{"id":"  ","resolved_id":""}}]}""",
        )

        val bot = BotRoster.fromProfiles(roster.profiles).single()

        assertNull(bot.canonicalChatRoot)
        assertNull(bot.canonicalChatTip)
        assertNull(bot.lastActiveAt)
    }
}
