package com.uzairansar.hermex.data.settings

import kotlin.math.abs
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put

/**
 * A message a screen shows: a string catalog key with its arguments, or the host's own words
 * verbatim. Keeping copy as keys in the pure models lets the same state-making code be tested on
 * the JVM while the Compose layer resolves it through `localizedString`.
 */
sealed interface SettingText {
    data class Key(val key: String, val args: List<Any?> = emptyList()) : SettingText
    data class Raw(val text: String) : SettingText
    /** Sentences joined with a space, as iOS appends each failed MCP server's sentence. */
    data class Joined(val parts: List<SettingText>) : SettingText

    companion object {
        fun key(key: String, vararg args: Any?): SettingText = Key(key, args.toList())
        fun raw(text: String): SettingText = Raw(text)

        /** This sentence followed by [other]'s, with the space iOS writes between them. */
        fun join(first: SettingText, other: SettingText): SettingText = when (first) {
            is Joined -> Joined(first.parts + other)
            else -> Joined(listOf(first, other))
        }
    }
}

/** What an install fetches (iOS `HermesPluginSource`, `HermesPluginsClient.swift:6-9`). */
sealed interface HermesPluginSource {
    /** A catalog entry, which the host resolves itself, at the commit the review showed. */
    data class Catalog(val name: String, val pin: String) : HermesPluginSource
    /** A repository at its latest commit. */
    data class Repo(val identifier: String) : HermesPluginSource
}

/**
 * One row of `plugins.manage list` on a Hermes host (iOS `HermesPlugin`,
 * `HermesPluginsClient.swift:14-67`). `key` is its identity: names collide across category folders.
 * `install_dir`, a host path, is never decoded.
 */
data class HermesPlugin(
    val key: String,
    val name: String,
    val version: String,
    val summary: String,
    /** The catalog tier a catalog install came from, or else where it came from: `bundled`, `user`, `git`. */
    val origin: String,
    /** The catalog entry a catalog install came from. */
    val catalogName: String?,
    /** False for anything the user installed, which the host's `source` marks as other than bundled. */
    val isBundled: Boolean,
    val isEnabled: Boolean,
    val hasUpdate: Boolean,
    /** The version a catalog install would update to, when the host knows it. */
    val updateVersion: String?,
    /** The manifest's settings form, empty for most plugins. */
    val settings: List<HermesPluginSetting>,
) {
    val id: String get() = key

    /** The category folder in `key`, which tells two rows with the same name apart. */
    val category: String? get() = key.indexOf('/').takeIf { it >= 0 }?.let { key.substring(0, it) }

    /** `key` without its category folder. */
    val leaf: String get() = key.substringAfterLast('/')

    companion object {
        /**
         * A row with neither a key nor a name can't be addressed, so it isn't listed. The host's
         * other statuses, `disabled` and `not enabled`, both read as off (iOS `init?(_:)`).
         */
        fun from(row: JsonObject?): HermesPlugin? {
            if (row == null) return null
            val key = row.text("key") ?: row.text("name")
            if (key.isNullOrEmpty()) return null
            val name = row.text("name") ?: key
            val version = row.text("version").orEmpty()
            val summary = (row.text("description").orEmpty())
                .split('\n')
                .joinToString(" ") { it.trim() }
                .trim()
            val source = row.text("source").orEmpty()
            val seen = mutableSetOf<String>()
            val settings = (row.list("settings_schema") ?: emptyList())
                .mapNotNull { (it as? JsonObject)?.let(HermesPluginSetting::from) }
                .filter { seen.add(it.key) }
            return HermesPlugin(
                key = key,
                name = name,
                version = version,
                summary = summary,
                origin = row.text("catalog_tier") ?: source,
                catalogName = row.text("catalog_name"),
                isBundled = source == "bundled",
                isEnabled = row.text("status") == "enabled",
                // This build pins hermex-push and hermex-screen, and their own pages update them or the
                // app does, so they never offer an Update here.
                hasUpdate = row.flag("update_available") == true && key != "hermex-push" && key != "hermex-screen",
                updateVersion = row.text("catalog_version"),
                settings = settings,
            )
        }
    }
}

