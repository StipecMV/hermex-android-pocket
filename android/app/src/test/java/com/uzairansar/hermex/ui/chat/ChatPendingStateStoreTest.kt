package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.core.network.HermesJson
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Ports iOS `ChatDraftStoreTests` unreadable-file protection (#1880, v2.5.0). */
class ChatPendingStateStoreTest {
    private class FakeStorage(var raw: String?) : ChatPendingStateStorage {
        var writes = 0
        override fun read(): String? = raw
        override fun write(value: String?): Boolean {
            raw = value
            writes += 1
            return true
        }
    }

    @Test
    fun anUnreadableRecordIsNeverOverwrittenAndEditsReconcileOnceItLoads() {
        val storage = FakeStorage("{not valid json")
        val store = ChatPendingStateStore(storage)

        assertEquals(PersistedChatPendingState(), store.load())
        store.save(PersistedChatPendingState(draft = "typed while unavailable"))
        store.clear()
        val edited = PersistedChatPendingState(draft = "kept edit")
        store.save(edited)

        assertEquals("the corrupt bytes must stay untouched", "{not valid json", storage.raw)
        assertEquals(0, storage.writes)

        // The record becomes readable: the pending edit is reconciled beside its fields.
        val persisted = PersistedChatPendingState(draft = "old", cwd = "/work")
        storage.raw = HermesJson.encodeToString(persisted)
        val loaded = store.load()
        assertEquals("kept edit", loaded.draft)
        assertEquals("/work", loaded.cwd)
        assertEquals("reconciled state must be persisted", loaded, HermesJson.decodeFromString<PersistedChatPendingState>(storage.raw!!))
    }

    @Test
    fun aMissingRecordLoadsEmptyAndSavesNormally() {
        val storage = FakeStorage(null)
        val store = ChatPendingStateStore(storage)

        assertEquals(PersistedChatPendingState(), store.load())
        store.save(PersistedChatPendingState(draft = "hello"), durable = true)

        assertEquals("hello", HermesJson.decodeFromString<PersistedChatPendingState>(storage.raw!!).draft)
    }

    @Test
    fun aLegacyChainTipDraftIsAdoptedOnlyWhenTheRequestedDraftIsEmpty() {
        val current = FakeStorage(null)
        val legacyRaw = HermesJson.encodeToString(PersistedChatPendingState(draft = "unsent tip"))
        val legacy = FakeStorage(legacyRaw)
        val store = ChatPendingStateStore(current, legacyStorage = { legacy })

        assertEquals(PersistedChatPendingState(), store.load())
        val adopted = store.adoptLegacyDraft("tip-1")
        assertEquals("unsent tip", adopted?.draft)
        assertNull("the legacy record moves, never duplicates", legacy.raw)
        assertEquals("unsent tip", HermesJson.decodeFromString<PersistedChatPendingState>(current.raw!!).draft)

        // A root that already holds a draft keeps it.
        val existing = FakeStorage(HermesJson.encodeToString(PersistedChatPendingState(draft = "root draft")))
        val tipAgain = FakeStorage(legacyRaw)
        val busy = ChatPendingStateStore(existing, legacyStorage = { tipAgain })
        busy.load()
        assertNull(busy.adoptLegacyDraft("tip-1"))
        assertEquals("root draft", busy.load().draft)
        assertEquals(legacyRaw, tipAgain.raw)
    }
}
