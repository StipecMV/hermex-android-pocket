package com.uzairansar.hermex.ui.bots

import com.uzairansar.hermex.data.repository.HermesLiveStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Bots roster's live run status (#566, iOS `BotLiveStatus.statuses`, `BotConnection.swift:199-215`
 * and `BotInbox.byAttention`, `BotInbox.swift:131-146`).
 */
class BotLiveStatusesTest {
    private fun bot(
        id: String,
        root: String? = null,
        tip: String? = null,
        lastActive: Double? = null,
        hidden: Boolean = false,
        sectionId: String? = null,
        sectionName: String? = null,
    ) = BotSummary(
        id = id,
        name = id,
        description = null,
        model = null,
        isActive = false,
        isDefault = false,
        canonicalChatRoot = root,
        canonicalChatTip = tip,
        lastActiveAt = lastActive,
        hidden = hidden,
        sectionId = sectionId,
        sectionName = sectionName,
    )

    @Test
    fun `a key owned by one bot maps its status through the canonical root and tip`() {
        val bots = listOf(
            bot("alpha", root = "root-a", tip = "tip-a"),
            bot("beta", root = "root-b", tip = "tip-b"),
        )
        val statuses = mapOf(
            "root-a" to HermesLiveStatus.Working,
            "tip-b" to HermesLiveStatus.Waiting,
            "nobody" to HermesLiveStatus.Waiting,
        )

        assertEquals(
            mapOf("alpha" to HermesLiveStatus.Working, "beta" to HermesLiveStatus.Waiting),
            BotLiveStatuses.statuses(statuses, bots),
        )
    }

    @Test
    fun `a key two bots claim is dropped rather than guessing an owner`() {
        val bots = listOf(
            bot("alpha", root = "shared"),
            bot("beta", tip = "shared"),
            bot("gamma", root = "own"),
        )
        val statuses = mapOf(
            "shared" to HermesLiveStatus.Waiting,
            "own" to HermesLiveStatus.Working,
        )

        assertEquals(mapOf("gamma" to HermesLiveStatus.Working), BotLiveStatuses.statuses(statuses, bots))
    }

    @Test
    fun `a bot with two runtimes takes Waiting over Working`() {
        val bots = listOf(bot("alpha", root = "root-a", tip = "tip-a"))
        val statuses = mapOf(
            "root-a" to HermesLiveStatus.Working,
            "tip-a" to HermesLiveStatus.Waiting,
        )

        assertEquals(mapOf("alpha" to HermesLiveStatus.Waiting), BotLiveStatuses.statuses(statuses, bots))
    }

    @Test
    fun `attention order puts waiting then working then unread then idle, newest activity first`() {
        val bots = listOf(
            bot("idle-old", lastActive = 10.0),
            bot("unread", lastActive = 20.0),
            bot("working", lastActive = 30.0),
            bot("waiting", lastActive = 5.0),
            bot("idle-new", lastActive = 40.0),
            bot("idle-none"),
        )
        val statuses = mapOf(
            "working" to HermesLiveStatus.Working,
            "waiting" to HermesLiveStatus.Waiting,
        )
        val seen = mapOf(
            "idle-old" to 10.0,
            "idle-new" to 40.0,
            "working" to 30.0,
            "waiting" to 5.0,
            "unread" to 15.0,
        )

        assertEquals(
            listOf("waiting", "working", "unread", "idle-new", "idle-old", "idle-none"),
            BotLiveStatuses.order(bots, statuses, seen).map { it.id },
        )
    }

    @Test
    fun `attention order breaks equal ranks by activity then id`() {
        val bots = listOf(bot("b", lastActive = 5.0), bot("a", lastActive = 5.0), bot("c", lastActive = 9.0))

        assertEquals(
            listOf("c", "a", "b"),
            BotLiveStatuses.order(bots, emptyMap(), emptyMap()).map { it.id },
        )
    }

    @Test
    fun `sections order bots by attention and leave rooms after them`() {
        val bots = listOf(
            bot("idle", lastActive = 50.0),
            bot("working", lastActive = 10.0, sectionId = "s1", sectionName = "Team"),
            bot("waiting", lastActive = 5.0, sectionId = "s1", sectionName = "Team"),
        )
        val room = BotGroupRoom(
            id = "room-1",
            name = "Room",
            members = emptyList(),
            updatedAt = 99.0,
        )
        val statuses = mapOf(
            "working" to HermesLiveStatus.Working,
            "waiting" to HermesLiveStatus.Waiting,
        )
        val seen = mapOf("idle" to 50.0)

        val sections = BotRosterLayout.sections(
            bots = bots,
            rooms = listOf(room),
            flags = BotRosterRoomLayoutFlags(),
            statuses = statuses,
            seen = seen,
        )

        assertEquals(listOf("waiting", "working"), sections[0].bots.map { it.id })
        assertEquals(listOf("idle"), sections[1].bots.map { it.id })
        assertTrue(sections[1].rooms.any { it.id == "room-1" })
    }

    @Test
    fun `sections keep host order when no live status or seen marks are known`() {
        val bots = listOf(
            bot("b", lastActive = 10.0, sectionId = "s1", sectionName = "Team"),
            bot("a", lastActive = 50.0, sectionId = "s1", sectionName = "Team"),
        )

        val sections = BotRosterLayout.sections(bots)

        assertEquals(listOf("b", "a"), sections[0].bots.map { it.id })
    }
}
