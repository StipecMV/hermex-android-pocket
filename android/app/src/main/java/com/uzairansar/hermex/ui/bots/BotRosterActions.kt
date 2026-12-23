package com.uzairansar.hermex.ui.bots

import com.uzairansar.hermex.core.model.ProfileDeleteResponse
import com.uzairansar.hermex.core.network.ApiError
import com.uzairansar.hermex.transport.HermesProfileCalls
import com.uzairansar.hermex.transport.HermesProfileChanges
import com.uzairansar.hermex.transport.HermesProfileLook
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * The roster row actions' decisions (iOS `organizeMenu` / swipe actions /
 * Delete confirmation, `BotsInboxView.swift:397-435,613-671,698-706`; the
 * gates and writes, `BotInbox.swift:529-629`).
 *
 * This is #224 S3: the UI/actions layer on the seams S1/S2 built. It decides
 * what a row offers, builds the look write for pin/hide/section and the
 * prefilled Duplicate, and reads a configure reply the way `configure`
 * does. It opens no socket, deletes nothing and refreshes nothing — the
 * caller owns the session, the in-flight set and the roster reload.
 *
 * Pin, hide and section writes ride the existing [BotProfileWire] as
 * `profiles.configure` look writes (the seam the editor's title save already
 * uses). Delete rides the REST `DELETE /api/profiles/{name}` endpoint S4 adds
 * (iOS `BotInbox.delete` / `BotClient.deleteProfile`): [deleteOutcome] reads
 * its reply the way iOS does, and the confirmation's "Hide Instead" — the
 * reversible path iOS puts beside Delete — still works through the same look
 * write.
 */

/** One write a roster row action can ask the caller to make. */
sealed interface BotRosterWrite {
    /** A `profiles.configure` look write for [botId], fields on the wire in [changes]. */
    data class Configure(val botId: String, val changes: HermesProfileChanges) : BotRosterWrite

    /**
     * Delete [botId] on the host. Only produced when the caller declared
     * the delete seam available; S4 lands the endpoint that carries it.
     */
    data class Delete(val botId: String) : BotRosterWrite
}

/** What one roster write came back as (iOS `configure`/`delete` outcomes). */
sealed interface BotRosterWriteOutcome {
    /** The host applied the write; the caller re-reads the roster. */
    data object Applied : BotRosterWriteOutcome

    /**
     * The look moved under us (`ui_meta_conflicts` non-null): the roster
     * was refreshed, the user decides whether to retry.
     */
    data object Conflict : BotRosterWriteOutcome

    /** The host answered but wrote nothing (no conflict): "did not save". */
    data object NotApplied : BotRosterWriteOutcome

    /** The write never landed: the socket refused it, or the frame was lost. */
    data class Refused(val message: String?) : BotRosterWriteOutcome
}

/**
 * What the REST `DELETE /api/profiles/{name}` came back as, read the way
 * `BotInbox.delete` reads its throwing `BotClient.deleteProfile`
 * (`BotInbox.swift:539-557`, `BotClient.swift:114-119`).
 */
sealed interface BotDeleteOutcome {
    /** The host answered `ok` true: the bot is gone, so the caller forgets it and reloads. */
    data object Deleted : BotDeleteOutcome

    /** The host refused the call (`ApiError.Http`), the iOS `BotFailure.rejected` branch. */
    data object Refused : BotDeleteOutcome

    /**
     * No reply, or a body that never says `ok` true: the caller cannot tell whether the
     * delete landed. iOS throws `unsupported` for a non-`ok` body, which also lands here.
     */
    data object Uncertain : BotDeleteOutcome
}

/**
 * The long-press menu and the swipes for one bot, derived once so the
 * Compose layer only draws them. [section] names the bot's own section
 * (inert, iOS `:656,661`), and [mayDelete] is `id != "default"` and
 * [mayEdit] — the built-in Profile is the host itself and Hermes refuses
 * to delete it (`BotInbox.swift:529-532`).
 */
data class BotRowActions(
    val mayEdit: Boolean,
    val mayDelete: Boolean,
    /** The Pin/Unpin verb for this bot (menu and leading swipe). */
    val pinVerb: String,
    /** The Hide/Unhide verb for this bot (menu and trailing swipe). */
    val hideVerb: String,
    /** The section to file under next, when the bot is not already in one. */
    val sections: List<BotSectionName>,
    /** The bot's own section while filed; its menu row is inert. */
    val inOwnSection: Boolean,
    /** True while the bot carries a section id, so "Remove from Section" shows. */
    val filed: Boolean,
)

object BotRosterActions {
    /** iOS `mayEdit`: live link and no write in flight for this bot. */
    fun mayEdit(bot: BotSummary, editing: Set<String>, live: Boolean): Boolean =
        live && bot.id !in editing

