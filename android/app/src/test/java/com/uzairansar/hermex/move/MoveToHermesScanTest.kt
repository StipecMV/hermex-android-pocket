package com.uzairansar.hermex.move

import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

/**
 * The scan's contract, ported from the iOS cases (#1213): the webui list is read once across
 * Profiles, every destination Profile is paged to its `total`, an id no listing showed is read in
 * every Profile, and a failed read never turns a chat into "missing".
 */
class MoveToHermesScanTest {

    @Test
    fun `pages a profile until the host's total, never a short page`() = runTest {
        val transport = FakeMoveTransport().apply {
            pages["default"] = listOf(
                MoveHermesScanPage(ids = listOf("chat-1"), total = 2),
                MoveHermesScanPage(ids = listOf("chat-9"), total = 2),
            )
        }

        val listed = MoveToHermesScan.listedIds(listOf("default"), transport, pageSize = 1)

        assertEquals(listOf("default" to 0, "default" to 1), transport.pageRequests)
        assertEquals(setOf("chat-1", "chat-9"), listed["default"])
    }

    @Test
    fun `a page without a total and a short page ends the listing`() = runTest {
        val transport = FakeMoveTransport().apply {
            listing = MoveWebuiListing(listOf(row("chat-1")))
            pages["default"] = listOf(MoveHermesScanPage(ids = listOf("chat-1"), total = null))
        }

        MoveToHermesScan.run(transport, listOf("default"))

        assertEquals(1, transport.pageRequests.size)
    }

    @Test
    fun `an id no listing showed is read in every profile and two matches are ambiguous`() = runTest {
        val transport = FakeMoveTransport().apply {
            listing = MoveWebuiListing(listOf(row("chat-1")))
            pages["default"] = listOf(MoveHermesScanPage(ids = emptyList(), total = 0))
            pages["work"] = listOf(MoveHermesScanPage(ids = emptyList(), total = 0))
            rows["default" to "chat-1"] = MoveSessionSnapshot()
            rows["work" to "chat-1"] = MoveSessionSnapshot()
        }

        val result = MoveToHermesScan.run(transport, listOf("default", "work"))

        assertEquals(
            MoveToHermesLocation.Ambiguous(listOf("default", "work")),
            result.entries.single().location,
        )
        assertEquals(2, transport.rowRequests.size)
    }

    @Test
    fun `an id only one listing showed is not read in the other profile`() = runTest {
        val transport = FakeMoveTransport().apply {
            listing = MoveWebuiListing(listOf(row("chat-1")))
            pages["default"] = listOf(MoveHermesScanPage(ids = listOf("chat-1"), total = 1))
            pages["work"] = listOf(MoveHermesScanPage(ids = emptyList(), total = 0))
        }

        val result = MoveToHermesScan.run(transport, listOf("default", "work"))

        assertEquals(MoveToHermesLocation.Present("default"), result.entries.single().location)
        assertEquals(emptyList<Pair<String, String>>(), transport.rowRequests)
    }

    @Test
    fun `a failed profile listing reads the id there instead of trusting an empty set`() = runTest {
        val transport = FakeMoveTransport().apply {
            listing = MoveWebuiListing(listOf(row("chat-1")))
            pages["default"] = listOf(MoveHermesScanPage(ids = emptyList(), total = 0))
            failingPages += "work"
            rows["work" to "chat-1"] = MoveSessionSnapshot()
        }

        val result = MoveToHermesScan.run(transport, listOf("default", "work"))

        assertEquals(MoveToHermesLocation.Present("work"), result.entries.single().location)
        assertTrue("work" to "chat-1" in transport.rowRequests)
    }

    @Test
    fun `an unreadable row leaves its chat unknown`() = runTest {
        val transport = FakeMoveTransport().apply {
            listing = MoveWebuiListing(listOf(row("chat-1")))
            pages["default"] = listOf(MoveHermesScanPage(ids = emptyList(), total = 0))
            failingRows += "default" to "chat-1"
        }

        val result = MoveToHermesScan.run(transport, listOf("default"))

        assertEquals(MoveToHermesLocation.Unknown, result.entries.single().location)
    }

    @Test
    fun `a row answered under another id from a prefix match is not a match`() = runTest {
        val transport = FakeMoveTransport().apply {
            listing = MoveWebuiListing(listOf(row("chat-1")))
            pages["default"] = listOf(MoveHermesScanPage(ids = emptyList(), total = 0))
            rows["default" to "chat-1"] = MoveSessionSnapshot()
            prefixMatches["default" to "chat-1"] = "chat-1-longer"
        }

        val result = MoveToHermesScan.run(transport, listOf("default"))

        assertEquals(MoveToHermesLocation.Missing, result.entries.single().location)
    }

    @Test
    fun `only profile is carried when the server ignored all_profiles`() = runTest {
        val transport = FakeMoveTransport().apply {
            listing = MoveWebuiListing(listOf(row("chat-1")), allProfiles = false, activeProfile = "default")
        }

        val result = MoveToHermesScan.run(transport, listOf("default"))

        assertEquals("default", result.onlyProfile)
    }

    @Test
    fun `only profile is nil when every profile was listed`() = runTest {
        val transport = FakeMoveTransport().apply {
            listing = MoveWebuiListing(listOf(row("chat-1")), allProfiles = true, activeProfile = "default")
        }

        assertEquals(null, MoveToHermesScan.run(transport, listOf("default")).onlyProfile)
    }

