package com.uzairansar.hermex.ui.bots

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Where opening a bot lands (`BotSummary.kt`, iOS `BotDeepLink.swift:6-12` and
 * `BotsInboxView.swift:447-459`).
 *
 * The host's `canonical_session.id` is the only valid answer: it is the durable root every bot
 * entry point reaches. A session that merely carries the same `profile` may be any chat the user
 * started in that Profile, so recency must never pick the target.
 */
class BotChatTargetTest {
    @Test
    fun theHostsCanonicalRootIsResumed() {
        val target = botChatTarget(bot("review", canonicalRoot = "bot-chat-root"))

        assertEquals(BotChatTarget.Resume("bot-chat-root"), target)
    }

    @Test
    fun theTargetIsTheRootNotTheCompressionTip() {
        // `canonical_session.resolved_id` is where the chain currently ends; the root is what a
        // row opens, so a host that compressed the chat still lands on the same conversation.
        val target = botChatTarget(
            bot("review", canonicalRoot = "bot-chat-root", canonicalTip = "compressed-tip"),
        )

        assertEquals(BotChatTarget.Resume("bot-chat-root"), target)
    }

    @Test
    fun aRootIsTrimmedBeforeItIsUsed() {
        val target = botChatTarget(bot("review", canonicalRoot = "  bot-chat-root  "))

        assertEquals(BotChatTarget.Resume("bot-chat-root"), target)
    }

    @Test
    fun aBotWithoutACanonicalChatIsRefused() {
        // No root names no chat, so the tap asks the host and refuses when it names none (#205).
        assertEquals(BotChatTarget.MissingChat, botChatTarget(bot("review")))
        assertEquals(BotChatTarget.MissingChat, botChatTarget(bot("review", canonicalRoot = "   ")))
        // A tip without a root identifies no destination: the root is the durable identity.
        assertEquals(
            BotChatTarget.MissingChat,
            botChatTarget(bot("review", canonicalRoot = null, canonicalTip = "tip-only")),
        )
    }

    private fun bot(
        id: String,
        canonicalRoot: String? = null,
        canonicalTip: String? = null,
        lastActiveAt: Double? = null,
    ): BotSummary = BotSummary(
        id = id,
        name = id,
        description = null,
        model = null,
        isActive = false,
        isDefault = false,
        canonicalChatRoot = canonicalRoot,
        canonicalChatTip = canonicalTip,
        lastActiveAt = lastActiveAt,
    )
}
