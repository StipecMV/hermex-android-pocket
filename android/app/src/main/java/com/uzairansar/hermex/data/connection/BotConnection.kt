package com.uzairansar.hermex.data.connection

import com.uzairansar.hermex.core.model.ServerKind
import com.uzairansar.hermex.core.network.CustomHeader
import com.uzairansar.hermex.data.secure.BotConnectionStore
import com.uzairansar.hermex.data.secure.ServerAccount
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.InetAddress
import java.util.UUID

/**
 * The account and refresh token of a connection signed in through the host's browser sign-in
 * (iOS `HermesOAuth`, `BotConnection.swift`). Saved with the connection for codec parity even
 * though Android's browser sign-in is #152's.
 */
@Serializable
data class HermesOAuth(
    val provider: String,
    val userID: String,
    val refreshToken: String,
)

/**
 * One configured Bot connection (iOS `BotConnection`, `HermesMobile/Features/Bots/BotConnection.swift`):
 * the dashboard address and its sign-in, saved under the server that owns it. `hermesVersion` is
 * the release `/api/status` reported at the last successful connect; `installID` is the host's
 * `install_id`, which never decides whether two addresses are the same host.
 */
@Serializable
data class BotConnection(
    val id: String = UUID.randomUUID().toString(),
    var name: String = "",
    var address: String,
    var username: String = "",
    var password: String = "",
    var hermesVersion: String? = null,
    var installID: String? = null,
    var headers: List<CustomHeader>? = null,
    var oauth: HermesOAuth? = null,
) {
    /** Saved for a dashboard with no sign-in (iOS `HermesSignInMethod.open`): no username and no browser sign-in. */
    val hasNoCredentials: Boolean get() = username.isEmpty() && oauth == null

    companion object {
        /** First path segments a pasted dashboard link may carry; anything else is a refused prefix. */
        internal val dashboardPaths = setOf("login", "auth", "api", "chat", "sessions")

        /**
         * Parses the connection form's text into the dashboard address every request is built from
         * (iOS `BotConnection.address(_:)`, #1890). A pasted link becomes its address: `ws`/`wss`
         * become `http`/`https`, query and fragment are dropped, and the path keeps only what comes
         * before its first [dashboardPaths] segment as the proxy prefix, without trailing slashes
         * and with its case, so `https://host/hermes/sessions/abc` saves as `https://host/hermes`.
         * A prefix upstream's `normalise_prefix` would refuse (`//`, `..`, quotes, `<`, `>`,
         * whitespace, over 256 characters) and credentials, other schemes or bad hosts or ports
         * throw [BotAddressError.Invalid]. A missing scheme becomes HTTPS, or HTTP for private and
         * local hosts. Root addresses parse exactly as before.
         */
        fun address(text: String): HttpUrl = BotConnectionAddress.parse(text)
    }
}

/** Why the connection form's address can't be used (iOS `BotAddressError`). */
sealed class BotAddressError(message: String) : Exception(message) {
    /** No usable HTTP or HTTPS host, a refused prefix, or the address carries credentials. */
    data object Invalid : BotAddressError(invalidMessage)

    val englishMessage: String
        get() = invalidMessage

    companion object {
        const val invalidMessage =
            "Enter the dashboard's HTTP or HTTPS address, like https://example.com:9119, without a username or password."
    }
}

/**
 * The host and path as a server is labelled (iOS `URL.serverLabel`, #1890): `127.0.0.1/hermes`
 * for a host served under a URL path, so two prefixes on one host read differently and the root
 * form is unchanged (`127.0.0.1`).
 */
fun HttpUrl.serverLabel(): String {
    val path = encodedPath.trimEnd('/')
    return host + if (path == "/" || path.isEmpty()) "" else path
}

/**
 * Address parsing and canonical forms (iOS `BotConnection.address(_:)`). Kept apart from the
 * data class so matching policy can compare parsed addresses without touching a network client.
 */
object BotConnectionAddress {
    /** The iOS `URL.absoluteString` form: no trailing slash on a root, query or fragment. */
    fun absoluteString(url: HttpUrl): String {
        val root = canonical(url)
        val text = root.toString()
        return if (root.encodedPath == "/") text.removeSuffix("/") else text
    }

    /** The persisted key of [url]: lower-cased scheme/host, its path prefix, no query or fragment. */
    fun canonical(url: HttpUrl): HttpUrl {
        val path = url.encodedPath.trimEnd('/').ifEmpty { "/" }
        return url.newBuilder()
            .encodedPath(path)
            .encodedQuery(null)
            .fragment(null)
            .build()
    }

    fun canonicalKey(url: HttpUrl): String = canonical(url).toString()

    /** True when [first] and [second] parse to the same dashboard root (iOS parsed address equality). */
    fun sameAddress(first: String, second: String): Boolean {
        val a = runCatching { parse(first) }.getOrNull() ?: return false
        val b = runCatching { parse(second) }.getOrNull() ?: return false
        return canonicalKey(a) == canonicalKey(b)
    }

