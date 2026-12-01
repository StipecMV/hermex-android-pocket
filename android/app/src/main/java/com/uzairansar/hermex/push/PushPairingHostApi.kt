package com.uzairansar.hermex.push

import com.uzairansar.hermex.core.network.HermesJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The host side F7 depends on: what the `hermex-push` plugin mounts on the user's Hermes
 * server, and how its answers are read (iOS `Features/Bots/HermexPushPairing.swift`).
 *
 * No request is made here — this is the contract, not a client. The transport slice decides
 * the OkHttp call and the sign-in it needs.
 */
object PushPairingHostApi {
    const val PLUGIN_NAME = "hermex-push"
    const val PAIRING_PATH = "api/plugins/hermex-push/pairing"
    const val CAPABILITIES_PATH = "api/plugins/hermex-push/capabilities"

    /** The plugin's own environment key: a host with no relay configured answers 409 here. */
    const val RELAY_URL_ENV = "HERMEX_PUSH_RELAY_URL"

    fun pairingUrl(baseUrl: String): String = url(baseUrl, PAIRING_PATH)

    fun capabilitiesUrl(baseUrl: String): String = url(baseUrl, CAPABILITIES_PATH)

    /**
     * Classifies `GET pairing`. A 404 body says which failure it is ([PushRouteMissing]);
     * 409 means the plugin is loaded but no relay address is set, which the host fixes
     * without a reinstall; a 200 whose keys the relay could not use is [Unusable] rather
     * than a pairing that would silently never deliver.
     */
    fun readPairing(status: Int, body: String): PushPairingRead = when {
        status in 200..299 -> decodePairing(body)
        status == 409 -> PushPairingRead.RelayUrlUnset
        status == 404 -> routeMissing(body)
            ?.let { PushPairingRead.RouteMissing(it) }
            ?: PushPairingRead.Refused(status)
        else -> PushPairingRead.Refused(status)
    }

    fun decodePairing(body: String): PushPairingRead {
        val obj = runCatching { HermesJson.parseToJsonElement(body) }.getOrNull() as? JsonObject
            ?: return PushPairingRead.Unusable
        val pairing = PushPairing.fromJson(obj) ?: return PushPairingRead.Unusable
        return PushPairingRead.Paired(pairing)
    }

    /**
     * Why a plugin route answered 404, from the body the dashboard sent. Its auth middleware
     * answers "Plugin not found" for a plugin that is off or not installed; the SPA
     * catch-all answers "No such API endpoint" for a plugin that is on but whose routes were
     * never mounted, since the dashboard mounts them only at startup — `hermes serve`'s
     * headless catch-all says the same. Null for any other body.
     */
    fun routeMissing(body: String): PushRouteMissing? {
        val obj = runCatching { HermesJson.parseToJsonElement(body) }.getOrNull() as? JsonObject
            ?: return null
        val detail = obj.text("detail")
        val error = obj.text("error")
        return when {
            detail == "Plugin not found" -> PushRouteMissing.PluginOff
            detail?.startsWith("No such API endpoint") == true -> PushRouteMissing.NotMounted
            error?.startsWith("Headless backend") == true -> PushRouteMissing.NotMounted
            else -> null
        }
    }

    /**
     * Reads `GET capabilities`: every plugin route the dashboard has mounted, each as a
     * method and the path below the plugin's mount (`"GET /pairing"`). A feature that needs
     * a POST route shows only where this list says it exists, since a POST cannot be probed
     * without running it. A 404 there means [PushHostRoutes.closed]: older plugin, unloaded
     * plugin and no plugin at all all read the same.
     */
    fun decodeCapabilities(body: String): PushHostRoutes {
        val obj = runCatching { HermesJson.parseToJsonElement(body) }.getOrNull() as? JsonObject
            ?: return PushHostRoutes.closed
        val routes = (obj["routes"] as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.takeIf { primitive -> primitive.isString }?.content }
            ?.toSet()
            .orEmpty()
        return PushHostRoutes(
            pluginVersion = obj.text("plugin_version")?.let(PushPluginVersion::parse),
            routes = routes,
        )
    }

    /** Joins a server base URL with a plugin path, keeping exactly one slash. */
    internal fun url(baseUrl: String, path: String): String =
        baseUrl.trimEnd('/') + "/" + path.trimStart('/')
}

/** What `GET pairing` produced, before anything is stored. */
sealed interface PushPairingRead {
    data class Paired(val pairing: PushPairing) : PushPairingRead

    /** 409: the plugin is loaded but names no relay; `RELAY_URL_ENV` has to be set first. */
    data object RelayUrlUnset : PushPairingRead

    /** The plugin route is off or was never mounted; only the host can change either. */
    data class RouteMissing(val reason: PushRouteMissing) : PushPairingRead

    /** A refusal that says nothing about the plugin's state (auth, 5xx, …). */
    data class Refused(val status: Int) : PushPairingRead

    /** 200, but the keys are not something the relay or the preview decryptor could use. */
    data object Unusable : PushPairingRead
}

/** The two 404s that distinguish "plugin off" from "plugin on disk, dashboard not restarted". */
enum class PushRouteMissing { PluginOff, NotMounted }

/** The mounted plugin routes, from `GET capabilities` (plugin 0.5.0+, iOS #1235). */
data class PushHostRoutes(
    val pluginVersion: PushPluginVersion?,
    val routes: Set<String>,
) {
    fun supports(route: String): Boolean = route in routes

    companion object {
        val closed = PushHostRoutes(pluginVersion = null, routes = emptySet())
    }
}

/**
 * A `hermex-push` version, compared number by number so 0.10.0 is newer than 0.9.0 and
 * 0.3 equals 0.3.0. Only dot-separated whole numbers parse; anything else is nil, which
 * callers treat as older than every known version.
 */
class PushPluginVersion private constructor(
    val text: String,
    private val numbers: List<Int>,
) : Comparable<PushPluginVersion> {
    override fun compareTo(other: PushPluginVersion): Int {
        val width = maxOf(numbers.size, other.numbers.size)
        for (index in 0 until width) {
            val mine = numbers.getOrElse(index) { 0 }
            val theirs = other.numbers.getOrElse(index) { 0 }
            if (mine != theirs) return mine.compareTo(theirs)
        }
        return 0
    }

    override fun equals(other: Any?): Boolean = other is PushPluginVersion && compareTo(other) == 0

    override fun hashCode(): Int {
        val padded = numbers.toMutableList()
        while (padded.size < 3) padded += 0
        return padded.take(3).hashCode()
    }

    override fun toString(): String = text

    companion object {
        fun parse(text: String): PushPluginVersion? {
            val parts = text.split(".")
            if (parts.isEmpty() || parts.any { it.isEmpty() || it.any { char -> !char.isDigit() } }) {
                return null
            }
            return PushPluginVersion(text, parts.map(String::toInt))
        }
    }
}
