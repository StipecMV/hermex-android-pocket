package com.uzairansar.hermex.data.secure

import com.uzairansar.hermex.core.model.ServerKind
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The Add Server probe's answer is persisted with the server record (#158), because the chat
 * transport is decided from it on every later launch: a dashboard gets the `/api/ws` gateway, a
 * webui the SSE stream.
 *
 * Two properties matter beyond "it round-trips": an older record (no `kind`) still decodes and
 * keeps SSE, and a later `activate` that learned nothing new does not erase the first answer.
 */
class ServerRegistryKindTest {

    @Test
    fun theKindSurvivesARestart() {
        val store = KindSecretStore()
        val account = ServerRegistry(store).activate(
            "https://example.com".toHttpUrl(),
            kind = ServerKind.Dashboard,
        )

        val restored = ServerRegistry(store)

        assertEquals(ServerKind.Dashboard, restored.kindOf(account.id))
    }

    @Test
    fun anActivateWithoutAKindKeepsTheFirstAnswer() {
        val registry = ServerRegistry(KindSecretStore())
        val account = registry.activate("https://example.com".toHttpUrl(), kind = ServerKind.Webui)

        registry.activate("https://example.com".toHttpUrl(), displayName = "Renamed")

        assertEquals(ServerKind.Webui, registry.kindOf(account.id))
    }

    @Test
    fun aRecordSavedBeforeTheKindExistedReadsAsUnclassified() {
        val store = KindSecretStore()
        val account = ServerRegistry(store).activate("https://example.com".toHttpUrl())

        assertNull(account.kind)
        // The stored document is what an older build wrote: no `kind` key at all.
        assertEquals(false, store.values.getValue("servers").contains("\"kind\""))
        assertNull(ServerRegistry(store).kindOf(account.id))
    }

    @Test
    fun anUnknownKindFromANewerHostReadsAsUnclassified() {
        val store = KindSecretStore()
        val account = ServerRegistry(store).activate(
            "https://example.com".toHttpUrl(),
            kind = ServerKind.Dashboard,
        )
        store.values["servers"] = store.values.getValue("servers").replace("Dashboard", "SomethingNew")

        val restored = ServerRegistry(store)

        assertNull(restored.loadFailure)
        assertNull(restored.kindOf(account.id))
    }
}

/** The registry's document store, in memory: the only thing [ServerRegistry] needs. */
private class KindSecretStore(
    val values: MutableMap<String, String> = mutableMapOf(),
) : SecretStore {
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
