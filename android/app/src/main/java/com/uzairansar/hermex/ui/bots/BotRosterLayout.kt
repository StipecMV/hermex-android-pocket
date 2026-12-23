package com.uzairansar.hermex.ui.bots

import com.uzairansar.hermex.data.repository.HermesLiveStatus

/**
 * The roster split the way Desktop draws it (iOS `BotInbox.Rows`, `BotInbox.swift:16-20`):
 * pinned bots first, the rest in the host's order, and hidden bots kept apart so the list can
 * reveal them behind one toggle or a search.
 */
data class BotRosterRows(
    val pinned: List<BotSummary> = emptyList(),
    val others: List<BotSummary> = emptyList(),
    val hidden: List<BotSummary> = emptyList(),
) {
    /** The revealed rows as one flat list, the shape a search draws them in. */
    val all: List<BotSummary> get() = pinned + others + hidden
}

/** One of Desktop's named sections, under the name most of its members carry. */
data class BotSectionName(val id: String, val name: String)

/**
 * One block of the roster under the pinned tiles: a named section, or the final unfiled block
 * (`name == null`) holding every bot that could not be headed and every room (rooms are never
 * sectioned — Desktop keeps a room's section on the machine that filed it).
 */
data class BotRosterSection(
    val id: String,
    val name: String?,
    val bots: List<BotSummary>,
    val rooms: List<BotGroupRoom> = emptyList(),
) {
    /** The block's rows as the caller draws them: bots in section order, rooms after them. */
    val rows: List<BotRosterRow>
        get() = bots.map(BotRosterRow::Bot) + rooms.map(BotRosterRow::Room)
}

/** One row in a roster block (iOS `BotInbox.ChatRow`): a bot, or a group room after it. */
sealed interface BotRosterRow {
    val id: String get() = rowId

    val rowId: String

    data class Bot(val bot: BotSummary) : BotRosterRow {
        override val rowId: String get() = "bot:${bot.id}"
    }

    data class Room(val room: BotGroupRoom) : BotRosterRow {
        override val rowId: String get() = "room:${room.id}"
    }
}

/**
 * Phone-local pin and hide marks for group rooms (iOS `BotRoomOrganizeStore.Flags`,
 * `BotInbox.swift:1034-1041`). The host keeps no such state for rooms, so a pin made here never
 * shows in Desktop or on another phone.
 */
data class BotRosterRoomLayoutFlags(
    val pinned: Set<String> = emptySet(),
    val hidden: Set<String> = emptySet(),
) {
    fun isPinned(room: BotGroupRoom): Boolean = room.id in pinned

    fun isHidden(room: BotGroupRoom): Boolean = room.id in hidden

    fun withPinned(room: BotGroupRoom, pinned: Boolean): BotRosterRoomLayoutFlags =
        copy(pinned = if (pinned) this.pinned + room.id else this.pinned - room.id)

    fun withHidden(room: BotGroupRoom, hidden: Boolean): BotRosterRoomLayoutFlags =
        copy(hidden = if (hidden) this.hidden + room.id else this.hidden - room.id)
}

/**
 * Desktop's roster organization as the Bots screen draws it (iOS `BotInbox.rows`,
 * `sections`, `sectionNames` and `hiddenCount`). All of it is a pure function of the rows the
 * host sent: nothing here writes a pin, a hide or a section, and the section order stays
 * A–Z until this phone's own order store lands with the reorder UI (#224 S4).
 */
object BotRosterLayout {
    /**
     * Splits the roster into pinned, others and hidden (iOS `BotInbox.rows(matching:)`,
     * `BotInbox.swift:292-299`). A search matches the display name and reveals hidden matches
     * whether or not the toggle is on; with neither, hidden bots stay out of the list.
     */
    fun rows(
        bots: List<BotSummary>,
        search: String = "",
        showsHidden: Boolean = false,
    ): BotRosterRows {
        val matching = bots.filter { search.isEmpty() || it.name.contains(search, ignoreCase = true) }
        val shown = matching.filter { !it.hidden }
        val hidden = if (showsHidden || search.isNotEmpty()) matching.filter { it.hidden } else emptyList()
        return BotRosterRows(
            pinned = shown.filter { it.pinned },
            others = shown.filter { !it.pinned },
            hidden = hidden,
        )
    }