    /** iOS `mayDelete`: never the built-in Profile, and only while editable. */
    fun mayDelete(bot: BotSummary, editing: Set<String>, live: Boolean): Boolean =
        bot.id != BotIdentity.DefaultProfileName && mayEdit(bot, editing, live)

    /**
     * The menu/swipe derivation for [bot] (iOS `organizeMenu`, `:613-671`).
     * Delete is derived faithfully here; whether the menu *shows* it is the
     * Compose layer's call, gated on the caller carrying the S4 endpoint.
     */
    fun actions(
        bot: BotSummary,
        editing: Set<String>,
        live: Boolean,
        sectionNames: List<BotSectionName>,
    ): BotRowActions {
        val mayEdit = mayEdit(bot, editing, live)
        // A bot is filed in its own section only when both halves are present:
        // an id without a name cannot be headed (BotInbox.swift:63).
        val filed = bot.sectionId != null && bot.sectionName != null
        return BotRowActions(
            mayEdit = mayEdit,
            mayDelete = mayDelete(bot, editing, live),
            pinVerb = if (bot.pinned) "Unpin" else "Pin",
            // The menu names the bot form (iOS `organizeMenu` says \"Hide bot\");
            // the trailing swipe's shorter \"Hide\"/\"Unhide\" is its own label.
            hideVerb = if (bot.hidden) "Unhide" else "Hide bot",
            sections = sectionNames,
            inOwnSection = filed && sectionNames.any { it.id == bot.sectionId },
            filed = bot.sectionId != null,
        )
    }

    /** `setPinned` (`BotInbox.swift:570`): merge `pinned` into the whole block. */
    fun setPinned(bot: BotSummary, pinned: Boolean): BotRosterWrite.Configure =
        configure(bot, buildJsonObject { put("pinned", pinned) })

    /** `setHidden` (`:571`): merge `hidden` into the whole block. */
    fun setHidden(bot: BotSummary, hidden: Boolean): BotRosterWrite.Configure =
        configure(bot, buildJsonObject { put("hidden", hidden) })

    /** `moveToSection` (`:575`): stamp the section's id and headed name. */
    fun moveToSection(bot: BotSummary, section: BotSectionName): BotRosterWrite.Configure? {
        if (bot.sectionId == section.id && bot.sectionName == section.name) return null
        return configure(
            bot,
            buildJsonObject {
                put("sectionId", section.id)
                put("sectionName", section.name)
            },
        )
    }

    /**
     * `moveToNewSection` (`:577-590`): a blank name writes nothing, an exact
     * existing name joins that section, otherwise a fresh section id
     * (`sec-<epoch ms base36>-<5 base36 chars>`, `:596-601`).
     */
    fun moveToNewSection(
        bot: BotSummary,
        rawName: String,
        sectionNames: List<BotSectionName>,
        newSectionId: String,
    ): BotRosterWrite.Configure? {
        val name = rawName.trim()
        if (name.isEmpty()) return null
        sectionNames.firstOrNull { it.name == name }?.let { existing ->
            return moveToSection(bot, existing)
        }
        return configure(
            bot,
            buildJsonObject {
                put("sectionId", newSectionId)
                put("sectionName", name)
            },
        )
    }

    /**
     * `removeFromSection` (`:592-594`): explicit nulls, not missing keys —
     * Desktop merges the host's meta over its local copy, so a dropped key
     * would keep the stale section alive.
     */
    fun removeFromSection(bot: BotSummary): BotRosterWrite.Configure =
        configure(
            bot,
            buildJsonObject {
                put("sectionId", kotlinx.serialization.json.JsonNull)
                put("sectionName", kotlinx.serialization.json.JsonNull)
            },
        )

    /** The Delete intent, when the caller can carry it (see the file note). */
    fun delete(bot: BotSummary): BotRosterWrite.Delete = BotRosterWrite.Delete(bot.id)

    /**
     * Reads the REST delete the way `BotClient.deleteProfile` does: only `ok` true
     * counts as deleted; an HTTP refusal is the host keeping the bot; anything else
     * (no reply, decoding trouble, a body without `ok` true) is uncertain. A lost
     * reply is never retried here — the next roster read settles it.
     */
    fun deleteOutcome(result: Result<ProfileDeleteResponse>): BotDeleteOutcome =
        result.fold(
            onSuccess = { reply ->
                if (reply.ok == true) BotDeleteOutcome.Deleted else BotDeleteOutcome.Uncertain
            },
            onFailure = { error ->
                if (error is ApiError.Http) BotDeleteOutcome.Refused else BotDeleteOutcome.Uncertain
            },
        )