/** What the host reported after a toggle (iOS `HermesPluginChange`). */
data class HermesPluginChange(
    /** The row the host read back, when it could. */
    val plugin: HermesPlugin?,
    val isUnchanged: Boolean,
    val needsRestart: Boolean,
    /** Parts of a plugin turned on that wait for the next session, such as its tools. */
    val waitsForNextSession: Boolean,
    /** MCP servers of a plugin turned on that didn't connect. */
    val failedServers: List<String>,
) {
    companion object {
        /**
         * `activation` can be an earlier load's summary after turning a plugin off, so only an
         * enable reads it.
         */
        fun from(reply: JsonObject, enabling: Boolean): HermesPluginChange {
            val activation = if (enabling) reply["activation"].asObjectOrEmpty() else EMPTY_JSON_OBJECT
            val deferred = activation.fields("deferred")
            val liveNow = activation.fields("live_now").asObjectOrEmpty()
            val failed = (liveNow.list("mcp_servers") ?: emptyList()).mapNotNull { element ->
                val server = element as? JsonObject ?: return@mapNotNull null
                if (server.flag("connected") == true) null else server.text("name")
            }
            return HermesPluginChange(
                plugin = HermesPlugin.from(reply.fields("plugin")),
                isUnchanged = reply.flag("unchanged") == true,
                needsRestart = reply.flag("restart_required") == true,
                waitsForNextSession = deferred != null && deferred.isNotEmpty(),
                failedServers = failed,
            )
        }
    }
}

/** What an update came back with (iOS `HermesPluginUpdate`, `HermesPluginsClient.swift:94-129`). */
sealed interface HermesPluginUpdate {
    /** One thing a security scan found, with the file and line it found it on. */
    data class Finding(val severity: String, val description: String, val location: String)

    data class Finished(val change: HermesPluginChange) : HermesPluginUpdate

    /** A re-pin that gives the plugin new abilities, in the host's own lines. */
    data class NeedsConsent(val newAbilities: List<String>) : HermesPluginUpdate

    /** `canOverride` only for a caution verdict. A dangerous one, or any the app doesn't know, can't be. */
    data class BlockedByScan(val canOverride: Boolean, val findings: List<Finding>) : HermesPluginUpdate

    companion object {
        /** A reply with none of these is a host this client doesn't understand, so it's null. */
        fun from(reply: JsonObject): HermesPluginUpdate? = when {
            reply.flag("consent_required") == true ->
                NeedsConsent((reply.list("delta_lines") ?: emptyList()).mapNotNull { it.textValue() })
            reply.flag("scan_blocked") == true -> BlockedByScan(
                canOverride = reply.text("scan_verdict") == "caution",
                findings = (reply.list("scan_findings") ?: emptyList()).map { element ->
                    val finding = element as? JsonObject ?: EMPTY_JSON_OBJECT
                    val line = finding.integer("line")?.let { ":$it" } ?: ""
                    Finding(
                        severity = finding.text("severity").orEmpty(),
                        description = finding.text("description").orEmpty(),
                        location = finding.text("file").orEmpty() + line,
                    )
                },
            )
            reply.flag("ok") == true -> Finished(HermesPluginChange.from(reply, enabling = true))
            else -> null
        }
    }
}

