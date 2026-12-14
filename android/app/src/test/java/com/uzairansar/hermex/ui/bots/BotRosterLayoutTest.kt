package com.uzairansar.hermex.ui.bots

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BotRosterLayoutTest {
    private fun bot(
        id: String,
        name: String = id.replaceFirstChar { it.uppercase() },
        pinned: Boolean = false,
        hidden: Boolean = false,
        sectionId: String? = null,
        sectionName: String? = null,
    ) = BotSummary(
        id = id,
        name = name,
        description = null,
        model = null,
        isActive = false,
        isDefault = false,
        pinned = pinned,
        hidden = hidden,
        sectionId = sectionId,
        sectionName = sectionName,
    )

    @Test
    fun aPinnedOnlySectionHasNoHeader() {
        val bots = listOf(
            bot("review", pinned = true, sectionId = "sec-a", sectionName = "Reviews"),
            bot("build"),
        )

        val sections = BotRosterLayout.sections(bots)

        // The section is known to Desktop's section list...
        assertEquals(listOf(BotSectionName("sec-a", "Reviews")), BotRosterLayout.sectionNames(bots))
        // ...but its only member sits in the tiles, so the list has just the unfiled block.
        assertEquals(listOf<String?>(null), sections.map { it.name })
        assertEquals(listOf("build"), sections.single().bots.map { it.id })
    }

    @Test
    fun aSectionIdWithoutANameLeavesTheBotUnfiled() {
        val bots = listOf(
            bot("review", sectionId = "sec-a", sectionName = null),
            bot("build", sectionId = "sec-b"),
            bot("plan"),
        )

        val sections = BotRosterLayout.sections(bots)

        assertEquals(1, sections.size)
        assertNull(sections.single().name)
        assertEquals(listOf("review", "build", "plan"), sections.single().bots.map { it.id })
        assertTrue(BotRosterLayout.sectionNames(bots).isEmpty())
    }

    @Test
    fun theUnfiledBlockComesLastAndSectionsKeepTheirRows() {
        val bots = listOf(
            bot("plan"),
            bot("ship", sectionId = "sec-b", sectionName = "Shipping"),
            bot("review", sectionId = "sec-a", sectionName = "Reviews"),
        )

        val sections = BotRosterLayout.sections(bots)

        assertEquals(listOf("Reviews", "Shipping", null), sections.map { it.name })
        assertEquals(listOf("plan"), sections.last().bots.map { it.id })
        assertEquals("section:sec-a", sections.first().id)
    }

    @Test
    fun hiddenBotsStayOutUntilShownOrSearched() {
        val bots = listOf(bot("review"), bot("spike", hidden = true))

        assertEquals(listOf("review"), BotRosterLayout.rows(bots).all.map { it.id })
        assertEquals(
            listOf("review", "spike"),
            BotRosterLayout.rows(bots, showsHidden = true).all.map { it.id },
        )
        // A search reveals a hidden match whether or not the toggle is on.
        assertEquals(
            listOf("spike"),
            BotRosterLayout.rows(bots, search = "spi").all.map { it.id },
        )
        assertEquals(1, BotRosterLayout.hiddenCount(bots))
    }

    @Test
    fun aPinnedBotIsNeverInTheOthersBlockEvenWhenHidden() {
        val bots = listOf(bot("pin", pinned = true), bot("hid", pinned = true, hidden = true))

        val rows = BotRosterLayout.rows(bots, showsHidden = true)

        assertEquals(listOf("pin"), rows.pinned.map { it.id })
        assertEquals(listOf("hid"), rows.hidden.map { it.id })
        assertTrue(rows.others.isEmpty())
    }

    @Test
    fun aSectionTakesTheNameMostOfItsMembersCarry() {
        val bots = listOf(
            bot("a", sectionId = "sec", sectionName = "Old name"),
            bot("b", sectionId = "sec", sectionName = "New name"),
            bot("c", sectionId = "sec", sectionName = "New name"),
        )

        assertEquals(listOf(BotSectionName("sec", "New name")), BotRosterLayout.sectionNames(bots))
    }

    @Test
    fun aTiedSectionNameKeepsTheFirstMemberInRosterOrder() {
        val bots = listOf(
            bot("a", sectionId = "sec", sectionName = "First"),
            bot("b", sectionId = "sec", sectionName = "Second"),
        )

        assertEquals(listOf(BotSectionName("sec", "First")), BotRosterLayout.sectionNames(bots))
    }

    @Test
    fun sectionNamesReadAlphabeticallyWithTiesByID() {
        val bots = listOf(
            bot("a", sectionId = "sec-b", sectionName = "beta"),
            bot("b", sectionId = "sec-a", sectionName = "Alpha"),
            bot("c", sectionId = "sec-c", sectionName = "Alpha"),
        )

        assertEquals(listOf("sec-a", "sec-c", "sec-b"), BotRosterLayout.sectionNames(bots).map { it.id })
    }

    @Test
    fun aSearchMatchesTheDisplayNameOnly() {
        val bots = listOf(bot("review", name = "Review Bot"), bot("build"))

        assertEquals(listOf("review"), BotRosterLayout.rows(bots, search = "review").all.map { it.id })
        assertTrue(BotRosterLayout.rows(bots, search = "nothing").all.isEmpty())
    }

    @Test
    fun aRosterWithoutSectionsIsStillOneUnfiledBlock() {
        val bots = listOf(bot("review"), bot("build"))

        val sections = BotRosterLayout.sections(bots)

        assertEquals(1, sections.size)
        assertNull(sections.single().name)
        assertEquals(listOf("review", "build"), sections.single().bots.map { it.id })
        assertTrue(BotRosterLayout.sectionNames(bots).isEmpty())
    }

    private fun room(
        id: String,
        pinned: Boolean = false,
        hidden: Boolean = false,
        updatedAt: Double? = null,
    ) = BotGroupRoom(id = id, name = id, members = emptyList(), updatedAt = updatedAt)

    @Test
    fun anUnpinnedRoomLandsInTheUnfiledBlockEveryRoomUnsectioned() {
        val bots = listOf(bot("review"))
        val rooms = listOf(room("room-1"))

        val sections = BotRosterLayout.sections(bots, rooms, BotRosterRoomLayoutFlags(), showsHidden = false)

        assertEquals(listOf<String?>(null), sections.map { it.name })
        assertEquals(listOf("bot:review", "room:room-1"), sections.single().rows.map { it.id })
    }

    @Test
    fun aPinnedRoomJoinsTheTilesAndAHiddenRoomWaitsForShowHidden() {
        val bots = listOf(bot("review"))
        val rooms = listOf(room("pin-room"), room("hid-room", hidden = true))

        val flags = BotRosterRoomLayoutFlags(pinned = setOf("pin-room"), hidden = setOf("hid-room"))

        assertEquals(listOf("room:pin-room"), BotRosterLayout.pinnedRooms(bots, rooms, flags).map { it.id })
        // Hidden rooms are counted by the toggle, like hidden bots (iOS hiddenCount).
        assertEquals(1, BotRosterLayout.hiddenCount(bots, rooms, flags))
        // And only appear in the unfiled block once the toggle is on.
        assertEquals(
            listOf("bot:review"),
            BotRosterLayout.sections(bots, rooms, flags, showsHidden = false).single().rows.map { it.id },
        )
        assertEquals(
            listOf("bot:review", "room:hid-room"),
            BotRosterLayout.sections(bots, rooms, flags, showsHidden = true).single().rows.map { it.id },
        )
    }
}
