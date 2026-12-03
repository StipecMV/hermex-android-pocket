package com.uzairansar.hermex.ui.bots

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
 * (`name == null`) holding every bot that could not be headed.
 */
data class BotRosterSection(
    val id: String,
    val name: String?,
    val bots: List<BotSummary>,
)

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
     * Every named section on the roster, pinned and hidden members included (iOS
     * `sectionNames`, `BotInbox.swift:82-98`): the ids in roster order, each under the name
     * **most** of its members carry, ties keeping the first member's name in roster order, so a
     * rename still being stamped across members reads calmly. Place names come back A–Z with
     * ties by id.
     *
     * A bot with a section id but no name cannot be headed and contributes to no section.
     */
    fun sectionNames(bots: List<BotSummary>): List<BotSectionName> {
        val namesById = LinkedHashMap<String, LinkedHashMap<String, Int>>()
        for (bot in bots) {
            val id = bot.sectionId ?: continue
            val name = bot.sectionName ?: continue
            val names = namesById.getOrPut(id) { LinkedHashMap() }
            names[name] = (names[name] ?: 0) + 1
        }
        return namesById
            .map { (id, names) ->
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
            .sortedWith(
                compareBy<BotSectionName, String>(String.CASE_INSENSITIVE_ORDER) { it.name }
                    .thenBy { it.id },
            )
    }

    /**
     * The list under the pinned tiles (iOS `sections`, `BotInbox.swift:58-75`): every revealed
     * bot filed under its section when it carries **both** a section id and a name, the rest in
     * one unfiled block that always comes last. A section whose only members are pinned has no
     * rows here, so it draws no header. Empty blocks are left out; with no named sections this is
     * the flat list it always was.
     */
    fun sections(bots: List<BotSummary>, showsHidden: Boolean = false): List<BotRosterSection> {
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
        val blocks = sectionNames(bots).mapNotNull { section ->
            filed[section.id]
                ?.takeIf { it.isNotEmpty() }
                ?.let { BotRosterSection(id = "section:${section.id}", name = section.name, bots = it) }
        }.toMutableList()
        if (unfiled.isNotEmpty()) {
            blocks += BotRosterSection(id = "unfiled", name = null, bots = unfiled)
        }
        return blocks
    }
}
