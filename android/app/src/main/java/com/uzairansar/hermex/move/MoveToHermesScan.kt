package com.uzairansar.hermex.move

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit

/**
 * How many requests a Move sends one server at once, and the counting it reports. iOS uses a
 * `TaskGroup`; Android uses a [Semaphore], which gives the same bound and the same
 * answers-in-the-items'-order contract without its own scheduler.
 */
object MoveToHermesRequests {
    /** At most this many requests in flight per server (the iOS owner decision, #707). */
    const val PER_SERVER = 4

    /** `work` for every item, at most [PER_SERVER] at a time, answered in the items' order. */
    suspend fun <Item, Result> map(items: List<Item>, work: suspend (Item) -> Result): List<Result> =
        coroutineScope {
            val gate = Semaphore(PER_SERVER)
            items.map { item -> async { gate.withPermit { work(item) } } }.map { it.await() }
        }
}

/**
 * Where a webui chat's id is in Hermes, matched exactly across every destination Profile.
 * Best-effort duplicate detection: another client can still import the id between a check and a
 * write.
 */
sealed interface MoveToHermesLocation {
    /** Every Profile answered and none has it. */
    data object Missing : MoveToHermesLocation

    data class Present(val profile: String) : MoveToHermesLocation

    /** Two or more Profiles have it, so neither copying nor routing can pick one. */
    data class Ambiguous(val profiles: List<String>) : MoveToHermesLocation

    /** A read failed, timed out or was cancelled and no two Profiles matched. Never absent. */
    data object Unknown : MoveToHermesLocation
}

/**
 * Move to Hermes's scan (#1213): which webui chats Hermes already has, by exact id. It reads the
 * webui list once across Profiles and lists every destination Profile page by page, then reads
 * each id no listing showed in every Profile. It never switches the webui Profile and never
 * writes. Each server sees at most [MoveToHermesRequests.PER_SERVER] requests at once.
 */
object MoveToHermesScan {
    data class Entry(
        val chat: MoveToHermesSourceChat,
        val location: MoveToHermesLocation,
    )

    data class Result(
        val entries: List<Entry>,
        /** Set when the webui listed only this Profile (it ignored `all_profiles`). */
        val onlyProfile: String?,
        /** Chats the webui listed as streaming a reply (#1218): a Move waits for them. */
        val running: List<String>,
    )

    /**
     * Scans `transport`'s webui against `hermesProfiles`. [progress] gets the chats located so far
     * out of all of them. Throws only when the webui list can't be read; any Hermes read that
     * fails leaves its chats [MoveToHermesLocation.Unknown].
     */
    suspend fun run(
        transport: MoveToHermesReadTransport,
        hermesProfiles: List<String>,
        progress: (located: Int, total: Int) -> Unit = { _, _ -> },
    ): Result {
        val listing = transport.webuiListing()
        val seen = HashSet<String>()
        val chats = listing.rows.filter { seen.add(it.id) }.map(::sourceChat)
        progress(0, chats.size)
        val listed = listedIds(hermesProfiles, transport)
        val locations = locate(chats.map { it.id }, hermesProfiles, listed, transport) { located ->
            progress(located, chats.size)
        }
        return Result(
            entries = chats.map { Entry(it, locations[it.id] ?: MoveToHermesLocation.Unknown) },
            onlyProfile = if (listing.allProfiles == true) null else listing.activeProfile,
            running = listing.rows.filter { it.isRunning }.map { it.id },
        )
    }

    /**
     * Every id each Profile lists, or null for a Profile whose listing failed, so its ids are read
     * one by one instead. Pages run until the host's `total`, never a short page: every page
     * back-fills the Profile's pinned rows.
     */
    suspend fun listedIds(
        profiles: List<String>,
        transport: MoveToHermesReadTransport,
        pageSize: Int = MOVE_SESSION_PAGE_SIZE,
    ): Map<String, Set<String>?> {
        val lists = MoveToHermesRequests.map(profiles) { listedIds(it, transport, pageSize) }
        return profiles.zip(lists).toMap()
    }

    private suspend fun listedIds(
        profile: String,
        transport: MoveToHermesReadTransport,
        pageSize: Int,
    ): Set<String>? {
        val ids = HashSet<String>()
        var offset = 0
        while (true) {
            val page = try {
                transport.scanPage(profile, offset, pageSize)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                return null
            }
            ids.addAll(page.ids)
            offset += pageSize
            val total = page.total ?: return if (page.ids.size < pageSize) ids else null
            if (offset >= total) return ids
        }
    }

    /**
     * Where each of `ids` is across `profiles`. A Profile `listed` showed an id has it. An id some
     * listing showed is read only in Profiles whose listing failed; one none showed is read in
     * every Profile. An empty `listed` reads every id everywhere, as a recheck before an import
     * does.
     */
    suspend fun locate(
        ids: List<String>,
        profiles: List<String>,
        listed: Map<String, Set<String>?> = emptyMap(),
        transport: MoveToHermesReadTransport,
        progress: (located: Int) -> Unit = {},
    ): Map<String, MoveToHermesLocation> {
        val unlisted = profiles.filter { listed[it] == null }
        val matches = LinkedHashMap<String, MutableSet<String>>()
        val checks = ArrayList<Pair<String, String>>()
        for (id in ids) {
            val found = profiles.filter { listed[it]?.contains(id) == true }
            matches[id] = found.toMutableSet()
            // A listing leaves hidden rows out, so an id no listing showed is read everywhere.
            (if (found.isEmpty()) profiles else unlisted).forEach { checks += id to it }
        }

        val failed = HashSet<String>()
        val remaining = checks.groupingBy { it.first }.eachCount().toMutableMap()
        var located = ids.toSet().minus(remaining.keys).size
        progress(located)
        val lock = Mutex()
        val answers = MoveToHermesRequests.map(checks) { (id, profile) ->
            val answer = has(id, profile, transport)
            lock.withLock {
                val left = (remaining[id] ?: 1) - 1
                remaining[id] = left
                if (left == 0) {
                    located += 1
                    progress(located)
                }
            }
            answer
        }
        for ((check, answer) in checks.zip(answers)) {
            when (answer) {
                true -> matches.getValue(check.first).add(check.second)
                false -> Unit
                null -> failed.add(check.first)
            }
        }
        return ids.associateWith { id ->
            val found = profiles.filter { matches[id]?.contains(it) == true }
            when {
                found.size > 1 -> MoveToHermesLocation.Ambiguous(found)
                failed.contains(id) -> MoveToHermesLocation.Unknown
                found.isNotEmpty() -> MoveToHermesLocation.Present(found.first())
                else -> MoveToHermesLocation.Missing
            }
        }
    }

    /**
     * Whether `profile` holds exactly `id`: absent is no, an unreadable row is null. The host
     * resolves an id it lacks to a unique prefix match, so a row answered under another id is no.
     */
    private suspend fun has(id: String, profile: String, transport: MoveToHermesReadTransport): Boolean? {
        if (!currentCoroutineContext().isActive) return null
        return when (val lookup = transport.sessionRow(profile, id)) {
            is MoveRowLookup.Found -> lookup.id == id
            MoveRowLookup.Absent -> false
            MoveRowLookup.Unreadable -> null
        }
    }

    private fun sourceChat(row: MoveWebuiChatRow) = MoveToHermesSourceChat(
        id = row.id,
        profile = row.profile?.takeIf { it.isNotEmpty() } ?: "default",
        title = row.title,
        messageCount = row.messageCount,
        archived = row.archived == true,
        pinned = row.pinned == true,
        workspace = row.workspace,
    )
}
