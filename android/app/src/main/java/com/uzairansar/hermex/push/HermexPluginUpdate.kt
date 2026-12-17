package com.uzairansar.hermex.push

import com.uzairansar.hermex.core.network.HermesJson
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import okhttp3.CookieJar
import okhttp3.OkHttpClient
import okhttp3.Request
import android.content.Context
import java.util.concurrent.TimeUnit

/**
 * The hermex-push plugin's release contract, ported 1:1 from iOS v2.5.0
 * `Features/Bots/HermexPushPairing.swift` (#1807, #1848, #1850, #1853).
 *
 * A plugin fix ships between app releases: the minimum version this build requires is
 * 0.8.2; at or above it the plugin's own update check and GitHub's manifest are the
 * signals. GitHub is read with no cookies, server address or pairing data.
 */
object HermexPushPlugin {
    const val NAME = "hermex-push"
    const val INSTALL_IDENTIFIER = "https://github.com/uzairansaruzi/hermex-push.git/plugin"
    const val DEFAULT_RELAY_URL = "https://hermex-relay.hermex-relay.workers.dev"
    const val RELEASE_MANIFEST_URL =
        "https://raw.githubusercontent.com/uzairansaruzi/hermex-push/main/plugin/plugin.yaml"
    const val RESTART_VERSION = "0.4.0"

    val minimumVersion: PushPluginVersion = PushPluginVersion.parse("0.8.2")!!
    val restartVersion: PushPluginVersion = PushPluginVersion.parse(RESTART_VERSION)!!

    /** Reads `version:` from the plugin's `plugin.yaml` on main (#1850). */
    fun releasedVersion(manifest: String): PushPluginVersion? =
        manifest.lineSequence()
            .map { it.trim() }
            .firstOrNull { it.startsWith("version:") }
            ?.substringAfter("version:")
            ?.trim()
            ?.trim('"', '\'')
            ?.let(PushPluginVersion::parse)

    /** Reads `plugin_version` from a capabilities or pairing answer. */
    fun loadedVersion(body: JsonObject?): PushPluginVersion? =
        body?.string("plugin_version")?.let(PushPluginVersion::parse)

    /** Reads the host's `plugins` listing row, matching `key` or `name` (#1853). */
    fun hostListing(body: JsonObject?, named: String = NAME): HermexPushHostListing? {
        val row = (body?.get("plugins") as? JsonArray)
            ?.mapNotNull { it as? JsonObject }
            ?.firstOrNull { (it.string("key") ?: it.string("name")) == named }
            ?: return null
        val target = if (row.flag("update_available") == true) {
            row.string("update_target")?.takeIf { it.isNotEmpty() }
        } else {
            null
        }
        return HermexPushHostListing(
            installed = row.string("version")?.let(PushPluginVersion::parse),
            updateTarget = target,
        )
    }

    /** Reads the installed version from the hub listing (`plugins[].name`). */
    fun installedVersion(body: JsonObject?): PushPluginVersion? {
        val row = (body?.get("plugins") as? JsonArray)
            ?.mapNotNull { it as? JsonObject }
            ?.firstOrNull { it.string("name") == NAME }
            ?: return null
        return row.string("version")?.let(PushPluginVersion::parse)
    }

    fun canRestart(loaded: PushPluginVersion?): Boolean =
        loaded != null && loaded >= restartVersion
}

typealias HermexPluginVersion = PushPluginVersion

data class HermexPushHostListing(
    val installed: PushPluginVersion?,
    val updateTarget: String?,
)

/** What one plugin check found (iOS `HermexPushProvisioner.PluginUpdate`). */
sealed interface HermexPushPluginUpdate {
    data class Available(val loaded: PushPluginVersion?) : HermexPushPluginUpdate
    data class Newer(val loaded: PushPluginVersion, val target: String) : HermexPushPluginUpdate
    data class RestartNeeded(val loaded: PushPluginVersion?) : HermexPushPluginUpdate
    data object SetupNeedsRestart : HermexPushPluginUpdate
    data object RestartTimedOut : HermexPushPluginUpdate
    data class UpToDate(val loaded: PushPluginVersion) : HermexPushPluginUpdate
    data class CheckFailed(val message: String) : HermexPushPluginUpdate
}

/**
 * A GitHub release manifest, read at most hourly for the whole app and cached across a
 * failed read so a transient network error never drops the last good version (#1850/#1853).
 */
class HermexLatestRelease<T>(
    private val url: String,
    private val parse: (String) -> T?,
    private val download: suspend (String) -> String?,
    private val nowMillis: () -> Long = System::currentTimeMillis,
    private val recheckIntervalMillis: Long = HOUR_MILLIS,
) {
    private var checked: Pair<T, Long>? = null

    suspend fun latest(): T? {
        val previous = checked
        if (previous != null && nowMillis() - previous.second < recheckIntervalMillis) return previous.first
        val read = download(url)?.let(parse) ?: return previous?.first
        checked = read to nowMillis()
        return read
    }

    companion object {
        const val HOUR_MILLIS = 60L * 60L * 1000L
    }
}

