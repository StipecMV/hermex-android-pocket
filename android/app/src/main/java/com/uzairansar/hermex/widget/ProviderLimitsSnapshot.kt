package com.uzairansar.hermex.widget

import com.uzairansar.hermex.core.network.HermesJson
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import java.io.File
import java.net.URLDecoder
import java.net.URLEncoder
import java.time.Instant
import kotlin.math.roundToLong

/**
 * The provider limits the Usage screen last loaded on a Hermes server (#1409/#433), as the Limits
 * widget draws them. The app writes it (`ProviderLimitsPublisher`), the widget only reads it, so
 * the widget makes no network or Keystore call. It holds no server URL, credential or session:
 * the server is a SHA-256 digest of its configured URL, and the Profile names the scope a tap
 * opens (`HermesUsageDestination`).
 *
 * iOS keeps `ProviderLimitsSnapshot` in the app group with a `connectionID`; Android has no bot
 * connection records, so the snapshot omits that field and lives at
 * `<filesDir>/widgets/provider-limits.json` like the Bot widget's snapshot. The remaining shape —
 * version 1, up to [MaxProviders] providers, [MaxWindows] windows each, 64 KiB cap, epoch-second
 * timestamps — matches iOS.
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class ProviderLimitsSnapshot(
    /** The format this build reads and writes; any other version reads as no snapshot. */
    @EncodeDefault(EncodeDefault.Mode.ALWAYS)
    val version: Int = CurrentVersion,
    /** [BotWidgetDestination.serverKey] of the server's configured URL. */
    val serverKey: String,
    val profile: String = "",
    /**
     * When the app wrote it, epoch seconds (iOS `.secondsSince1970`). Never makes a measurement
     * fresh again: each window expires from its provider's own `updatedAt`.
     */
    val publishedAt: Double,
    val providers: List<Provider> = emptyList(),
) {
    /** One provider card's percentage windows, with the time the host measured them. */
    @Serializable
    data class Provider(
        val id: String,
        val title: String,
        /**
         * The host's measurement time, epoch seconds, kept from the card even when a later refresh
         * failed. Null shows no percentage at all.
         */
        val updatedAt: Double? = null,
        /** The latest Usage refresh failed, so these are the last values loaded (#1408). */
        val isStale: Boolean = false,
        val windows: List<Window> = emptyList(),
    )

    @Serializable
    data class Window(
        val label: String,
        /** 0–100, as the host reported it. */
        val remainingPercent: Double,
        val resetAt: Double? = null,
    )

    /** The snapshot with the same content and another publication time, for skipping a write. */
    fun published(at: Double): ProviderLimitsSnapshot = copy(publishedAt = at)

    /**
     * The instants after [now] at which some window stops showing its percentage, in order, for
     * the widget's timeline entries.
     */
    fun deadlines(after: Instant): List<Instant> =
        providers.flatMap { provider -> provider.windows.mapNotNull { provider.validUntil(it) } }
            .filter { it > after }
            .distinct()
            .sorted()

    companion object {
        const val CurrentVersion = 1
        const val WidgetKind = "ProviderLimits"
        /** How long a measurement's percentage shows: one hour, unless its window resets sooner. */
        const val MeasurementLifetimeSeconds = 60 * 60
        const val MaxProviders = 6
        const val MaxWindows = 4
    }
}

/**
 * When [window]'s percentage stops showing: an hour after the measurement, or at the window's
 * reset if sooner, after which the widget can't know the new allowance. A provider with no
 * measurement time never shows one.
 */
fun ProviderLimitsSnapshot.Provider.validUntil(window: ProviderLimitsSnapshot.Window): Instant? {
    val measured = updatedAt?.toInstantFromEpochSeconds() ?: return null
    val expiry = measured.plusSeconds(ProviderLimitsSnapshot.MeasurementLifetimeSeconds.toLong())
    val reset = window.resetAt?.toInstantFromEpochSeconds()
    return if (reset != null && reset.isBefore(expiry)) reset else expiry
}

