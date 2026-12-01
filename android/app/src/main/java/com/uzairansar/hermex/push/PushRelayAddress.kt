package com.uzairansar.hermex.push

import java.net.URI

/**
 * The relay address the `hermex-push` plugin reports, normalised the way iOS does
 * (`HermexPushPlugin.relayURL(_:)`).
 *
 * https is accepted anywhere; plain http only to loopback, for a local capture. A relay
 * that needs credentials, a query or a fragment is refused rather than paired, because the
 * client could never build the install URL the relay expects. Trailing slashes are trimmed
 * so `installs/<key>` never becomes `//installs`.
 */
object PushRelayAddress {
    private val loopbackHosts = setOf("localhost", "127.0.0.1", "::1", "[::1]")

    fun normalize(text: String): String? {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return null
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        val host = uri.host?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
        if (uri.rawUserInfo != null || uri.rawQuery != null || uri.rawFragment != null) return null
        val isLoopback = host in loopbackHosts
        if (scheme != "https" && !(scheme == "http" && isLoopback)) return null
        val path = uri.rawPath.orEmpty().trimEnd('/')
        val port = if (uri.port == -1) "" else ":${uri.port}"
        return "$scheme://$host$port$path"
    }

    /** Appends a path to a normalised relay address, keeping exactly one slash. */
    fun resolve(base: String, path: String): String? {
        val normalised = normalize(base) ?: return null
        return "$normalised/${path.trimStart('/')}"
    }
}