data class HermexPushUpdateOffer(
    val kind: Kind,
    val dismissal: String,
) {
    sealed interface Kind {
        data class Required(val loaded: PushPluginVersion?) : Kind
        data class Newer(val loaded: PushPluginVersion) : Kind
        data object Restart : Kind
    }
}

/** Persistent per-server dismissal memory; production backs this with SharedPreferences. */
interface UpdateOfferStore {
    fun get(key: String): String?
    fun put(key: String, value: String)
}

class MemoryUpdateOfferStore : UpdateOfferStore {
    private val values = mutableMapOf<String, String>()
    override fun get(key: String): String? = values[key]
    override fun put(key: String, value: String) {
        values[key] = value
    }
}

/**
 * The standing update offers and per-server dismissals (#1807), kept in memory while the
 * app runs and persisted only for the dismissal. A different offer (a new minimum, target
 * or restart version) brings the card back.
 */
class HermexPushUpdateOffers(
    private val store: UpdateOfferStore = MemoryUpdateOfferStore(),
    private val nowMillis: () -> Long = System::currentTimeMillis,
    private val recheckIntervalMillis: Long = HermexLatestRelease.HOUR_MILLIS,
) {
    private val offers = mutableMapOf<String, HermexPushUpdateOffer?>()
    private val dismissals = mutableMapOf<String, String?>()
    private val checkedAt = mutableMapOf<String, Long>()
    private val revisions = mutableMapOf<String, Int>()

    fun offer(server: String): HermexPushUpdateOffer? = offers[server]

    fun cardOffer(server: String): HermexPushUpdateOffer? =
        offers[server]?.takeIf { it.dismissal != dismissals[server] }

    fun dismiss(offer: HermexPushUpdateOffer, server: String) {
        store.put(dismissalKey(server), offer.dismissal)
        dismissals[server] = offer.dismissal
    }

    fun beginRead(server: String): Int {
        val next = (revisions[server] ?: 0) + 1
        revisions[server] = next
        return next
    }

    fun record(standing: HermexPushPluginUpdate, server: String, readSince: Int? = null) {
        if (readSince != null) {
            if (readSince != (revisions[server] ?: 0)) return
        } else {
            revisions[server] = (revisions[server] ?: 0) + 1
        }
        when (standing) {
            is HermexPushPluginUpdate.Available -> offers[server] = HermexPushUpdateOffer(
                kind = HermexPushUpdateOffer.Kind.Required(standing.loaded),
                dismissal = "minimum ${HermexPushPlugin.minimumVersion}",
            )
            is HermexPushPluginUpdate.Newer -> offers[server] = HermexPushUpdateOffer(
                kind = HermexPushUpdateOffer.Kind.Newer(standing.loaded),
                dismissal = "update ${standing.target}",
            )
            is HermexPushPluginUpdate.RestartNeeded -> offers[server] = HermexPushUpdateOffer(
                kind = HermexPushUpdateOffer.Kind.Restart,
                dismissal = "restart ${standing.loaded?.text.orEmpty()}",
            )
            is HermexPushPluginUpdate.UpToDate -> offers[server] = null
            HermexPushPluginUpdate.SetupNeedsRestart,
            HermexPushPluginUpdate.RestartTimedOut,
            is HermexPushPluginUpdate.CheckFailed,
            -> return
        }
        dismissals[server] = store.get(dismissalKey(server))
    }

    fun clear(server: String) {
        revisions[server] = (revisions[server] ?: 0) + 1
        offers.remove(server)
        dismissals.remove(server)
        checkedAt.remove(server)
    }

    fun isDue(server: String): Boolean {
        val last = checkedAt[server] ?: return true
        return nowMillis() - last >= recheckIntervalMillis
    }

    fun markChecked(server: String, now: Long = nowMillis()) {
        checkedAt[server] = now
    }

    private fun dismissalKey(server: String): String = "hermexPush.dismissedUpdate|$server"
}

/**
 * One server's plugin update surface: checks the host + GitHub on the same hourly slot
 * the session list and Settings share, and reinstalls through the host's existing
 * plugin routes (#1807/#1850/#1853/#1848).
 */
