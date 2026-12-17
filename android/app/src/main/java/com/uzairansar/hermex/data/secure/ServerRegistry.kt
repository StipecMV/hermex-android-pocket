package com.uzairansar.hermex.data.secure

import com.uzairansar.hermex.core.model.DashboardOAuth
import com.uzairansar.hermex.core.model.ServerKind
import com.uzairansar.hermex.core.network.CustomHeader
import com.uzairansar.hermex.core.network.HermesJson
import com.uzairansar.hermex.core.network.sanitized
import com.uzairansar.hermex.data.connection.serverLabel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl

/**
 * Which door a Hermes server's sign-in came through (#1725, iOS `HermesGatewayKind`): the
 * dashboard, or a gateway's own Webapp. Recorded for the usage report only; routing reads the
 * live connection.
 */
@Serializable
enum class HermesGatewayKind {
    @kotlinx.serialization.SerialName("dashboard")
    Dashboard,

    @kotlinx.serialization.SerialName("webapp")
    Webapp,
}

@Serializable
data class ServerAccount(
    val id: String,
    val urlString: String,
    val displayName: String,
    val initials: String,
    val headerLogoColorHex: String = "#FFD700",
    val customHeadersRef: String? = id,
    /**
     * What answered at this address when it was added — a Hermes dashboard or the hermes-webui
     * (iOS `ServerKind`). It decides the chat's transport: a dashboard gets the `/api/ws`
     * gateway, a webui the SSE stream (#158). Null for records saved before the kind existed and
     * for a host nobody classified, which both keep the SSE path.
     */
    val kind: ServerKind? = null,
    /**
     * The host release reported at the last successful connection probe. Null for records
     * saved before the pin existed or when the host omits `version`, so old records decode
     * unchanged and only a known, different release raises the untested note.
     */
    val serverVersion: String? = null,
    /**
     * What a Hermes server's last sign-in reached, written when the dashboard or its Webapp
     * signs in (#1725). Null for webui servers and for a Hermes server not signed in since
     * this was added.
     */
    val hermesGateway: HermesGatewayKind? = null,
    /**
     * The browser sign-in account of a dashboard signed in through its PKCE page (iOS
     * `BotConnection.oauth`, #708): provider, user id and the refresh token the host rotates.
     * Its access token is held in memory only. Null for password and open dashboards.
     */
    val oauth: DashboardOAuth? = null,
    /** True for a dashboard with no sign-in (`auth_required: false`, #1314) whose page token signs it in. */
    val openDashboard: Boolean = false,
    /**
     * True when the public `/api/status` carries a `session_relay` object (iOS
     * `HermesConnection.relaysSessions`, #1907): a 1.0.0 `hermes serve` / `hermes dashboard`
     * relays `/api/ws` to the gateway, so each Profile's chats get their own socket via the
     * plain ws-ticket and `/api/ws?profile=`. False for an older or `legacy` host.
     */
    val relaysSessions: Boolean = false,
    val createdAtEpochMillis: Long = System.currentTimeMillis(),
    val updatedAtEpochMillis: Long = createdAtEpochMillis,
)

@Serializable
data class ServerRegistrySnapshot(
    val servers: List<ServerAccount> = emptyList(),
    val activeServerId: String? = null,
)

