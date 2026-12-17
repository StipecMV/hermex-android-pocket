package com.uzairansar.hermex.widget

import com.uzairansar.hermex.core.network.HermesJson
import com.uzairansar.hermex.data.connection.BotConnection
import com.uzairansar.hermex.data.connection.serverLabel
import kotlinx.serialization.Serializable
import java.io.File
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Locale

/**
 * The bots the Bot widget can show (#1643/#405): every configured server's roster as the Bots
 * inbox last read it. The app writes it (`BotWidgetPublisher`); the widget and its bot picker only
 * read it, so neither makes a network or Keystore call. It holds no server URL, host, connection,
 * credential or session: a server is the SHA-256 digest of its configured URL
 * (`BotHistoryCache.Scope.key`), a bot its Profile name. iOS keeps the file in the app group
 * (`BotWidgetSnapshot.swift`); Android has one app process, so it is a file in the app's own
 * files directory.
 */
@Serializable
data class BotWidgetSnapshot(
    val version: Int = CurrentVersion,
    val servers: List<Server> = emptyList(),
) {
    @Serializable
    data class Server(
        val serverKey: String,
        val title: String,
        val bots: List<Bot> = emptyList(),
    )

    @Serializable
    data class Bot(
        val profile: String,
        val title: String,
        /** The avatar's base name, reserved for rendered files; empty until one is rendered. */
        val avatar: String = "",
    )

    /** The bot a widget slot names, or null when its server or Profile is gone. */
    fun bot(serverKey: String, profile: String): Bot? =
        servers.firstOrNull { it.serverKey == serverKey }?.bots?.firstOrNull { it.profile == profile }

    companion object {
        const val CurrentVersion = 1
        const val MaxServers = 16
        const val MaxBotsPerServer = 200

        /** Room for every server at its row cap: 16 x 200 bots at about 300 bytes each. */
        const val MaxBytes = 1024 * 1024
    }
}

/**
 * The chat a Bot widget's tap opens (#1647/#405): a Profile on the server whose URL digest is
 * [serverKey]. It carries no URL or connection, so it outlives a sign-out; the app finds the
 * server by digest and the bot through that server's current roster.
 *
 * `hermes-agent://bot-widget?server=<digest>&profile=<name>`, iOS `BotWidgetDestination.url`.
 */
data class BotWidgetDestination(val serverKey: String, val profile: String) {
    /** `<serverKey>|<profile>`, the iOS `BotWidgetEntity.id`: equal Profile names on two servers differ. */
    val entityId: String get() = "$serverKey|$profile"

    fun url(): String = "$SCHEME://$HOST?server=${encode(serverKey)}&profile=${encode(profile)}"

    companion object {
        const val SCHEME = "hermes-agent"
        const val HOST = "bot-widget"

        /** SHA-256 hex of the configured server URL, iOS `BotHistoryCache.Scope.key`. */
        fun serverKey(serverUrl: String): String =
            MessageDigest.getInstance("SHA-256")
                .digest(serverUrl.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }

        fun parseEntity(id: String): BotWidgetDestination? {
            val split = id.indexOf('|')
            if (split <= 0 || split == id.lastIndex) return null
            return BotWidgetDestination(id.substring(0, split), id.substring(split + 1))
        }

        fun parse(url: String): BotWidgetDestination? {
            val prefix = "$SCHEME://$HOST"
            if (!url.startsWith(prefix, ignoreCase = true)) return null
            val rest = url.substring(prefix.length)
            if (rest.isNotEmpty() && rest[0] != '?' && rest[0] != '#') return null
            val query = rest.substringAfter('?', "").substringBefore('#')
            val params = query.split('&')
                .mapNotNull { part ->
                    val equals = part.indexOf('=')
                    if (equals <= 0) return@mapNotNull null
                    decode(part.substring(0, equals)) to decode(part.substring(equals + 1))
                }
                .toMap()
            val key = params["server"]?.takeIf { it.isNotEmpty() } ?: return null
            val profile = params["profile"]?.takeIf { it.isNotEmpty() } ?: return null
            return BotWidgetDestination(key, profile)
        }

        private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")

        private fun decode(value: String): String =
            runCatching { URLDecoder.decode(value, "UTF-8") }.getOrDefault(value)
    }
}

/** One bot's place on a widget, the iOS `BotWidgetEntry.Slot`. */
sealed interface BotWidgetSlot {
    /** No bot chosen for it yet. */
    data object Empty : BotWidgetSlot