    @Test
    fun `running chats are reported from either streaming field`() = runTest {
        val transport = FakeMoveTransport().apply {
            listing = MoveWebuiListing(
                listOf(
                    row("streaming", isStreaming = true),
                    row("active", activeStreamId = "stream-9"),
                    row("idle"),
                ),
            )
        }

        assertEquals(listOf("streaming", "active"), MoveToHermesScan.run(transport, listOf("default")).running)
    }

    @Test
    fun `the webui list is read once and repeated ids are dropped`() = runTest {
        val transport = FakeMoveTransport().apply {
            listing = MoveWebuiListing(listOf(row("chat-1", title = "first"), row("chat-1", title = "second")))
        }

        val result = MoveToHermesScan.run(transport, listOf("default"))

        assertEquals(1, transport.listingReads)
        assertEquals("first", result.entries.single().chat.title)
    }

    @Test
    fun `a legacy row without a profile is the root profile`() = runTest {
        val transport = FakeMoveTransport().apply {
            listing = MoveWebuiListing(listOf(row("chat-1", profile = null)))
        }

        assertEquals("default", MoveToHermesScan.run(transport, listOf("default")).entries.single().chat.profile)
    }

    @Test
    fun `a scan sends at most four requests per server at once`() = runTest {
        val transport = FakeMoveTransport(latencyMillis = 25).apply {
            listing = MoveWebuiListing(listOf(row("chat-1")))
            listOf("a", "b", "c", "d", "e", "f").forEach { profile ->
                pages[profile] = listOf(MoveHermesScanPage(ids = emptyList(), total = 0))
            }
        }

        MoveToHermesScan.run(transport, listOf("a", "b", "c", "d", "e", "f"))

        assertTrue("in flight was ${transport.maxInFlight}", transport.maxInFlight <= MoveToHermesRequests.PER_SERVER)
        assertEquals(6, transport.pageRequests.size)
    }

    @Test
    fun `progress counts each chat once however many profiles it is checked in`() = runTest {
        val transport = FakeMoveTransport().apply {
            listing = MoveWebuiListing(listOf(row("chat-1"), row("chat-2")))
            pages["default"] = listOf(MoveHermesScanPage(ids = emptyList(), total = 0))
            pages["work"] = listOf(MoveHermesScanPage(ids = emptyList(), total = 0))
        }
        val progress = mutableListOf<Pair<Int, Int>>()

        MoveToHermesScan.run(transport, listOf("default", "work")) { located, total -> progress += located to total }

        assertEquals(0 to 2, progress.first())
        assertEquals(2 to 2, progress.last())
    }

    @Test(expected = IllegalStateException::class)
    fun `an unreadable webui list fails the scan`() = runTest {
        val transport = FakeMoveTransport().apply { listingFails = true }

        MoveToHermesScan.run(transport, listOf("default"))
    }

    private class FakeMoveTransport(private val latencyMillis: Long = 0) : MoveToHermesReadTransport {
        var listing: MoveWebuiListing = MoveWebuiListing(emptyList())
        var listingFails = false
        var listingReads = 0
        val pages = mutableMapOf<String, List<MoveHermesScanPage>>()
        val rows = mutableMapOf<Pair<String, String>, MoveSessionSnapshot>()
        val prefixMatches = mutableMapOf<Pair<String, String>, String>()
        val failingPages = mutableSetOf<String>()
        val failingRows = mutableSetOf<Pair<String, String>>()
        val pageRequests = mutableListOf<Pair<String, Int>>()
        val rowRequests = mutableListOf<Pair<String, String>>()
        var maxInFlight = 0
        private val inFlight = AtomicInteger()

        override suspend fun webuiListing(): MoveWebuiListing {
            listingReads += 1
            if (listingFails) throw IllegalStateException("The server's chat list could not be read.")
            return listing
        }

        override suspend fun scanPage(profile: String, offset: Int, limit: Int): MoveHermesScanPage {
            pageRequests += profile to offset
            track()
            if (profile in failingPages) throw IllegalStateException("$profile listing failed.")
            val profilePages = pages[profile].orEmpty()
            val index = pageRequests.count { it.first == profile } - 1
            return profilePages.getOrElse(index) { MoveHermesScanPage(emptyList(), total = 0) }
        }

        override suspend fun sessionRow(profile: String, id: String): MoveRowLookup {
            rowRequests += profile to id
            track()
            val key = profile to id
            if (key in failingRows) return MoveRowLookup.Unreadable
            prefixMatches[key]?.let { return MoveRowLookup.Found(it) }
            return if (key in rows) MoveRowLookup.Found(id) else MoveRowLookup.Absent
        }

        override suspend fun snapshot(profile: String, id: String): MoveSnapshotRead =
            rows[profile to id]?.let { MoveSnapshotRead.Row(it) } ?: MoveSnapshotRead.Absent

        private suspend fun track() {
            val current = inFlight.incrementAndGet()
            if (current > maxInFlight) maxInFlight = current
            if (latencyMillis > 0) delay(latencyMillis)
            inFlight.decrementAndGet()
        }
    }

    private fun row(
        id: String,
        profile: String? = "default",
        title: String? = "Chat",
        isStreaming: Boolean = false,
        activeStreamId: String? = null,
    ) = MoveWebuiChatRow(id = id, profile = profile, title = title, isStreaming = isStreaming, activeStreamId = activeStreamId)
}