class ServerRegistry(
    val secretStore: SecretStore,
) {
    private val loadResult = load()
    val loadFailure: Throwable? = loadResult.exceptionOrNull()
    private val _snapshot = MutableStateFlow(loadResult.getOrDefault(ServerRegistrySnapshot()))
    val snapshot: StateFlow<ServerRegistrySnapshot> = _snapshot
    /** Legacy global headers still applied for this launch while their per-server copy failed (#1791). */
    private val legacyHeadersFallback = mutableMapOf<String, List<CustomHeader>>()

    init {
        hydrateLegacyCustomHeaders()
    }

    fun activeServer(): ServerAccount? = _snapshot.value.servers.firstOrNull { it.id == _snapshot.value.activeServerId }

    /** The kind recorded for [serverId] ([normalizedId]) — null for a host nobody classified. */
    fun kindOf(serverId: String): ServerKind? =
        _snapshot.value.servers.firstOrNull { it.id == serverId }?.kind

    @Synchronized
    fun activate(
        url: HttpUrl,
        displayName: String? = null,
        initials: String? = null,
        headerLogoColorHex: String? = null,
        customHeaders: List<CustomHeader>? = null,
        loggedOut: Boolean? = null,
        serverVersion: String? = null,
        /** What the probe found; a later activate without one keeps the first answer (#158). */
        kind: ServerKind? = null,
        /** A browser sign-in's account (#708); keeps the stored one when nil. */
        oauth: DashboardOAuth? = null,
        /** An open dashboard (`auth_required: false`, #1314); never cleared by a later activate. */
        openDashboard: Boolean = false,
        /** The host relays its sessions (`session_relay` on `/api/status`, #1907); null keeps the stored value. */
        relaysSessions: Boolean? = null,
        /** What the sign-in reached, dashboard or Webapp (#1725); null keeps the stored value. */
        hermesGateway: HermesGatewayKind? = null,
    ): ServerAccount {
        ensureWritable()
        val id = normalizedId(url)
        val current = _snapshot.value
        val existing = current.servers.firstOrNull { it.id == id }
        val reportedVersion = serverVersion?.trim()?.takeIf { it.isNotEmpty() }
        val result: ServerAccount
        val updatedSnapshot = if (existing != null) {
            val updated = existing.copy(
                displayName = displayName?.trim()?.takeIf { it.isNotBlank() } ?: existing.displayName,
                initials = initials?.trim()?.takeIf { it.isNotBlank() } ?: existing.initials,
                headerLogoColorHex = headerLogoColorHex?.trim()?.takeIf { it.isNotBlank() }
                    ?: existing.headerLogoColorHex,
                serverVersion = reportedVersion ?: existing.serverVersion,
                hermesGateway = hermesGateway ?: existing.hermesGateway,
                kind = kind ?: existing.kind,
                oauth = oauth ?: existing.oauth,
                openDashboard = openDashboard || existing.openDashboard,
                relaysSessions = relaysSessions ?: existing.relaysSessions,
                updatedAtEpochMillis = System.currentTimeMillis(),
            )
            result = updated
            current.copy(
                servers = current.servers.map { account -> if (account.id == id) updated else account },
                activeServerId = id,
            )
        } else {
            val account = ServerAccount(
                id = id,
                urlString = id,
                displayName = displayName?.trim()?.takeIf { it.isNotBlank() } ?: url.serverLabel(),
                initials = initials?.trim()?.takeIf { it.isNotBlank() } ?: url.host.take(2).uppercase(),
                headerLogoColorHex = headerLogoColorHex?.trim()?.takeIf { it.isNotBlank() } ?: "#FFD700",
                serverVersion = reportedVersion,
                hermesGateway = hermesGateway,
                kind = kind,
                oauth = oauth,
                openDashboard = openDashboard,
                relaysSessions = relaysSessions == true,
            )
            result = account
            current.copy(servers = current.servers + account, activeServerId = id)
        }
        persist(updatedSnapshot, customHeaders?.let { id to it.sanitized() }, loggedOut?.let { id to it })
        _snapshot.value = updatedSnapshot
        return result
    }

    @Synchronized
    fun setActive(id: String) {
        ensureWritable()
        val current = _snapshot.value
        val updated = if (current.servers.any { it.id == id }) current.copy(activeServerId = id) else current
        if (updated == current) return
        persist(updated)
        _snapshot.value = updated
    }

    @Synchronized
    fun update(account: ServerAccount): ServerAccount? {
        ensureWritable()
        val current = _snapshot.value
        if (current.servers.none { it.id == account.id }) return null
        val updatedAccount = account.copy(updatedAtEpochMillis = System.currentTimeMillis())
        val updatedSnapshot = current.copy(
            servers = current.servers.map { existing ->
                if (existing.id == account.id) updatedAccount else existing
            },
        )
        persist(updatedSnapshot)
        _snapshot.value = updatedSnapshot
        return updatedAccount
    }

    @Synchronized
    fun remove(
        id: String,
        additionalSecretMutation: (Map<String, String>) -> Map<String, String> = { it },
    ) {
        ensureWritable()
        val current = _snapshot.value
        val remaining = current.servers.filterNot { it.id == id }
        if (remaining.size == current.servers.size) return
        val updated = current.copy(
            servers = remaining,
            activeServerId = if (current.activeServerId == id) remaining.firstOrNull()?.id else current.activeServerId,
        )
        secretStore.update { current ->
            additionalSecretMutation(current)
                .minus(customHeadersKey(id))
                .minus(loggedOutKey(id))
                .plus(KEY to HermesJson.encodeToString(updated))
        }
        _snapshot.value = updated
    }

    fun isLoggedOut(serverId: String): Boolean =
        secretStore.getString(loggedOutKey(serverId)) == LOGGED_OUT_VALUE

    @Synchronized
    fun setLoggedOut(
        serverId: String,
        loggedOut: Boolean,
        additionalSecretMutation: (Map<String, String>) -> Map<String, String> = { it },
    ) {
        ensureWritable()
        secretStore.update { current ->
            val updated = additionalSecretMutation(current)
            if (loggedOut) {
                updated + (loggedOutKey(serverId) to LOGGED_OUT_VALUE)
            } else {
                updated - loggedOutKey(serverId)
            }
        }
    }

    fun customHeaders(serverId: String): List<CustomHeader> {
        val encoded = secretStore.getString(customHeadersKey(serverId))
            ?: legacyHeadersFallback[serverId]?.let { HermesJson.encodeToString(it) }
        return encoded
            ?.let { value -> HermesJson.decodeFromString<List<CustomHeader>>(value) }
            .orEmpty()
    }

    fun saveCustomHeaders(serverId: String, headers: List<CustomHeader>) {
        ensureWritable()
        try {
            secretStore.putString(customHeadersKey(serverId), HermesJson.encodeToString(headers.sanitized()))
        } finally {
            legacyHeadersFallback.remove(serverId)
            runCatching { secretStore.remove(LEGACY_CUSTOM_HEADERS_KEY) }
        }
    }

    /**
     * The pre-split global custom headers (iOS `AuthManager.hydrateCustomHeaders(for:)`, #1791):
     * on first launch after the per-server split the legacy blob is copied to the active server's
     * key and the global copy is deleted only after that write lands. If the write fails the
     * headers still apply for this launch and the migration retries next launch.
     */
    private fun hydrateLegacyCustomHeaders() {
        val activeId = _snapshot.value.activeServerId ?: return
        if (secretStore.getString(customHeadersKey(activeId)) != null) return
        val legacyEncoded = secretStore.getString(LEGACY_CUSTOM_HEADERS_KEY) ?: return
        val headers = runCatching { HermesJson.decodeFromString<List<CustomHeader>>(legacyEncoded) }.getOrNull() ?: return
        legacyHeadersFallback[activeId] = headers
        val saved = runCatching { secretStore.putString(customHeadersKey(activeId), legacyEncoded) }.isSuccess
        if (saved) runCatching { secretStore.remove(LEGACY_CUSTOM_HEADERS_KEY) }
    }

    private fun load(): Result<ServerRegistrySnapshot> = runCatching {
        val encoded = secretStore.getString(KEY) ?: return@runCatching ServerRegistrySnapshot()
        HermesJson.decodeFromString<ServerRegistrySnapshot>(encoded).also { snapshot ->
            snapshot.servers.forEach { server ->
                secretStore.getString(customHeadersKey(server.id))?.let { headers ->
                    HermesJson.decodeFromString<List<CustomHeader>>(headers)
                }
            }
        }
    }

    private fun ensureWritable() {
        check(loadFailure == null) {
            "The saved server registry is damaged. Reset secure data from the recovery screen."
        }
    }

    private fun persist(
        snapshot: ServerRegistrySnapshot,
        customHeaders: Pair<String, List<CustomHeader>>? = null,
        loggedOut: Pair<String, Boolean>? = null,
    ) {
        secretStore.update { current ->
            var updated = current + (KEY to HermesJson.encodeToString(snapshot))
            customHeaders?.let { (serverId, headers) ->
                updated = updated + (customHeadersKey(serverId) to HermesJson.encodeToString(headers))
                updated = updated - LEGACY_CUSTOM_HEADERS_KEY
            }
            loggedOut?.let { (serverId, isLoggedOut) ->
                updated = if (isLoggedOut) {
                    updated + (loggedOutKey(serverId) to LOGGED_OUT_VALUE)
                } else {
                    updated - loggedOutKey(serverId)
                }
            }
            updated
        }
        customHeaders?.let { (serverId) -> legacyHeadersFallback.remove(serverId) }
    }

    private fun customHeadersKey(serverId: String) = "custom_headers::$serverId"
    private fun loggedOutKey(serverId: String) = "logged_out::$serverId"

    companion object {
        private const val KEY = "servers"
        private const val LEGACY_CUSTOM_HEADERS_KEY = "custom_headers"
        private const val LOGGED_OUT_VALUE = "true"

        fun normalizedId(url: HttpUrl): String {
            val path = url.encodedPath.trimEnd('/').ifEmpty { "/" }
            val builder = url.newBuilder()
                .encodedPath(path)
                .encodedQuery(null)
                .fragment(null)
            return builder.build().toString()
        }
    }
}
