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
}