    /** How many bots the "Show hidden (N)" toggle speaks for (iOS `hiddenCount`, `:292`). */
    fun hiddenCount(bots: List<BotSummary>): Int = bots.count { it.hidden }

    /**
     * How many rows the "Show hidden (N)" toggle speaks for: hidden bots plus hidden rooms
     * (iOS `hiddenCount`, `BotInbox.swift:292` — visible rooms only, the caller's list already is).
     */
    fun hiddenCount(
        bots: List<BotSummary>,
        rooms: List<BotGroupRoom>,
        flags: BotRosterRoomLayoutFlags,
    ): Int = hiddenCount(bots) + rooms.count { flags.isHidden(it) }

    /**
     * The rooms pinned on this phone for the tiles above the list (iOS `pinned`, `:122-129`):
     * visible rooms the phone pinned and did not also hide, in host order. The tiles draw the
     * pinned bots first, then these.
     */
    fun pinnedRooms(
        bots: List<BotSummary>,
        rooms: List<BotGroupRoom>,
        flags: BotRosterRoomLayoutFlags,
    ): List<BotRosterRow.Room> =
        rooms
            .filter { flags.isPinned(it) && !flags.isHidden(it) }
            .map(BotRosterRow::Room)

    /**
     * Every named section on the roster, pinned and hidden members included (iOS
     * `sectionNames`, `BotInbox.swift:82-98`): the ids in roster order, each under the name
     * **most** of its members carry, ties keeping the first member's name in roster order, so a
     * rename still being stamped across members reads calmly. Place names come back A–Z with
     * ties by id.
     *
     * A bot with a section id but no name cannot be headed and contributes to no section.
     */
    fun sectionNames(bots: List<BotSummary>, placed: List<String> = emptyList()): List<BotSectionName> {
        val namesById = LinkedHashMap<String, LinkedHashMap<String, Int>>()
        for (bot in bots) {
            val id = bot.sectionId ?: continue
            val name = bot.sectionName ?: continue
            val names = namesById.getOrPut(id) { LinkedHashMap() }
            names[name] = (names[name] ?: 0) + 1
        }
        val named = namesById.map { (id, names) ->
            var winner = ""
            var count = 0
            for ((name, occurrences) in names) {
                // Strictly greater keeps the earliest name on a tie.
                if (occurrences > count) {
                    winner = name
                    count = occurrences
                }
            }
            BotSectionName(id, winner)
        }
        return ordered(named, placed)
    }

    /**
     * Placed ids keep their position; unplaced sections follow A–Z by name, ties by id
     * (iOS `BotInbox.ordered`, `BotInbox.swift:110-122`). Placed ids the roster no longer
     * has are ignored; a repeated placed id counts once.
     */
    fun ordered(sections: List<BotSectionName>, placed: List<String>): List<BotSectionName> {
        val byId = sections.associateBy { it.id }
        val used = mutableSetOf<String>()
        val front = placed.mapNotNull { id -> if (used.add(id)) byId[id] else null }
        val rest = sections
            .filter { it.id !in used }
            .sortedWith(
                compareBy<BotSectionName, String>(String.CASE_INSENSITIVE_ORDER) { it.name }
                    .thenBy { it.id },
            )
        return front + rest
    }

    /**
     * The sections "Reorder Sections…" offers, in [sectionNames] order (iOS
     * `reorderableSectionNames`, `BotInbox.swift:100-106`): only those the list can head —
     * a section of only pinned bots lives in the tiles, so it has no header to move; a
     * hidden-only one stays, since Show hidden draws it.
     */
    fun reorderableSectionNames(
        bots: List<BotSummary>,
        placed: List<String> = emptyList(),
    ): List<BotSectionName> {
        val listed = bots
            .filter { it.sectionName != null && (!it.pinned || it.hidden) }
            .mapNotNull { it.sectionId }
            .toSet()
        return sectionNames(bots, placed).filter { it.id in listed }
    }

