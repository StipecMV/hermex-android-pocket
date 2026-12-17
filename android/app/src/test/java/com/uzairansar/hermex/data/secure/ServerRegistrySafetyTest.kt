package com.uzairansar.hermex.data.secure

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class ServerRegistrySafetyTest {
    @Test
    fun corruptRegistryIsReadOnlyUntilTheUserResetsSecureStorage() {
        val store = MutableSecretStore(mutableMapOf("servers" to "not-json"))
        val registry = ServerRegistry(store)

        assertNotNull(registry.loadFailure)
        assertEquals(emptyList<ServerAccount>(), registry.snapshot.value.servers)
        assertThrows(IllegalStateException::class.java) {
            registry.activate("https://example.com".toHttpUrl())
        }
        assertEquals("not-json", store.values["servers"])
    }

    @Test
    fun corruptCustomHeadersMakeTheRegistryRecoverableInsteadOfSilentlyDroppingThem() {
        val store = MutableSecretStore()
        val account = ServerRegistry(store).activate("https://example.com".toHttpUrl())
        store.values["custom_headers::${account.id}"] = "not-json"

        val restored = ServerRegistry(store)

        assertNotNull(restored.loadFailure)
        assertThrows(IllegalStateException::class.java) {
            restored.setActive(account.id)
        }
    }

    @Test
    fun failedPersistenceDoesNotPublishAnUnstoredRegistryMutation() {
        val store = FailingSecretStore()
        val registry = ServerRegistry(store)
        store.failWrites = true

        assertThrows(IllegalStateException::class.java) {
            registry.activate("https://example.com".toHttpUrl())
        }

        assertEquals(emptyList<ServerAccount>(), registry.snapshot.value.servers)
        assertEquals(null, store.values["servers"])
    }

    @Test
    fun legacyGlobalHeadersStillApplyWhenThePerServerMigrationFails() {
        val store = MutableSecretStore()
        val id = ServerRegistry(store).activate("https://example.com".toHttpUrl()).id
        val encoded = """[{"name":"Authorization","value":"Bearer saved"}]"""
        store.values.remove("custom_headers::$id")
        store.values["custom_headers"] = encoded
        store.failWhen = { key -> key == "custom_headers::$id" }

        val restored = ServerRegistry(store)

        assertNull(restored.loadFailure)
        assertEquals(listOf("Authorization"), restored.customHeaders(id).map { it.name })
        assertEquals("Bearer saved", restored.customHeaders(id).single().value)
        assertEquals(encoded, store.values["custom_headers"])
    }

    @Test
    fun successfulMigrationMovesLegacyGlobalHeadersToTheActiveServer() {
        val store = MutableSecretStore()
        val id = ServerRegistry(store).activate("https://example.com".toHttpUrl()).id
        val encoded = """[{"name":"Authorization","value":"Bearer saved"}]"""
        store.values.remove("custom_headers::$id")
        store.values["custom_headers"] = encoded

        val restored = ServerRegistry(store)

        assertEquals("Bearer saved", restored.customHeaders(id).single().value)
        assertEquals(encoded, store.values["custom_headers::$id"])
        assertNull(store.values["custom_headers"])
    }

    @Test
    fun aHeaderWriteRetiresLegacyHeadersAFailedMigrationLeft() {
        val store = MutableSecretStore()
        val id = ServerRegistry(store).activate("https://example.com".toHttpUrl()).id
        val encoded = """[{"name":"Authorization","value":"Bearer saved"}]"""
        store.values.remove("custom_headers::$id")
        store.values["custom_headers"] = encoded
        store.failWhen = { key -> key == "custom_headers::$id" }
        val restored = ServerRegistry(store)

        assertThrows(IllegalStateException::class.java) {
            restored.saveCustomHeaders(id, emptyList())
        }

        assertNull(store.values["custom_headers"])
    }
}

private class MutableSecretStore(
    val values: MutableMap<String, String> = mutableMapOf(),
) : SecretStore {
    var failWhen: (String) -> Boolean = { false }

    override fun getString(key: String): String? = values[key]

    override fun putString(key: String, value: String) {
        check(!failWhen(key)) { "storage unavailable" }
        values[key] = value
    }

    override fun remove(key: String) {
        values.remove(key)
    }

    override fun clearPrefix(prefix: String) {
        values.keys.filter { it.startsWith(prefix) }.forEach(values::remove)
    }
    override fun update(transform: (Map<String, String>) -> Map<String, String>) {
        val updated = transform(values.toMap())
        values.clear()
        values.putAll(updated)
    }
}

private class FailingSecretStore : SecretStore {
    val values = mutableMapOf<String, String>()
    var failWrites = false

    override fun getString(key: String): String? = values[key]
    override fun putString(key: String, value: String) {
        check(!failWrites) { "storage unavailable" }
        values[key] = value
    }
    override fun remove(key: String) { values.remove(key) }
    override fun clearPrefix(prefix: String) { values.keys.filter { it.startsWith(prefix) }.forEach(values::remove) }
    override fun update(transform: (Map<String, String>) -> Map<String, String>) {
        check(!failWrites) { "storage unavailable" }
        val updated = transform(values.toMap())
        values.clear()
        values.putAll(updated)
    }
}
