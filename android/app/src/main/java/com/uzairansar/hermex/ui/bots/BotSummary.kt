package com.uzairansar.hermex.ui.bots

import com.uzairansar.hermex.core.model.ProfileSummary
import com.uzairansar.hermex.core.model.SessionSummary

/**
 * One bot as the roster draws it. A Hermes bot *is* a Profile: the host lists them at
 * `GET /api/profiles` (`ProfileSummary`). iOS reads the same roster over the gateway's
 * `profiles.list` call and maps each row in `BotProfile.init`
 * (`HermesMobile/Features/Bots/BotConnection.swift`); this is that mapping over the REST row.
 *
 * Identity comes only from server fields via [BotIdentity]: the Desktop Bot Mode title
 * (`bot_title` / `ui_meta["hermes-bots"].title`), then `display_name`, then the Profile name
 * (`default` reads as "Hermes", as in Desktop). The description follows the same order.
 */
data class BotSummary(
    val id: String,
    val name: String,
    val description: String?,
    val model: String?,
    val isActive: Boolean,
    val isDefault: Boolean,
    /**
     * True when the host says this Profile has an avatar asset. Only `profiles.list` rows carry
     * this today; the REST roster omits it, so avatars are never fetched for a REST-only row.
     */
    val hasAvatar: Boolean = false,
    /**
     * Desktop's look revision for this bot (`ui_meta_revisions["hermes-bots"]`); null when the
     * host or bot has none, which makes the avatar cache refetch instead of trusting memory.
     */
    val lookRevision: Int? = null,
)

/** `profiles.list` / `/api/profiles` rows as the bot list draws them. */
object BotRoster {
    /** The Profile Hermes itself runs as; Desktop shows it as "Hermes". */
    const val DEFAULT_PROFILE_NAME = BotIdentity.DefaultProfileName
    const val DEFAULT_PROFILE_TITLE = BotIdentity.DefaultProfileTitle

    /**
     * Maps the roster rows in the order the host sent them, dropping rows without a name
     * and keeping only the first row of each Profile — the same two rules iOS applies in
     * `BotInbox.roster`.
     */
    fun fromProfiles(rows: List<ProfileSummary>?): List<BotSummary> {
        val ids = mutableSetOf<String>()
        return rows.orEmpty().mapNotNull(::fromProfile).filter { ids.add(it.id) }
    }

    /** One row; null when the host did not name the Profile, so nothing could identify it. */
    fun fromProfile(row: ProfileSummary): BotSummary? {
        val id = row.name?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val identity = BotIdentity.resolve(
            name = id,
            botTitle = row.botTitle,
            displayName = row.displayName,
            description = row.description,
            uiMeta = row.uiMeta,
        )
        return BotSummary(
            id = id,
            name = identity.title,
            description = identity.description,
            model = row.model?.trim()?.takeIf { it.isNotEmpty() },
            isActive = row.isActive == true,
            isDefault = row.isDefault == true,
            hasAvatar = row.hasAvatar == true,
            lookRevision = BotIdentity.lookRevision(row.uiMetaRevisions),
        )
    }
}

/**
 * Where opening a bot lands: its own chat when one already exists, otherwise a chat the
 * host creates for that Profile. iOS resumes the Profile's canonical chat; the REST roster
 * carries no canonical id, so the newest session whose `profile` is the bot's name stands in
 * for it.
 */
sealed interface BotChatTarget {
    /** The bot's newest chat, opened as it is — the main chat session is never touched. */
    data class Resume(val sessionId: String) : BotChatTarget

    /** No chat for this bot yet; the host creates one in the bot's Profile. */
    data object Create : BotChatTarget
}

/**
 * Picks the session opening [botId] should show. Only that Profile's live sessions count:
 * archived rows are left alone, blank ids are dropped, and the newest activity wins
 * (`last_message_at`, then `updated_at`, then `created_at`); ties fall back to the id so the
 * choice never depends on list order.
 */
fun botChatTarget(botId: String, sessions: List<SessionSummary>): BotChatTarget {
    val id = botId.trim()
    if (id.isEmpty()) return BotChatTarget.Create
    val newest = sessions
        .asSequence()
        .filter { it.profile?.trim() == id }
        .filter { it.archived != true }
        .filter { !it.sessionId.isNullOrBlank() }
        .sortedWith(
            compareByDescending<SessionSummary> { it.lastActivityAt ?: Double.NEGATIVE_INFINITY }
                .thenBy { it.sessionId },
        )
        .firstOrNull()
    return newest?.sessionId?.let { BotChatTarget.Resume(it) } ?: BotChatTarget.Create
}

/** The last time something happened in this session, as an epoch second; null when unknown. */
private val SessionSummary.lastActivityAt: Double?
    get() = lastMessageAt ?: updatedAt ?: createdAt