/** One field of a plugin's settings form (iOS `HermesPluginSetting`, `HermesPluginsClient.swift:133-216`). */
data class HermesPluginSetting(
    val key: String,
    val label: String,
    val description: String,
    val isRequired: Boolean,
    val kind: Kind,
    /** The saved value, or else the manifest's default. Null when it has neither. */
    val value: JsonElement,
) {
    sealed interface Kind {
        data object StringKind : Kind
        data object Number : Kind
        data object BooleanKind : Kind
        data object JsonKind : Kind
        data class Choice(val choices: List<String>) : Kind
        data class Secret(val env: String, val isSet: Boolean) : Kind
    }

    /** What a field's text comes to. */
    sealed interface Parsed {
        data class Value(val value: JsonElement) : Parsed
        /** Empty, on a field with no value to clear. */
        data object Unset : Parsed
        data class Invalid(val messageKey: String) : Parsed
    }

    val id: String get() = key

    /** The text a form starts from. */
    val text: String
        get() {
            val v = value
            if (v is JsonNull) return ""
            if (v is JsonPrimitive) {
                if (v.isString) return v.content
                if (v.content == "true" || v.content == "false") return v.content
                val number = v.doubleOrNull ?: return v.content
                return if (number.isWholeInIntRange()) number.toLong().toString() else v.content
            }
            return settingValueText(v)
        }

    /** What [text] means for this field. A list or object is the only JSON the host accepts here. */
    fun parse(text: String): Parsed {
        val trimmed = text.trim()
        return when (kind) {
            Kind.StringKind ->
                if (value.isJsonNull() && text.isEmpty()) Parsed.Unset else Parsed.Value(JsonPrimitive(text))
            is Kind.Choice ->
                if (trimmed.isEmpty()) Parsed.Unset else Parsed.Value(JsonPrimitive(trimmed))
            Kind.BooleanKind ->
                if (trimmed.isEmpty()) Parsed.Unset else Parsed.Value(JsonPrimitive(trimmed == "true"))
            Kind.Number -> {
                if (trimmed.isEmpty()) {
                    return if (value.isJsonNull()) Parsed.Unset else Parsed.Invalid("Enter a number.")
                }
                val number = trimmed.toDoubleOrNull()
                if (number == null || !number.isFinite()) {
                    Parsed.Invalid("Enter a number.")
                } else {
                    Parsed.Value(JsonPrimitive(number))
                }
            }
            Kind.JsonKind -> {
                if (trimmed.isEmpty()) {
                    return if (value.isJsonNull()) Parsed.Unset else Parsed.Invalid("Enter a JSON list or object.")
                }
                val parsed = runCatching { Json.parseToJsonElement(trimmed) }.getOrNull()
                if (parsed is JsonArray || parsed is JsonObject) {
                    Parsed.Value(parsed)
                } else {
                    Parsed.Invalid("Enter a JSON list or object.")
                }
            }
            is Kind.Secret -> Parsed.Unset
        }
    }

    companion object {
        fun from(row: JsonObject): HermesPluginSetting? {
            val key = row.text("key")?.takeIf { it.isNotEmpty() } ?: return null
            val kind: Kind = when (row.text("type")) {
                "string" -> Kind.StringKind
                "number" -> Kind.Number
                "boolean" -> Kind.BooleanKind
                "json" -> Kind.JsonKind
                "enum" -> Kind.Choice((row.list("choices") ?: emptyList()).mapNotNull { it.textValue() })
                "secret" -> {
                    val env = row.text("env")?.takeIf { it.isNotEmpty() } ?: return null
                    Kind.Secret(env = env, isSet = row.flag("has_value") == true)
                }
                else -> return null
            }
            return HermesPluginSetting(
                key = key,
                label = row.text("label") ?: key,
                description = row.text("description").orEmpty(),
                isRequired = row.flag("required") == true,
                kind = kind,
                value = row["value"] ?: JsonNull,
            )
        }

        /**
         * How iOS `HermesPluginSetting.text` encodes a structured value: object keys sorted, no
         * escaped slashes, numbers that are whole printed without a decimal part.
         */
        private fun settingValueText(value: JsonElement): String = when (value) {
            is JsonNull -> ""
            is JsonPrimitive -> value.toString()
            is JsonArray -> value.joinToString(prefix = "[", postfix = "]", separator = ",") { settingValueText(it) }
            is JsonObject -> value.entries.sortedBy { it.key }.joinToString(prefix = "{", postfix = "}", separator = ",") {
                val key = JsonPrimitive(it.key).toString()
                "$key:${settingValueText(it.value)}"
            }
            else -> value.toString()
        }
    }
}

