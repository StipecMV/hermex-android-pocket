package com.uzairansar.hermex.push

import com.uzairansar.hermex.core.network.HermesJson
import com.uzairansar.hermex.data.secure.SecretStore
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Every pairings this install holds, one per configured server (iOS
 * `KeychainPushPairingStore`). The install key is a bearer capability, so the whole
 * document lives in [SecretStore] — encrypted with the Android keystore — and never in
 * DataStore or a database.
 *
 * One document rather than one entry per server: `sharesInstall` has to see the other
 * servers of the same host, and [SecretStore] has no way to enumerate keys. Reading and
 * writing the whole map also keeps a save from racing an unrelated removal.
 */
class PushPairingStore(private val secrets: SecretStore) {
    fun all(): Map<String, PushPairing> {
        val stored = secrets.getString(STORAGE_KEY) ?: return emptyMap()
        val obj = runCatching { HermesJson.parseToJsonElement(stored) }.getOrNull() as? JsonObject
            ?: return emptyMap()
        return obj.mapNotNull { (server, element) ->
            (element as? JsonObject)
                ?.let(PushPairing::fromJson)
                ?.let { pairing -> server to pairing }
        }.toMap()
    }

    fun pairing(serverKey: String): PushPairing? = all()[serverKey]

    fun save(serverKey: String, pairing: PushPairing) {
        require(pairing.isUsable) { "Refusing to store a pairing the relay could not use." }
        val updated = all() + (serverKey to pairing)
        val json = buildJsonObject {
            updated.forEach { (server, stored) -> put(server, stored.toJson()) }
        }
        secrets.putString(STORAGE_KEY, json.toString())
    }

    fun remove(serverKey: String) {
        val updated = all() - serverKey
        if (updated.isEmpty()) {
            secrets.remove(STORAGE_KEY)
            return
        }
        val json = buildJsonObject {
            updated.forEach { (server, stored) -> put(server, stored.toJson()) }
        }
        secrets.putString(STORAGE_KEY, json.toString())
    }

    /**
     * Whether another configured server reaches the same install, e.g. a LAN and a tunnel
     * address for one host. Its pairing must survive turning this entry off (iOS #1178).
     */
    fun sharesInstall(serverKey: String): Boolean {
        val pairing = pairing(serverKey) ?: return false
        return all().any { (other, stored) ->
            other != serverKey && stored.sharesInstallWith(pairing)
        }
    }

    companion object {
        const val STORAGE_KEY = "push.pairings"
    }
}