    /**
     * Saves a drag in "Reorder Sections…", given the sheet's ids in their new order (iOS
     * `placeReorderableSections`, `BotInbox.swift:829-838`): a placed section the sheet
     * leaves out (pinned-only for now) keeps its slot, so its placement survives until the
     * list can head it again.
     */
    fun placeReorderableSections(
        bots: List<BotSummary>,
        listedIds: List<String>,
        placed: List<String>,
    ): List<String> {
        val next = listedIds.toMutableList()
        return sectionNames(bots, placed).mapNotNull { section ->
            if (section.id in listedIds) {
                next.removeAt(0)
            } else if (section.id in placed) {
                section.id
            } else {
                null
            }
        }
    }

    /**
     * The list under the pinned tiles (iOS `sections`, `BotInbox.swift:58-75`): every revealed
     * bot filed under its section when it carries **both** a section id and a name, the rest in
     * one unfiled block that always comes last. A section whose only members are pinned has no
     * rows here, so it draws no header. Empty blocks are left out; with no named sections this is
     * the flat list it always was. Rooms join the unfiled block only (never sectioned): a hidden
     * room lives there whether or not it is also pinned, exactly as a hidden bot does, so it can
     * always be unhidden (`:69`).
     *
     * With [statuses] or [seen] known, each block's bots are in [BotLiveStatuses.order] attention
     * order — iOS sorts every block through `byAttention` (`BotInbox.swift:131-146`) — so the bot
     * waiting for you leads, then the working one, then unread rows. Both empty keeps the host's
     * order, as the caller's roster read sent it. Rooms stay in the block after the bots in host
     * order (iOS sorts bots and rooms in one list; Android keeps the block's two shapes apart).
     */
    fun sections(bots: List<BotSummary>, showsHidden: Boolean = false): List<BotRosterSection> =
        sections(bots, emptyList(), BotRosterRoomLayoutFlags(), showsHidden)

    fun sections(
        bots: List<BotSummary>,
        rooms: List<BotGroupRoom>,
        flags: BotRosterRoomLayoutFlags,
        showsHidden: Boolean = false,
        placed: List<String> = emptyList(),
        statuses: Map<String, HermesLiveStatus> = emptyMap(),
        seen: Map<String, Double> = emptyMap(),
    ): List<BotRosterSection> {
        val rows = rows(bots, showsHidden = showsHidden)
        val filed = LinkedHashMap<String, MutableList<BotSummary>>()
        val unfiled = mutableListOf<BotSummary>()
        for (bot in rows.others + rows.hidden) {
            val id = bot.sectionId
            if (id != null && bot.sectionName != null) {
                filed.getOrPut(id) { mutableListOf() } += bot
            } else {
                unfiled += bot
            }
        }
        val unfiledRooms = rooms.filter { room ->
            if (flags.isHidden(room)) showsHidden else !flags.isPinned(room)
        }
        val byAttention = statuses.isNotEmpty() || seen.isNotEmpty()
        val orderedFiled = if (byAttention) {
            filed.mapValues { (_, list) -> BotLiveStatuses.order(list, statuses, seen).toMutableList() }
        } else {
            filed
        }
        val orderedUnfiled = if (byAttention) BotLiveStatuses.order(unfiled, statuses, seen) else unfiled
        val blocks = sectionNames(bots, placed).mapNotNull { section ->
            orderedFiled[section.id]
                ?.takeIf { it.isNotEmpty() }
                ?.let { BotRosterSection(id = "section:${section.id}", name = section.name, bots = it) }
        }.toMutableList()
        if (orderedUnfiled.isNotEmpty()) {
            blocks += BotRosterSection(id = "unfiled", name = null, bots = orderedUnfiled, rooms = unfiledRooms)
        } else if (unfiledRooms.isNotEmpty()) {
            blocks += BotRosterSection(id = "unfiled", name = null, bots = emptyList(), rooms = unfiledRooms)
        }
        return blocks
    }
}
