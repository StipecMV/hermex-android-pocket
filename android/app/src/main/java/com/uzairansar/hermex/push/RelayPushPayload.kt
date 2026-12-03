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
    /**
     * The plugin's `is_subagent`: this run belongs to a session a `delegate_task` started, so
     * a tap opens the conversation that delegated to it (iOS `PushNotificationRouter`
     * `hermesDestination`, `PushNotificationRouter.swift:100-105`).
     */
    val isSubagent: Boolean = false,
    /**
     * The plugin's `collapse_id`: one value for the banners that replace each other, the same
     * field the relay forwards as `android.collapse_key` (`relay/hermes_relay.py:791-793`) and
     * the OS collapses on iOS (`apns-collapse-id`). It is a banner's whole identity, so it is
     * read as a string and never interpreted — iOS `PushRelayClient.swift:187-193` keeps a
     * test notification's `collapse_id` fixed so "a new test banner replaces the last one".
     */
    val collapseId: String? = null,
) {
    val hasSealedPreview: Boolean
        get() = !sealed.isNullOrBlank()

    /**
     * A tap opens the session the payload names, whichever source sent it: iOS routes a
     * `webui` push to its webui session (`webuiDestination`) and every other source — `bot`,
     * `other`, or a plugin too old to send one — to its Hermes session (`hermesDestination`).
     * Neither path needs a Bot connection, so the only requirement is a session id.
     */
    val routesToSession: Boolean
        get() = !sessionId.isNullOrBlank()

    /**
     * Whether the tap asks for the parent conversation. iOS reads `is_subagent` as a boolean
     * (`PushNotificationRouter.swift:104`) and only for the Hermes path, so a webui push —
     * a run on a webui server, where no parent link exists — never carries it.
     */
    val opensParentConversation: Boolean
        get() = isSubagent && source != SOURCE_WEBUI

    /**
     * Never prints the sealed blob, and there is no plaintext in it: a payload may be put in
     * a crash report as-is.
     */
    override fun toString(): String =
        "RelayPushPayload(installHash=$installHash, sessionId=$sessionId, " +
            "source=$source, kind=$kind, isSubagent=$isSubagent, " +
            "sealed=${if (hasSealedPreview) "present" else "null"})"

    companion object {
        const val SOURCE_BOT = "bot"
        const val SOURCE_WEBUI = "webui"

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
            collapseId = data["collapse_id"]?.trim()?.takeIf { it.isNotEmpty() },
            // FCM carries every value as a string, so the relay's boolean arrives as
            // `"true"`/`"false"`; `1` is accepted too so the flag survives a JSON sender
            // that stringified an integer. Anything else is not a claim it is a subagent.
            isSubagent = when (data["is_subagent"]?.trim()?.lowercase()) {
                "true", "1" -> true
                else -> false
            },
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
) {
    override fun toString(): String = "RelayPushPreview(present=true)"

    companion object {
        private const val KEY_TITLE = "title"
        private const val KEY_SUBTITLE = "subtitle"
        private const val KEY_BODY = "body"
        private const val KEY_PROFILE = "profile"

        /**
         * Decodes the opened plaintext. Unknown keys are ignored and a non-object is refused,
         * so a plugin that grows a field cannot break this build; a payload that is not the
         * expected JSON simply does not produce a preview.
         *
         * A sealed `request_id` is one of the ignored keys: the plugin still seals it, but the
         * banner's identity is the envelope's `collapse_id` (`RelayPushContent.notificationIdOf`),
         * so nothing here reads it.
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
            )
        }

        private fun JsonObject.text(key: String): String? =
            (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
    }
}
