package com.uzairansar.hermex.move

import com.uzairansar.hermex.move.MoveToHermesReconcile.Plan
import com.uzairansar.hermex.move.MoveToHermesReconcile.Target
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The draft step of a Move (#1216): iOS `MoveToHermesReconcile.moveDrafts`. The decision — which
 * drafts travel, which stay, and what the user is told — is ported as-is; the store it writes
 * through is the seam Android still has to grow.
 */
class MoveToHermesDraftsTest {

    @Test
    fun `a chat with no draft has nothing to move, even unverified`() = runTest {
        val store = FakeStore(held = emptySet())
        val plan = plan(draftSession = null)

        val outcomes = MoveToHermesDrafts.move(listOf(plan), ROUTE, store, FakeReads())

        assertEquals(MoveDraftOutcome.Moved(MoveDraftTransfer.NOTHING_TO_MOVE), outcomes[CHAT])
        // The source is asked first: a chat with nothing to carry is reported as such before its
        // Hermes key is considered, exactly as iOS orders the two checks.
        assertEquals(listOf(sourceKey()), store.hasAsked)
        assertEquals(emptyList<Pair<MoveDraftKey, MoveDraftKey>>(), store.transferred)
    }

    @Test
    fun `a draft whose Hermes key the plan did not verify stays on the webui`() = runTest {
        val store = FakeStore(held = setOf(sourceKey()))

        val outcomes = MoveToHermesDrafts.move(listOf(plan(draftSession = null)), ROUTE, store, FakeReads())

        assertEquals(MoveDraftOutcome.Unverified, outcomes[CHAT])
        assertEquals(emptyList<MoveDraftKey>(), store.transferred)
    }

    @Test
    fun `a hidden row keeps its draft on the webui`() = runTest {
        val reads = FakeReads().apply {
            snapshots["default" to CHAT] = MoveSessionSnapshot(hidden = true)
        }

        val outcomes = MoveToHermesDrafts.move(listOf(plan()), ROUTE, FakeStore(setOf(sourceKey())), reads)

        assertEquals(MoveDraftOutcome.Unverified, outcomes[CHAT])
    }

    @Test
    fun `a row that now has a parent keeps its draft on the webui`() = runTest {
        val reads = FakeReads().apply {
            snapshots["default" to CHAT] = MoveSessionSnapshot(parent = "root")
        }

        val outcomes = MoveToHermesDrafts.move(listOf(plan()), ROUTE, FakeStore(setOf(sourceKey())), reads)

        assertEquals(MoveDraftOutcome.Unverified, outcomes[CHAT])
    }

    @Test
    fun `a session Hermes no longer has reports missing`() = runTest {
        val outcomes = MoveToHermesDrafts.move(listOf(plan()), ROUTE, FakeStore(setOf(sourceKey())), FakeReads())

        assertEquals(MoveDraftOutcome.Missing, outcomes[CHAT])
    }

    @Test
    fun `a row that cannot be read reports failed, which a later run may retry`() = runTest {
        val reads = FakeReads().apply { unreadable += "default" to CHAT }

        val outcomes = MoveToHermesDrafts.move(listOf(plan()), ROUTE, FakeStore(setOf(sourceKey())), reads)

        assertEquals(MoveDraftOutcome.Failed, outcomes[CHAT])
    }

    @Test
    fun `a verified visible row is transferred to the Hermes connection's key`() = runTest {
        val store = FakeStore(setOf(sourceKey()))
        val reads = FakeReads().apply { snapshots["default" to CHAT] = MoveSessionSnapshot() }

        val outcomes = MoveToHermesDrafts.move(listOf(plan()), ROUTE, store, reads)

        assertEquals(MoveDraftOutcome.Moved(MoveDraftTransfer.MOVED), outcomes[CHAT])
        val (from, to) = store.transferred.single()
        assertEquals(MoveDraftKey(server = "https://webui.example", sessionId = CHAT), from)
        assertEquals(
            MoveDraftKey(server = "https://hermes.example", sessionId = CHAT, connectionId = "conn-1", profile = "default"),
            to,
        )
    }

    @Test
    fun `a destination that already held the draft is reported as such`() = runTest {
        val store = FakeStore(setOf(sourceKey())).apply { answer = MoveDraftTransfer.ALREADY_MOVED }
        val reads = FakeReads().apply { snapshots["default" to CHAT] = MoveSessionSnapshot() }

        val outcomes = MoveToHermesDrafts.move(listOf(plan()), ROUTE, store, reads)

        assertEquals(MoveDraftOutcome.Moved(MoveDraftTransfer.ALREADY_MOVED), outcomes[CHAT])
    }

    @Test
    fun `a server being removed is asked first, and its draft stays`() = runTest {
        val store = FakeStore(setOf(sourceKey()))
        val reads = FakeReads().apply { snapshots["default" to CHAT] = MoveSessionSnapshot() }

        val outcomes = MoveToHermesDrafts.move(listOf(plan()), ROUTE, store, reads, canTransfer = { false })

        assertEquals(MoveDraftOutcome.Failed, outcomes[CHAT])
        assertEquals(emptyList<Pair<MoveDraftKey, MoveDraftKey>>(), store.transferred)
    }

    @Test
    fun `a store failure keeps both drafts and reports failed`() = runTest {
        val store = FakeStore(setOf(sourceKey())).apply { failure = IllegalStateException("disk busy") }
        val reads = FakeReads().apply { snapshots["default" to CHAT] = MoveSessionSnapshot() }

        val outcomes = MoveToHermesDrafts.move(listOf(plan()), ROUTE, store, reads)

        assertEquals(MoveDraftOutcome.Failed, outcomes[CHAT])
    }

    @Test
    fun `every chat gets its own outcome, in the plans' order`() = runTest {
        val store = FakeStore(setOf(sourceKey("chat-1")))
        val reads = FakeReads().apply { snapshots["default" to "chat-1"] = MoveSessionSnapshot() }
        val plans = listOf(plan(chatId = "chat-1", draftSession = "chat-1"), plan(chatId = "chat-2"))

        val outcomes = MoveToHermesDrafts.move(plans, ROUTE, store, reads)

        assertEquals(listOf("chat-1", "chat-2"), outcomes.keys.toList())
        assertEquals(MoveDraftOutcome.Moved(MoveDraftTransfer.MOVED), outcomes["chat-1"])
        assertEquals(MoveDraftOutcome.Moved(MoveDraftTransfer.NOTHING_TO_MOVE), outcomes["chat-2"])
        assertTrue(store.transferred.single().first.sessionId == "chat-1")
    }

    private fun sourceKey(chatId: String = CHAT) = MoveDraftKey("https://webui.example", chatId)

    private fun plan(chatId: String = CHAT, draftSession: String? = CHAT): Plan = Plan(
        target = Target(
            chat = MoveToHermesSourceChat(id = chatId, profile = "default", title = chatId),
            profile = "default",
            copied = true,
        ),
        draftSession = draftSession,
        operations = emptyList(),
    )

    private class FakeStore(held: Set<MoveDraftKey>) : MoveDraftStore {
        private val present = held.toMutableSet()
        val hasAsked = mutableListOf<MoveDraftKey>()
        val transferred = mutableListOf<Pair<MoveDraftKey, MoveDraftKey>>()
        var answer = MoveDraftTransfer.MOVED
        var failure: Exception? = null

        override suspend fun hasDraft(key: MoveDraftKey): Boolean {
            hasAsked += key
            return key in present
        }

        override suspend fun transferDraft(from: MoveDraftKey, to: MoveDraftKey): MoveDraftTransfer {
            failure?.let { throw it }
            transferred += from to to
            return answer
        }
    }

    private class FakeReads : MoveToHermesReadTransport {
        val snapshots = mutableMapOf<Pair<String, String>, MoveSessionSnapshot>()
        val unreadable = mutableSetOf<Pair<String, String>>()

        override suspend fun webuiListing(): MoveWebuiListing = MoveWebuiListing(emptyList())

        override suspend fun scanPage(profile: String, offset: Int, limit: Int): MoveHermesScanPage =
            MoveHermesScanPage(emptyList(), total = 0)

        override suspend fun sessionRow(profile: String, id: String): MoveRowLookup =
            if (snapshots.containsKey(profile to id)) MoveRowLookup.Found(id) else MoveRowLookup.Absent

        override suspend fun snapshot(profile: String, id: String): MoveSnapshotRead {
            val key = profile to id
            if (key in unreadable) return MoveSnapshotRead.Unreadable
            val row = snapshots[key] ?: return MoveSnapshotRead.Absent
            return MoveSnapshotRead.Row(row)
        }
    }

    private companion object {
        const val CHAT = "a1b2c3d4"
        val ROUTE = MoveToHermesDrafts.Route(
            webuiServer = "https://webui.example",
            hermesServer = "https://hermes.example",
            connectionId = "conn-1",
        )
    }
}
