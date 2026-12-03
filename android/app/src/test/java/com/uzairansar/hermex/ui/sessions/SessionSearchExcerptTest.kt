package com.uzairansar.hermex.ui.sessions

import com.uzairansar.hermex.core.model.SessionSearchResponse
import com.uzairansar.hermex.core.network.HermesJson
import kotlinx.serialization.decodeFromString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * iOS 2.2.0 `SessionSearchExcerpt.swift`: the excerpt's own normalisation, its `>>>`/`<<<`
 * snippet marks, and the query bolding a row applies when the host marked nothing.
 */
class SessionSearchExcerptTest {

    @Test
    fun `serialized json escapes collapse into one readable line`() {
        val excerpt = SessionSearchExcerpt.fromText(
            "...0% /\\n---\\nRAM: 8.0 GB\", \"exit_code\": 0,...",
            query = "ram",
        )

        assertEquals("...0% / --- RAM: 8.0 GB\", \"exit_code\": 0,...", excerpt.text)
    }

    @Test
    fun `carriage return tab and crlf escapes each become one space`() {
        val excerpt = SessionSearchExcerpt.fromText(
            "a\\r\\nb\\rc\\td\\n e",
            query = "",
        )

        assertEquals("a b c d e", excerpt.text)
    }

    @Test
    fun `runs of whitespace collapse and the line is trimmed`() {
        val excerpt = SessionSearchExcerpt.fromText(
            "\n\n  two   lines\t\tapart  \n",
            query = "",
        )

        assertEquals("two lines apart", excerpt.text)
    }

    @Test
    fun `the host's own ellipsis is kept and never re-added`() {
        val excerpt = SessionSearchExcerpt.fromText(
            "...before MATCH after...",
            query = "match",
        )

        assertEquals("...before MATCH after...", excerpt.text)
        assertEquals(
            listOf(
                SessionSearchExcerpt.Span("...before ", false),
                SessionSearchExcerpt.Span("MATCH", true),
                SessionSearchExcerpt.Span(" after...", false),
            ),
            excerpt.highlighted,
        )
    }

    @Test
    fun `matching is case insensitive and bolds every non-overlapping hit`() {
        val excerpt = SessionSearchExcerpt.fromText("Needle here, NEEDLE there", query = "needle")

        assertEquals(
            listOf(
                SessionSearchExcerpt.Span("Needle", true),
                SessionSearchExcerpt.Span(" here, ", false),
                SessionSearchExcerpt.Span("NEEDLE", true),
                SessionSearchExcerpt.Span(" there", false),
            ),
            excerpt.highlighted,
        )
    }

    @Test
    fun `an empty query bolds nothing and keeps the excerpt whole`() {
        val excerpt = SessionSearchExcerpt.fromText("plain preview", query = "")

        assertEquals(listOf(SessionSearchExcerpt.Span("plain preview", false)), excerpt.highlighted)
    }

    @Test
    fun `a query the server matched but redaction removed leaves the excerpt plain`() {
        val excerpt = SessionSearchExcerpt.fromText("nothing to bold here", query = "secret")

        assertEquals(listOf(SessionSearchExcerpt.Span("nothing to bold here", false)), excerpt.highlighted)
        assertFalse(excerpt.highlighted.any { it.isMatch })
    }

    @Test
    fun `a matched range keeps the excerpt's own spelling not the query's`() {
        val excerpt = SessionSearchExcerpt.fromText("Total: 42 items", query = "TOTAL")

        assertEquals(
            listOf(
                SessionSearchExcerpt.Span("Total", true),
                SessionSearchExcerpt.Span(": 42 items", false),
            ),
            excerpt.highlighted,
        )
    }

    @Test
    fun `hermes snippet marks are hidden and the marked span is bolded`() {
        val excerpt = SessionSearchExcerpt.fromHermesSnippet(
            "found >>>the needle<<< in the haystack",
            query = "needle",
        )

        assertEquals("found the needle in the haystack", excerpt.text)
        assertEquals(
            listOf(
                SessionSearchExcerpt.Span("found ", false),
                SessionSearchExcerpt.Span("the needle", true),
                SessionSearchExcerpt.Span(" in the haystack", false),
            ),
            excerpt.highlighted,
        )
    }

    @Test
    fun `a hermes snippet without marks bolds the query like a server excerpt`() {
        val excerpt = SessionSearchExcerpt.fromHermesSnippet("plain needle text", query = "needle")

        assertEquals("plain needle text", excerpt.text)
        assertEquals(
            listOf(
                SessionSearchExcerpt.Span("plain ", false),
                SessionSearchExcerpt.Span("needle", true),
                SessionSearchExcerpt.Span(" text", false),
            ),
            excerpt.highlighted,
        )
    }

    @Test
    fun `a stray closing mark only ends the bolding and never shows`() {
        val excerpt = SessionSearchExcerpt.fromHermesSnippet("<<<after only", query = "after")

        assertEquals("after only", excerpt.text)
        assertEquals(listOf(SessionSearchExcerpt.Span("after only", false)), excerpt.highlighted)
    }

    @Test
    fun `a trailing marker leaves no empty visible run`() {
        val excerpt = SessionSearchExcerpt.fromHermesSnippet(">>>hit<<<", query = "hit")

        assertEquals("hit", excerpt.text)
        assertEquals(listOf(SessionSearchExcerpt.Span("hit", true)), excerpt.highlighted)
    }

    @Test
    fun `snippet escapes normalise before the marks are parsed`() {
        val excerpt = SessionSearchExcerpt.fromHermesSnippet("a\\n>>>b<<<\\tc", query = "b")

        assertEquals("a b c", excerpt.text)
        assertTrue(excerpt.highlighted.single { it.isMatch }.text == "b")
    }

    @Test
    fun `the search response carries match_preview into the summary`() {
        val response = HermesJson.decodeFromString<SessionSearchResponse>(
            """{"sessions":[{"session_id":"s1","match_type":"content","match_preview":"...needle..."}]}""",
        )

        assertEquals("...needle...", response.sessions?.single()?.matchPreview)
    }
}
