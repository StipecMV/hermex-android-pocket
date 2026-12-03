package com.uzairansar.hermex.data.screen

import kotlinx.serialization.json.JsonObject
import java.security.MessageDigest

/**
 * Who holds a screen, as `display.status`, `display.lease.*` and the `display.lease` event report
 * it. The holder's id never leaves the host, only a hash its holder can match against its own.
 *
 * Port of iOS `ScreenLease` (`Features/Screen/ScreenControl.swift:5-27`).
 */
data class ScreenLease(
    val holder: Holder,
    val viewerHash: String?,
) {
    /** Which side controls the screen. An unknown or absent holder reads as the agent's, as iOS does. */
    enum class Holder { Agent, Human }

    /** Whether [viewerId] is the one holding it: the first 12 hex characters of its SHA-256. */
    fun isHeldBy(viewerId: String): Boolean = holder == Holder.Human && viewerHash == hash(viewerId)

    companion object {
        /** The lease `json` carries; a missing or non-object `lease` reads as the agent's. */
        fun parse(json: JsonObject?): ScreenLease = ScreenLease(
            holder = if (json.stringAt("holder") == "human") Holder.Human else Holder.Agent,
            viewerHash = json.stringAt("viewer_hash"),
        )

        /**
         * The viewer id as the host names it in `viewer_hash`: the first 12 lowercase hex characters
         * of SHA-256 over its UTF-8 bytes (iOS `ScreenLease.hash`, `ScreenControl.swift:24-26`).
         * Twelve hex characters — 48 bits — is what the host reports, so nothing longer is compared.
         */
        fun hash(viewerId: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(viewerId.toByteArray(Charsets.UTF_8))
            return digest.take(HASH_HEX_CHARACTERS / 2).joinToString("") { byte ->
                "%02x".format(byte.toInt() and 0xff)
            }
        }

        private const val HASH_HEX_CHARACTERS = 12
    }
}
