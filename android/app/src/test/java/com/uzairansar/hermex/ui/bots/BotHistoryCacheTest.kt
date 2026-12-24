package com.uzairansar.hermex.ui.bots

import java.io.File
import java.nio.file.Files
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The phone-local saved room history (#566 S2 residual, iOS `BotHistoryCache`,
 * `BotHistoryCache.swift:4-252`): per-server bounded room transcripts that the Bots search
 * reads beside the host's bot-chat search.
 */
class BotHistoryCacheTest {
    private val directory: File = Files.createTempDirectory("bot-history-test").toFile().also {
        it.deleteOnExit()
    }
    private var clock = 1_000_000L
    private val cache = BotHistoryCache(directory = directory, now = { clock })

    private val room = BotGroupRoom(
        id = "room-1",
        name = "Deploy room",
        members = listOf(BotGroupRoom.Member(id = "m1", profile = "ops", displayName = "Ops", handle = "ops")),
    )

    private fun userEvent(seq: Int, text: String) = BotRoomEvent(
        seq = seq,
        eventId = "user:$seq",
        kind = BotRoomEvent.KIND_MESSAGE_USER,
        payload = JsonObject(mapOf("text" to JsonPrimitive(text))),
        timestamp = seq.toDouble(),
    )

    private fun memberEvent(seq: Int, text: String, memberId: String = "m1") = BotRoomEvent(
        seq = seq,
        eventId = "member:$seq",
        kind = BotRoomEvent.KIND_MESSAGE_MEMBER,
        actor = JsonObject(mapOf("id" to JsonPrimitive(memberId))),
        payload = JsonObject(mapOf("text" to JsonPrimitive(text), "member_id" to JsonPrimitive(memberId))),
        timestamp = seq.toDouble(),
    )

    @Test
    fun savesRoomMessagesAndSearchesThemCaseInsensitively() {
        cache.appendRoom(
            serverKey = "server-a",
            room = room,
            events = listOf(
                userEvent(1, "Deploy the release"),
                memberEvent(2, "Please check the deploy log"),
                BotRoomEvent(seq = 3, kind = "turn.failed", payload = JsonObject(mapOf("text" to JsonPrimitive("deploy failed")))),
            ),
            cursor = 3,
            since = 0,
            receivedAtMillis = clock,
        )

        val hits = cache.search("server-a", "DEPLOY")
        assertEquals(2, hits.size)
        // Newest message first, and the non-message row is not saved.
        assertEquals("2", hits[0].message.id)
        assertEquals("Ops", hits[0].message.sender)
        assertEquals(BotRoomEvent.KIND_MESSAGE_MEMBER, hits[0].message.role)
        assertEquals("Deploy room", hits[0].snapshot.roomName)
        assertEquals("room-1", hits[0].snapshot.roomId)
        assertEquals("1", hits[1].message.id)
        assertEquals("You", hits[1].message.sender)
        assertEquals(BotRoomEvent.KIND_MESSAGE_USER, hits[1].message.role)

        assertTrue(cache.search("server-a", "   ").isEmpty())
        assertTrue(cache.search("server-a", "nothing-matches").isEmpty())
    }

    @Test
    fun excerptKeepsContextAroundTheMatchAndMarksTruncation() {
        val text = "a".repeat(120) + " needle " + "b".repeat(180)
        cache.appendRoom("server-a", room, listOf(userEvent(1, text)), cursor = 1, since = 0, receivedAtMillis = clock)

        val hit = cache.search("server-a", "needle").single()
        assertTrue("excerpt starts with an ellipsis", hit.excerpt.startsWith("…"))
        assertTrue("excerpt ends with an ellipsis", hit.excerpt.endsWith("…"))
        assertTrue(hit.excerpt.contains("needle"))
        assertTrue("55 characters kept before the match", hit.excerpt.length < text.length)
    }

    @Test
    fun historyIsKeyedPerServerAndFilteredByRoom() {
        cache.appendRoom("server-a", room, listOf(userEvent(1, "alpha secret")), cursor = 1, since = 0, receivedAtMillis = clock)
        cache.appendRoom(
            "server-b",
            room,
            listOf(userEvent(1, "beta secret")),
            cursor = 1,
            since = 0,
            receivedAtMillis = clock,
        )

        assertEquals(listOf("alpha secret"), cache.search("server-a", "secret").map { it.message.text })
        assertEquals(listOf("beta secret"), cache.search("server-b", "secret").map { it.message.text })
        assertTrue(cache.search("server-c", "secret").isEmpty())

        assertTrue(cache.search("server-a", "secret", roomIds = setOf("other-room")).isEmpty())
        assertEquals(1, cache.search("server-a", "secret", roomIds = setOf("room-1")).size)
    }

    @Test
    fun skipsDisbandedRoomsBadBoundsAndOversizedTexts() {
        cache.appendRoom("server-a", room, listOf(userEvent(1, "kept")), cursor = 1, since = 2, receivedAtMillis = clock)
        assertNull(cache.roomHistory("server-a", room.id))

        val disbanded = room.copy(disbanded = true)
        cache.appendRoom("server-a", disbanded, listOf(userEvent(1, "gone")), cursor = 1, since = 0, receivedAtMillis = clock)
        assertNull(cache.roomHistory("server-a", room.id))

        val huge = "x".repeat(BotHistoryCache.MAXIMUM_MESSAGE_BYTES + 1)
        cache.appendRoom(
            "server-a",
            room,
            listOf(userEvent(1, "kept"), userEvent(2, huge), memberEvent(3, "")),
            cursor = 3,
            since = 0,
            receivedAtMillis = clock,
        )
        assertEquals(listOf("kept"), cache.roomHistory("server-a", room.id)?.messages?.map { it.text })
    }

