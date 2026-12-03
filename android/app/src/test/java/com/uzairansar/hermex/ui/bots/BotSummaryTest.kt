package com.uzairansar.hermex.ui.bots

import com.uzairansar.hermex.core.model.ProfilesResponse
import com.uzairansar.hermex.core.network.HermesJson
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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

    @Test
    fun aRowWithNoUiMetaLeavesTheLookUnpinnedUnfiledAndEmpty() {
        val roster = HermesJson.decodeFromString<ProfilesResponse>(
            """{"profiles":[{"name":"review","display_name":"Review"}]}""",
        )

        val bot = BotRoster.fromProfiles(roster.profiles).single()

        assertFalse(bot.pinned)
        assertFalse(bot.hidden)
        assertNull(bot.sectionId)
        assertNull(bot.sectionName)
        assertTrue(bot.look.isEmpty())
        assertNull(bot.lookRevision)
    }

    @Test
    fun theLookBlockSuppliesPinnedHiddenAndTheSection() {
        val roster = HermesJson.decodeFromString<ProfilesResponse>(
            """
            {"profiles":[{"name":"review","ui_meta":{"hermes-bots":{
              "title":"Review","pinned":true,"hidden":true,
              "sectionId":"sec-abc","sectionName":"  Reviews  "
            }},"ui_meta_revisions":{"hermes-bots":7}}]}
            """.trimIndent(),
        )

        val bot = BotRoster.fromProfiles(roster.profiles).single()

        assertTrue(bot.pinned)
        assertTrue(bot.hidden)
        assertEquals("sec-abc", bot.sectionId)
        assertEquals("Reviews", bot.sectionName)
        assertEquals(7, bot.lookRevision)
    }

    @Test
    fun aDesktopOnlyKeySurvivesTheRosterRoundTrip() {
        val row =
            """
            {"profiles":[{"name":"review","ui_meta":{"hermes-bots":{
              "title":"Review","pinned":true,"imageKind":"photo","accent":"#ff8800",
              "nested":{"order":2,"tags":["a","b"]}
            }}}]}
            """.trimIndent()
        val roster = HermesJson.decodeFromString<ProfilesResponse>(row)

        val bot = BotRoster.fromProfiles(roster.profiles).single()

        assertEquals("photo", (bot.look["imageKind"] as JsonPrimitive).content)
        // The whole block is kept, not a reconstruction: re-encoding the carried look equals
        // the block the host sent, so a later whole-block write cannot drop a Desktop key.
        val carried = Json.encodeToString(JsonObject.serializer(), bot.look)
        val original = HermesJson.parseToJsonElement(
            """{"title":"Review","pinned":true,"imageKind":"photo","accent":"#ff8800","nested":{"order":2,"tags":["a","b"]}}""",
        )
        assertEquals(original, HermesJson.parseToJsonElement(carried))
    }

    @Test
    fun aPinnedSentAsTextReadsAsUnset() {
        val roster = HermesJson.decodeFromString<ProfilesResponse>(
            """{"profiles":[{"name":"review","ui_meta":{"hermes-bots":{"pinned":"true","hidden":1}}}]}""",
        )

        val bot = BotRoster.fromProfiles(roster.profiles).single()

        assertFalse(bot.pinned)
        assertFalse(bot.hidden)
    }

    @Test
    fun aMalformedUiMetaDoesNotBreakTheRoster() {
        val roster = HermesJson.decodeFromString<ProfilesResponse>(
            """
            {"profiles":[
              {"name":"array-meta","ui_meta":["hermes-bots"]},
              {"name":"scalar-block","ui_meta":{"hermes-bots":"pinned"}},
              {"name":"null-block","ui_meta":{"hermes-bots":null}},
              {"name":"blank-section","ui_meta":{"hermes-bots":{"sectionId":"   ","sectionName":""}}}
            ]}
            """.trimIndent(),
        )

        val bots = BotRoster.fromProfiles(roster.profiles)

        assertEquals(listOf("array-meta", "scalar-block", "null-block", "blank-section"), bots.map { it.id })
        assertTrue(bots.all { !it.pinned && !it.hidden })
        assertTrue(bots.dropLast(1).all { it.look.isEmpty() })
        // A block whose only fields are blank is still kept whole; the section reads as unfiled.
        assertEquals(setOf("sectionId", "sectionName"), bots.last().look.keys)
        assertNull(bots.last().sectionId)
        assertNull(bots.last().sectionName)
    }
}
