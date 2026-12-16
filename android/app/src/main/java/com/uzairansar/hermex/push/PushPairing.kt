package com.uzairansar.hermex.push

import com.uzairansar.hermex.core.network.HermesJson
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * One Hermes host's completed push pairing — the Android counterpart of iOS
 * `Push/PushPairing.swift` (2.2.0).
 *
 * The install key is a bearer capability: whoever holds it can manage this install's
 * devices. It is therefore stored in [com.uzairansar.hermex.data.secure.SecretStore]
 * and never logged, never printed as part of a URL and never written to DataStore.
 *
 * `registeredToken` is null until the relay accepted this device. The pairing is only
 * persisted once that happens (see [PushPairingState]), so a half-finished enable leaves
 * nothing behind. [registeredInstanceId] records which app instance that token belongs to,
 * so a token rotation is told apart from another install's device.
 */
data class PushPairing(
    val relayUrl: String,
    val installKey: String,
    val previewKey: String,
    val registeredToken: String? = null,
    val registeredInstanceId: String? = null,
    val preferences: PushPreferences = PushPreferences(),
    val preferencesNeedSync: Boolean = false,
) {
    /** The relay rejects anything but 64 lowercase hex characters with a 400. */
    val hasWellFormedInstallKey: Boolean
        get() = PushPairingKeys.isWellFormedInstallKey(installKey)

    /** The preview key is base64 of exactly 32 bytes — the AES-256-GCM key the decryptor needs. */
    val hasWellFormedPreviewKey: Boolean
        get() = PushPairingKeys.isWellFormedPreviewKey(previewKey)

    val isUsable: Boolean
        get() = hasWellFormedInstallKey && hasWellFormedPreviewKey &&
            PushRelayAddress.normalize(relayUrl) != null

    fun withRegisteredToken(
        token: String,
        appInstanceId: String? = registeredInstanceId,
    ): PushPairing = copy(registeredToken = token, registeredInstanceId = appInstanceId)

    /**
     * Never prints either key: the install key is a bearer capability and the preview key
     * opens every banner this install receives. Both are `null` on an unpaired stop; the
     * token and instance id are identifiers, not capabilities.
     */
    override fun toString(): String =
        "PushPairing(relayUrl=$relayUrl, installKey=<redacted:$hasWellFormedInstallKey>, " +
            "previewKey=<redacted:$hasWellFormedPreviewKey>, registeredToken=$registeredToken, " +
            "registeredInstanceId=$registeredInstanceId, preferences=$preferences, " +
            "preferencesNeedSync=$preferencesNeedSync)"

    /**
     * Two configured servers (a LAN and a tunnel address, say) reach the same install when
     * both the relay and the minted keys match. Turning one off must then leave the host
     * sending for the other (iOS #1178).
     */
    fun sharesInstallWith(other: PushPairing): Boolean =
        installKey == other.installKey && relayUrl == other.relayUrl

    /**
     * Whether this pairing still names the same registration: relay, install, preview key
     * and the registered device token all equal (iOS `PushPairing.hasSameRegistration(as:)`).
     * A token rotation or a re-pair changes it, which is what makes an activity route
     * stale after either.
     */
    fun hasSameRegistration(other: PushPairing): Boolean =
        relayUrl == other.relayUrl && installKey == other.installKey &&
            previewKey == other.previewKey && registeredToken == other.registeredToken

    fun toJson(): JsonObject = buildJsonObject {
        put("relay_url", relayUrl)
        put("install_key", installKey)
        put("preview_key", previewKey)
        registeredToken?.let { put("registered_token", it) }
        registeredInstanceId?.let { put("registered_instance_id", it) }
        put("prefs", preferences.toJson())
        if (preferencesNeedSync) put("preferences_need_sync", true)
    }

    companion object {
        /**
         * Reads a pairing from stored JSON or from the host's `pairing` route. Fields are
         * read one by one so a field added later cannot break an older build; a pairing the
         * relay could not use is refused instead of stored.
         */
        fun fromJson(obj: JsonObject): PushPairing? {
            val relay = obj.text("relay_url") ?: return null
            val install = obj.text("install_key") ?: return null
            val preview = obj.text("preview_key") ?: return null
            val pairing = PushPairing(
                relayUrl = PushRelayAddress.normalize(relay) ?: return null,
                installKey = install,
                previewKey = preview,
                registeredToken = obj.text("registered_token")?.takeIf { it.isNotBlank() },
                registeredInstanceId = obj.text("registered_instance_id")?.takeIf { it.isNotBlank() },
                preferences = PushPreferences.fromJson(obj["prefs"] as? JsonObject),
                preferencesNeedSync = obj["preferences_need_sync"].flagOrDefault(false),
            )
            return pairing.takeIf { it.isUsable }
        }
    }
}

/**
 * Device choices sent as `prefs` to the relay (iOS `PushPreferences`). Missing fields take
 * the app's defaults, so a relay or host that sends only what it knows stays usable.
 *
 * `presenceSuppression` keeps the open conversation's replies from showing a banner while
 * the app is in the foreground. The app alone enforces it and never sends the relay a
 * presence lease, so it defaults on even though the relay's own default is off.
 */
data class PushPreferences(
    val replies: Boolean = true,
    val muteSubagents: Boolean = true,
    val previews: Boolean = true,
    val presenceSuppression: Boolean = true,
) {
    fun toJson(): JsonObject = buildJsonObject {
        put("replies", replies)
        put("mute_subagents", muteSubagents)
        put("previews", previews)
        put("presence_suppression", presenceSuppression)
    }

    companion object {
        fun fromJson(obj: JsonObject?): PushPreferences {
            if (obj == null) return PushPreferences()
            val defaults = PushPreferences()
            return PushPreferences(
                replies = obj["replies"].flagOrDefault(defaults.replies),
                muteSubagents = obj["mute_subagents"].flagOrDefault(defaults.muteSubagents),
                previews = obj["previews"].flagOrDefault(defaults.previews),
                presenceSuppression = obj["presence_suppression"]
                    .flagOrDefault(defaults.presenceSuppression),
            )
        }
    }
}

object PushPairingKeys {
    private val lowercaseHex = (('0'..'9') + ('a'..'f')).toSet()

    fun isWellFormedInstallKey(key: String): Boolean =
        key.length == 64 && key.all { it in lowercaseHex }

    fun isWellFormedPreviewKey(key: String): Boolean =
        runCatching {
            key.isNotEmpty() && java.util.Base64.getDecoder().decode(key).size == 32
        }.getOrDefault(false)
}

/** Kotlin half of the iOS `HermexPushPlugin.pairing(_:)` decoder; kept for the store. */
internal fun PushPairing.encodeToString(): String = toJson().toString()

internal fun decodeStoredPairing(text: String): PushPairing? =
    runCatching { HermesJson.parseToJsonElement(text) }.getOrNull()
        ?.let { it as? JsonObject }
        ?.let(PushPairing::fromJson)

internal fun JsonObject.text(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }

internal fun JsonElement?.flagOrDefault(default: Boolean): Boolean =
    (this as? JsonPrimitive)?.booleanOrNull ?: default
