package com.uzairansar.hermex.transport

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import java.util.Base64

/**
 * `profiles.describe` / `profiles.configure`: the one pair that reads and writes a Profile's
 * persona. Shaped exactly like `HermesCall.profilesDescribe`, `HermesCall.ProfileChanges.params`
 * and `BotProfileDetails.init` in Hermex iOS 2.2.0:
 *
 *  - `profiles.describe` sends only `name` and answers `name`, `description` and `soul` —
 *    "soul" on the wire is what the editor shows as *Instructions*;
 *  - `profiles.configure` sends only the fields being written, each under its own wire key
 *    (`description`, `soul`), and reports back per field under `applied`;
 *  - a bot's display name is not a Profile field at all: Desktop's look block keeps it under
 *    `ui_meta["hermes-bots"].title`, written whole under the revision it was read at.
 *
 * Nothing here invents a key: every name below appears in `HermesCall.swift` (`ProfileChanges`)
 * or in `BotProfileDetails`.
 */
object HermesProfileCalls {
    /** The `ui_meta` block Desktop's Bot Mode plugin owns; iOS `BotIdentity.BotsMetaKey`. */
    const val LOOK_KEY = "hermes-bots"

    /** `profiles.describe` params (iOS `HermesCall.params`, `case .profilesDescribe`). */
    fun describe(name: String): JsonObject = buildJsonObject {
        put("name", name)
    }

    /**
     * The describe call as the transport sends it; a blank name is refused here rather than on
     * the wire, the same guard iOS keeps in `HermesCall.isValid`.
     */
    fun describeRequest(name: String): HermesHostRequest {
        require(name.isNotEmpty()) { "profiles.describe needs a Profile name" }
        return HermesHostRequest(HermesMethod.ProfilesDescribe, describe(name))
    }

    /** `profiles.configure` as the transport sends it; an inadmissible write never leaves. */
    fun configureRequest(changes: HermesProfileChanges): HermesHostRequest {
        require(changes.isAdmissible) { "a profiles.configure this app must never send: $changes" }
        return HermesHostRequest(HermesMethod.ProfilesConfigure, changes.params())
    }

    /**
     * `profiles.create` as the transport sends it (iOS `HermesCall.profilesCreate`): a new bot,
     * cloned from `clone_from` or from scratch. An inadmissible create never leaves, the guard
     * iOS keeps in `HermesCall.NewProfile.isAdmissible`.
     */
    fun createRequest(profile: HermesNewProfile): HermesHostRequest {
        require(profile.isAdmissible) { "a profiles.create this app must never send: $profile" }
        return HermesHostRequest(HermesMethod.ProfilesCreate, profile.params())
    }

    /**
     * The avatar asset's wire name: the only asset Hermex reads (iOS `HermesCall.swift:651-654`).
     */
    const val AVATAR_ASSET = "avatar"

    /**
     * The largest `data:` a `profiles.set_asset` replace may carry (iOS `HermesCall.admit`,
     * `:896-899`): base64 for the server's 2 MB decoded cap, with small data-URL headroom.
     * Counted in UTF-8 bytes, as iOS counts `data.utf8.count`.
     */
    const val MAX_AVATAR_DATA_BYTES = 3_000_000

    /** True when a replace of [data] meets iOS `HermesCall.admit` for `.profilesSetAsset`. */
    fun isAvatarDataAdmissible(data: String): Boolean =
        data.isNotEmpty() && data.toByteArray(Charsets.UTF_8).size <= MAX_AVATAR_DATA_BYTES

    /**
     * `profiles.get_asset` asking for the avatar (iOS `case .profilesGetAsset`
     * `HermesCall.swift:650`): only `name` and the `avatar` asset, never another asset.
     */
    fun getAvatar(name: String): JsonObject = buildJsonObject {
        put("name", name)
        put("asset", AVATAR_ASSET)
    }

    /** The read call as the transport sends it; the store filters blank Profile names first. */
    fun getAvatarRequest(name: String): HermesHostRequest =
        HermesHostRequest(HermesMethod.ProfilesGetAsset, getAvatar(name))

