package com.uzairansar.hermex.ui.bots

/**
 * Seen/unread rules for roster rows (iOS `BotInbox.isUnread` / `markSeen` / `noteReturn`,
 * `BotInbox.swift:336-355`). The state is the bot id → epoch-second watermark map the app
 * persists per server, so every rule is pure and returns a new map: the caller decides when
 * to write it.
 *
 * A row without a watermark reads as seen, exactly as iOS does — the first roster load seeds
 * the map rather than announcing every bot as unread.
 */
object BotSeen {
    /** True when the canonical chat moved past what this device last showed. */
    fun isUnread(bot: BotSummary, watermarks: Map<String, Double>): Boolean {
        val lastActive = bot.lastActiveAt ?: return false
        val mark = watermarks[bot.id] ?: return false
        return lastActive > mark
    }

    /**
     * The user is entering this bot's chat: the activity the row showed is now seen. Called
     * before the chat opens, so the roster never paints the row unread again on the way back.
     */
    fun opened(bot: BotSummary, watermarks: Map<String, Double>): Map<String, Double> =
        watermark(bot, watermarks)

    /**
     * The user came back from this bot's chat. Whatever the refreshed roster now reports was on
     * screen while they were there, so it is marked seen once; later activity turns the row
     * unread again.
     */
    fun noteReturn(bot: BotSummary, watermarks: Map<String, Double>): Map<String, Double> =
        watermark(bot, watermarks)

    /**
     * Seeds the marks after a roster read, as iOS does on every `reload`
     * (`BotInbox.swift:669-675`): a bot that has activity but no watermark gets one, so a bot the
     * user has never opened reads seen until its chat moves again. A mark this device already
     * wrote is left alone, so a reload never swallows an unread dot — except for [returnedFromId],
     * the bot the user just came back from: its mark follows the refreshed activity, because that
     * activity was on screen while they were in the chat.
     */
    fun seed(
        bots: List<BotSummary>,
        watermarks: Map<String, Double>,
        returnedFromId: String? = null,
    ): Map<String, Double> {
        var seeded = watermarks
        for (bot in bots) {
            val lastActive = bot.lastActiveAt ?: continue
            if (seeded[bot.id] != null && bot.id != returnedFromId) continue
            seeded = seeded + (bot.id to lastActive)
        }
        return if (seeded == watermarks) watermarks else seeded
    }

    /** Reads the mark a row is compared against; null when the bot was never seen here. */
    fun watermarkFor(bot: BotSummary, watermarks: Map<String, Double>): Double? = watermarks[bot.id]

    private fun watermark(bot: BotSummary, watermarks: Map<String, Double>): Map<String, Double> {
        val lastActive = bot.lastActiveAt ?: return watermarks
        if (watermarks[bot.id] == lastActive) return watermarks
        return watermarks + (bot.id to lastActive)
    }
}