    /**
     * The one-line notice a delete leaves (iOS `BotInbox.delete`'s two failure
     * sentences); a delete that landed says nothing, because the roster reload does.
     */
    fun deleteNotice(outcome: BotDeleteOutcome): String? = when (outcome) {
        BotDeleteOutcome.Deleted -> null
        BotDeleteOutcome.Refused -> "Hermes did not delete this bot. It is still on the host."
        BotDeleteOutcome.Uncertain ->
            "Could not confirm whether the bot was deleted. Pull down to refresh."
    }

    /** "Hide Instead" (`BotsInboxView.swift:703`): the reversible alternative. */
    fun hideInstead(bot: BotSummary): BotRosterWrite.Configure = setHidden(bot, hidden = true)

    /**
     * Reads a `profiles.configure` reply the way `configure` does
     * (`BotInbox.swift:614-618`): `applied.ui_meta` true landed; a
     * non-null `ui_meta_conflicts` means another writer moved the look;
     * anything else wrote nothing. A refused frame wrote nothing either,
     * but says "did not save" rather than naming the conflict.
     */
    fun outcome(reply: BotProfileReply): BotRosterWriteOutcome {
        return when (reply) {
            is BotProfileReply.Refused -> BotRosterWriteOutcome.Refused(reply.message)
            is BotProfileReply.Answered -> {
                val applied = HermesProfileCalls.decodeApplied(reply.result)
                when {
                    applied.applied("ui_meta") -> BotRosterWriteOutcome.Applied
                    applied.lookConflict -> BotRosterWriteOutcome.Conflict
                    else -> BotRosterWriteOutcome.NotApplied
                }
            }
        }
    }

    /**
     * The Duplicate's create outcome (iOS `BotCreator.createProfile`, `BotCreator.swift:203-219`):
     * the host answered `ok: true` — the bot exists; a refusal, a lost frame or a reply without
     * `ok: true` created nothing.
     */
    fun createOutcome(reply: BotProfileReply): BotCreateOutcome = when (reply) {
        is BotProfileReply.Refused -> BotCreateOutcome.Failed
        is BotProfileReply.Answered -> {
            val payload = reply.result as? JsonObject
            val ok = (payload?.get("ok") as? JsonPrimitive)
                ?.let { it.booleanOrNull ?: it.contentOrNull?.toBooleanStrictOrNull() }
            if (ok == true) BotCreateOutcome.Created else BotCreateOutcome.Failed
        }
    }

    /**
     * The duplicate's look write (iOS `BotCreator.configureLook`, `BotCreator.swift:243-255`): the
     * source's appearance under the new [title], written whole at revision 0 because the new
     * Profile carries no look yet.
     */
    fun setLook(botId: String, appearance: JsonObject, title: String): BotRosterWrite.Configure =
        BotRosterWrite.Configure(
            botId = botId,
            changes = HermesProfileChanges(
                name = botId,
                look = HermesProfileLook(fields = BotDuplicate.lookFields(appearance, title), revision = 0),
            ),
        )

    /** Builds the one `profiles.configure` write: whole block, read revision. */
    private fun configure(bot: BotSummary, changes: JsonObject): BotRosterWrite.Configure {
        val merged = JsonObject(bot.look + changes)
        return BotRosterWrite.Configure(
            botId = bot.id,
            changes = HermesProfileChanges(
                name = bot.id,
                look = HermesProfileLook(fields = merged, revision = bot.lookRevision ?: 0),
            ),
        )
    }
}

/** The Duplicate sheet's prefill (iOS `BotCreator.init(source:)`, `:90-106`). */
data class BotDuplicatePrefill(
    /** "<name> copy", the title the sheet opens with. */
    val title: String,
    /** The source's description as the role field's starting text. */
    val role: String?,
    /** The source Profile the host clones from (`cloneFrom`). */
    val cloneFrom: String,
    /** "Copies %@'s instructions, settings and skills…" — fact, not a promise the create made. */
    val sourceName: String,
    /**
     * The source's appearance keys (iOS `BotProfileAppearance(profile:)`), title left for the
     * sheet: what the copy's look is written from once the host has created it.
     */
    val appearance: JsonObject = JsonObject(emptyMap()),
)

/**
 * What a `profiles.create` answer says landed (iOS `BotCreator.createProfile`'s `ok` guard):
 * only `ok` true means the host made the bot; anything else created nothing.
 */
sealed interface BotCreateOutcome {
    data object Created : BotCreateOutcome

    data object Failed : BotCreateOutcome
}