    /**
     * A `profiles.get_asset` answer as a usable avatar `data:` URL, or null (iOS
     * `BotAvatarStore.asset`, `:95-100`): the host must say `found`, the `data` must be a
     * base64 `data:image/…` URL within [MAX_AVATAR_DATA_BYTES] (counted in UTF-8 bytes), and
     * the payload must actually decode. Anything else leaves the row on its drawn face.
     */
    fun decodeAvatarAsset(result: JsonElement?): String? {
        val payload = result as? JsonObject ?: return null
        if (payload["found"].flag() != true) return null
        val data = payload["data"] as? JsonPrimitive ?: return null
        if (!data.isString) return null
        val text = data.content
        if (text.toByteArray(Charsets.UTF_8).size > MAX_AVATAR_DATA_BYTES) return null
        if (!text.startsWith("data:image/")) return null
        val comma = text.indexOf(',')
        if (comma < 0) return null
        if (!text.substring(0, comma).endsWith(";base64")) return null
        val decoded = try {
            Base64.getDecoder().decode(text.substring(comma + 1))
        } catch (_: IllegalArgumentException) {
            return null
        }
        if (decoded.isEmpty()) return null
        return text
    }

    /** `profiles.set_asset` with an avatar `data:` URL (iOS `case .profilesSetAsset(let name, .replace(let data))`). */
    fun setAvatar(name: String, data: String): JsonObject = buildJsonObject {
        put("name", name)
        put("asset", AVATAR_ASSET)
        put("data", data)
    }

    /** `profiles.set_asset` clearing the avatar (iOS `case .profilesSetAsset(let name, .clear)`). */
    fun clearAvatar(name: String): JsonObject = buildJsonObject {
        put("name", name)
        put("asset", AVATAR_ASSET)
        put("clear", true)
    }

    /**
     * The replace call as the transport sends it; a payload over the cap (or a blank name or
     * data) is refused here rather than on the wire, the same guard iOS keeps in `admit()`.
     */
    fun setAvatarRequest(name: String, data: String): HermesHostRequest {
        require(name.isNotEmpty() && isAvatarDataAdmissible(data)) {
            "a profiles.set_asset this app must never send: name=$name bytes=${data.toByteArray(Charsets.UTF_8).size}"
        }
        return HermesHostRequest(HermesMethod.ProfilesSetAsset, setAvatar(name, data))
    }

    /** The clear call as the transport sends it; a blank name is refused here, as iOS keeps it. */
    fun clearAvatarRequest(name: String): HermesHostRequest {
        require(name.isNotEmpty()) { "profiles.set_asset needs a Profile name" }
        return HermesHostRequest(HermesMethod.ProfilesSetAsset, clearAvatar(name))
    }

    /**
     * A `profiles.set_asset` answer (iOS `BotProfileEditor.saveAvatar`, `:447`): only
     * `{ok: true, asset: "avatar"}` means the host wrote the asset; anything else — a missing
     * flag, another asset name, a non-object — writes nothing, so the look and the cached face
     * must not move.
     */
    fun decodeAssetSet(result: JsonElement?): HermesAvatarAssetResult? {
        val payload = result as? JsonObject ?: return null
        if (payload["ok"].flag() != true) return null
        val asset = payload.text("asset") ?: return null
        return HermesAvatarAssetResult(asset = asset)
    }

    /**
     * A `profiles.describe` answer as the editor needs it (iOS `BotProfileDetails`). Every field
     * is optional on the wire: a missing `description` or `soul` reads as empty, a missing model
     * pair as no model, and a host that names another Profile yields null instead of a draft
     * written to the wrong bot.
     */
    fun decodeDetails(result: JsonElement?, expectedName: String): HermesProfileDetails? {
        val payload = result as? JsonObject ?: return null
        val name = payload.text("name") ?: expectedName
        if (name != expectedName) return null
        val model = payload["model"] as? JsonObject
        return HermesProfileDetails(
            name = name,
            description = payload.text("description").orEmpty(),
            instructions = payload.text("soul").orEmpty(),
            modelId = model?.text("default")?.takeIf { it.isNotEmpty() },
            modelProvider = model?.text("provider")?.takeIf { it.isNotEmpty() },
            skills = capabilities(payload["skills"]),
            toolsets = capabilities(payload["toolsets"], label = "label") { row ->
                // iOS `BotProfileDetails` prints a toolset's description and tool count as
                // "description · count", dropping whichever half the host omitted.
                listOfNotNull(row.text("description"), (row["tool_count"] as? JsonPrimitive)?.intOrNull?.toString())
                    .filter { it.isNotEmpty() }
                    .joinToString(" · ")
            },
            mcpServers = capabilities(payload["mcp_servers"]) { row -> row.text("transport") },
        )
    }

