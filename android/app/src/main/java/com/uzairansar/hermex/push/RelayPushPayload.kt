package com.uzairansar.hermex.push

import com.uzairansar.hermex.core.network.HermesJson
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * The part of a relay banner the Android app reads outside `aps` (iOS
 * `PushPayload` in `Push/PushPreview.swift`, commit `23e00ad5`).
 *
 * Every field is optional: the relay and the host plugin ship on their own schedule, so a
 * payload this build cannot read stays the content-free notification it arrived as. The
 * relay's data map is read as strings, so this type is Android-free and the whole preview
 * pipeline can be asserted on the JVM.
 */
data class RelayPushPayload(
    /** `sha256(install_key)`, lowercase hex: names the pairing, and so the server. */
    val installHash: String?,
    val sessionId: String?,
    /** The plugin's coarse source: `bot`, `webui` or `other`. */
    val source: String?,
    val kind: String?,
    /** Base64 of `nonce(12) || ciphertext || tag(16)`, or null when previews are off. */
    val sealed: String?,
) {
    val hasSealedPreview: Boolean
        get() = !sealed.isNullOrBlank()

    /** A tap only opens a chat the app can actually show: a bot session. */
    val routesToBotSession: Boolean
        get() = !sessionId.isNullOrBlank() && (source == null || source == SOURCE_BOT)

    /**
     * Never prints the sealed blob, and there is no plaintext in it: a payload may be put in
     * a crash report as-is.
     */
    override fun toString(): String =
        "RelayPushPayload(installHash=$installHash, sessionId=$sessionId, " +
            "source=$source, kind=$kind, sealed=${if (hasSealedPreview) "present" else "null"})"

    companion object {
        const val SOURCE_BOT = "bot"

        /**
         * Reads the relay's `data` map. Keys are the plugin's wire names; a blank or absent
         * value is null rather than an empty string, so "previews off" and "no such field"
         * take the same code path.
         */
        fun fromData(data: Map<String, String>): RelayPushPayload = RelayPushPayload(
            installHash = data["install_hash"]?.trim()?.lowercase()?.takeIf { it.isNotEmpty() },
            sessionId = data["session_id"]?.trim()?.takeIf { it.isNotEmpty() },
            source = data["source"]?.trim()?.lowercase()?.takeIf { it.isNotEmpty() },
            kind = data["kind"]?.trim()?.takeIf { it.isNotEmpty() },
            sealed = data["sealed"]?.trim()?.takeIf { it.isNotEmpty() },
        )
    }
}

/**
 * The plaintext the host plugin sealed on the user's machine (iOS `PushPreview`).
 *
 * Held only long enough to build one notification. Nothing here is stored, and [toString]
 * keeps the text out of any log or crash report that happens to print it.
 */
data class RelayPushPreview(
    val title: String?,
    val subtitle: String?,
    val body: String?,
    val profile: String?,
    val requestId: String?,
) {
    override fun toString(): String = "RelayPushPreview(present=true)"

    companion object {
        private const val KEY_TITLE = "title"
        private const val KEY_SUBTITLE = "subtitle"
        private const val KEY_BODY = "body"
        private const val KEY_PROFILE = "profile"
        private const val KEY_REQUEST_ID = "request_id"

        /**
         * Decodes the opened plaintext. Unknown keys are ignored and a non-object is refused,
         * so a plugin that grows a field cannot break this build; a payload that is not the
         * expected JSON simply does not produce a preview.
         */
        fun fromPlaintext(plaintext: String): RelayPushPreview? {
            val obj = runCatching { HermesJson.parseToJsonElement(plaintext) }.getOrNull()
                as? JsonObject
                ?: return null
            return RelayPushPreview(
                title = obj.text(KEY_TITLE),
                subtitle = obj.text(KEY_SUBTITLE),
                body = obj.text(KEY_BODY),
                profile = obj.text(KEY_PROFILE),
                requestId = obj.text(KEY_REQUEST_ID),
            )
        }

        private fun JsonObject.text(key: String): String? =
            (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
    }
}
