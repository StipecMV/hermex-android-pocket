package com.uzairansar.hermex.ui.move

import com.uzairansar.hermex.data.secure.ServerAccount
import com.uzairansar.hermex.move.MoveDestinationProfile
import com.uzairansar.hermex.move.MoveHermesScanPage
import com.uzairansar.hermex.move.MoveJournalEvent
import com.uzairansar.hermex.move.MoveJournalFailure
import com.uzairansar.hermex.move.MoveJournalKey
import com.uzairansar.hermex.move.MoveJournalOpened
import com.uzairansar.hermex.move.MoveRowLookup
import com.uzairansar.hermex.move.MoveSnapshotRead
import com.uzairansar.hermex.move.MoveToHermesEnvironment
import com.uzairansar.hermex.move.MoveToHermesJournal
import com.uzairansar.hermex.move.MoveToHermesJournalStorage
import com.uzairansar.hermex.move.MoveToHermesReadTransport
import com.uzairansar.hermex.move.MoveToHermesReview
import com.uzairansar.hermex.move.MoveToHermesRunner
import com.uzairansar.hermex.move.MoveToHermesSourceChat
import com.uzairansar.hermex.move.MoveToHermesWrites
import com.uzairansar.hermex.move.MoveWebuiChatRow
import com.uzairansar.hermex.move.MoveWebuiListing
import com.uzairansar.hermex.core.model.ServerKind
import kotlinx.coroutines.CancellationException

/**
 * The fakes the Move screen's tests run against (#147): an in-memory journal, a scripted pair of
 * servers, and an environment that hands the screen the real [MoveToHermesRunner] over them.
 */
class TestMoveEnvironment(
    private val server: ServerAccount,
) : MoveToHermesEnvironment {

    val storage = InMemoryMoveJournalStorage()
    val reads = ScriptedReads()
    val writes = RecordingWrites()

    var destinationProfiles: List<MoveDestinationProfile> = listOf(MoveDestinationProfile("default", isDefault = true))
    var profilesError: Exception? = null
    var running: Set<String>? = emptySet()
    val runners = mutableListOf<MoveToHermesRunner>()
    var releases = 0

    override suspend fun destinationProfiles(destination: ServerAccount): List<MoveDestinationProfile> {
        profilesError?.let { throw it }
        return destinationProfiles
    }

    override fun reads(source: ServerAccount, destination: ServerAccount): MoveToHermesReadTransport = reads

    override fun runner(source: ServerAccount, destination: ServerAccount): MoveToHermesRunner =
        MoveToHermesRunner(
            key = MoveJournalKey(source.id, destination.id),
            storage = storage,
            reads = reads,
            writes = writes,
            running = { running },
        ).also { runners += it }

    override suspend fun openJournal(key: MoveJournalKey): MoveJournalOpened = storage.open(key)

    override suspend fun discardJournal(key: MoveJournalKey) = storage.discard(key)

    override fun release() {
        releases += 1
    }

    fun key(destination: ServerAccount) = MoveJournalKey(server.id, destination.id)
}

/** A journal in a map, with the same `Ready`/`Missing`/`Damaged`/`Unreadable` answers. */
class InMemoryMoveJournalStorage : MoveToHermesJournalStorage {
    val reviews = LinkedHashMap<String, MoveToHermesReview>()
    val lines = LinkedHashMap<String, MutableList<MoveJournalEvent>>()

    var damaged = false
    var unreadable = false
    var createFails = false

    override suspend fun create(key: MoveJournalKey, review: MoveToHermesReview): MoveToHermesJournal {
        if (createFails) throw MoveJournalFailure("The move's plan could not be written.")
        reviews[key.id] = review
        lines[key.id] = mutableListOf()
        return Journal(key, review)
    }

    override suspend fun open(key: MoveJournalKey): MoveJournalOpened {
        if (damaged) return MoveJournalOpened.Damaged
        if (unreadable) return MoveJournalOpened.Unreadable
        val review = reviews[key.id] ?: return MoveJournalOpened.Missing
        return MoveJournalOpened.Ready(Journal(key, review))
    }

