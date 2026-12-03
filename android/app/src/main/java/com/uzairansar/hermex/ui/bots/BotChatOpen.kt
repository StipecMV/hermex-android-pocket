package com.uzairansar.hermex.ui.bots

import com.uzairansar.hermex.data.repository.BotCanonicalSessions

/**
 * iOS `BotFailure.missingChat` copy, verbatim (`BotProtocol.swift:82`): the refusal a bot with no
 * canonical chat gets, and the only thing that happens to the tap. Nothing is created.
 */
const val BOT_MISSING_CHAT_MESSAGE = "Open this bot’s chat in Hermes Desktop, then refresh."

/** What a bot tap does once the host has been asked ([resolveBotChat]). */
sealed interface BotChatOpen {
    /** The canonical chat to open: a root the roster named, or the tip `session.list` resolved. */
    data class Session(val sessionId: String) : BotChatOpen

    /** The host names no canonical chat for the Profile; the user sees [BOT_MISSING_CHAT_MESSAGE]. */
    data object MissingChat : BotChatOpen
}

/**
 * The session opening [bot] lands on, or the refusal.
 *
 * A roster root opens as it is ([botChatTarget]). With none, the tap asks the gateway's
 * `session.list{profile}` ([BotCanonicalSessions.canonicalChat]) — the read iOS makes on every
 * Bot Chat attach (`HermesConversation.identify`, `522-530`): exactly one row is the bot's chat,
 * its `id` is the root and its `resolved_id` the tip the host resumes. iOS throws
 * `BotFailure.missingChat` when the host names any other number of rows, and `.unsupported` when
 * the row carries no root or tip; both leave the conversation unopened, so neither creates a
 * session here either.
 */
suspend fun resolveBotChat(
    bot: BotSummary,
    canonicalChats: BotCanonicalSessions?,
): BotChatOpen {
    when (val target = botChatTarget(bot)) {
        is BotChatTarget.Resume -> return BotChatOpen.Session(target.sessionId)
        BotChatTarget.MissingChat -> Unit
    }
    val row = canonicalChats?.canonicalChat(bot.id) ?: return BotChatOpen.MissingChat
    if (row.id.isNullOrBlank()) return BotChatOpen.MissingChat
    val tip = row.resolvedId?.trim()?.takeIf { it.isNotEmpty() } ?: return BotChatOpen.MissingChat
    return BotChatOpen.Session(tip)
}
