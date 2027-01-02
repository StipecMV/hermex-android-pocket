package com.uzairansar.hermex.ui.bots

import com.uzairansar.hermex.core.model.CanonicalSessionSummary
import com.uzairansar.hermex.core.model.ProfileSummary
import com.uzairansar.hermex.data.repository.BotGatewayRosterRow
import com.uzairansar.hermex.transport.HermesProfileLook
import kotlinx.serialization.json.JsonObject

/**
 * One bot as the roster draws it. A Hermes bot *is* a Profile: the host lists them at
 * `GET /api/profiles` (`ProfileSummary`). iOS reads the same roster over the gateway's
 * `profiles.list` call and maps each row in `BotProfile.init`
 * (`HermesMobile/Features/Bots/BotConnection.swift`); this is that mapping over the REST row.
 *
 * Identity comes only from server fields via [BotIdentity]: the Desktop Bot Mode title
 * (`bot_title` / `ui_meta["hermes-bots"].title`), then `display_name`, then the Profile name
 * (`default` reads as "Hermes", as in Desktop). The description follows the same order.
 *
 * Pinned, hidden and the user section are Desktop's roster organization, and Desktop stamps
 * each filed bot with the section's id and name (`sectionId`, `sectionName`); its section list
 * and order stay in Desktop's plugin storage, so nothing here invents them.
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
    /**
     * The canonical chat's last message preview (`canonical_session.preview`, iOS
     * `BotProfile.preview` in `BotConnection.swift:163`); the row's subtitle in the 2.7 inbox
     * (`BotsInboxView.swift:423-427`). Null when the host sends none.
     */
    val lastMessagePreview: String? = null,
    /** Desktop pinned this bot to the top of the inbox (`hermes-bots.pinned`, literal `true`). */
    val pinned: Boolean = false,
    /** Desktop hid this bot behind the inbox's "Show hidden" toggle (`hermes-bots.hidden`). */
    val hidden: Boolean = false,
    /**
     * Desktop's user section id (`hermes-bots.sectionId`), trimmed; null when unfiled. A bot with
     * an id but no [sectionName] cannot be headed, so iOS treats it as unfiled.
     */
    val sectionId: String? = null,
    /** The section's name as Desktop stamped it (`hermes-bots.sectionName`), trimmed; null when none. */
    val sectionName: String? = null,
    /**
     * Desktop's `ui_meta["hermes-bots"]` object as received, unknown keys included. A pin, hide
     * or section write sends this block back whole with the changed fields applied, so
     * Desktop-only fields survive a round trip (iOS `BotProfile.look`, `BotConnection.swift:251`).
     * Empty when the row carries no block, which is also what a write would then start from.
     */
    val look: JsonObject = JsonObject(emptyMap()),
    /**
     * Desktop's raw title (`ui_meta["hermes-bots"].title`, or the REST `bot_title`), null when the
     * host names none. [name] is the resolved title; this keeps the distinction iOS's
     * `BotProfile.title` makes for `BotMentions` friendly names and the resolved `@mentions` note.
     */
    val title: String? = null,
    /** The core `display_name` field, which iOS `BotProfile.displayName` reads beside [title]. */
    val displayName: String? = null,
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
    ): List<ProfileSummary> = withGatewayRoster(
        rows,
        canonical.mapValues { (_, session) -> BotGatewayRosterRow(canonicalSession = session) },
    )

    /**
     * Overlays the gateway `profiles.list` roster row onto the REST `/api/profiles` row (#717).
     *
     * The REST roster never carries `ui_meta_revisions`, `has_avatar` or `canonical_session`;
     * without them a look write sent expected revision 0 (host held 1/2 → `ui_meta_conflicts` →
     * "This bot changed in Hermes Desktop") and every shape-only bot was fetched for an avatar.
     * The gateway row is the same Profile's data, so its look block, revision and asset flag
     * replace the REST row's; a field the gateway omits keeps the REST value.
     */
    fun withGatewayRoster(
        rows: List<ProfileSummary>,
        gateway: Map<String, BotGatewayRosterRow>,
    ): List<ProfileSummary> {
        if (gateway.isEmpty()) return rows
        return rows.map { row ->
            val name = row.name?.trim()?.takeIf { it.isNotEmpty() } ?: return@map row
            val source = gateway[name] ?: return@map row
            row.copy(
                canonicalSession = source.canonicalSession ?: row.canonicalSession,
                uiMeta = source.uiMeta ?: row.uiMeta,
                uiMetaRevisions = source.uiMetaRevisions ?: row.uiMetaRevisions,
                hasAvatar = source.hasAvatar ?: row.hasAvatar,
            )
        }
    }

    /** One row; null when the host did not name the Profile, so nothing could identify it. */
    fun fromProfile(row: ProfileSummary): BotSummary? {
        val id = row.name?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val look = BotIdentity.lookBlock(row.uiMeta)
        val identity = BotIdentity.resolve(
            name = id,
            botTitle = row.botTitle,
            displayName = row.displayName,
            description = row.description,
            uiMeta = row.uiMeta,
        )
        val canonical = row.canonicalSession
        // The REST roster omits `has_avatar` (only gateway `profiles.list` rows carry it), so a
        // stored `imageKind` — `"shape"` for a drawn face, `"photo"` for an upload — is the
        // fallback signal that Desktop has a face to read, mirroring iOS `BotProfile.hasAvatar`.
        // A gateway row that explicitly answers `has_avatar` is authoritative (#717): a drawn
        // shape with no asset file must not be fetched (the host answers `found:false`).
        val imageKind = BotIdentity.text(look, HermesProfileLook.IMAGE_KIND_KEY)
        return BotSummary(
            id = id,
            name = identity.title,
            description = identity.description,
            model = row.model?.trim()?.takeIf { it.isNotEmpty() },
            provider = row.provider?.trim()?.takeIf { it.isNotEmpty() },
            isActive = row.isActive == true,
            isDefault = row.isDefault == true,
            hasAvatar = row.hasAvatar
                ?: (imageKind == BotAppearance.DRAWN_KIND || imageKind == BotAppearance.PHOTO_KIND),
            lookRevision = BotIdentity.lookRevision(row.uiMetaRevisions),
            canonicalChatRoot = canonical?.id?.trim()?.takeIf { it.isNotEmpty() },
            canonicalChatTip = canonical?.resolvedId?.trim()?.takeIf { it.isNotEmpty() },
            lastActiveAt = canonical?.lastActive,
            lastMessagePreview = canonical?.preview?.trim()?.takeIf { it.isNotEmpty() },
            pinned = BotIdentity.flag(look, "pinned"),
            hidden = BotIdentity.flag(look, "hidden"),
            sectionId = BotIdentity.text(look, "sectionId"),
            sectionName = BotIdentity.text(look, "sectionName"),
            look = look ?: JsonObject(emptyMap()),
            title = BotIdentity.text(look, "title")
                ?: row.botTitle?.trim()?.takeIf { it.isNotEmpty() },
            displayName = row.displayName?.trim()?.takeIf { it.isNotEmpty() },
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
