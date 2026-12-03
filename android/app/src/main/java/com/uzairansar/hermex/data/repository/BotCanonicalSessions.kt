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
 * then keeps the REST rows, and a tap asks the host again with [canonicalChat] before it refuses
 * (`BotChatOpen`).
 */
interface BotCanonicalSessions {
    suspend fun canonicalSessions(): Map<String, CanonicalSessionSummary>

    /**
     * The canonical Bot Chat `session.list{profile}` names for [profile], or null.
     *
     * iOS settles a Bot Chat's identity on every attach with this call (`HermesConversation
     * .identify`, `522-530`): exactly one row, its `id` the durable root and its `resolved_id` the
     * compression tip the host resumes. Any other number of rows, a row without a root or tip, or
     * a host that refuses the call answers null — iOS throws `BotFailure.missingChat` /
     * `.unsupported` there, so no chat is opened and none is created.
     */
    suspend fun canonicalChat(profile: String): CanonicalSessionSummary?
}