    /**
     * One of `profiles.describe`'s capability lists (iOS `BotProfileDetails.capabilities`):
     * the row's `name` is the id every write addresses, the first occurrence of an id wins,
     * and a row without a usable name is skipped rather than written back nameless. `enabled`
     * is true unless the host explicitly said false, exactly as iOS reads `.flag != false`.
     */
    private fun capabilities(
        payload: JsonElement?,
        label: String = "name",
        detail: (JsonObject) -> String? = { null },
    ): List<HermesProfileCapability> {
        val rows = payload as? JsonArray ?: return emptyList()
        val seen = mutableSetOf<String>()
        return rows.mapNotNull { element ->
            val row = element as? JsonObject ?: return@mapNotNull null
            val id = row.text("name") ?: return@mapNotNull null
            if (!seen.add(id)) return@mapNotNull null
            HermesProfileCapability(
                id = id,
                name = row.text(label) ?: id,
                detail = detail(row)?.takeIf { it.isNotEmpty() },
                enabled = row["enabled"].flag() != false,
            )
        }
    }

    /**
     * A `profiles.configure` answer (iOS `BotProfileEditor.apply`): which fields the host wrote,
     * whether it wants a model change confirmed first, and the look revision it now holds.
     * `applied` is read defensively — a host that answers with a bare `{}` wrote nothing.
     */
    fun decodeApplied(result: JsonElement?): HermesProfileApplied {
        val payload = result as? JsonObject ?: return HermesProfileApplied()
        val applied = payload["applied"] as? JsonObject
        val revisions = applied?.get("ui_meta_revisions") as? JsonObject
        return HermesProfileApplied(
            fields = applied?.entries.orEmpty()
                .filter { (_, value) -> value.flag() == true }
                .map { (key, _) -> key }
                .toSet(),
            lookConflict = applied?.get("ui_meta_conflicts").let { it != null && it !is JsonNull },
            confirmRequired = payload["confirm_required"].flag() == true,
            confirmMessage = payload.text("confirm_message"),
            lookRevision = (revisions?.get(LOOK_KEY) as? JsonPrimitive)?.intOrNull,
        )
    }
}

/**
 * One Profile's persona as `profiles.describe` answered it. `instructions` is the host's `soul`.
 *
 * `skills`, `toolsets` and `mcp_servers` are the Capabilities section's three lists, each row
 * shaped as iOS `BotProfileCapability`: the canonical `id` a write names, the display `name`,
 * an optional `detail` line and whether the host currently grants it.
 */
data class HermesProfileDetails(
    val name: String,
    val description: String,
    val instructions: String,
    val modelId: String? = null,
    val modelProvider: String? = null,
    val skills: List<HermesProfileCapability> = emptyList(),
    val toolsets: List<HermesProfileCapability> = emptyList(),
    val mcpServers: List<HermesProfileCapability> = emptyList(),
)

/** One grantable capability (iOS `BotProfileCapability`), read from `profiles.describe`. */
data class HermesProfileCapability(
    val id: String,
    val name: String,
    val detail: String? = null,
    val enabled: Boolean = true,
)

/**
 * The whole `hermes-bots` look block plus the revision it was read at, because Desktop's
 * compare-and-swap takes both: iOS `HermesCall.Look`.
 */
