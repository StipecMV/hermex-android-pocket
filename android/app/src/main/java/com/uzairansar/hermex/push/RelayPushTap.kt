package com.uzairansar.hermex.push

import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

/**
 * Where a tapped relay banner goes: the server that sent it and the exact session it names.
 *
 * iOS could only learn the bot from inside the ciphertext, so its router had to open the
 * preview before a tap could navigate. Android carries `session_id` next to `sealed`, so the
 * destination survives a content-free banner and the tap still lands on the session.
 *
 * [opensParent] and [profile] mirror the two query items iOS puts on a session link
 * (`HermesDeepLink.sessionURL`): a subagent's push names the child and opens the session that
 * delegated to it (`subagent=1`), and a preview names the Profile the child lives in.
 */
data class RelayPushDestination(
    val serverKey: String,
    val sessionId: String,
    /** The push names a subagent: the chat screen opens the conversation that delegated to it. */
    val opensParent: Boolean = false,
    /**
     * The Profile the preview wrote back: `""` is the host's default Profile (iOS leaves the
     * value out for it), null when no preview opened and every Profile has to be read.
     */
    val profile: String? = null,
) {
    /**
     * The route `Intent.hermexRoute()` resolves for `hermes-agent://chat?sessionId=…`, which
     * is the chat screen's navigation route. Encoded the way `android.net.Uri.encode` encodes,
     * so a session id with spaces or slashes cannot change the route's shape.
     */
    val chatRoute: String
        get() = "chat/${RelayPushTap.encodeComponent(sessionId)}"

    /** The deep link the notification's content intent carries. */
    val uri: String
        get() = buildString {
            append("hermes-agent://chat?serverId=")
            append(RelayPushTap.encodeComponent(serverKey))
            append("&sessionId=")
            append(RelayPushTap.encodeComponent(sessionId))
            profile?.let { profile ->
                append("&profile=")
                append(RelayPushTap.encodeComponent(profile))
            }
            if (opensParent) append("&${RelayPushTap.SUBAGENT_PARAMETER}=${RelayPushTap.SUBAGENT_VALUE}")
        }

    /**
     * Leaves the Profile out: a banner's content must never be printed, and a Profile name is
     * the user's own copy (the preview test holds this).
     */
    override fun toString(): String =
        "RelayPushDestination(serverKey=$serverKey, sessionId=$sessionId, opensParent=$opensParent)"
}

/**
 * Turns a relay payload into a deep link (iOS `PushNotificationRouter.link`).
 *
 * The server is picked by the pairing whose `sha256(install_key)` matches the payload, so a
 * tap can never land on another server's bot. One host reached through two configured
 * servers (a LAN and a tunnel, say) hands both the same install key; the active server wins
 * when it is one of them, otherwise the first by key for a stable answer.
 *
 * Routing reads nothing but the payload and the stored pairings: a cold start, with no
 * session state in memory, resolves exactly like a warm one. [parse] is the inverse used to
 * validate a URI before it is handed to a `PendingIntent`.
 */
object RelayPushTap {
    private const val SCHEME = "hermes-agent"
    private const val CHAT_HOST = "chat"
    private const val SERVER_PARAMETER = "serverId"
    private const val SESSION_PARAMETER = "sessionId"
    private const val PROFILE_PARAMETER = "profile"

    /** iOS `HermesDeepLink.subagentQueryItem`; the value it writes is `"1"`. */
    internal const val SUBAGENT_PARAMETER = "subagent"
    internal const val SUBAGENT_VALUE = "1"
    private const val KEEP = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_.!~*'()"

    fun destination(
        payload: RelayPushPayload,
        pairings: Map<String, PushPairing>,
        activeServerKey: String? = null,
        profile: String? = null,
    ): RelayPushDestination? {
        if (!payload.routesToSession) return null
        val sessionId = payload.sessionId ?: return null
        val serverKey = matchingServerKey(payload, pairings, activeServerKey) ?: return null
        return RelayPushDestination(
            serverKey = serverKey,
            sessionId = sessionId,
            opensParent = payload.opensParentConversation,
            profile = profile,
        )
    }

    /**
     * The pairing a payload names. Null when this install holds no pairing for that hash,
     * which is also the case after push was turned off on that server.
     */
    fun matchingServerKey(
        payload: RelayPushPayload,
        pairings: Map<String, PushPairing>,
        activeServerKey: String? = null,
    ): String? {
        val installHash = payload.installHash ?: return null
        return pairings.entries
            .filter { (_, pairing) -> PushInstallHash.of(pairing.installKey) == installHash }
            .sortedWith(compareBy({ if (it.key == activeServerKey) 0 else 1 }, { it.key }))
            .firstOrNull()
            ?.key
    }

    /** Reads back a [RelayPushDestination.uri]; null for anything this app did not build. */
    fun parse(uri: String): RelayPushDestination? {
        val parsed = runCatching { URI(uri) }.getOrNull() ?: return null
        if (!parsed.scheme.equals(SCHEME, ignoreCase = true)) return null
        if (!parsed.host.equals(CHAT_HOST, ignoreCase = true)) return null
        val query = parsed.rawQuery ?: return null
        val parameters = query.split('&').mapNotNull { part ->
            val separator = part.indexOf('=')
            if (separator <= 0) return@mapNotNull null
            val name = decodeComponent(part.substring(0, separator))
            val value = decodeComponent(part.substring(separator + 1))
            name to value
        }.toMap()
        val serverKey = parameters[SERVER_PARAMETER]?.takeIf { it.isNotBlank() } ?: return null
        val sessionId = parameters[SESSION_PARAMETER]?.takeIf { it.isNotBlank() } ?: return null
        return RelayPushDestination(
            serverKey = serverKey,
            sessionId = sessionId,
            opensParent = parameters[SUBAGENT_PARAMETER] == SUBAGENT_VALUE,
            // Present-but-empty is the host's default Profile, which is not the same as
            // "no Profile" (every Profile is then read).
            profile = parameters[PROFILE_PARAMETER],
        )
    }

    /**
     * Percent-encodes one component the way `android.net.Uri.encode` does, so the URI the
     * notification carries resolves to the same chat route the rest of the app uses.
     */
    internal fun encodeComponent(value: String): String = buildString {
        for (byte in value.toByteArray(StandardCharsets.UTF_8)) {
            val code = byte.toInt() and 0xFF
            val character = code.toChar()
            if (code < 0x80 && KEEP.indexOf(character) >= 0) {
                append(character)
            } else {
                append('%')
                append(HEX[code shr 4])
                append(HEX[code and 0x0F])
            }
        }
    }

    private fun decodeComponent(value: String): String =
        runCatching { URLDecoder.decode(value.replace("+", "%20"), "UTF-8") }
            .getOrDefault(value)

    private const val HEX = "0123456789ABCDEF"
}