/** [window]'s remaining percentage while it is still valid at [now], else null. */
fun ProviderLimitsSnapshot.Provider.remainingPercent(of: ProviderLimitsSnapshot.Window, at: Instant): Double? {
    val until = validUntil(of) ?: return null
    return if (at.isBefore(until)) of.remainingPercent else null
}

internal fun Double.toInstantFromEpochSeconds(): Instant =
    Instant.ofEpochMilli((this * 1000.0).roundToLong())

internal fun Instant.toEpochSecondsDouble(): Double =
    epochSecond + nano / 1_000_000_000.0

/**
 * `<filesDir>/widgets/provider-limits.json`, where the app leaves the snapshot for the widget. A
 * missing, oversized, unreadable or other-version file reads as no snapshot (iOS
 * `ProviderLimitsSnapshotFile.read`).
 */
class ProviderLimitsSnapshotFile(directory: File) {
    val directory: File = File(directory, "widgets")
    val file: File = File(this.directory, "provider-limits.json")

    fun read(): ProviderLimitsSnapshot? {
        val data = runCatching { file.readBytes() }.getOrNull() ?: return null
        if (data.size > MaxBytes) return null
        val snapshot = runCatching {
            HermesJson.decodeFromString(ProviderLimitsSnapshot.serializer(), data.decodeToString())
        }.getOrNull() ?: return null
        if (snapshot.version != ProviderLimitsSnapshot.CurrentVersion) return null
        if (snapshot.providers.size > ProviderLimitsSnapshot.MaxProviders) return null
        if (snapshot.providers.any { it.windows.size > ProviderLimitsSnapshot.MaxWindows }) return null
        return snapshot
    }

    /** Replaces the file atomically, so the widget never reads half of it. */
    fun write(snapshot: ProviderLimitsSnapshot): Boolean {
        val data = HermesJson.encodeToString(ProviderLimitsSnapshot.serializer(), snapshot).encodeToByteArray()
        if (data.size > MaxBytes) return false
        return runCatching {
            directory.mkdirs()
            val temp = File(directory, "provider-limits.json.tmp")
            temp.writeBytes(data)
            if (!temp.renameTo(file)) {
                file.writeBytes(data)
                temp.delete()
            }
            true
        }.getOrDefault(false)
    }

    /** Deletes the file; true when there was one. */
    fun remove(): Boolean {
        if (!file.exists()) return false
        return runCatching { file.delete() }.getOrDefault(false)
    }

    companion object {
        const val MaxBytes = 64 * 1024
    }
}

/**
 * The Usage screen a Limits widget tap opens (#1409/#433): the Profile its snapshot was loaded
 * in, on the server whose URL digest it names. The link carries no URL; the app opens Usage only
 * while that server is the signed-in active one, and never switches servers for it.
 *
 * `hermes-agent://usage?server=<digest>&profile=<name>` — iOS `HermesUsageDestination` also names
 * a `connection=<UUID>`; Android has no connection records, so that item is omitted.
 */
data class HermesUsageDestination(val serverKey: String, val profile: String) {
    fun url(): String = "$SCHEME://$HOST?server=${encode(serverKey)}&profile=${encode(profile)}"

    companion object {
        const val SCHEME = "hermes-agent"
        const val HOST = "usage"

        fun parse(url: String): HermesUsageDestination? {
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
            val profile = params["profile"] ?: return null
            return HermesUsageDestination(key, profile)
        }

        private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")

        private fun decode(value: String): String =
            runCatching { URLDecoder.decode(value, "UTF-8") }.getOrDefault(value)
    }
}

/** The Usage screen this snapshot came from. */
fun ProviderLimitsSnapshot.destination(): HermesUsageDestination =
    HermesUsageDestination(serverKey = serverKey, profile = profile)
