package com.uzairansar.hermex.ui.bots

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Base64

/**
 * One `profiles.get_asset` answer as the avatar store needs it (#716): a usable `data:` URL, the
 * host saying it holds no asset for that Profile (`found: false` — a shape-only bot), or a
 * transport failure. iOS's `BotAvatarStore.refresh` (HermesMobile/Features/Bots/BotAvatarStore.swift)
 * distinguishes them the same way: a reply without an asset drops that row and the pass goes on;
 * only a failed call ends it.
 */
sealed interface BotAvatarFetch {
    /** The host answered with a usable `data:image/…;base64,…` URL. */
    data class Asset(val dataUrl: String) : BotAvatarFetch

    /** The host answered, and it holds no avatar for this Profile (`found: false`). */
    data object Missing : BotAvatarFetch

    /** The call never landed (refused, timed out or failed to connect). */
    data object Failed : BotAvatarFetch
}

/**
 * Desktop avatars for the Bots inbox (iOS `BotAvatarStore`, commit `492afe81`).
 *
 * The store keeps the asset's bytes, not a bitmap, so everything except the final
 * `BitmapFactory` step is plain JVM code and unit-testable. Entries are keyed by
 * `(serverId, Profile)` — equal Profile names on two hosts never share an image — and by the
 * Desktop look revision, so an unchanged look is not fetched again. Nothing is written to disk:
 * the cache dies with the process, and a failed fetch leaves the row on its letter tile.
 */
