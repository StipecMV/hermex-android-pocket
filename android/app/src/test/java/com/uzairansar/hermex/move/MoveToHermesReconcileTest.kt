package com.uzairansar.hermex.move

import com.uzairansar.hermex.move.MoveToHermesReconcile.Change
import com.uzairansar.hermex.move.MoveToHermesReconcile.Operation
import com.uzairansar.hermex.move.MoveToHermesReconcile.Outcome
import com.uzairansar.hermex.move.MoveToHermesReconcile.Planned
import com.uzairansar.hermex.move.MoveToHermesReconcile.Target
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The reconcile's contract, ported from the iOS cases (#1214): plan title/pin/folder in that
 * order, never write over a value Hermes holds, compare a folder with its trailing slash trimmed,
 * retry an in-use title once with the id suffix, and never resend a change whose result is
 * unknown.
 */
class MoveToHermesReconcileTest {

    @Test
    fun `plan orders title then pin then folder`() = runTest {
        val target = target(title = "  Plan   the\tmove ", pinned = true, workspace = "/work/app/", copied = true)
        val transport = FakeReads().apply { snapshots["default" to CHAT] = MoveSessionSnapshot() }

        val planned = MoveToHermesReconcile.plan(listOf(target), transport).getValue(CHAT)

        val operations = (planned as Planned.Ready).plan.operations
        assertEquals(
            listOf(
                Change.Title(from = null, to = "Plan the move"),
                Change.Pinned(from = false, to = true),
                Change.Folder(from = null, to = "/work/app/"),
            ),
            operations.map { it.change },
        )
        assertEquals(listOf(CHAT, CHAT, CHAT), operations.map { it.id })
        assertEquals(listOf("default", "default", "default"), operations.map { it.profile })
    }

    @Test
    fun `plan fills only the fields Hermes has empty`() = runTest {
        val target = target(title = "Mine", pinned = true, workspace = "/work", copied = true)
        val transport = FakeReads().apply {
            snapshots["default" to CHAT] = MoveSessionSnapshot(title = "Kept", pinned = true, folder = "/other")
        }

        val planned = MoveToHermesReconcile.plan(listOf(target), transport).getValue(CHAT)

        assertEquals(emptyList<Operation>(), (planned as Planned.Ready).plan.operations)
    }

    @Test
    fun `a chat Hermes already had is pinned when the webui chat is pinned`() = runTest {
        // #562: the webui pin is an explicit choice, so it moves even though Hermes already had
        // the chat (no copy step in this build).
        val target = target(pinned = true, copied = false)
        val transport = FakeReads().apply { snapshots["default" to CHAT] = MoveSessionSnapshot() }

        val planned = MoveToHermesReconcile.plan(listOf(target), transport).getValue(CHAT)

        assertEquals(
            listOf(
                Change.Title(from = null, to = "Chat"),
                Change.Pinned(from = false, to = true),
            ),
            (planned as Planned.Ready).plan.operations.map { it.change },
        )
    }

    @Test
    fun `a chat the webui does not pin is never unpinned in Hermes`() = runTest {
        val target = target(pinned = false, copied = false)
        val transport = FakeReads().apply {
            snapshots["default" to CHAT] = MoveSessionSnapshot(title = "Chat", pinned = true)
        }

        val planned = MoveToHermesReconcile.plan(listOf(target), transport).getValue(CHAT)

        assertEquals(emptyList<Operation>(), (planned as Planned.Ready).plan.operations)
    }

    @Test
    fun `apply PATCHes the pin for a chat Hermes already had`() = runTest {
        val target = target(title = "Chat", pinned = true, copied = false)
        val transport = FakeReads().apply {
            snapshots["default" to CHAT] = MoveSessionSnapshot(title = "Chat", pinned = false)
        }
        val plan = (MoveToHermesReconcile.plan(listOf(target), transport).getValue(CHAT) as Planned.Ready).plan
        val writes = FakeWrites()

        val outcomes = MoveToHermesReconcile.apply(plan.operations, transport, writes)

        assertEquals(listOf(Change.Pinned(from = false, to = true)), plan.operations.map { it.change })
        assertEquals(listOf("pinned:true"), writes.calls)
        assertEquals(Outcome.Applied, outcomes[plan.operations.single()])
    }

    @Test
    fun `a hidden row gets no operations and no draft key`() = runTest {
        val target = target(pinned = true, workspace = "/work", copied = true)
        val transport = FakeReads().apply {
            snapshots["default" to CHAT] = MoveSessionSnapshot(hidden = true)
        }

        val plan = (MoveToHermesReconcile.plan(listOf(target), transport).getValue(CHAT) as Planned.Ready).plan

        assertEquals(emptyList<Operation>(), plan.operations)
        assertNull(plan.draftSession)
    }

