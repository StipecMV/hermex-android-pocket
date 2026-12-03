package com.uzairansar.hermex.ui.bots

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/**
 * How a bot is named in the Bots inbox, read only from server fields.
 *
 * iOS `BotProfile.init` (HermesMobile/Features/Bots/BotConnection.swift, `492afe81`) takes the
 * Desktop title from `ui_meta["hermes-bots"].title`, then the core `display_name`, then the
 * Profile name — with `default` reading as "Hermes", as in Desktop. The description follows the
 * same Desktop-then-core order. Android's REST roster carries the same block (`ui_meta`) and the
 * title a second time as `bot_title`, so both are consulted without inventing a shape.
 */
object BotIdentity {
    /** The Profile Hermes itself runs as; Desktop shows it as "Hermes". */
    const val DefaultProfileName = "default"
    const val DefaultProfileTitle = "Hermes"

    /** The `ui_meta` key Desktop's Bot Mode plugin owns. Other plugins' blocks stay off the roster. */
    const val BotsMetaKey = "hermes-bots"

    data class Identity(
        val title: String,
        val description: String?,
    )

    /**
     * Resolves one roster row's identity. [name] is the canonical Profile id; at least one of
     * the text fields is normally present, and a row with none still gets a stable title.
     */
    fun resolve(
        name: String,
        botTitle: String? = null,
        displayName: String? = null,
        description: String? = null,
        uiMeta: JsonElement? = null,
    ): Identity {
        val look = lookBlock(uiMeta)
        val title = firstText(
            elementText(look?.get("title")),
            botTitle,
            displayName,
        ) ?: if (name == DefaultProfileName) DefaultProfileTitle else name
        return Identity(
            title = title,
            description = firstText(elementText(look?.get("description")), description),
        )
    }

    /**
     * The `hermes-bots` block of a roster row's `ui_meta`, or null when the row carries none.
     * A host that sends another type here must not break the roster, hence the casts.
     */
    fun lookBlock(uiMeta: JsonElement?): JsonObject? =
        (uiMeta as? JsonObject)?.get(BotsMetaKey) as? JsonObject

    /**
     * A look flag (`pinned`, `hidden`), true only for a literal JSON `true`. iOS reads the same
     * keys with `BotJSON.flag` (`BotConnection.swift:247-248`), which matches only `.bool`, so a
     * host that sends `"true"` as text reads as unset rather than risking a wrong pin.
     */
    fun flag(look: JsonObject?, key: String): Boolean {
        val element = look?.get(key) as? JsonPrimitive ?: return false
        return !element.isString && element.booleanOrNull == true
    }

    /** A trimmed text field of the look block (`sectionId`, `sectionName`); null when absent. */
    fun text(look: JsonObject?, key: String): String? = elementText(look?.get(key))

    /**
     * `ui_meta_revisions["hermes-bots"]` — Desktop's compare-and-swap revision for a bot's look.
     * Absent on the REST roster and on hosts/bots that never wrote a look; null then, which tells
     * [BotAvatarStore] to refetch rather than trust a cached image.
     */
    fun lookRevision(uiMetaRevisions: JsonElement?): Int? =
        (uiMetaRevisions as? JsonObject)?.get(BotsMetaKey)?.let { revision ->
            (revision as? JsonPrimitive)?.intOrNull
        }

    private fun firstText(vararg candidates: String?): String? =
        candidates.firstOrNull { !it.isNullOrBlank() }?.trim()

    private fun elementText(element: JsonElement?): String? =
        (element as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
}
