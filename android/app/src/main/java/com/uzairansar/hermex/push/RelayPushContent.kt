package com.uzairansar.hermex.push

import java.nio.ByteBuffer
import java.security.MessageDigest

/**
 * What a relay banner shows, decided before anything is posted (iOS
 * `PushPreview.rewrite(_:candidates:)` in `HermesNotificationService`, commit `23e00ad5`).
 *
 * Android has no Notification Service Extension, so the in-app intake decrypts here, in
 * memory, and only then hands the title and body to the notification builder. A banner that
 * cannot be opened keeps the localized content-free body and nothing else.
 *
 * [toString] is redacted on purpose: the decrypted text may never be logged, and a data
 * class's generated `toString` is exactly how it would end up in a crash report. The text is
 * not stored either — this type has no codec and the pipeline never touches
 * [PushPairingStore]'s document.
 */
data class RelayPushContent(
    val title: String?,
    val subtitle: String?,
    val body: String,
    val hasPreview: Boolean,
    val profile: String?,
    val destination: RelayPushDestination?,
    val notificationId: Int,
) {
    override fun toString(): String =
        "RelayPushContent(hasPreview=$hasPreview, destination=$destination, " +
            "notificationId=$notificationId)"

    companion object {
        /** iOS's content-free body; callers localize it before posting. */
        const val CONTENT_FREE_BODY = "New activity"

        private const val MAXIMUM_TITLE_CHARACTERS = 80
        private const val MAXIMUM_SUBTITLE_CHARACTERS = 120
        private const val MAXIMUM_BODY_CHARACTERS = 400

        /**
         * Decides the banner for one relay payload. `contentFreeBody` is passed in so this
         * stays Android-free: the sink supplies the localized string.
         *
         * Previews are only opened when the matching pairing still allows them; the tap
         * destination does not depend on that, so a banner without a preview still opens the
         * conversation it is about.
         */
        fun of(
            data: Map<String, String>,
            pairings: Map<String, PushPairing>,
            activeServerKey: String? = null,
            contentFreeBody: String = CONTENT_FREE_BODY,
        ): RelayPushContent {
            val payload = RelayPushPayload.fromData(data)
            val serverKey = RelayPushTap.matchingServerKey(payload, pairings, activeServerKey)
            val pairing = serverKey?.let(pairings::get)
            val preview = pairing
                ?.takeIf { it.preferences.previews }
                ?.let { PushPreviewCipher.open(payload, it) }
            val title = preview?.title?.let { singleLine(it, MAXIMUM_TITLE_CHARACTERS) }
            val subtitle = preview?.subtitle?.let { singleLine(it, MAXIMUM_SUBTITLE_CHARACTERS) }
            val body = preview?.body?.let { singleLine(it, MAXIMUM_BODY_CHARACTERS) }
                ?.takeIf { it.isNotEmpty() }
                ?: contentFreeBody
            val profile = preview?.profile?.trim()?.takeIf { it.isNotEmpty() }
            return RelayPushContent(
                title = title?.takeIf { it.isNotEmpty() },
                subtitle = subtitle?.takeIf { it.isNotEmpty() },
                body = body,
                hasPreview = preview != null,
                profile = profile,
                destination = RelayPushTap.destination(payload, pairings, activeServerKey, profile = profile),
                notificationId = notificationIdOf(payload),
            )
        }

        /**
         * One banner per collapse id, which is how iOS lets a same-session push replace the one
         * already showing: the plugin mints `collapse_id` for the banners that replace each
         * other, the relay forwards it as `android.collapse_key` (`relay/hermes_relay.py:791-793`),
         * and the OS collapses on it — iOS `PushRelayClient.swift:187-193` sends the same
         * `collapse_id` twice so "a second test banner replaces the first". Posting under the
         * same notification id is Android's half of that: `notify` with an id already showing
         * updates the banner in place instead of stacking a second one.
         *
         * The id is never keyed by the request id: a request id names one prompt, and keying by
         * it made every reply in a session its own banner. A plugin too old to send
         * `collapse_id` keeps the session-and-kind identity, so its replies still replace each
         * other rather than piling up, and `kind` keeps an approval beside the reply that
         * followed it.
         *
         * Hashed because `String.hashCode` collides on known pairs — the same reason
         * `BotTurnNotificationKey` hashes.
         */
        private fun notificationIdOf(payload: RelayPushPayload): Int {
            val identity = payload.collapseId
                ?.let { collapseId -> "relay_collapse\u0000$collapseId" }
                ?: listOf(
                    "relay_push",
                    payload.installHash.orEmpty(),
                    payload.sessionId.orEmpty(),
                    payload.kind.orEmpty(),
                ).joinToString("\u0000")
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(identity.toByteArray(Charsets.UTF_8))
            return ByteBuffer.wrap(digest, 0, Int.SIZE_BYTES).int
        }

        private fun singleLine(value: String, limit: Int): String {
            val folded = value.split(WHITESPACE).filter { it.isNotEmpty() }.joinToString(" ")
            if (folded.length <= limit) return folded
            if (limit <= 3) return folded.take(limit)
            return folded.take(limit - 3) + "..."
        }

        private val WHITESPACE = Regex("\\s+")
    }
}
