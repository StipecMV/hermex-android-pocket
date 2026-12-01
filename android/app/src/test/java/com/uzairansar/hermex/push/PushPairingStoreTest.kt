package com.uzairansar.hermex.push

import com.uzairansar.hermex.data.secure.SecretStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * One encrypted document for every paired server (iOS `KeychainPushPairingStore`). The
 * install key is a bearer capability, so nothing here may leak into DataStore.
 */
class PushPairingStoreTest {
    private class MemorySecrets : SecretStore {
        val values = mutableMapOf<String, String>()
        override fun getString(key: String): String? = values[key]
        override fun putString(key: String, value: String) {
            values[key] = value
        }
        override fun remove(key: String) {
            values.remove(key)
        }
        override fun clearPrefix(prefix: String) {
            values.keys.toList().filter { it.startsWith(prefix) }.forEach(values::remove)
        }
        override fun update(transform: (Map<String, String>) -> Map<String, String>) {
            val updated = transform(values.toMap())
            values.clear()
            values.putAll(updated)
        }
    }

    private val installKey = "0123456789abcdef".repeat(4)
    private val previewKey = "a2tra2tra2tra2tra2tra2tra2tra2tra2tra2tra2s="

    private fun pairing(install: String = installKey) = PushPairing(
        relayUrl = "https://relay.example.test",
        installKey = install,
        previewKey = previewKey,
    ).withRegisteredToken("tok-1")

    @Test
    fun aSavedPairingComesBackWithEverythingBesideIt() {
        val store = PushPairingStore(MemorySecrets())
        val saved = pairing().copy(
            preferences = PushPreferences(replies = false, previews = false),
            preferencesNeedSync = true,
        )
        store.save("https://hermes.example.test", saved)
        assertEquals(saved, store.pairing("https://hermes.example.test"))
        assertEquals(1, store.all().size)
    }

    @Test
    fun removingTheLastPairingDropsTheDocumentEntirely() {
        val secrets = MemorySecrets()
        val store = PushPairingStore(secrets)
        store.save("a", pairing())
        store.remove("a")
        assertTrue(store.all().isEmpty())
        assertFalse(secrets.values.containsKey(PushPairingStore.STORAGE_KEY))
    }

    @Test
    fun removingOneServerLeavesTheOther() {
        val store = PushPairingStore(MemorySecrets())
        store.save("a", pairing())
        store.save("b", pairing(install = "b".repeat(64)))
        store.remove("a")
        assertNull(store.pairing("a"))
        assertEquals("b".repeat(64), store.pairing("b")?.installKey)
    }

    @Test
    fun anotherEntryForTheSameInstallSharesItsRegistration() {
        val store = PushPairingStore(MemorySecrets())
        store.save("lan", pairing())
        store.save("tunnel", pairing())
        store.save("elsewhere", pairing(install = "b".repeat(64)))
        assertTrue(store.sharesInstall("lan"))
        assertFalse(store.sharesInstall("elsewhere"))
        assertFalse(store.sharesInstall("unknown"))
    }

    @Test
    fun aCorruptDocumentReadsAsNoPairingInsteadOfCrashing() {
        val secrets = MemorySecrets()
        secrets.values[PushPairingStore.STORAGE_KEY] = "{not json"
        assertTrue(PushPairingStore(secrets).all().isEmpty())

        secrets.values[PushPairingStore.STORAGE_KEY] = """{"a":{"relay_url":"https://relay.example.test"}}"""
        assertTrue("an entry without keys is skipped", PushPairingStore(secrets).all().isEmpty())
    }

    @Test
    fun aPairingTheRelayCouldNotUseIsRefusedAtTheStore() {
        var rejected = false
        try {
            PushPairingStore(MemorySecrets()).save("a", pairing().copy(installKey = "A".repeat(64)))
        } catch (expected: IllegalArgumentException) {
            rejected = true
        }
        assertTrue(rejected)
    }

    @Test
    fun fieldsAddedLaterDoNotBreakAnOlderDocument() {
        val secrets = MemorySecrets()
        secrets.values[PushPairingStore.STORAGE_KEY] = """
            {"a":{"relay_url":"https://relay.example.test","install_key":"$installKey",
            "preview_key":"$previewKey","registered_token":"tok","future_field":true}}
        """.trimIndent()
        val pairing = PushPairingStore(secrets).pairing("a")
        assertEquals("tok", pairing?.registeredToken)
    }
}