    @Test
    fun `a row with no parent keys its draft by its own id`() = runTest {
        val transport = FakeReads().apply { snapshots["default" to CHAT] = MoveSessionSnapshot() }

        val plan = (MoveToHermesReconcile.plan(listOf(target()), transport).getValue(CHAT) as Planned.Ready).plan

        assertEquals(CHAT, plan.draftSession)
    }

    @Test
    fun `a row with a parent leaves its draft on the webui`() = runTest {
        val transport = FakeReads().apply {
            snapshots["default" to CHAT] = MoveSessionSnapshot(parent = "root")
        }

        val plan = (MoveToHermesReconcile.plan(listOf(target()), transport).getValue(CHAT) as Planned.Ready).plan

        assertNull(plan.draftSession)
    }

    @Test
    fun `plan reports a missing row and an unreadable one apart`() = runTest {
        val transport = FakeReads().apply { unreadable += "work" to CHAT }

        val planned = MoveToHermesReconcile.plan(
            listOf(target(), target().copy(profile = "work")),
            transport,
        )

        assertEquals(Planned.Missing, planned.getValue(CHAT))
    }

    @Test
    fun `plan reports an unreadable row as unreadable`() = runTest {
        val transport = FakeReads().apply { unreadable += "default" to CHAT }

        assertEquals(
            Planned.Unreadable,
            MoveToHermesReconcile.plan(listOf(target()), transport).getValue(CHAT),
        )
    }

    @Test
    fun `apply writes a field still at its from value`() = runTest {
        val operation = Operation(CHAT, "default", Change.Title(from = null, to = "Chat"))
        val transport = FakeReads().apply { snapshots["default" to CHAT] = MoveSessionSnapshot() }
        val writes = FakeWrites()

        val outcomes = MoveToHermesReconcile.apply(listOf(operation), transport, writes)

        assertEquals(Outcome.Applied, outcomes[operation])
        assertEquals(listOf("title:Chat"), writes.calls)
    }

    @Test
    fun `apply counts a value already at to as applied without writing`() = runTest {
        val operation = Operation(CHAT, "default", Change.Title(from = null, to = "Chat"))
        val transport = FakeReads().apply { snapshots["default" to CHAT] = MoveSessionSnapshot(title = "Chat") }
        val writes = FakeWrites()

        assertEquals(Outcome.Applied, MoveToHermesReconcile.apply(listOf(operation), transport, writes)[operation])
        assertEquals(emptyList<String>(), writes.calls)
    }

    @Test
    fun `apply leaves a field that changed after the snapshot alone`() = runTest {
        val operation = Operation(CHAT, "default", Change.Title(from = null, to = "Chat"))
        val transport = FakeReads().apply { snapshots["default" to CHAT] = MoveSessionSnapshot(title = "Typed here") }
        val writes = FakeWrites()

        val outcomes = MoveToHermesReconcile.apply(listOf(operation), transport, writes)

        assertEquals(Outcome.Changed, outcomes[operation])
        assertEquals(emptyList<String>(), writes.calls)
    }

    @Test
    fun `apply compares a folder with its trailing slash trimmed`() = runTest {
        val operation = Operation(CHAT, "default", Change.Folder(from = null, to = "/work/app"))
        val transport = FakeReads().apply {
            snapshots["default" to CHAT] = MoveSessionSnapshot(folder = "/work/app/")
        }
        val writes = FakeWrites()

        assertEquals(Outcome.Applied, MoveToHermesReconcile.apply(listOf(operation), transport, writes)[operation])
        assertEquals(emptyList<String>(), writes.calls)
    }

    @Test
    fun `apply retries an in-use title once with the id suffix`() = runTest {
        val operation = Operation(CHAT, "default", Change.Title(from = null, to = "Chat"))
        val transport = FakeReads().apply { snapshots["default" to CHAT] = MoveSessionSnapshot() }
        val writes = FakeWrites().apply { refusals += "title:Chat" to MoveWriteFailure.Refused(400, "That title is already in use.") }

        val outcomes = MoveToHermesReconcile.apply(listOf(operation), transport, writes)

        assertEquals(Outcome.Applied, outcomes[operation])
        assertEquals(listOf("title:Chat", "title:Chat (b2c3d4)"), writes.calls)
    }

    @Test
    fun `a second title collision is rejected, not retried again`() = runTest {
        val operation = Operation(CHAT, "default", Change.Title(from = null, to = "Chat"))
        val transport = FakeReads().apply { snapshots["default" to CHAT] = MoveSessionSnapshot() }
        val writes = FakeWrites().apply {
            alwaysRefuseTitleInUse = true
        }

        val outcomes = MoveToHermesReconcile.apply(listOf(operation), transport, writes)

        assertEquals(Outcome.Rejected("That title is already in use."), outcomes[operation])
        assertEquals(2, writes.calls.size)
    }