object BotDuplicate {
    /** `<source name> copy` (iOS `String(localized: "\(source.name) copy")`). */
    fun prefill(bot: BotSummary): BotDuplicatePrefill = BotDuplicatePrefill(
        title = "${bot.name} copy",
        role = bot.description,
        cloneFrom = bot.id,
        sourceName = bot.name,
        appearance = appearanceLook(bot.look),
    )

    /**
     * The source's look reduced to the keys a duplicate copies (iOS
     * `BotProfileAppearance(profile:)` + `merging(into:)`, `BotProfileAppearance.swift:16-47`):
     * `expression`, a generated face (`hermexAvatar`) and the custom drawn face (`custom`,
     * `shape`, `color`, `imageKind`). Desktop's roster keys — `pinned`, `hidden`, `sectionId`,
     * `sectionName`, `title` — stay behind: the copy starts unfiled and visible, and names
     * itself from the sheet's title.
     */
    fun appearanceLook(look: JsonObject): JsonObject {
        val result = LinkedHashMap<String, JsonElement>()
        BotIdentity.text(look, "expression")?.let { result["expression"] = JsonPrimitive(it) }
        look[GENERATED_LOOK_KEY]?.let { result[GENERATED_LOOK_KEY] = it }
        val shape = BotIdentity.text(look, "shape")
        val color = BotIdentity.text(look, "color")
        val custom = BotIdentity.flag(look, "custom") || shape != null || color != null
        if (custom) {
            result["custom"] = JsonPrimitive(true)
            shape?.let { result["shape"] = JsonPrimitive(it) }
            color?.let { result["color"] = JsonPrimitive(it) }
            BotIdentity.text(look, "imageKind")?.let { result["imageKind"] = JsonPrimitive(it) }
        }
        return JsonObject(result)
    }

    /** The duplicate's look as the host receives it: [appearance] under the new [title]. */
    fun lookFields(appearance: JsonObject, title: String): JsonObject {
        val merged = appearance.toMutableMap()
        val trimmed = title.trim()
        if (trimmed.isEmpty()) merged.remove("title") else merged["title"] = JsonPrimitive(trimmed)
        return JsonObject(merged)
    }

    /** iOS `BotGeneratedAvatar.lookKey`: the look block's generated-face entry. */
    const val GENERATED_LOOK_KEY = "hermexAvatar"

    /**
     * The Profile name the sheet will mint from [title] (iOS
     * `BotProfileName.slug`, `BotCreator.swift:12-26`): fold diacritics,
     * lowercase, keep `[a-z0-9_]`, collapse the rest to single dashes,
     * cap at 64. Null when the result cannot be a Profile name.
     */
    fun slug(title: String): String? {
        val folded = java.text.Normalizer.normalize(title, java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .lowercase()
        val slug = buildString {
            var pendingDash = false
            for (char in folded) {
                if (char in 'a'..'z' || char in '0'..'9' || char == '_') {
                    if (pendingDash && isNotEmpty()) append('-')
                    pendingDash = false
                    append(char)
                } else {
                    pendingDash = true
                }
            }
        }.take(64)
        return slug.takeIf { ProfileNames.isValid(it) }
    }

    /**
     * Why [title] cannot create yet (iOS `nameProblem`, `:118-130`): the
     * slug is unusable, reserved, or already on the roster. Null means the
     * sheet may create. The returned strings are catalog keys the caller
     * localizes; an empty title is not a problem, just not ready.
     */
    fun nameProblem(title: String, rosterIds: Set<String>): String? {
        if (title.isBlank()) return null
        val slug = slug(title) ?: return "Use letters or numbers; “%@” is not allowed as a Profile name."
        if (slug in rosterIds) return "A bot named “%@” already exists on this Hermes."
        return null
    }

    /** True when the sheet may create: a valid, untaken slug (iOS `canCreate`). */
    fun canCreate(title: String, rosterIds: Set<String>): Boolean =
        !title.isBlank() && slug(title) != null && slug(title) !in rosterIds
}

/**
 * Hermes Profile names as the host validates them (iOS `BotProfileName`,
 * `BotCreator.swift:8-31`): `[a-z0-9][a-z0-9_-]{0,63}`, never `default` or
 * another reserved word. Kept beside the slug so the rule and its use
 * cannot drift apart; the settings screen's looser `ProfileNameRules`
 * stays its own.
 */
object ProfileNames {
    val reserved: Set<String> = setOf("hermes", "default", "test", "tmp", "root", "sudo")

    fun isValid(name: String): Boolean {
        if (name.isEmpty() || name.length > 64 || name in reserved) return false
        val first = name.first()
        if (first !in 'a'..'z' && first !in '0'..'9') return false
        return name.all { it in 'a'..'z' || it in '0'..'9' || it == '-' || it == '_' }
    }
}
