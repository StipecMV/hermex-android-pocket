package com.uzairansar.hermex.core.model

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `GET /api/sessions/search` decoding (#252) — iOS `HermesSessionSearch`
 * (`HermesSessionPage.swift:172-192`): per-result tolerance, rooms dropped, no `results` = failure.
 */
class HermesSessionSearchTest {
    private fun decode(json: String) = Json.decodeFromString<HermesSessionSearch>(json)

    @Test
    fun aContentMatchKeepsItsMarkedSnippetAndMergesByLineageRoot() {
        val search = decode(
            """{"results":[{"session_id":"tip-1","lineage_root":"root-1","title":"Fix the parser",
               "snippet":"… >>>parser<<< …","role":"user","profile":"review","message_count":8}]}""",
        )

        val row = search.results.single()
        assertEquals("tip-1", row.rowId)
        assertEquals("root-1", row.identity)
        assertEquals("… >>>parser<<< …", row.contentSnippet)
        val summary = row.toSummary(defaultProfile = "default")
        assertEquals("Fix the parser", summary?.title)
        assertEquals("review", summary?.profile)
        assertEquals("root-1", summary?.hermes?.lineageRoot)
    }

    @Test
    fun anIdMatchHasNoContentSnippet() {
        val row = decode("""{"results":[{"session_id":"s","snippet":"repeats the preview"}]}""").results.single()

        assertNull(row.contentSnippet)
    }

    @Test
    fun aRoomSessionIsDroppedAndAnUnreadableSlotIsSkipped() {
        val search = decode(
            """{"results":[{"session_id":"room","title":"Group: sec-123"},
               {"session_id":{"nested":true}},
               {"session_id":"chat","title":"Kept"}]}""",
        )

        assertEquals(listOf("chat"), search.results.map { it.rowId })
    }

    @Test(expected = kotlinx.serialization.SerializationException::class)
    fun aReplyWithoutResultsIsAFailedReadNotAnEmptySearch() {
        decode("""{"error":"unknown route"}""")
    }

    @Test
    fun aBotChatRowCarriesItsProfileInTheTitle() {
        val row = decode("""{"results":[{"session_id":"bot","title":"Bot Chat","profile":"review"}]}""").results.single()

        assertEquals("Bot Chat · review", row.toSummary(defaultProfile = "default")?.title)
    }

    @Test
    fun theEmptyResultArrayStaysAnEmptySearch() {
        assertTrue(decode("""{"results":[]}""").results.isEmpty())
    }
}
