package com.uzairansar.hermex.ui.bots

import com.uzairansar.hermex.core.model.CanonicalSessionSummary
import com.uzairansar.hermex.core.model.ProfilesResponse
import com.uzairansar.hermex.core.network.HermesJson
import com.uzairansar.hermex.data.repository.BotGatewayRosterRow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The REST roster and the gateway's canonical chats, joined for a tap (#174).
 *
 * `/api/profiles` identifies each bot but never carries `canonical_session`; the socket
 * `profiles.list` rows carry the canonical chat but are not what the roster draws. iOS reads one
 * roster that has both (`BotInbox.reload` → `BotProfile.init`). Android overlays the gateway field
 * onto the REST row, and the tap's [botChatTarget] then resumes the host's chat instead of
 * creating a second one.
 */
class BotRosterCanonicalTest {
    @Test
    fun aGatewayCanonicalChatMakesTheTapResumeIt() {
        val rest = restRoster("""{"profiles":[{"name":"review","display_name":"Review"}]}""")
        val canonical = mapOf(
            "review" to CanonicalSessionSummary(id = "bot-chat-root", resolvedId = "compressed-tip"),
        )

        val bot = BotRoster.fromProfiles(BotRoster.withCanonicalChats(rest, canonical)).single()

        assertEquals(BotChatTarget.Resume("bot-chat-root"), botChatTarget(bot))
    }

    @Test
    fun aHostWithoutACanonicalChatLeavesTheTapNothingToOpen() {
        val rest = restRoster("""{"profiles":[{"name":"review","display_name":"Review"}]}""")

        val bot = BotRoster.fromProfiles(BotRoster.withCanonicalChats(rest, emptyMap())).single()

        assertNull(bot.canonicalChatRoot)
        assertEquals(BotChatTarget.MissingChat, botChatTarget(bot))
    }

    @Test
    fun theOverlayKeepsTheRestIdentityAndLeavesOtherProfilesAlone() {
        val rest = restRoster(
            """{"profiles":[
              {"name":"review","display_name":"Review","description":"Reviews pull requests."},
              {"name":"writer","display_name":"Writer"}
            ]}""",
        )
        val canonical = mapOf("review" to CanonicalSessionSummary(id = "bot-chat-root"))

        val bots = BotRoster.fromProfiles(BotRoster.withCanonicalChats(rest, canonical))

        assertEquals("Review", bots[0].name)
        assertEquals("Reviews pull requests.", bots[0].description)
        assertEquals("bot-chat-root", bots[0].canonicalChatRoot)
        assertNull(bots[1].canonicalChatRoot)
    }

    @Test
    fun aGatewayProfileTheRestRosterDoesNotNameAddsNoRow() {
        val rest = restRoster("""{"profiles":[{"name":"review"}]}""")

        val bots = BotRoster.fromProfiles(
            BotRoster.withCanonicalChats(rest, mapOf("writer" to CanonicalSessionSummary(id = "writer-root"))),
        )

        assertEquals(listOf("review"), bots.map { it.id })
        assertNull(bots.single().canonicalChatRoot)
    }

    @Test
    fun aGatewayCanonicalPreviewBecomesTheRowSubtitle() {
        // #660: iOS `BotProfile.preview` (`BotConnection.swift:163`) — the Bots row shows the
        // canonical chat's last message, not the profile description.
        val rest = restRoster(
            """{"profiles":[{"name":"review","display_name":"Review","description":"Reviews pull requests."}]}""",
        )
        val canonical = mapOf(
            "review" to CanonicalSessionSummary(id = "bot-chat-root", preview = "The intro is 30 seconds now."),
        )

        val bot = BotRoster.fromProfiles(BotRoster.withCanonicalChats(rest, canonical)).single()

        assertEquals("The intro is 30 seconds now.", bot.lastMessagePreview)
        assertEquals("Reviews pull requests.", bot.description)
    }

    @Test
    fun aBlankOrMissingCanonicalPreviewLeavesTheRowPreviewEmpty() {
        val rest = restRoster("""{"profiles":[{"name":"review","display_name":"Review"}]}""")
        val canonical = mapOf("review" to CanonicalSessionSummary(id = "bot-chat-root", preview = "  "))

        val bot = BotRoster.fromProfiles(BotRoster.withCanonicalChats(rest, canonical)).single()

        assertNull(bot.lastMessagePreview)
    }

    @Test
    fun theGatewayOverlayCopiesTheLookRevisionAndAvatarFlag() {
        // #717: the REST roster carries neither `ui_meta_revisions` nor `has_avatar`. Without
        // the revision a look write sent expected revision 0 and the host answered a conflict
        // ("This bot changed in Hermes Desktop"); without `has_avatar` shape-only bots were
        // fetched for avatars.
        val rest = restRoster(
            """{"profiles":[
              {"name":"default","display_name":"Hermes","ui_meta":{"hermes-bots":{"imageKind":"shape"}}},
              {"name":"udrzbar","display_name":"Udrzbar","ui_meta":{"hermes-bots":{"imageKind":"photo"}}}
            ]}""",
        )
        val gateway = mapOf(
            "default" to BotGatewayRosterRow(hasAvatar = false),
            "udrzbar" to BotGatewayRosterRow(
                hasAvatar = true,
                uiMeta = Json.parseToJsonElement("""{"hermes-bots":{"title":"Udrzbar","color":"#8251d6","imageKind":"photo"}}""").jsonObject,
                uiMetaRevisions = Json.parseToJsonElement("""{"hermes-bots":1}""").jsonObject,
            ),
            "ghost" to BotGatewayRosterRow(hasAvatar = true),
        )

        val bots = BotRoster.fromProfiles(BotRoster.withGatewayRoster(rest, gateway))

        assertEquals(listOf("default", "udrzbar"), bots.map { it.id })
        assertEquals(1, bots[1].lookRevision)
        assertEquals(true, bots[1].hasAvatar)
        assertEquals(false, bots[0].hasAvatar)
        assertNull(bots[0].lookRevision)
        assertEquals("#8251d6", bots[1].look["color"]?.toString()?.trim('"'))
    }

    private fun restRoster(payload: String) =
        requireNotNull(HermesJson.decodeFromString<ProfilesResponse>(payload).profiles)
}