    override suspend fun discard(key: MoveJournalKey) {
        reviews.remove(key.id)
        lines.remove(key.id)
        damaged = false
    }

    private inner class Journal(
        private val key: MoveJournalKey,
        override val review: MoveToHermesReview,
    ) : MoveToHermesJournal {
        override val events: List<MoveJournalEvent>
            get() = lines[key.id].orEmpty()

        override suspend fun append(event: MoveJournalEvent) {
            lines.getOrPut(key.id) { mutableListOf() }.add(event)
        }

        override suspend fun discard() = this@InMemoryMoveJournalStorage.discard(key)
    }
}

/** The webui list from the source and the destination's pages, rows and snapshots. */
class ScriptedReads : MoveToHermesReadTransport {
    var chats: List<MoveToHermesSourceChat> = emptyList()

    /** The chats the destination already has, by id, with the title it holds for them (null when it has none). */
    var present: Map<String, String?> = emptyMap()

    /** The present chats the destination holds pinned. */
    var hermesPinned: Set<String> = emptySet()

    /** The destination Profile each present chat sits in; an id without one sits in its source Profile. */
    var presentIn: Map<String, String> = emptyMap()

    private fun hermesProfile(chat: MoveToHermesSourceChat): String = presentIn[chat.id] ?: chat.profile

    /** Ids the webui is streaming into right now. */
    var running: Set<String> = emptySet()

    var listingFails = false

    override suspend fun webuiListing(): MoveWebuiListing {
        if (listingFails) throw IllegalStateException("The webui did not answer.")
        return MoveWebuiListing(
            rows = chats.map { chat ->
                MoveWebuiChatRow(
                    id = chat.id,
                    profile = chat.profile,
                    title = chat.title,
                    messageCount = chat.messageCount,
                    archived = chat.archived,
                    pinned = chat.pinned,
                    workspace = chat.workspace,
                    isStreaming = chat.id in running,
                )
            },
            allProfiles = true,
        )
    }

    override suspend fun scanPage(profile: String, offset: Int, limit: Int): MoveHermesScanPage {
        val ids = chats.filter { hermesProfile(it) == profile && present.containsKey(it.id) }.map { it.id }
        return MoveHermesScanPage(ids = ids.drop(offset), total = ids.size)
    }

    override suspend fun sessionRow(profile: String, id: String): MoveRowLookup =
        if (present.containsKey(id) && chats.any { it.id == id && hermesProfile(it) == profile }) {
            MoveRowLookup.Found(id)
        } else {
            MoveRowLookup.Absent
        }

    override suspend fun snapshot(profile: String, id: String): MoveSnapshotRead {
        if (!present.containsKey(id)) return MoveSnapshotRead.Absent
        return MoveSnapshotRead.Row(
            com.uzairansar.hermex.move.MoveSessionSnapshot(title = present[id], pinned = id in hermesPinned),
        )
    }
}

/** The writes the reconcile sends, in order. */
class RecordingWrites : MoveToHermesWrites {
    val calls = mutableListOf<String>()

    override suspend fun setTitle(profile: String, id: String, title: String) {
        calls += "title:$title"
    }

    override suspend fun setPinned(profile: String, id: String, pinned: Boolean) {
        calls += "pinned:$pinned"
    }

    override suspend fun moveToFolder(profile: String, id: String, folder: String) {
        calls += "folder:$folder"
    }
}

fun testServer(
    id: String,
    name: String,
    kind: ServerKind,
): ServerAccount = ServerAccount(
    id = id,
    urlString = id,
    displayName = name,
    initials = name.take(2).uppercase(),
    kind = kind,
)

fun sourceChat(
    id: String,
    profile: String,
    title: String,
    workspace: String? = null,
    pinned: Boolean = false,
) = MoveToHermesSourceChat(id = id, profile = profile, title = title, pinned = pinned, workspace = workspace)

@Suppress("unused")
private val cancellationGuard: Class<CancellationException> = CancellationException::class.java
