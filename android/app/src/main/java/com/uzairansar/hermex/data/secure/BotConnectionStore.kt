package com.uzairansar.hermex.data.secure

import com.uzairansar.hermex.core.network.HermesJson
import com.uzairansar.hermex.data.connection.BotConnection
import com.uzairansar.hermex.data.connection.BotConnectionAddress
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import okhttp3.HttpUrl

/**
 * One credential record per configured server (iOS `BotConnectionStore`, `BotConnection.swift`):
 * the Android equivalent of its per-server keychain entry, stored in the app's encrypted
 * [SecretStore] under the parsed server address. Never keyed or matched by `install_id`.
 */
class BotConnectionStore(
    private val secretStore: SecretStore,
) {
    fun load(server: HttpUrl): BotConnection? = load(BotConnectionAddress.absoluteString(server))

    fun load(server: String): BotConnection? {
        val encoded = secretStore.getString(keyFor(server)) ?: return null
        return HermesJson.decodeFromString<BotConnection>(encoded)
    }

    fun save(connection: BotConnection, server: HttpUrl) {
        save(connection, BotConnectionAddress.absoluteString(server))
    }

    fun save(connection: BotConnection, server: String) {
        secretStore.putString(keyFor(server), HermesJson.encodeToString(connection))
    }

    /**
     * Writes the refresh token the host just rotated into, only while `server`'s record is still
     * connection [connectionId] holding [sent], the token that connection last saw saved (iOS
     * `BotConnectionStore.saveRotatedRefreshToken`).
     */
    fun saveRotatedRefreshToken(
        rotated: String,
        sent: String,
        connectionId: String,
        server: String,
    ) {
        val saved = load(server) ?: return
        if (saved.id != connectionId || saved.oauth?.refreshToken != sent) return
        val updated = saved.copy(oauth = saved.oauth?.copy(refreshToken = rotated))
        secretStore.putString(keyFor(server), HermesJson.encodeToString(updated))
    }

    fun remove(server: HttpUrl) = remove(BotConnectionAddress.absoluteString(server))

    fun remove(server: String) {
        secretStore.remove(keyFor(server))
    }

    private fun keyFor(server: String): String {
        val canonical = runCatching {
            BotConnectionAddress.absoluteString(BotConnection.address(server))
        }.getOrElse { server.trim() }
        return "$KEY_PREFIX$canonical"
    }

    companion object {
        const val KEY_PREFIX = "bot_connection::"
    }
}
