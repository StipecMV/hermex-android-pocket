package com.uzairansar.hermex.ui.bots

import com.uzairansar.hermex.core.model.CanonicalSessionSummary
import com.uzairansar.hermex.core.model.ProfileSummary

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
    /**
     * The provider half of the bot's Default Model from `/api/profiles` (`provider`), the key
     * `profiles.configure` writes next to `model`. Null on a host that names only the model,
     * which makes the pair read-only until `profiles.describe` fills it in.
     */
    val provider: String? = null,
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
    /**
     * The canonical Bot Chat's root (`canonical_session.id`), the host's durable answer to "which
     * chat is this bot's own" (`BotDeepLink.swift:6-12`). Opening a bot resumes exactly this id;
     * null when the host has no bot chat for the Profile yet.
     */
    val canonicalChatRoot: String? = null,
    /**
     * The compression tip the roster read resolved that root to (`canonical_session.resolved_id`).
     * The root is what a row opens; the tip only says how far the host has compressed the chain.
     */
    val canonicalChatTip: String? = null,
    /**
     * When something last happened in the canonical chat (`canonical_session.last_active`, epoch
     * seconds); the watermark seen/unread compares against. Null when the host reports none.
     */
    val lastActiveAt: Double? = null,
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

    /**
     * Overlays the host's gateway `profiles.list` canonical chats onto the REST roster rows.
     *
     * `canonical_session` rides only on the gateway rows (`BotCanonicalSessions`), so the REST
     * roster never names the chat a tap should open. iOS reads the canonical chat with the same
     * roster (`BotInbox.reload`); Android keeps the REST row for identity and copies in the one
     * field only the socket carries. A Profile the map does not name keeps its row untouched, so
     * a tap asks the host for that Profile's chat and refuses when it names none (#205).
     */
    fun withCanonicalChats(
        rows: List<ProfileSummary>,
        canonical: Map<String, CanonicalSessionSummary>,
    ): List<ProfileSummary> {
        if (canonical.isEmpty()) return rows
        return rows.map { row ->
            val session = row.name?.trim()?.let(canonical::get) ?: return@map row
            row.copy(canonicalSession = session)
        }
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
        val canonical = row.canonicalSession
        return BotSummary(
            id = id,
            name = identity.title,
            description = identity.description,
            model = row.model?.trim()?.takeIf { it.isNotEmpty() },
            provider = row.provider?.trim()?.takeIf { it.isNotEmpty() },
            isActive = row.isActive == true,
            isDefault = row.isDefault == true,
            hasAvatar = row.hasAvatar == true,
            lookRevision = BotIdentity.lookRevision(row.uiMetaRevisions),
            canonicalChatRoot = canonical?.id?.trim()?.takeIf { it.isNotEmpty() },
            canonicalChatTip = canonical?.resolvedId?.trim()?.takeIf { it.isNotEmpty() },
            lastActiveAt = canonical?.lastActive,
        )
    }
}

/**
 * Where opening a bot lands. The host owns the answer: a Profile row names its canonical Bot
 * Chat, and that root is the one destination every bot entry point reaches (iOS
 * `HermesConversation.canonicalChat`, `BotDeepLink.swift:6-12`).
 */
sealed interface BotChatTarget {
    /** The bot's canonical chat root, opened as it is — the main chat session is never touched. */
    data class Resume(val sessionId: String) : BotChatTarget

    /**
     * The row names no canonical chat, so the tap asks the gateway (`BotCanonicalSessions
     * .canonicalChat`) before it may open anything; iOS throws `BotFailure.missingChat` for the
     * same Profile (`HermesConversation.swift:525`). A bot chat is never fabricated here.
     */
    data object MissingChat : BotChatTarget
}

/**
 * Resolves what opening [bot] shows. Only the host's `canonical_session.id` is a valid answer:
 * a session that merely carries the same `profile` may be any chat the user started in that
 * Profile, so "newest session with this Profile" would open the wrong conversation. With no
 * canonical root the host is asked over the socket ([resolveBotChat]); iOS asks too and refuses
 * rather than creating one.
 */
fun botChatTarget(bot: BotSummary): BotChatTarget =
    bot.canonicalChatRoot
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
        ?.let { BotChatTarget.Resume(it) }
        ?: BotChatTarget.MissingChat