    /** The chosen bot or its server is no longer in the snapshot. */
    data object Unavailable : BotWidgetSlot

    data class Bot(val title: String, val destination: BotWidgetDestination) : BotWidgetSlot
}

/**
 * Resolving a widget's slots against the snapshot (#405), the pure half of the provider and its
 * configuration: iOS `BotWidgetEntry.init` / `slotCount`. Android has no WidgetKit families, so the
 * slot count follows the widget's own size in dp: a small widget holds one bot, a wider one four
 * per row, and a large one two rows of four.
 */
object BotWidgetSlots {
    const val Small = 1
    const val Medium = 4
    const val Large = 8

    fun count(widthDp: Int, heightDp: Int): Int = when {
        widthDp >= 250 && heightDp >= 200 -> Large
        widthDp >= 250 -> Medium
        else -> Small
    }

    /**
     * The entry for a widget configured with [entityIds], in order, as the iOS entry builds it:
     * an unchosen slot stays empty so the layout never reflows, and a chosen bot missing from the
     * snapshot reads as unavailable rather than disappearing.
     */
    fun resolve(snapshot: BotWidgetSnapshot, entityIds: List<String>, count: Int): List<BotWidgetSlot> {
        if (count <= 0) return emptyList()
        val chosen = entityIds.take(count).map { id ->
            val destination = BotWidgetDestination.parseEntity(id) ?: return@map BotWidgetSlot.Empty
            val bot = snapshot.bot(destination.serverKey, destination.profile)
                ?: return@map BotWidgetSlot.Unavailable
            BotWidgetSlot.Bot(bot.title, destination)
        }
        return chosen + List(count - chosen.size) { BotWidgetSlot.Empty }
    }
}

/**
 * The server's display name as the widget shows it: the account's name, or a neutral title when
 * it is empty or just repeats the host, so the snapshot never holds a host name (iOS
 * `BotWidgetPublisher.registryTitle`).
 */
object BotWidgetServerTitle {
    const val NEUTRAL = "Server"

    fun resolve(displayName: String?, serverUrl: String?): String {
        val name = displayName?.trim().orEmpty()
        val lowered = name.lowercase(Locale.ROOT)
        val host = serverUrl?.let { runCatching { java.net.URI(it).host }.getOrNull() }?.lowercase(Locale.ROOT)
        val label = serverUrl
            ?.let { runCatching { BotConnection.address(it) }.getOrNull() }
            ?.serverLabel()
            ?.lowercase(Locale.ROOT)
        if (name.isEmpty() || lowered == host || lowered == serverUrl?.lowercase(Locale.ROOT) || lowered == label) {
            return NEUTRAL
        }
        return name
    }
}

/**
 * `<filesDir>/widgets/bot-chats.json`, where the app leaves the Bot widget's data. A missing,
 * oversized, unreadable or other-version file reads as empty (iOS `BotWidgetSnapshotFile.read`).
 */
class BotWidgetSnapshotFile(directory: File) {
    val directory: File = File(directory, "widgets")
    val file: File = File(this.directory, "bot-chats.json")

    fun read(): BotWidgetSnapshot {
        val data = runCatching { file.readBytes() }.getOrNull() ?: return BotWidgetSnapshot()
        if (data.size > BotWidgetSnapshot.MaxBytes) return BotWidgetSnapshot()
        val snapshot = runCatching {
            HermesJson.decodeFromString(BotWidgetSnapshot.serializer(), data.decodeToString())
        }.getOrNull() ?: return BotWidgetSnapshot()
        if (snapshot.version != BotWidgetSnapshot.CurrentVersion) return BotWidgetSnapshot()
        if (snapshot.servers.size > BotWidgetSnapshot.MaxServers) return BotWidgetSnapshot()
        if (snapshot.servers.any { it.bots.size > BotWidgetSnapshot.MaxBotsPerServer }) return BotWidgetSnapshot()
        return snapshot
    }

    /** Replaces the file atomically, so the widget never reads half of it. */
    fun write(snapshot: BotWidgetSnapshot): Boolean {
        val data = HermesJson.encodeToString(BotWidgetSnapshot.serializer(), snapshot).encodeToByteArray()
        if (data.size > BotWidgetSnapshot.MaxBytes) return false
        return runCatching {
            directory.mkdirs()
            val temp = File(directory, "bot-chats.json.tmp")
            temp.writeBytes(data)
            if (!temp.renameTo(file)) {
                file.writeBytes(data)
                temp.delete()
            }
            true
        }.getOrDefault(false)
    }
}