    fun parse(text: String): HttpUrl {
        var value = text.trim()
        if (value.isEmpty() || value.any { it.isWhitespace() }) throw BotAddressError.Invalid
        val hasScheme = value.contains("://")
        if (!hasScheme) {
            // A bare IPv6 literal needs brackets; bracketed literals may include a port.
            if (isBareIPv6(value)) value = "[$value]"
            value = "https://$value"
        }

        val schemeEnd = value.indexOf("://")
        var scheme = value.substring(0, schemeEnd).lowercase()
        scheme = when (scheme) {
            "ws" -> "http"
            "wss" -> "https"
            else -> scheme
        }
        if (scheme != "http" && scheme != "https") throw BotAddressError.Invalid

        var rest = value.substring(schemeEnd + 3)
        val hash = rest.indexOf('#')
        if (hash >= 0) rest = rest.substring(0, hash)
        val query = rest.indexOf('?')
        if (query >= 0) rest = rest.substring(0, query)

        val slash = rest.indexOf('/')
        val authority = if (slash >= 0) rest.substring(0, slash) else rest
        var path = if (slash >= 0) rest.substring(slash) else ""
        if (authority.isEmpty() || authority.contains('@')) throw BotAddressError.Invalid

        val host: String
        val port: Int?
        if (authority.startsWith("[")) {
            val close = authority.indexOf(']')
            if (close < 0) throw BotAddressError.Invalid
            host = authority.substring(1, close)
            val tail = authority.substring(close + 1)
            port = when {
                tail.isEmpty() -> null
                tail.startsWith(":") -> parsePort(tail.substring(1))
                else -> throw BotAddressError.Invalid
            }
        } else {
            val colon = authority.lastIndexOf(':')
            if (colon >= 0) {
                if (authority.indexOf(':') != colon) throw BotAddressError.Invalid
                host = authority.substring(0, colon)
                port = parsePort(authority.substring(colon + 1))
            } else {
                host = authority
                port = null
            }
        }
        if (host.isEmpty()) throw BotAddressError.Invalid
        val plainHost = host.trim('[', ']')
        if (plainHost.all { it.isDigit() || it == '.' } && !isValidIPv4(plainHost)) {
            throw BotAddressError.Invalid
        }
        val prefix = try {
            prefixOf(path)
        } catch (_: Throwable) {
            throw BotAddressError.Invalid
        }
        val effectiveScheme = if (!hasScheme && defaultsToHTTP(plainHost.lowercase())) "http" else scheme
        val rebuilt = buildString {
            append(effectiveScheme)
            append("://")
            if (host.contains(':') || host.startsWith("[")) {
                append('[').append(plainHost).append(']')
            } else {
                append(host.lowercase())
            }
            if (port != null) append(':').append(port)
            append(prefix)
        }
        val url = rebuilt.toHttpUrlOrNull() ?: throw BotAddressError.Invalid
        return canonical(url)
    }

    /**
     * The path prefix before the first dashboard segment, without trailing slashes (iOS
     * `BotConnection.prefix(of:)`, #1890): `/hermes/sessions/abc` -> `/hermes`; `/api/status` -> ``.
     * Refuses what upstream's `normalise_prefix` refuses: over 256 characters, `//`, `..`,
     * whitespace, quotes, `<` or `>`.
     */
    private fun prefixOf(path: String): String {
        if (path.isEmpty()) return ""
        val prefix = path.split('/').takeWhile { segment ->
            val decoded = percentDecode(segment)
            decoded.lowercase() !in BotConnection.dashboardPaths
        }.joinToString("/").trimEnd('/')
        val decoded = percentDecode(prefix)
        if (decoded.length > 256) throw BotAddressError.Invalid
        if (decoded.contains("//") || decoded.contains("..")) throw BotAddressError.Invalid
        if (decoded.any { it.isWhitespace() || it in "\"'<>" }) throw BotAddressError.Invalid
        return prefix
    }

    private fun percentDecode(text: String): String =
        runCatching { java.net.URLDecoder.decode(text.replace("+", "%2B"), Charsets.UTF_8.name()) }
            .getOrDefault(text)

    private fun parsePort(text: String): Int? {
        if (text.isEmpty() || !text.all { it.isDigit() }) throw BotAddressError.Invalid
        val port = text.toIntOrNull() ?: throw BotAddressError.Invalid
        if (port !in 1..65535) throw BotAddressError.Invalid
        return port
    }

    private fun isBareIPv6(value: String): Boolean {
        val authority = value.substringBefore('/').substringBefore('?').substringBefore('#')
        if (authority.startsWith("[") || authority.count { it == ':' } < 2) return false
        return authority.all { it.isLetterOrDigit() || it == ':' || it == '.' } &&
            authority.any { it.isDigit() || it.lowercaseChar() in 'a'..'f' }
    }