    @Test
    fun `apply stops dispatching once the journal refuses`() = runTest {
        val first = Operation(CHAT, "default", Change.Title(from = null, to = "Chat"))
        val second = Operation(CHAT, "default", Change.Pinned(from = false, to = true))
        val other = Operation("chat-2", "default", Change.Title(from = null, to = "Other"))
        val transport = FakeReads().apply {
            snapshots["default" to CHAT] = MoveSessionSnapshot()
            snapshots["default" to "chat-2"] = MoveSessionSnapshot()
        }
        val writes = FakeWrites()
        val dispatched = mutableListOf<Operation>()

        val outcomes = MoveToHermesReconcile.apply(listOf(first, second, other), transport, writes) { operation ->
            dispatched += operation
            error("The journal is full.")
        }

        assertTrue(dispatched.isNotEmpty())
        assertEquals(Outcome.NotSent, outcomes[first])
        assertEquals(Outcome.NotSent, outcomes[second])
        assertEquals(emptyList<String>(), writes.calls)
    }

    @Test
    fun `a folder the host lacks is reported, not retried`() = runTest {
        val operation = Operation(CHAT, "default", Change.Folder(from = null, to = "/nope"))
        val transport = FakeReads().apply { snapshots["default" to CHAT] = MoveSessionSnapshot() }
        val writes = FakeWrites().apply {
            refusals += "folder:/nope" to MoveWriteFailure.Refused(4017, "Unknown folder.")
        }

        assertEquals(Outcome.FolderMissing, MoveToHermesReconcile.apply(listOf(operation), transport, writes)[operation])
    }

    @Test
    fun `a refusal the host worded without a code is reported in its words`() = runTest {
        val operation = Operation(CHAT, "default", Change.Folder(from = null, to = "/nope"))
        val transport = FakeReads().apply { snapshots["default" to CHAT] = MoveSessionSnapshot() }
        val writes = FakeWrites().apply {
            refusals += "folder:/nope" to MoveWriteFailure.Refused(
                MoveWriteFailure.Refused.NO_CODE,
                "The chat is not on a Hermes Profile.",
            )
        }

        assertEquals(
            Outcome.Rejected("The chat is not on a Hermes Profile."),
            MoveToHermesReconcile.apply(listOf(operation), transport, writes)[operation],
        )
    }

    @Test
    fun `a session the host lost reads as missing`() = runTest {
        val operation = Operation(CHAT, "default", Change.Title(from = null, to = "Chat"))
        val writes = FakeWrites()

        assertEquals(Outcome.Missing, MoveToHermesReconcile.apply(listOf(operation), FakeReads(), writes)[operation])
    }

    @Test
    fun `a lost reply is settled by a re-read and not resent`() = runTest {
        val operation = Operation(CHAT, "default", Change.Title(from = null, to = "Chat"))
        val transport = FakeReads().apply {
            snapshots["default" to CHAT] = MoveSessionSnapshot()
            applyOnRead = { snapshots["default" to CHAT] = MoveSessionSnapshot(title = "Chat") }
        }
        val writes = FakeWrites().apply {
            refusals += "title:Chat" to MoveWriteFailure.Unavailable("The reply was lost.")
        }

        assertEquals(Outcome.Applied, MoveToHermesReconcile.apply(listOf(operation), transport, writes)[operation])
        assertEquals(1, writes.calls.size)
    }

    @Test
    fun `settle reports a write Hermes does not hold as uncertain`() = runTest {
        val operation = Operation(CHAT, "default", Change.Title(from = null, to = "Chat"))
        val transport = FakeReads().apply { snapshots["default" to CHAT] = MoveSessionSnapshot() }

        assertEquals(Outcome.Uncertain, MoveToHermesReconcile.settle(listOf(operation), transport)[operation])
    }

    @Test
    fun `settle leaves out a row it cannot read, to settle later`() = runTest {
        val operation = Operation(CHAT, "default", Change.Title(from = null, to = "Chat"))
        val transport = FakeReads().apply { unreadable += "default" to CHAT }

        assertNull(MoveToHermesReconcile.settle(listOf(operation), transport)[operation])
    }

    @Test
    fun `one folder operation per chat even with a trailing slash variant`() = runTest {
        val target = target(workspace = "/work/app")
        val transport = FakeReads().apply { snapshots["default" to CHAT] = MoveSessionSnapshot() }

        val plan = (MoveToHermesReconcile.plan(listOf(target), transport).getValue(CHAT) as Planned.Ready).plan

        assertEquals(1, plan.operations.count { it.change is Change.Folder })
    }