    @Test
    fun anOverlappingPageKeepsEarlierMessagesAndDeduplicatesBySequence() {
        cache.appendRoom(
            "server-a",
            room,
            listOf(userEvent(1, "one"), userEvent(2, "two")),
            cursor = 2,
            since = 0,
            receivedAtMillis = clock,
        )
        clock += 1_000
        cache.appendRoom(
            "server-a",
            room,
            listOf(userEvent(1, "one"), userEvent(2, "two"), userEvent(3, "three")),
            cursor = 3,
            since = 2,
            receivedAtMillis = clock,
        )

        val snapshot = cache.roomHistory("server-a", room.id)
        assertNotNull(snapshot)
        assertEquals(listOf("one", "two", "three"), snapshot!!.messages.map { it.text })
        assertEquals(3, snapshot.cursor)
        assertEquals(0, snapshot.earlierBoundary)
    }

    @Test
    fun keepsOnlyTheNewestMessagesOfARoomAndCapsHits() {
        val events = (1..520).map { userEvent(it, "message $it about deploy") }
        cache.appendRoom("server-a", room, events, cursor = 520, since = 0, receivedAtMillis = clock)

        val snapshot = cache.roomHistory("server-a", room.id)
        assertEquals(BotHistoryCache.MAXIMUM_MESSAGES, snapshot!!.messages.size)
        assertEquals(21, snapshot.messages.first().seq)
        assertEquals(520, snapshot.messages.last().seq)
        assertEquals(20, snapshot.earlierBoundary)

        val hits = cache.search("server-a", "deploy")
        assertEquals(BotHistoryCache.MAXIMUM_HITS, hits.size)
    }

    @Test
    fun historySurvivesANewInstanceAndExpiresAfterItsLifetime() {
        cache.appendRoom(
            "server-a",
            room,
            listOf(userEvent(1, "persisted message")),
            cursor = 1,
            since = 0,
            receivedAtMillis = clock,
        )

        val reloaded = BotHistoryCache(directory = directory, now = { clock })
        assertEquals(listOf("persisted message"), reloaded.search("server-a", "persisted").map { it.message.text })

        clock += BotHistoryCache.LIFETIME_MILLIS
        assertTrue(reloaded.search("server-a", "persisted").isEmpty())
        assertNull(reloaded.roomHistory("server-a", room.id))
    }

    @Test
    fun aCorruptFileDecodesTolerantlyAndIsReplacedOnTheNextSave() {
        directory.mkdirs()
        File(directory, "history.json").writeText("{not json")

        val corrupt = BotHistoryCache(directory = directory, now = { clock })
        assertTrue(corrupt.search("server-a", "anything").isEmpty())
        corrupt.appendRoom("server-a", room, listOf(userEvent(1, "fresh")), cursor = 1, since = 0, receivedAtMillis = clock)

        val reloaded = BotHistoryCache(directory = directory, now = { clock })
        assertEquals(listOf("fresh"), reloaded.search("server-a", "fresh").map { it.message.text })
    }

    @Test
    fun removingAServerForgetsOnlyItsOwnHistory() {
        cache.appendRoom("server-a", room, listOf(userEvent(1, "alpha")), cursor = 1, since = 0, receivedAtMillis = clock)
        cache.appendRoom("server-b", room, listOf(userEvent(1, "beta")), cursor = 1, since = 0, receivedAtMillis = clock)

        cache.removeServer("server-a")

        assertTrue(cache.search("server-a", "alpha").isEmpty())
        assertEquals(listOf("beta"), cache.search("server-b", "beta").map { it.message.text })
        assertFalse(File(directory, "history.json").readText().contains("alpha"))
    }

    @Test
    fun cursorOnlyRefreshesAreSavedAtMostEveryTenMinutes() {
        cache.appendRoom("server-a", room, listOf(userEvent(1, "steady")), cursor = 1, since = 0, receivedAtMillis = clock)
        clock += 1_000
        cache.appendRoom("server-a", room, listOf(userEvent(1, "steady")), cursor = 5, since = 1, receivedAtMillis = clock)

        val soon = BotHistoryCache(directory = directory, now = { clock })
        assertEquals(1, soon.roomHistory("server-a", room.id)?.cursor)

        clock += BotHistoryCache.CURSOR_ONLY_SAVE_INTERVAL_MILLIS
        cache.appendRoom("server-a", room, listOf(userEvent(1, "steady")), cursor = 9, since = 5, receivedAtMillis = clock)

        val later = BotHistoryCache(directory = directory, now = { clock })
        assertEquals(9, later.roomHistory("server-a", room.id)?.cursor)
    }

    @Test
    fun recorderAndSearcherBindTheServerKey() {
        val recorder = cache.recorder("server-a")
        kotlinx.coroutines.runBlocking {
            recorder.appendRoom(room, listOf(userEvent(1, "bound hit")), cursor = 1, since = 0, receivedAtMillis = clock)
            val hits = cache.searcher("server-a").search("bound", null)
            assertEquals(listOf("bound hit"), hits.map { it.message.text })
            assertTrue(cache.searcher("server-b").search("bound", null).isEmpty())
        }
    }
}