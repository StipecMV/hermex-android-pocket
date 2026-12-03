package com.uzairansar.hermex.data.repository

import com.uzairansar.hermex.core.model.CanonicalSessionSummary

/**
 * Each Profile's canonical Bot Chat as the host's gateway reports it.
 *
 * `canonical_session` rides only on a `profiles.list` JSON-RPC row; the REST `/api/profiles`
 * roster never carries it (`docs/porting/android-notes.md`). iOS reads those rows on its inbox
 * socket (`BotInbox.reload` → `profiles.list(includeSessions: true)`, then `BotProfile.init`
 * keeps `canonical_session.id` / `resolved_id` / `last_active`, `BotConnection.swift:243-246`).
 * This is the same read, keyed by Profile name.
 *
 * Empty when the host names no canonical chats, or when the socket never answered: the roster
 * then falls back to [com.uzairansar.hermex.ui.bots.BotChatTarget.Create], exactly as a bot
 * without a canonical chat does.
 */
interface BotCanonicalSessions {
    suspend fun canonicalSessions(): Map<String, CanonicalSessionSummary>
}