    private fun defaultsToHTTP(host: String): Boolean {
        if (isValidIPv4(host)) return isPrivateIPv4(host.split('.').map { it.toInt() })
        if (host.contains(':')) {
            val bytes = ipv6Bytes(host) ?: return false
            val mappedPrefix = ByteArray(10)
            if (bytes.size == 16 &&
                bytes.copyOfRange(0, 10).contentEquals(mappedPrefix) &&
                bytes[10] == 0xFF.toByte() && bytes[11] == 0xFF.toByte()
            ) {
                return isPrivateIPv4(bytes.copyOfRange(12, 16).map { it.toInt() and 0xFF })
            }
            if (bytes.size == 16) {
                val loopback = bytes.copyOfRange(0, 15).all { it == 0.toByte() } && bytes[15] == 1.toByte()
                val uniqueLocal = (bytes[0].toInt() and 0xFE) == 0xFC
                val linkLocal = bytes[0] == 0xFE.toByte() && (bytes[1].toInt() and 0xC0) == 0x80
                return loopback || uniqueLocal || linkLocal
            }
            return false
        }
        return host == "localhost" || host.endsWith(".localhost") || host.endsWith(".local") ||
            (!host.contains('.') && !host.contains(':'))
    }

    private fun ipv6Bytes(host: String): ByteArray? = runCatching {
        InetAddress.getByName(host).address
    }.getOrNull()

    private fun isPrivateIPv4(octets: List<Int>): Boolean {
        if (octets.size != 4) return false
        val a = octets[0]
        val b = octets[1]
        return a == 10 || a == 127 ||
            (a == 172 && b in 16..31) ||
            (a == 192 && b == 168) ||
            (a == 169 && b == 254) ||
            (a == 100 && b in 64..127)
    }

    private fun isValidIPv4(host: String): Boolean {
        val parts = host.split('.')
        if (parts.size != 4) return false
        return parts.all { part ->
            part.isNotEmpty() && part.length <= 3 && part.all { it.isDigit() } &&
                part.toIntOrNull()?.let { it in 0..255 } == true
        }
    }
}

/**
 * A Hermes sign-in a webui server keeps for its Bots, offered to copy into a new dashboard at the
 * same address (iOS `AuthManager.SavedHermesSignIn`, `AuthManager.swift:425-444`).
 */
data class SavedHermesSignIn(
    /** The webui server that keeps it, named as Settings → Servers names it. */
    val serverName: String,
    val connection: BotConnection,
)

/**
 * Saved sign-in matching (iOS `AuthManager.savedHermesSignIns(at:)`): configured webui servers
 * whose saved Bot connection was parsed to exactly [address]. Never matched by `install_id`: it
 * comes from the public `/api/status`, so any host could report another's and be offered its saved
 * password.
 */
object SavedHermesSignIns {
    fun at(
        address: HttpUrl,
        servers: List<ServerAccount>,
        store: BotConnectionStore,
    ): List<SavedHermesSignIn> {
        val target = BotConnectionAddress.canonicalKey(address)
        return servers.mapNotNull { account ->
            if (account.kind == ServerKind.Dashboard) return@mapNotNull null
            val serverUrl = account.urlString.toHttpUrlOrNull() ?: return@mapNotNull null
            val saved = runCatching { store.load(serverUrl) }.getOrNull() ?: return@mapNotNull null
            val savedAddress = runCatching { BotConnection.address(saved.address) }.getOrNull()
                ?: return@mapNotNull null
            if (BotConnectionAddress.canonicalKey(savedAddress) != target) return@mapNotNull null
            val name = account.displayName.trim().ifEmpty {
                serverUrl.host.ifEmpty { account.urlString }
            }
            SavedHermesSignIn(serverName = name, connection = saved)
        }
    }

    fun at(
        addressText: String,
        servers: List<ServerAccount>,
        store: BotConnectionStore,
    ): List<SavedHermesSignIn> {
        val address = runCatching { BotConnection.address(addressText) }.getOrNull() ?: return emptyList()
        return at(address, servers, store)
    }
}

/** How a saved sign-in fills an add/connect form (Android port of iOS `useSavedSignIn`/`dropReusedSignIn`). */
object SavedSignInPolicy {
    fun headersText(connection: BotConnection): String =
        connection.headers.orEmpty()
            .filter { it.value.isNotEmpty() }
            .joinToString("\n") { "${it.name}: ${it.value}" }

    fun isReusedValue(current: String, reused: String): Boolean = current == reused

    /**
     * An edit that makes the typed text parse to another root takes the reused sign-in's copies
     * out, as iOS `dropReusedSignInIfMoved` does; a parse failure also drops them.
     */
    fun addressStillMatches(typed: String, reused: SavedHermesSignIn): Boolean {
        val typedAddress = runCatching { BotConnection.address(typed) }.getOrNull() ?: return false
        val reusedAddress = runCatching { BotConnection.address(reused.connection.address) }.getOrNull()
            ?: return false
        return BotConnectionAddress.canonicalKey(typedAddress) == BotConnectionAddress.canonicalKey(reusedAddress)
    }
}
