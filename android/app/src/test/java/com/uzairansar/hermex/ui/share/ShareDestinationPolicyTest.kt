package com.uzairansar.hermex.ui.share

import com.uzairansar.hermex.core.model.SessionSummary
import com.uzairansar.hermex.transport.HermesMethod
import com.uzairansar.hermex.ui.bots.BotGroupRoom
import com.uzairansar.hermex.ui.bots.BotRoomCapabilities
import com.uzairansar.hermex.ui.bots.BotSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShareDestinationPolicyTest {
    private fun session(
        id: String = "s1",
        title: String = "Chat",
        hermes: Boolean = true,
        isBotChat: Boolean = false,
        archived: Boolean = false,
        createdAt: Double = 1.0,
        updatedAt: Double? = null,
        lastMessageAt: Double? = null,
        readOnly: Boolean = false,
        sourceLabel: String? = null,
    ) = SessionSummary(
        sessionId = id,
        title = title,
        archived = archived,
        createdAt = createdAt,
        updatedAt = updatedAt,
        lastMessageAt = lastMessageAt,
        sourceLabel = sourceLabel,
        readOnly = if (readOnly) true else null,
        hermes = if (hermes) SessionSummary.Hermes(lineageRoot = id, isBotChat = isBotChat) else null,
    )

    private fun bot(id: String, name: String, hidden: Boolean = false) = BotSummary(
        id = id,
        name = name,
        description = null,
        model = null,
        isActive = false,
        isDefault = false,
        hidden = hidden,
    )

    private fun room(id: String, name: String, authority: String? = "gw", disbanded: Boolean = false) =
        BotGroupRoom(id = id, name = name, members = emptyList(), authority = authority, disbanded = disbanded)

    @Test
    fun eligibleSessionsMatchIosFiltersAndOrder() {
        val sessions = listOf(
            session(id = "old", lastMessageAt = 10.0),
            session(id = "newest", updatedAt = 50.0),
            session(id = "bot", isBotChat = true),
            session(id = "archived", archived = true),
            session(id = "cron_1"),
            session(id = "readonly", readOnly = true),
            session(id = "webui", hermes = false),
            session(id = "cronLabel", sourceLabel = "cron"),
            session(id = "new", lastMessageAt = 40.0),
        )

        val eligible = ShareDestinationPolicy.eligibleSessions(sessions)

        assertEquals(listOf("newest", "new", "old"), eligible.map { it.sessionId })
    }

    @Test
    fun sessionSearchAndPagingFollowQuery() {
        val sessions = ShareDestinationPolicy.eligibleSessions(
            (0 until 7).map { index ->
                session(id = "s$index", title = if (index == 2) "Release notes" else "Chat $index", lastMessageAt = index.toDouble())
            },
        )

        assertEquals(5, ShareDestinationPolicy.visibleSessions(sessions, "", 5).size)
        val matches = ShareDestinationPolicy.matchingSessions(sessions, "  release ")
        assertEquals(listOf("s2"), matches.map { it.sessionId })
        assertEquals(1, ShareDestinationPolicy.visibleSessions(matches, "release", 5).size)
    }

    @Test
    fun botsHideHiddenAndRespectQuery() {
        val bots = listOf(bot("a", "Review"), bot("b", "Secret", hidden = true), bot("c", "Builder"))
        assertEquals(listOf("a", "c"), ShareDestinationPolicy.matchingBots(bots, "").map { it.id })
        assertEquals(listOf("c"), ShareDestinationPolicy.matchingBots(bots, "buil").map { it.id })
    }

    @Test
    fun roomsRequireGroupSendAndVisibleAuthority() {
        val capabilities = BotRoomCapabilities(
            enabled = true,
            authority = "gw",
            methods = setOf(HermesMethod.GroupsSend),
        )
        val rooms = listOf(
            room("r1", "Team"),
            room("r2", "Gone", disbanded = true),
            room("r3", "Foreign", authority = "other"),
        )

        assertEquals(listOf("r1"), ShareDestinationPolicy.matchingRooms(rooms, capabilities, "").map { it.id })
        assertTrue(
            ShareDestinationPolicy.matchingRooms(
                rooms,
                capabilities.copy(methods = emptySet()),
                "",
            ).isEmpty(),
        )
    }

    @Test
    fun roomsTakeTextOnlySharesAndTrimComposerText() {
        assertTrue(ShareDestinationPolicy.roomsTakeShare(hasAttachments = false))
        assertFalse(ShareDestinationPolicy.roomsTakeShare(hasAttachments = true))
        assertEquals("hello world", ShareDestinationPolicy.roomText("  hello world\n"))
    }
}
