package com.uzairansar.hermex.data.settings

import com.uzairansar.hermex.core.network.HermesApiClient
import com.uzairansar.hermex.transport.HermesMethod
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The Plugins screen's client on a Hermes host (iOS `HermesPluginsClient`,
 * `HermesPluginsClient.swift:281-388`). Management goes over `plugins.manage`, because only it can
 * name a Profile: the REST mutations act on the Profile the dashboard runs as. Every request names
 * the Profile, and nothing is cached, so a row never shows under another server or Profile.
 */
interface PluginsClient {
    /** The host's Profiles and the one to start on, its default. */
    suspend fun profiles(): HermesProfiles
    /** Every plugin on [profile], in the host's order. */
    suspend fun plugins(profile: String): List<HermesPlugin>
    suspend fun setPlugin(key: String, enabled: Boolean, profile: String): HermesPluginChange
    /** The release the host reported at sign-in; null when unknown. */
    val hostVersion: String?
    /** The host's plugin catalog. */
    suspend fun catalog(): HermesPluginCatalog
    suspend fun install(source: HermesPluginSource, profile: String, replace: Boolean, enable: Boolean): HermesPluginInstall
    /** Removes a user install; true when its memory provider went with it. */
    suspend fun remove(key: String, profile: String): Boolean
    suspend fun update(key: String, profile: String, acceptCapabilities: Boolean, acceptCaution: Boolean): HermesPluginUpdate
    suspend fun saveSettings(key: String, values: Map<String, JsonElement>, profile: String): HermesPlugin?
    /** What [profile] relies on. A route the host refuses leaves its field unknown. */
    suspend fun stakes(profile: String): HermesPluginStakes
    suspend fun restartGateway(profile: String)
    suspend fun removeKey(name: String, profile: String)
    suspend fun saveKey(name: String, value: String, profile: String)
}

class HermesPluginsClient(
    private val api: HermesApiClient,
    private val rpc: HermesHostRpc,
    override val hostVersion: String? = null,
) : PluginsClient {

    private val environment = HermesEnvironmentClient(api)

    override suspend fun profiles(): HermesProfiles = environment.profiles()

    override suspend fun plugins(profile: String): List<HermesPlugin> {
        val reply = rpc.call(
            HermesMethod.PluginsManage,
            buildJsonObject {
                put("action", "list")
                put("profile", profile)
            },
        )
        return (reply.list("plugins") ?: emptyList()).mapNotNull { (it as? JsonObject)?.let(HermesPlugin::from) }
    }

    override suspend fun setPlugin(key: String, enabled: Boolean, profile: String): HermesPluginChange {
        val reply = rpc.call(
            HermesMethod.PluginsManage,
            buildJsonObject {
                put("action", "toggle")
                put("profile", profile)
                put("key", key)
                put("enable", enabled)
            },
        )
        return HermesPluginChange.from(reply, enabling = enabled)
    }

    override suspend fun catalog(): HermesPluginCatalog = try {
        HermesPluginCatalog(api.pluginCatalog())
    } catch (error: Throwable) {
        throw settingsFailure(error)
    }

    override suspend fun install(
        source: HermesPluginSource,
        profile: String,
        replace: Boolean,
        enable: Boolean,
    ): HermesPluginInstall {
        val params = buildJsonObject {
            put("action", "install")
            put("profile", profile)
            put("enable", enable)
            when (source) {
                is HermesPluginSource.Catalog -> {
                    put("catalog_name", source.name)
                    if (source.pin.isNotEmpty()) put("ref", source.pin)
                }
                is HermesPluginSource.Repo -> put("identifier", source.identifier)
            }
            if (replace) put("force", true)
        }
        val reply = rpc.call(HermesMethod.PluginsManage, params)
        return HermesPluginInstall.from(reply)
            ?: throw SettingsRefusal("The host did not name the installed plugin.")
    }

    override suspend fun remove(key: String, profile: String): Boolean {
        val reply = rpc.call(
            HermesMethod.PluginsManage,
            buildJsonObject {
                put("action", "remove")
                put("profile", profile)
                put("name", key)
            },
        )
        return reply.flag("cleared_memory_provider") == true
    }

    override suspend fun update(
        key: String,
        profile: String,
        acceptCapabilities: Boolean,
        acceptCaution: Boolean,
    ): HermesPluginUpdate {
        val params = buildJsonObject {
            put("action", "update")
            put("profile", profile)
            put("name", key)
            if (acceptCapabilities) put("accept_capabilities", true)
            if (acceptCaution) put("force", true)
        }
        val reply = rpc.call(HermesMethod.PluginsManage, params)
        return HermesPluginUpdate.from(reply)
            ?: throw SettingsRefusal("The host did not confirm the update.")
    }

    override suspend fun saveSettings(key: String, values: Map<String, JsonElement>, profile: String): HermesPlugin? {
        val reply = rpc.call(
            HermesMethod.PluginsManage,
            buildJsonObject {
                put("action", "settings")
                put("profile", profile)
                put("key", key)
                put("values", JsonObject(values))
            },
        )
        return HermesPlugin.from(reply.fields("plugin"))
    }

    override suspend fun stakes(profile: String): HermesPluginStakes {
        val platformsReply = optionalRead { api.messagingPlatforms(profile) }
        val memoryReply = optionalRead { api.memoryStatus(profile) }
        val platforms = platformsReply?.list("platforms")?.let { rows ->
            val connected = LinkedHashMap<String, String>()
            rows.forEach { element ->
                val row = element as? JsonObject ?: return@forEach
                val id = row.text("id") ?: return@forEach
                if (row.flag("enabled") != true || row.flag("configured") != true) return@forEach
                if (!connected.containsKey(id)) connected[id] = row.text("name") ?: id
            }
            connected
        }
        return HermesPluginStakes(
            connectedPlatforms = platforms,
            memoryProvider = memoryReply?.text("active"),
        )
    }

    override suspend fun restartGateway(profile: String) {
        try {
            api.restartGateway(profile)
        } catch (error: Throwable) {
            throw settingsFailure(error)
        }
    }

    override suspend fun removeKey(name: String, profile: String) = environment.remove(name, profile)

    override suspend fun saveKey(name: String, value: String, profile: String) = environment.set(name, value, profile)

    /** A route the host refuses leaves its field unknown, as iOS `optionalRead` does. */
    private suspend fun optionalRead(read: suspend () -> JsonObject): JsonObject? = try {
        read()
    } catch (error: Throwable) {
        null
    }
}

/** A JsonPrimitive for a value's text, used where a request names a string. */
internal fun stringElement(value: String): JsonPrimitive = JsonPrimitive(value)
