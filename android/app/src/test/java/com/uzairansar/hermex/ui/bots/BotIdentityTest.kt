package com.uzairansar.hermex.ui.bots

import com.uzairansar.hermex.core.model.ProfilesResponse
import com.uzairansar.hermex.core.network.HermesJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Identity rules of iOS `BotProfile.init` (`492afe81`): the Desktop title, then `display_name`,
 * then the Profile name, with `default` reading as Hermes. The description follows the Desktop
 * block then the core field.
 */
class BotIdentityTest {
    @Test
    fun desktopTitleWinsOverDisplayName() {
        val identity = BotIdentity.resolve(
            name = "review",
            displayName = "Reviewer",
            uiMeta = HermesJson.parseToJsonElement(
                """{"hermes-bots":{"title":"Pull Request Reviewer","description":"Reads diffs."}}""",
            ),
        )

        assertEquals("Pull Request Reviewer", identity.title)
        assertEquals("Reads diffs.", identity.description)
    }

    @Test
    fun restRosterBotTitleIsReadWhenUiMetaIsAbsent() {
        val roster = HermesJson.decodeFromString<ProfilesResponse>(
            """{"profiles":[{"name":"review","display_name":"Reviewer","bot_title":"Desktop Name"}]}""",
        )

        assertEquals("Desktop Name", BotRoster.fromProfiles(roster.profiles).single().name)
    }

    @Test
    fun displayNameIsTheFallbackWhenNoDesktopLookExists() {
        val roster = HermesJson.decodeFromString<ProfilesResponse>(
            """{"profiles":[{"name":"review","display_name":"  Reviewer  ","description":"  Reads diffs.  "}]}""",
        )

        val bot = BotRoster.fromProfiles(roster.profiles).single()

        assertEquals("Reviewer", bot.name)
        assertEquals("Reads diffs.", bot.description)
    }

    @Test
    fun blankDesktopFieldsFallThroughToTheCoreFields() {
        val roster = HermesJson.decodeFromString<ProfilesResponse>(
            """{"profiles":[{"name":"review","bot_title":"   ","display_name":"Reviewer",
               "ui_meta":{"hermes-bots":{"title":"  ","description":"   "}},"description":"Core blurb"}]}""",
        )

        val bot = BotRoster.fromProfiles(roster.profiles).single()

        assertEquals("Reviewer", bot.name)
        assertEquals("Core blurb", bot.description)
    }

    @Test
    fun defaultProfileWithoutAnyNameReadsAsHermes() {
        val roster = HermesJson.decodeFromString<ProfilesResponse>(
            """{"profiles":[{"name":"default"}]}""",
        )

        assertEquals("Hermes", BotRoster.fromProfiles(roster.profiles).single().name)
    }

    @Test
    fun unnamedProfileWithoutIdentityFallsBackToItsId() {
        val roster = HermesJson.decodeFromString<ProfilesResponse>(
            """{"profiles":[{"name":"research"}]}""",
        )

        val bot = BotRoster.fromProfiles(roster.profiles).single()

        assertEquals("research", bot.name)
        assertNull(bot.description)
    }

    @Test
    fun aMalformedUiMetaBlockDoesNotBreakTheRoster() {
        val roster = HermesJson.decodeFromString<ProfilesResponse>(
            """{"profiles":[{"name":"review","display_name":"Reviewer","ui_meta":"not-an-object"}]}""",
        )

        val bot = BotRoster.fromProfiles(roster.profiles).single()

        assertEquals("Reviewer", bot.name)
        assertNull(bot.description)
    }

    @Test
    fun gatewayFlagsCarryIntoTheRosterForTheAvatarCache() {
        val roster = HermesJson.decodeFromString<ProfilesResponse>(
            """{"profiles":[{"name":"review","display_name":"Reviewer","has_avatar":true,
               "ui_meta_revisions":{"hermes-bots":7}}]}""",
        )

        val bot = BotRoster.fromProfiles(roster.profiles).single()

        assertEquals(true, bot.hasAvatar)
        assertEquals(7, bot.lookRevision)
    }

    @Test
    fun aRestRowWithoutAvatarFlagsNeverAsksForAnAvatar() {
        val roster = HermesJson.decodeFromString<ProfilesResponse>(
            """{"profiles":[{"name":"review","display_name":"Reviewer"}]}""",
        )

        val bot = BotRoster.fromProfiles(roster.profiles).single()

        assertEquals(false, bot.hasAvatar)
        assertNull(bot.lookRevision)
    }

    @Test
    fun aRestRowsStoredImageKindIsTheHasAvatarSignal() {
        // `/api/profiles` omits `has_avatar`; a stored drawn face or photo is the host's face.
        val roster = HermesJson.decodeFromString<ProfilesResponse>(
            """{"profiles":[
                 {"name":"drawn","ui_meta":{"hermes-bots":{"custom":true,"imageKind":"shape"}}},
                 {"name":"photo","ui_meta":{"hermes-bots":{"custom":true,"imageKind":"photo"}}},
                 {"name":"plain","ui_meta":{"hermes-bots":{"title":"Plain"}}}]}""",
        )

        val bots = BotRoster.fromProfiles(roster.profiles)

        assertEquals(listOf(true, true, false), bots.map { it.hasAvatar })
    }
}