/** What the host reported after an install (iOS `HermesPluginInstall`). */
data class HermesPluginInstall(
    /** The installed plugin's name, which is also its key in the list. */
    val name: String,
    val isEnabled: Boolean,
    val change: HermesPluginChange,
    /** The variables its manifest requires and the Profile hasn't set. */
    val missingKeys: List<String>,
) {
    companion object {
        fun from(reply: JsonObject): HermesPluginInstall? {
            val name = reply.text("plugin_name")?.takeIf { it.isNotEmpty() } ?: return null
            val isEnabled = reply.flag("enabled") == true
            return HermesPluginInstall(
                name = name,
                isEnabled = isEnabled,
                change = HermesPluginChange.from(reply, enabling = isEnabled),
                missingKeys = (reply.list("missing_env") ?: emptyList()).mapNotNull { it.textValue() },
            )
        }
    }
}

/**
 * What one Profile relies on, for deciding which toggles to confirm (iOS `HermesPluginStakes`).
 * A nil field couldn't be read, and every plugin it might cover is then treated as relied on.
 */
data class HermesPluginStakes(
    /** The platforms set up on the Profile, id to display name. */
    val connectedPlatforms: Map<String, String>? = null,
    /** The Profile's memory provider, empty for the built-in one. */
    val memoryProvider: String? = null,
) {
    /**
     * The plain-language warning a toggle needs first, or nil to apply it at once. Plugins Hermex
     * or sign-in relies on are never hidden or blocked: upstream's own comment says disabling
     * `basic` makes password auth silently fail.
     */
    fun warning(forPlugin: HermesPlugin, turningOn: Boolean): SettingText? {
        val plugin = forPlugin
        if (plugin.category == "dashboard_auth") {
            if (plugin.key == "dashboard_auth/basic" && !turningOn) {
                return SettingText.key("This is the password sign-in for this server. Hermex signs in with it, so turning it off can lock this iPhone out until you fix it on the host.")
            }
            return SettingText.key("This changes how people sign in to this server. It can lock this iPhone out until you fix it on the host.")
        }
        if (plugin.key == "hermex-screen") {
            return if (turningOn) {
                SettingText.key("Anyone with this server's login could then see and control everything on this computer.")
            } else {
                SettingText.key("Bot Screen stops working on this Profile until you turn this back on.")
            }
        }
        if (turningOn) return null
        if (plugin.key == "hermex-push") {
            return SettingText.key("Hermex notifications from this Profile stop until you turn this back on.")
        }
        if (plugin.category == "platforms") {
            val platforms = connectedPlatforms
                ?: return SettingText.key("This messaging platform may be connected. Turning it off disconnects Hermes from it after a restart.")
            val display = platforms[plugin.leaf] ?: return null
            return SettingText.key("%@ is connected on this Profile. Turning this off disconnects Hermes from it after a restart.", display)
        }
        // The host doesn't list bundled memory providers, so only a user install can be the active one.
        val memory = memoryProvider
            ?: return if (plugin.isBundled) {
                null
            } else {
                SettingText.key("This may be the memory provider this Profile uses. New sessions can't reach what it stored until you turn it back on.")
            }
        return if (memory.isNotEmpty() && listOf(plugin.name, plugin.key, plugin.leaf).contains(memory)) {
            SettingText.key("This is the memory provider this Profile uses. New sessions can't reach what it stored until you turn it back on.")
        } else {
            null
        }
    }
}

/** A JSON object built from Kotlin values, for request params. */
internal fun jsonObject(vararg pairs: Pair<String, JsonElement>): JsonObject = buildJsonObject {
    pairs.forEach { (key, value) -> put(key, value) }
}

internal fun jsonString(value: String): JsonPrimitive = JsonPrimitive(value)
internal fun jsonBoolean(value: Boolean): JsonPrimitive = JsonPrimitive(value)
internal fun jsonNumber(value: Number): JsonPrimitive = JsonPrimitive(value)

/** Reads a numeric primitive as a Double, or null. */
internal fun JsonElement?.doubleValue(): Double? = (this as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull

/** True when a Double is a whole number within the range Swift prints as an integer. */
internal fun Double.isWholeInIntRange(): Boolean = isFinite() && this == kotlin.math.floor(this) && abs(this) < 1e15