data class HermesProfileLook(
    val fields: JsonObject,
    val revision: Int,
) {
    /**
     * The look with only `title` replaced, trimmed, as iOS `BotProfileAppearance.merging(into:)`
     * writes it. A blank title removes the key rather than storing an empty one, and every other
     * key the host keeps — Desktop-owned fields, newer builds' fields — rides along untouched.
     */
    fun withTitle(title: String): HermesProfileLook {
        val trimmed = title.trim()
        val merged = fields.toMutableMap()
        if (trimmed.isEmpty()) merged.remove("title") else merged["title"] = JsonPrimitive(trimmed)
        return copy(fields = JsonObject(merged))
    }

    /**
     * The look with the editor's static appearance written over it, as iOS
     * `BotProfileAppearance.merging(into:)` (`:41-58`) writes it:
     *
     *  - `expression` is always set or removed, whatever [appearance] says about [custom];
     *  - `custom`/`shape`/`color`/`imageKind` are written only when custom is on, and all four
     *    are removed when it is off, so Desktop never keeps half of a discarded face;
     *  - every other key — Desktop's pin, section, timestamps, a newer build's fields, and the
     *    `generated` avatar that belongs to the "Describe It" slice — rides along untouched.
     */
    fun withAppearance(appearance: HermesProfileLookAppearance): HermesProfileLook {
        val merged = fields.toMutableMap()
        merged.putOrRemove(EXPRESSION_KEY, appearance.expression)
        if (appearance.custom) {
            merged[CUSTOM_KEY] = JsonPrimitive(true)
            merged.putOrRemove(SHAPE_KEY, appearance.shape)
            merged.putOrRemove(COLOR_KEY, appearance.color)
            merged.putOrRemove(IMAGE_KIND_KEY, appearance.imageKind)
        } else {
            CUSTOM_KEYS.forEach(merged::remove)
        }
        return copy(fields = JsonObject(merged))
    }

    private fun MutableMap<String, JsonElement>.putOrRemove(key: String, value: String?) {
        val trimmed = value?.trim()
        if (trimmed.isNullOrEmpty()) remove(key) else put(key, JsonPrimitive(trimmed))
    }

    companion object {
        /** The look a roster row carries, or null when it carries none. */
        fun from(uiMeta: JsonElement?): HermesProfileLook? {
            val block = (uiMeta as? JsonObject)?.get(HermesProfileCalls.LOOK_KEY) as? JsonObject
                ?: return null
            return HermesProfileLook(fields = block, revision = 0)
        }

        /** Desktop's revision for that block (`ui_meta_revisions["hermes-bots"]`). */
        fun revisionOf(uiMetaRevisions: JsonElement?): Int? =
            ((uiMetaRevisions as? JsonObject)?.get(HermesProfileCalls.LOOK_KEY) as? JsonPrimitive)
                ?.intOrNull

        /** The look keys the appearance write owns; iOS `BotProfileAppearance.merging(into:)`. */
        const val CUSTOM_KEY = "custom"
        const val SHAPE_KEY = "shape"
        const val COLOR_KEY = "color"
        const val IMAGE_KIND_KEY = "imageKind"
        const val EXPRESSION_KEY = "expression"

        /** Exactly the four keys a reset removes (iOS `BotProfileEditor.resetAppearance`). */
        val CUSTOM_KEYS = listOf(CUSTOM_KEY, SHAPE_KEY, COLOR_KEY, IMAGE_KIND_KEY)
    }
}

/**
 * The static look a bot's face is drawn from (iOS `BotProfileAppearance`): the five keys this
 * build writes, with `generated` deliberately absent — that avatar belongs to the "Describe It"
 * slice, which no Android surface edits. `imageKind` is `"shape"` for every drawn face; a photo
 * (`"photo"`) is an asset, not a look key, and is written by the avatar slice.
 */
data class HermesProfileLookAppearance(
    val custom: Boolean,
    val shape: String? = null,
    val color: String? = null,
    val imageKind: String? = null,
    val expression: String? = null,
)

/** A model pair `profiles.configure` may carry; not written by this slice (#155 chooses it). */
data class HermesProfileModel(
    val id: String,
    val provider: String,
)

/**
 * One `profiles.configure` write (iOS `HermesCall.ProfileChanges`). Only the fields a caller sets
 * are sent, so an edit to the description can never blank a soul this build didn't read.
 */
data class HermesProfileChanges(
    val name: String,
    val description: String? = null,
    val soul: String? = null,
    val model: HermesProfileModel? = null,
    /** Resends a model change the host asked to confirm. Only ever with [model]. */
    val confirmExpensiveModel: Boolean = false,
    val disabledSkills: List<String>? = null,
    val enabledToolsets: List<String>? = null,
    val enabledMcpServers: List<String>? = null,
    val look: HermesProfileLook? = null,
) {
    /** True when at least one field is being written; a configure that writes nothing is refused. */
    val changesSomething: Boolean
        get() = description != null || soul != null || model != null || disabledSkills != null ||
            enabledToolsets != null || enabledMcpServers != null || look != null

    /** iOS `ProfileChanges.isAdmissible`, key for key. */
    val isAdmissible: Boolean
        get() {
            val lists = listOfNotNull(disabledSkills, enabledToolsets, enabledMcpServers)
            return name.isNotEmpty() && changesSomething &&
                model?.let { it.id.isNotEmpty() && it.provider.isNotEmpty() } != false &&
                (!confirmExpensiveModel || model != null) &&
                lists.all { list -> list.all { it.isNotEmpty() } } &&
                (look?.revision ?: 0) >= 0
        }

    /** iOS `ProfileChanges.params`, including a look sent whole under its read revision. */
    fun params(): JsonObject = buildJsonObject {
        put("name", name)
        if (description != null) put("description", description)
        if (soul != null) put("soul", soul)
        if (model != null) {
            put("model", model.id)
            put("provider", model.provider)
            if (confirmExpensiveModel) put("confirm_expensive_model", true)
        }
        if (disabledSkills != null) put("disabled_skills", disabledSkills.toStringList())
        if (enabledToolsets != null) put("enabled_toolsets", enabledToolsets.toStringList())
        if (enabledMcpServers != null) put("enabled_mcp_servers", enabledMcpServers.toStringList())
        if (look != null) {
            put(
                "ui_meta",
                buildJsonObject { put(HermesProfileCalls.LOOK_KEY, look.fields) },
            )
            put(
                "ui_meta_expected_revisions",
                buildJsonObject { put(HermesProfileCalls.LOOK_KEY, look.revision) },
            )
        }
    }
}

