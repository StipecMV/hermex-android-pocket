package com.uzairansar.hermex.data.secure

import com.uzairansar.hermex.core.network.CustomHeader
import com.uzairansar.hermex.data.connection.BotConnection
import com.uzairansar.hermex.data.connection.HermesOAuth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class BotConnectionStoreTest {
    private val server = "https://webui.example:8787/"

    private fun connection(password: String = "saved") = BotConnection(
        id = "connection-1",
        name = "Home",
        address = "https://hermes.example:9119",
        username = "me",
        password = password,
        hermesVersion = "0.23.5",
        installID = "install-1",
        headers = listOf(CustomHeader("CF-Access-Client-Id", "id.access")),
    )

    @Test
    fun savesLoadsAndRemovesEachServerSeparately() {
        val secretStore = InMemorySecretStore()
        val store = BotConnectionStore(secretStore)
        val first = connection()
        val second = connection(password = "other").copy(
            id = "connection-2",
            address = "https://other.example",
        )

        assertNull(store.load(server))
        store.save(first, server)
        store.save(second, "https://second.example/")

        // Decode round trip keeps every credential field and header.
        val loaded = store.load("https://webui.example:8787")
        assertNotNull(loaded)
        assertEquals(first, loaded)
        assertEquals(second, store.load("https://second.example/"))
        assertEquals(2, secretStore.snapshot().keys.count { it.startsWith(BotConnectionStore.KEY_PREFIX) })

        store.remove(server)
        assertNull(store.load(server))
        assertEquals(second, store.load("https://second.example/"))
    }

    @Test
    fun keysByParsedServerAddressNotRawText() {
        val secretStore = InMemorySecretStore()
        val store = BotConnectionStore(secretStore)
        store.save(connection(), "HTTPS://WEBUI.example:8787/sessions?x=1")

        assertEquals(connection(), store.load("https://webui.example:8787/"))
        assertEquals(connection(), store.load("webui.example:8787"))
        assertNull(store.load("https://other.example:8787/"))
    }

    @Test
    fun rotatedRefreshTokenOnlyReplacesTheMatchingRecordAndToken() {
        val store = BotConnectionStore(InMemorySecretStore())
        val oauth = HermesOAuth(provider = "nous", userID = "user-1", refreshToken = "old-token")
        store.save(connection().copy(oauth = oauth), server)

        store.saveRotatedRefreshToken("stale-token", sent = "wrong-token", connectionId = "connection-1", server = server)
        assertEquals("old-token", store.load(server)?.oauth?.refreshToken)

        store.saveRotatedRefreshToken("new-token", sent = "old-token", connectionId = "connection-1", server = server)
        assertEquals("new-token", store.load(server)?.oauth?.refreshToken)

        store.saveRotatedRefreshToken("another", sent = "new-token", connectionId = "wrong-id", server = server)
        assertEquals("new-token", store.load(server)?.oauth?.refreshToken)
    }

    @Test
    fun malformedRecordFailsToDecode() {
        val secretStore = InMemorySecretStore()
        val store = BotConnectionStore(secretStore)
        store.save(connection(), server)
        val key = secretStore.snapshot().keys.single()
        secretStore.putString(key, "{not json")

        assertNull(runCatching { store.load(server) }.getOrNull())
    }
}

private class InMemorySecretStore : SecretStore {
    private val values = mutableMapOf<String, String>()

    fun snapshot(): Map<String, String> = values.toMap()

    override fun getString(key: String): String? = values[key]

    override fun putString(key: String, value: String) {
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
