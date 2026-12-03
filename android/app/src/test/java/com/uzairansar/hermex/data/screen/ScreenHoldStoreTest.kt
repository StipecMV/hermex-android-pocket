package com.uzairansar.hermex.data.screen

import com.uzairansar.hermex.data.secure.SecretStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * One encrypted entry per server, keyed by the server's address the way iOS's Keychain scope is
 * (`ScreenControl.swift:49-95`). [MemorySecrets] stands in for the Android keystore; nothing here
 * touches it.
 */
class ScreenHoldStoreTest {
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

    private val secrets = MemorySecrets()
    private val store = ScreenHoldStore(secrets)

    private fun hold(
        ids: List<String> = listOf("v-1"),
        confirmed: Boolean = true,
        lastInput: Long = 1_000L,
        source: ScreenSource = ScreenSource.BotDesktop,
    ) = ScreenHold(ids, confirmed, lastInput, source)

    @Test
    fun aSavedHoldComesBackWithEverythingBesideIt() {
        val saved = hold(ids = listOf("old", "new"), confirmed = false, lastInput = 42L, source = ScreenSource.HostDesktop)

        store.save(saved, "https://a.test", "work")

        assertEquals(saved, store.hold("https://a.test", "work"))
        assertEquals(mapOf("work" to saved), store.holds("https://a.test"))
    }

    @Test
    fun oneEntryPerServerSoTwoProfilesShareIt() {
        store.save(hold(ids = listOf("v-work")), "https://a.test", "work")
        store.save(hold(ids = listOf("v-chat")), "https://a.test", "chat")

        assertEquals(2, store.holds("https://a.test").size)
        assertEquals(1, secrets.values.size)
        assertEquals(1, secrets.values.keys.count { it == ScreenHoldStore.STORAGE_KEY_PREFIX + "https://a.test" })
    }

    @Test
    fun aHoldNeverShowsUnderAnotherServer() {
        store.save(hold(), "https://a.test", "work")

        assertTrue(store.holds("https://b.test").isEmpty())
        assertNull(store.hold("https://b.test", "work"))
    }

    @Test
    fun savingOneServerLeavesTheOtherAlone() {
        store.save(hold(ids = listOf("v-a")), "https://a.test", "work")
        store.save(hold(ids = listOf("v-b")), "https://b.test", "work")

        store.save(null, "https://a.test", "work")

        assertNull(store.hold("https://a.test", "work"))
        assertEquals(listOf("v-b"), store.hold("https://b.test", "work")?.viewerIds)
    }

    @Test
    fun removingTheLastHoldDropsTheServersEntry() {
        store.save(hold(), "https://a.test", "work")
        store.save(null, "https://a.test", "work")

        assertTrue(store.holds("https://a.test").isEmpty())
        assertFalse(secrets.values.containsKey(ScreenHoldStore.STORAGE_KEY_PREFIX + "https://a.test"))
    }

    @Test
    fun forgettingOnlyHappensForTheIdsTheHoldStillNames() {
        store.save(hold(ids = listOf("old", "new")), "https://a.test", "work")

        store.forget(listOf("old"), "https://a.test", "work")
        assertEquals(listOf("old", "new"), store.hold("https://a.test", "work")?.viewerIds)

        store.forget(listOf("old", "new"), "https://a.test", "work")
        assertNull(store.hold("https://a.test", "work"))
    }

    @Test
    fun forgettingAHoldThatIsNotThereChangesNothing() {
        store.forget(listOf("v-1"), "https://a.test", "work")

        assertNull(store.hold("https://a.test", "work"))
    }

    @Test
    fun everySaveAndRemovalBumpsTheRevisionButAMismatchedForgetDoesNot() {
        assertEquals(0, store.revision)

        store.save(hold(ids = listOf("old")), "https://a.test", "work")
        assertEquals(1, store.revision)

        store.forget(listOf("other"), "https://a.test", "work")
        assertEquals(1, store.revision)

        store.save(hold(ids = listOf("new")), "https://a.test", "work")
        assertEquals(2, store.revision)

        store.forget(listOf("new"), "https://a.test", "work")
        assertEquals(3, store.revision)

        store.removeAll("https://a.test")
        assertEquals(4, store.revision)
    }

    @Test
    fun removingEveryHoldOnAServerDropsThemAll() {
        store.save(hold(), "https://a.test", "work")
        store.save(hold(), "https://a.test", "chat")
        store.save(hold(), "https://b.test", "work")

        store.removeAll("https://a.test")

        assertTrue(store.holds("https://a.test").isEmpty())
        assertEquals(1, store.holds("https://b.test").size)
    }

    @Test
    fun aDocumentThatDoesNotDecodeReadsAsEmpty() {
        secrets.putString(ScreenHoldStore.STORAGE_KEY_PREFIX + "https://a.test", "not json")

        assertTrue(store.holds("https://a.test").isEmpty())
    }

    @Test
    fun aHoldWhoseSourceThisBuildDoesNotKnowIsDropped() {
        secrets.putString(
            ScreenHoldStore.STORAGE_KEY_PREFIX + "https://a.test",
            """{"work":{"viewer_ids":["v-1"],"is_confirmed":true,"last_input":1000,"source":"watchDesktop"}}""",
        )

        assertTrue(store.holds("https://a.test").isEmpty())
    }

    @Test
    fun bothWireNamesRoundTrip() {
        store.save(hold(source = ScreenSource.BotDesktop), "https://a.test", "bot")
        store.save(hold(source = ScreenSource.HostDesktop), "https://a.test", "host")

        assertEquals(ScreenSource.BotDesktop, store.hold("https://a.test", "bot")?.source)
        assertEquals(ScreenSource.HostDesktop, store.hold("https://a.test", "host")?.source)
    }
}
