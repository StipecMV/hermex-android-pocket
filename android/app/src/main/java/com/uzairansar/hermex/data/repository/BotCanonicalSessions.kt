package com.uzairansar.hermex.data.repository

import com.uzairansar.hermex.core.model.CanonicalSessionSummary
import kotlinx.serialization.json.JsonElement

/**
 * The gateway `profiles.list` fields the REST `/api/profiles` roster lacks (#717): the canonical
 * Bot Chat, the look block and its compare-and-swap revision, and whether the host holds an
 * avatar asset. Desktop and iOS both read the gateway rows for these; the REST row cannot
 * answer a `profiles.configure` write's `ui_meta_expected_revisions` without the revision, so a
 * look edit sent from a REST-only roster always conflicted ("This bot changed in Hermes
 * Desktop").
 */
data class BotGatewayRosterRow(
    val canonicalSession: CanonicalSessionSummary? = null,
    val uiMeta: JsonElement? = null,
    val uiMetaRevisions: JsonElement? = null,
    val hasAvatar: Boolean? = null,
)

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
     * The gateway `profiles.list` roster rows keyed by Profile name (#717). Defaults to the
     * canonical chats only, which is all a transport that cannot read the full row can offer.
     */
    suspend fun gatewayRoster(): Map<String, BotGatewayRosterRow> =
        canonicalSessions().mapValues { (_, session) -> BotGatewayRosterRow(canonicalSession = session) }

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