class HermesPushUpdateController(
    val serverKey: String,
    private val host: PushHostPreparing,
    private val offers: HermexPushUpdateOffers,
    private val latestRelease: HermexLatestRelease<PushPluginVersion>? = null,
    private val isPaired: () -> Boolean = { false },
    private val minimumVersion: PushPluginVersion = HermexPushPlugin.minimumVersion,
) {
    private val _update = MutableStateFlow<HermexPushPluginUpdate?>(null)
    val update: StateFlow<HermexPushPluginUpdate?> = _update.asStateFlow()

    private val _offer = MutableStateFlow<HermexPushUpdateOffer?>(offers.cardOffer(serverKey))
    val offer: StateFlow<HermexPushUpdateOffer?> = _offer.asStateFlow()

    private val _isUpdating = MutableStateFlow(false)
    val isUpdating: StateFlow<Boolean> = _isUpdating.asStateFlow()

    suspend fun checkIfDue() {
        if (!isPaired()) {
            offers.clear(serverKey)
            _offer.value = null
            return
        }
        if (!offers.isDue(serverKey)) {
            _offer.value = offers.cardOffer(serverKey)
            return
        }
        offers.markChecked(serverKey)
        checkNow()
    }

    suspend fun checkNow() {
        if (isUpdating.value) return
        val revision = offers.beginRead(serverKey)
        val standing = standing()
        if (!isPaired()) {
            offers.clear(serverKey)
            _update.value = null
            _offer.value = null
            return
        }
        offers.record(standing, serverKey, readSince = revision)
        _update.value = standing
        _offer.value = offers.cardOffer(serverKey)
    }

    fun dismiss() {
        val offer = _offer.value ?: return
        offers.dismiss(offer, serverKey)
        _offer.value = null
    }

    /**
     * Reinstalls hermex-push through the host: turn it off, install over the copy, turn it
     * back on, restart the gateway; a failed install restores the switch (#1807).
     */
    suspend fun updatePlugin(): Boolean {
        if (isUpdating.value) return false
        _isUpdating.value = true
        try {
            var turnedOff = false
            val disabled = host.setPluginEnabled(false)
            if (disabled !in 200..299) return false
            turnedOff = true
            val installed = host.installPlugin()
            if (installed !in 200..299) {
                if (turnedOff) host.setPluginEnabled(true)
                return false
            }
            val enabled = host.setPluginEnabled(true)
            if (enabled !in 200..299) return false
            val restarted = host.restartGateway()
            if (restarted !in 200..299) return false
            _update.value = HermexPushPluginUpdate.SetupNeedsRestart
            checkNow()
            return true
        } finally {
            _isUpdating.value = false
        }
    }

    private suspend fun standing(): HermexPushPluginUpdate {
        val loaded = runCatching { host.loadedPluginVersion() }.getOrNull()
        if (loaded != null && loaded >= minimumVersion) {
            val installed = runCatching { host.installedPluginVersion() }.getOrNull()
            if (installed != null && installed > loaded) return HermexPushPluginUpdate.RestartNeeded(loaded)
            if (isPaired()) {
                val released = latestRelease?.latest()
                if (released != null && released > loaded) {
                    return HermexPushPluginUpdate.Newer(loaded, released.text)
                }
            }
            return HermexPushPluginUpdate.UpToDate(loaded)
        }
        val installed = runCatching { host.installedPluginVersion() }.getOrNull()
        if (installed != null && installed >= minimumVersion) {
            return HermexPushPluginUpdate.RestartNeeded(loaded)
        }
        return HermexPushPluginUpdate.Available(loaded)
    }

    companion object {
        fun latestRelease(
            download: suspend (String) -> String? = ::downloadPublicText,
            nowMillis: () -> Long = System::currentTimeMillis,
        ): HermexLatestRelease<PushPluginVersion> = HermexLatestRelease(
            url = HermexPushPlugin.RELEASE_MANIFEST_URL,
            parse = HermexPushPlugin::releasedVersion,
            download = download,
            nowMillis = nowMillis,
        )
    }
}

private fun JsonObject?.string(key: String): String? {
    val primitive = this?.get(key) as? JsonPrimitive ?: return null
    if (primitive is JsonNull || !primitive.isString) return null
    return primitive.content.trim().takeIf { it.isNotEmpty() }
}

private fun JsonObject?.flag(key: String): Boolean? {
    val primitive = this?.get(key) as? JsonPrimitive ?: return null
    if (primitive is JsonNull || primitive.isString) return null
    return primitive.booleanOrNull
}


/** SharedPreferences dismissal memory under iOS's `hermexPush.dismissedUpdate|<server>` key. */
class AndroidUpdateOfferStore(context: Context) : UpdateOfferStore {
    private val preferences = context.applicationContext
        .getSharedPreferences("hermexPush.updateOffers", Context.MODE_PRIVATE)

    override fun get(key: String): String? = preferences.getString(key, null)

    override fun put(key: String, value: String) {
        preferences.edit().putString(key, value).apply()
    }
}


/** No cookies, no server address, no pairing data; a plain 10 s release manifest read. */
private val publicReleaseClient: OkHttpClient by lazy {
    OkHttpClient.Builder()
        .cookieJar(CookieJar.NO_COOKIES)
        .cache(null)
        .callTimeout(10, TimeUnit.SECONDS)
        .build()
}

suspend fun downloadPublicText(url: String): String? {
    val request = Request.Builder().url(url).header("Accept", "text/plain").build()
    return runCatching {
        publicReleaseClient.newCall(request).execute().use { response ->
            if (response.code == 200) response.body.string() else null
        }
    }.getOrNull()
}