/**
 * One `profiles.create` write (iOS `HermesCall.NewProfile`, `HermesCall.swift:837-850`, #566).
 * `cloneFrom` names the source Profile whose instructions, settings and skills the host copies;
 * without it the new bot starts from [soul] and [skipsBundledSkills].
 */
data class HermesNewProfile(
    val name: String,
    val description: String? = null,
    val cloneFrom: String? = null,
    val soul: String? = null,
    val model: HermesProfileModel? = null,
    val skipsBundledSkills: Boolean = false,
    val sharesCredentials: Boolean = true,
) {
    /** iOS `NewProfile.isAdmissible`: a valid Profile name, no empty text field, a real model. */
    val isAdmissible: Boolean
        get() {
            val texts = listOfNotNull(description, cloneFrom, soul)
            return isValidProfileName(name) &&
                texts.all { it.isNotEmpty() } &&
                model?.let { it.id.isNotEmpty() && it.provider.isNotEmpty() } != false &&
                !(skipsBundledSkills && cloneFrom != null)
        }

    /** iOS `NewProfile.params`, key for key: absent fields are not sent. */
    fun params(): JsonObject = buildJsonObject {
        put("name", name)
        if (description != null) put("description", description)
        if (cloneFrom != null) put("clone_from", cloneFrom)
        if (soul != null) put("soul", soul)
        if (model != null) {
            put("model", model.id)
            put("provider", model.provider)
        }
        if (skipsBundledSkills) put("no_skills", true)
        if (sharesCredentials) put("share_auth", true) else put("mirror_credentials", false)
    }

    companion object {
        private val reserved = setOf("hermes", "default", "test", "tmp", "root", "sudo")

        /** iOS `BotProfileName.isValid`: `[a-z0-9][a-z0-9_-]{0,63}`, never a reserved word. */
        fun isValidProfileName(name: String): Boolean {
            if (name.isEmpty() || name.length > 64 || name in reserved) return false
            val first = name.first()
            if (first !in 'a'..'z' && first !in '0'..'9') return false
            return name.all { it in 'a'..'z' || it in '0'..'9' || it == '-' || it == '_' }
        }
    }
}

/** What a `profiles.configure` answer says landed; iOS reads the same flags per field. */
data class HermesProfileApplied(
    /** Every `applied` key whose flag is true: `description`, `soul`, `ui_meta`, … */
    val fields: Set<String> = emptySet(),
    /** `applied.ui_meta_conflicts`: another writer moved the look past the revision sent. */
    val lookConflict: Boolean = false,
    /** The host wants an expensive model change confirmed; nothing was written. */
    val confirmRequired: Boolean = false,
    val confirmMessage: String? = null,
    /** `applied.ui_meta_revisions["hermes-bots"]`, the revision this save left behind. */
    val lookRevision: Int? = null,
) {
    fun applied(key: String): Boolean = key in fields
}

/** What a `profiles.set_asset` answer says landed (iOS `saveAvatar`'s `ok` + `asset` guard). */
data class HermesAvatarAssetResult(
    /** The asset the host wrote; `"avatar"` is the only one Hermex acknowledges. */
    val asset: String,
) {
    /** True only for the avatar asset: any other name left the look and the cache untouched. */
    val isAvatar: Boolean get() = asset == HermesProfileCalls.AVATAR_ASSET
}

private fun List<String>.toStringList(): JsonArray = JsonArray(map(::JsonPrimitive))

private fun JsonElement.text(key: String): String? =
    (this as? JsonObject)?.get(key)?.let { (it as? JsonPrimitive)?.contentOrNull }
        ?.trim()
        ?.takeIf { it.isNotEmpty() }

/** iOS `BotJSON.flag`: only a true boolean (or its string form) reads as written. */
private fun JsonElement?.flag(): Boolean? = when (this) {
    is JsonPrimitive -> booleanOrNull ?: contentOrNull?.toBooleanStrictOrNull()
    else -> null
}
