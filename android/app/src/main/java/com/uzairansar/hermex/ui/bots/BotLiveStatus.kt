package com.uzairansar.hermex.ui.bots

import com.uzairansar.hermex.data.repository.HermesLiveStatus

/**
 * A bot's live run status on the roster (#566, iOS `BotLiveStatus`, `BotConnection.swift:185-215`;
 * `BotInbox.byAttention`, `BotInbox.swift:131-146`).
 *
 * iOS reads `session.active_list` over the inbox socket on every roster load, keeps polling every
 * 5 s while a bot still carries a status, and stops asking a host that refuses the call (-32601).
 * The read itself is [com.uzairansar.hermex.data.repository.HermesSessionActivity]'s; the two
 * decisions below are pure so the roster layout and the screen draw the same answer:
 *
 *  - [statuses] maps the host's session-keyed states onto bots through the canonical chat the
 *    roster named (root and compression tip), never guessing an owner for a key two bots claim;
 *  - [order] is the roster's attention ordering: the bot waiting for you, the one working, the
 *    unread rows, then everything else — newest activity first inside a rank, ties by id.
 */
object BotLiveStatuses {
    /**
     * Bot id → the strongest status any of its runtimes reports (`BotLiveStatus.statuses`).
     *
     * A state counts only when its `session_key` is [BotSummary.canonicalChatRoot] or
     * [BotSummary.canonicalChatTip] of exactly one bot; a key the roster never named, or one
     * two bots both claim, is dropped rather than painted on the wrong row. Waiting outranks
     * Working when a bot has runtimes in both states.
     */
    fun statuses(
        states: Map<String, HermesLiveStatus>,
        bots: List<BotSummary>,
    ): Map<String, HermesLiveStatus> {
        val owners = LinkedHashMap<String, MutableSet<String>>()
        for (bot in bots) {
            for (key in listOfNotNull(bot.canonicalChatRoot, bot.canonicalChatTip)) {
                owners.getOrPut(key) { mutableSetOf() } += bot.id
            }
        }
        val result = LinkedHashMap<String, HermesLiveStatus>()
        for ((key, status) in states) {
            val matched = owners[key] ?: continue
            if (matched.size != 1) continue
            val botId = matched.first()
            val prior = result[botId]
            result[botId] = when {
                prior == null -> status
                prior == HermesLiveStatus.Waiting || status == HermesLiveStatus.Waiting ->
                    HermesLiveStatus.Waiting

                else -> HermesLiveStatus.Working
            }
        }
        return result
    }

    /** A bot's attention rank (`BotInbox.byAttention`): Waiting 0, Working 1, unread 2, else 3. */
    fun rank(
        bot: BotSummary,
        statuses: Map<String, HermesLiveStatus>,
        seen: Map<String, Double>,
    ): Int = when (statuses[bot.id]) {
        HermesLiveStatus.Waiting -> 0
        HermesLiveStatus.Working -> 1
        null -> if (BotSeen.isUnread(bot, seen)) 2 else 3
    }

    /**
     * [bots] in attention order (`BotInbox.byAttention`): by [rank], then the newest
     * [BotSummary.lastActiveAt] first (a row with no activity goes last), then id.
     */
    fun order(
        bots: List<BotSummary>,
        statuses: Map<String, HermesLiveStatus> = emptyMap(),
        seen: Map<String, Double> = emptyMap(),
    ): List<BotSummary> = bots.sortedWith(
        compareBy<BotSummary> { rank(it, statuses, seen) }
            .thenByDescending { it.lastActiveAt ?: Double.NEGATIVE_INFINITY }
            .thenBy { it.id },
    )
}
