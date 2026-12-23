package com.uzairansar.hermex.ui.bots

import com.uzairansar.hermex.data.connection.BotConnection
import com.uzairansar.hermex.data.connection.BotConnectionAddress
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.UUID

/**
 * One bot deep link's destination (iOS `BotDestination`): the server's canonical address, the
 * Bot connection id the link was minted for, the Profile that names the bot, and optionally the
 * canonical chat root and whether the bot's Screen opens alongside.
 */
data class BotDestination(
    val server: String,
    val connectionID: String,
    val profile: String,
    val conversation: String? = null,
    val opensScreen: Boolean = false,
)

/**
 * The one bot deep link (iOS `BotDeepLink.swift`):
 * `hermes-agent://bot?server=&connection=&profile=&conversation=&screen=1`.
 *
 * A link that cannot name exactly one bot without guessing (missing server, malformed server or
 * connection id, blank profile) is dropped instead of opening a wrong chat. A trailing slash on
 * the server still resolves to the registry's canonical address.
 */
object BotDeepLink {
    const val SCHEME = "hermes-agent"
    const val HOST = "bot"

    private const val SERVER = "server"
    private const val CONNECTION = "connection"
    private const val PROFILE = "profile"
    private const val CONVERSATION = "conversation"
    private const val SCREEN = "screen"

    fun url(destination: BotDestination): String? {
        val profile = destination.profile.trim().takeIf { it.isNotEmpty() } ?: return null
        val server = canonicalServer(destination.server) ?: return null
        val connection = canonicalConnectionId(destination.connectionID) ?: return null
        val items = mutableListOf(
            SERVER to server,
            CONNECTION to connection,
            PROFILE to profile,
        )
        destination.conversation?.trim()?.takeIf { it.isNotEmpty() }?.let { items += CONVERSATION to it }
        if (destination.opensScreen) items += SCREEN to "1"
        return "$SCHEME://$HOST?" + items.joinToString("&") { (key, value) -> "$key=${encode(value)}" }
    }

    fun destination(raw: String?): BotDestination? {
        val text = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val prefix = "$SCHEME://$HOST"
        if (!text.startsWith(prefix, ignoreCase = true)) return null
        val rest = text.substring(prefix.length)
        if (rest.isNotEmpty() && rest[0] != '?' && rest[0] != '#') return null
        val query = rest.substringAfter('?', "").substringBefore('#')
        val params = query.split('&')
            .mapNotNull { part ->
                val equals = part.indexOf('=')
                if (equals <= 0) return@mapNotNull null
                decode(part.substring(0, equals)) to decode(part.substring(equals + 1))
            }
            .toMap()
        fun value(name: String): String? = params[name]?.trim()?.takeIf { it.isNotEmpty() }

        val server = value(SERVER)?.let(::canonicalServer) ?: return null
        val connection = value(CONNECTION)?.let(::canonicalConnectionId) ?: return null
        val profile = value(PROFILE) ?: return null
        return BotDestination(
            server = server,
            connectionID = connection,
            profile = profile,
            conversation = value(CONVERSATION),
            opensScreen = value(SCREEN) == "1",
        )
    }

    /** The canonical server address a link names (iOS `HermesDeepLink.linkServer`). */
    fun canonicalServer(raw: String): String? = runCatching {
        BotConnectionAddress.absoluteString(BotConnection.address(raw))
    }.getOrNull()

    private fun canonicalConnectionId(raw: String): String? = runCatching {
        UUID.fromString(raw.trim()).toString()
    }.getOrNull()?.takeIf { it.equals(raw.trim(), ignoreCase = true) }

    /**
     * The destination as one route value for the app's `sessions?botDestination=` argument:
     * every field URL-encoded so a Profile with spaces or unicode survives the nav route.
     */
    fun routeValue(destination: BotDestination): String = listOf(
        destination.server,
        destination.connectionID,
        destination.profile,
        destination.conversation.orEmpty(),
        if (destination.opensScreen) "1" else "0",
    ).joinToString("|") { encode(it) }

    fun parseRouteValue(raw: String?): BotDestination? {
        val parts = raw?.split('|') ?: return null
        if (parts.size != 5) return null
        val server = decode(parts[0]).takeIf { it.isNotBlank() } ?: return null
        val connection = decode(parts[1]).takeIf { it.isNotBlank() } ?: return null
        val profile = decode(parts[2]).takeIf { it.isNotBlank() } ?: return null
        val conversation = decode(parts[3]).takeIf { it.isNotBlank() }
        val opensScreen = decode(parts[4]) == "1"
        return BotDestination(server, connection, profile, conversation, opensScreen)
    }

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    private fun decode(value: String): String =
        runCatching { URLDecoder.decode(value, "UTF-8") }.getOrDefault(value)
}

/** One configured server account as [BotDeepLinkRouter] needs it. */
data class BotDeepLinkAccount(
    val id: String,
    val urlString: String,
    val isHermesServer: Boolean,
)

/** What a bot link resolves to before any navigation happens (iOS `BotDeepLinkOutcome`). */
sealed interface BotDeepLinkOutcome {
    data object Ignore : BotDeepLinkOutcome
    data class WaitForSignIn(val destination: BotDestination) : BotDeepLinkOutcome
    data class SwitchServer(val accountId: String, val destination: BotDestination) : BotDeepLinkOutcome
    data class Open(val destination: BotDestination) : BotDeepLinkOutcome
}

/**
 * What the app does with a bot deep link (iOS `BotDeepLinkRouter`): a removed server, a link for
 * a webui server while Bot Mode is off, or a replaced Bot connection opens nothing; a link for
 * another server switches to it first; a signed-out link waits for sign-in.
 */
object BotDeepLinkRouter {
    fun resolve(
        destination: BotDestination,
        accounts: List<BotDeepLinkAccount>,
        activeServer: String?,
        isLoggedIn: Boolean,
        isBotModeEnabled: Boolean,
        savedConnectionId: (String) -> String?,
    ): BotDeepLinkOutcome {
        val account = accounts.firstOrNull { account ->
            BotDeepLink.canonicalServer(account.urlString) == destination.server || account.id == destination.server
        } ?: return BotDeepLinkOutcome.Ignore
        if (!isBotModeEnabled && !account.isHermesServer) return BotDeepLinkOutcome.Ignore
        if (savedConnectionId(destination.server) != destination.connectionID) {
            return BotDeepLinkOutcome.Ignore
        }
        if (!isLoggedIn) return BotDeepLinkOutcome.WaitForSignIn(destination)
        val active = activeServer?.let(BotDeepLink::canonicalServer)
        return if (active == destination.server) {
            BotDeepLinkOutcome.Open(destination)
        } else {
            BotDeepLinkOutcome.SwitchServer(account.id, destination)
        }
    }

    /** iOS `inboxCanAnswer`: only a live roster answers a link, unless no connection exists at all. */
    fun inboxCanAnswer(link: BotInboxLink, hasConnection: Boolean, hasSettled: Boolean): Boolean =
        link == BotInboxLink.Live || (hasSettled && !hasConnection)

    /** The bot a link names on [connectionId], or null when the connection or Profile is gone. */
    fun profile(
        destination: BotDestination,
        connectionId: String?,
        profiles: List<BotSummary>,
    ): BotSummary? {
        if (connectionId == null || connectionId != destination.connectionID) return null
        return profiles.firstOrNull { it.id == destination.profile }
    }
}
