package com.uzairansar.hermex.ui.bots

import com.uzairansar.hermex.core.model.HermesSessionSearchResult
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * The Bots search's scopes and message hits (#566 S2, iOS `BotSearchView.Scope` and
 * `BotInbox.searchBotChats`, `BotSearchView.swift:44-58,249-270`, `BotInbox.swift:215-236`).
 *
 * iOS searches its saved room history on the phone and the host's per-Profile session search for
 * each bot's own Bot Chat. Android has no room history file yet, so this slice carries the scopes,
 * the name matches (bots and rooms) and the host message search for bot chats; a hit names the
 * bot whose canonical chat matched and the snippet the host returned.
 */
enum class BotSearchScope(val title: String, val showsBots: Boolean, val showsMessages: Boolean) {
    All("All", showsBots = true, showsMessages = true),
    Bots("Bots", showsBots = true, showsMessages = false),
    Messages("Messages", showsBots = false, showsMessages = true),
}

/** One bot chat message hit (iOS `BotInbox.BotChatHit`). */
data class BotChatHit(
    val profileId: String,
    val snippet: String?,
    val isFromUser: Boolean?,
)

object BotSearch {
    /** The bot rows matching [query] by name (iOS `inbox.rows(matching:)`). */
    fun rows(bots: List<BotSummary>, query: String): BotRosterRows =
        BotRosterLayout.rows(bots, query.trim())

    /** The rooms matching [query] by name (iOS `inbox.rooms(matching:)`). */
    fun rooms(rooms: List<BotGroupRoom>, query: String): List<BotGroupRoom> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return rooms
        return rooms.filter { it.name.contains(trimmed, ignoreCase = true) }
    }

    /**
     * The hit one Profile's session search contributes (iOS `searchBotChats`'s match):
     * only a `Bot Chat` row whose session id or compression identity is the bot's canonical
     * root or tip counts, and a bot the roster gave no canonical chat never matches.
     */
    fun chatHit(bot: BotSummary, results: List<HermesSessionSearchResult>): BotChatHit? {
        val current = listOfNotNull(bot.canonicalChatRoot, bot.canonicalChatTip).toSet()
        if (current.isEmpty()) return null
        val match = results.firstOrNull { row ->
            row.isBotChat && (row.rowId in current || row.identity in current)
        } ?: return null
        return BotChatHit(
            profileId = bot.id,
            snippet = match.snippet,
            isFromUser = match.role?.let { it == "user" },
        )
    }

    /**
     * Searches every bot's canonical chat for [query] through [searchProfile] (iOS
     * `BotInbox.searchBotChats`): the host's per-Profile search, filtered to the bot's own chat.
     */
    suspend fun searchChats(
        query: String,
        bots: List<BotSummary>,
        searchProfile: suspend (profile: String) -> List<HermesSessionSearchResult>,
    ): List<BotChatHit> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return emptyList()
        val hits = mutableListOf<BotChatHit>()
        for (bot in bots) {
            currentCoroutineContext().ensureActive()
            chatHit(bot, searchProfile(bot.id))?.let(hits::add)
        }
        return hits
    }
}