    @Test
    fun `a first move takes copied and already-present chats`() {
        val entries = listOf(
            MoveToHermesScan.Entry(chat("chat-1"), MoveToHermesLocation.Present("default")),
            MoveToHermesScan.Entry(chat("chat-2"), MoveToHermesLocation.Missing),
            MoveToHermesScan.Entry(chat("chat-3"), MoveToHermesLocation.Present("work")),
        )
        val outcomes = mapOf(
            "chat-1" to MoveToHermesReconcile.ImportOutcome.Imported("default"),
            "chat-2" to MoveToHermesReconcile.ImportOutcome.Imported("work"),
            "chat-3" to MoveToHermesReconcile.ImportOutcome.AlreadyPresent("work"),
        )

        val targets = MoveToHermesReconcile.targets(entries, outcomes, firstMove = true)

        assertEquals(listOf("chat-1", "chat-2", "chat-3"), targets.map { it.chat.id })
        assertEquals(listOf(true, true, false), targets.map { it.copied })
        assertEquals(listOf("default", "work", "work"), targets.map { it.profile })
    }

    @Test
    fun `a second move takes only the chats it imported`() {
        val entries = listOf(
            MoveToHermesScan.Entry(chat("chat-1"), MoveToHermesLocation.Present("default")),
            MoveToHermesScan.Entry(chat("chat-2"), MoveToHermesLocation.Missing),
            MoveToHermesScan.Entry(chat("chat-3"), MoveToHermesLocation.Present("work")),
        )
        val outcomes = mapOf(
            "chat-1" to MoveToHermesReconcile.ImportOutcome.Imported("default"),
            "chat-2" to MoveToHermesReconcile.ImportOutcome.Imported("work"),
            "chat-3" to MoveToHermesReconcile.ImportOutcome.AlreadyPresent("work"),
        )

        val targets = MoveToHermesReconcile.targets(entries, outcomes, firstMove = false)

        assertEquals(listOf("chat-1", "chat-2"), targets.map { it.chat.id })
    }

    private fun target(
        title: String = "Chat",
        pinned: Boolean = false,
        workspace: String? = null,
        copied: Boolean = true,
    ) = Target(
        chat = MoveToHermesSourceChat(
            id = CHAT,
            profile = "default",
            title = title,
            pinned = pinned,
            workspace = workspace,
        ),
        profile = "default",
        copied = copied,
    )

    private fun chat(id: String) = MoveToHermesSourceChat(id = id, profile = "default", title = id)

    private class FakeReads : MoveToHermesReadTransport {
        val snapshots = mutableMapOf<Pair<String, String>, MoveSessionSnapshot>()
        val unreadable = mutableSetOf<Pair<String, String>>()
        var applyOnRead: (() -> Unit)? = null

        override suspend fun webuiListing(): MoveWebuiListing = MoveWebuiListing(emptyList())

        override suspend fun scanPage(profile: String, offset: Int, limit: Int): MoveHermesScanPage =
            MoveHermesScanPage(emptyList(), total = 0)

        override suspend fun sessionRow(profile: String, id: String): MoveRowLookup =
            if (snapshots.containsKey(profile to id)) MoveRowLookup.Found(id) else MoveRowLookup.Absent

        override suspend fun snapshot(profile: String, id: String): MoveSnapshotRead {
            val key = profile to id
            if (key in unreadable) return MoveSnapshotRead.Unreadable
            val row = snapshots[key] ?: return MoveSnapshotRead.Absent
            applyOnRead?.let { once ->
                applyOnRead = null
                once()
            }
            return MoveSnapshotRead.Row(row)
        }
    }

    private class FakeWrites : MoveToHermesWrites {
        val calls = mutableListOf<String>()
        val refusals = mutableMapOf<String, MoveWriteFailure>()
        var alwaysRefuseTitleInUse = false

        override suspend fun setTitle(profile: String, id: String, title: String) {
            val call = "title:$title"
            calls += call
            if (alwaysRefuseTitleInUse) throw MoveWriteFailure.Refused(400, "That title is already in use.")
            refusals[call]?.let { throw it }
        }

        override suspend fun setPinned(profile: String, id: String, pinned: Boolean) {
            val call = "pinned:$pinned"
            calls += call
            refusals[call]?.let { throw it }
        }

        override suspend fun moveToFolder(profile: String, id: String, folder: String) {
            val call = "folder:$folder"
            calls += call
            refusals[call]?.let { throw it }
        }
    }

    private companion object {
        const val CHAT = "a1b2c3d4"
    }
}