class BotAvatarStore(
    private val maxEntries: Int = MaxEntries,
) {
    /** One server's roster entry: a connection identity plus the Profile name. */
    data class Key(val serverId: String, val profileId: String)

    /** A `profiles.get_asset` payload, already validated by [BotAvatarPolicy.parseDataUrl]. */
    class Avatar(val mime: String, val bytes: ByteArray) {
        /** The same asset as the `data:` URL `profiles.get_asset` and the editor carry (#718). */
        fun dataUrl(): String = "data:$mime;base64," + Base64.getEncoder().encodeToString(bytes)

        override fun equals(other: Any?): Boolean =
            other is Avatar && mime == other.mime && bytes.contentEquals(other.bytes)

        override fun hashCode(): Int = 31 * mime.hashCode() + bytes.contentHashCode()
    }

    private class Entry(val revision: Int?, val image: Avatar)

    /** Where a roster row's avatar comes from; the gateway's `profiles.get_asset` in production. */
    fun interface Source {
        /** Returns the host's answer: an asset URL, `Missing` (no asset) or `Failed` (no reply). */
        suspend fun avatar(profile: String): BotAvatarFetch
    }

    private val lock = Any()
    private val entries = LinkedHashMap<Key, Entry>()

    private val _images = MutableStateFlow<Map<Key, Avatar>>(emptyMap())

    /** Every cached image, keyed by server and Profile; Compose reads this to repaint a row. */
    val images: StateFlow<Map<Key, Avatar>> = _images.asStateFlow()

    /** One server's images keyed by Profile name, as the inbox row wants them. */
    fun avatars(serverId: String): Map<String, Avatar> =
        buildMap {
            for ((key, avatar) in _images.value) {
                if (key.serverId == serverId) put(key.profileId, avatar)
            }
        }

    /** Drops every image of one server; called when its connection is replaced or removed. */
    fun removeServer(serverId: String) {
        synchronized(lock) {
            if (entries.keys.none { it.serverId == serverId }) return
            entries.keys.removeAll { it.serverId == serverId }
            publishLocked()
        }
    }

    /** [refresh] with the fetch as a [Source], the shape a production caller holds. */
    suspend fun refresh(serverId: String, bots: List<BotSummary>, source: Source) {
        refreshWith(serverId, bots) { profile -> source.avatar(profile) }
    }

    /**
     * Brings the cache in line with a fresh roster for one server.
     *
     * Rows that are no longer present or no longer flagged `hasAvatar` drop first; every image
     * whose look revision is unchanged is then kept and the rest are fetched one at a time,
     * publishing after each decode so rows paint as their images arrive. A row the host has no
     * asset for (`null` here, `found: false` in production) is dropped and skipped — the rest of
     * the roster still loads (#716). A call that throws ends the pass silently — the roster never
     * depends on an avatar. A corrupt or oversized payload removes that row's cached image and
     * the pass carries on. Other servers keep their images (Android is multi-server; iOS's single
     * inbox can drop them on every roster load).
     */
    suspend fun refresh(serverId: String, bots: List<BotSummary>, fetch: suspend (String) -> String?) {
        refreshWith(serverId, bots) { profile ->
            fetch(profile)?.let(BotAvatarFetch::Asset) ?: BotAvatarFetch.Missing
        }
    }

    private suspend fun refreshWith(
        serverId: String,
        bots: List<BotSummary>,
        fetch: suspend (String) -> BotAvatarFetch,
    ) {
        val wanted = bots.filter { it.hasAvatar && it.id.isNotBlank() }.associateBy { it.id }

        synchronized(lock) {
            entries.keys.removeAll { key ->
                key.serverId == serverId && wanted[key.profileId] == null
            }
            publishLocked()
        }

        for ((profileId, bot) in wanted) {
            val key = Key(serverId, profileId)
            val cached = synchronized(lock) { entries[key] }
            if (cached != null && BotAvatarPolicy.mayReuse(cached.revision, bot.lookRevision)) continue

            val fetched = try {
                fetch(profileId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                return
            }
            when (fetched) {
                BotAvatarFetch.Failed -> return
                BotAvatarFetch.Missing -> {
                    synchronized(lock) {
                        entries.remove(key)
                        publishLocked()
                    }
                    continue
                }
                is BotAvatarFetch.Asset -> {
                    val avatar = BotAvatarPolicy.parseDataUrl(fetched.dataUrl)
                    synchronized(lock) {
                        if (avatar != null) {
                            entries.remove(key)
                            entries[key] = Entry(bot.lookRevision, avatar)
                            while (entries.size > maxEntries) {
                                val eldest = entries.keys.firstOrNull() ?: break
                                entries.remove(eldest)
                            }
                        } else {
                            entries.remove(key)
                        }
                        publishLocked()
                    }
                }
            }
        }
    }

    private fun publishLocked() {
        _images.value = buildMap {
            for ((key, entry) in this@BotAvatarStore.entries) put(key, entry.image)
        }
    }

    companion object {
        /** Longest decoded edge in pixels: the 48dp row tile at 3x with headroom (iOS 192). */
        const val MaxPixelSize = 192

        /** Largest data URL accepted from the host. The server caps assets at 2 MB before base64. */
        const val MaxPayloadBytes = 3_000_000

        /** Upper bound on cached images so a long-lived process cannot grow without limit. */
        const val MaxEntries = 256
    }
}

/**
 * The decoding and replacement rules of `profiles.get_asset`, kept apart from the cache so they
 * can be asserted without Android. Mirrors `BotAvatarStore.decode` in iOS `BotAvatarStore.swift`.
 */
object BotAvatarPolicy {
    /** Whether a cached image with [cachedRevision] may be reused for a row with [rosterRevision]. */
    fun mayReuse(cachedRevision: Int?, rosterRevision: Int?): Boolean =
        cachedRevision != null && rosterRevision != null && cachedRevision == rosterRevision

    /**
     * Parses a `profiles.get_asset` data URL. Anything other than a base64 `data:image/…` URL
     * within [BotAvatarStore.MaxPayloadBytes] decodes to null; the row then keeps its letter
     * tile. The bytes are not decoded here (that is Android's `BitmapFactory`), so an unknown
     * image format still costs only a null bitmap at paint time.
     */
    fun parseDataUrl(text: String?): BotAvatarStore.Avatar? {
        if (text == null) return null
        if (text.length > BotAvatarStore.MaxPayloadBytes) return null
        if (!text.startsWith("data:image/", ignoreCase = true)) return null
        if (text.toByteArray(Charsets.UTF_8).size > BotAvatarStore.MaxPayloadBytes) return null
        val comma = text.indexOf(',')
        if (comma <= "data:".length) return null
        val header = text.substring("data:".length, comma)
        if (!header.endsWith(";base64", ignoreCase = true)) return null
        val mime = header.dropLast(";base64".length).trim()
        if (!mime.startsWith("image/", ignoreCase = true)) return null
        val payload = text.substring(comma + 1)
        val bytes = try {
            Base64.getDecoder().decode(payload)
        } catch (_: IllegalArgumentException) {
            return null
        }
        if (bytes.isEmpty()) return null
        return BotAvatarStore.Avatar(mime = mime, bytes = bytes)
    }
}
