package com.uzairansar.hermex.core.model

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * iOS `HermesContextBreakdown` (`ContextWindowSnapshot.swift:135-168`, #1933): the host's
 * `session.context_breakdown` reply read tolerantly — bad rows dropped, missing labels/defaults
 * filled, and the window snapshot read from `context_used`/`context_max`.
 */
class HermesContextBreakdownTest {
    private fun breakdown(json: String): HermesContextBreakdown =
        HermesContextBreakdown.fromReply(Json.parseToJsonElement(json).jsonObject)

    @Test
    fun aCapturedReplyReadsItsCategoriesFilesEstimateAndSnapshot() {
        val reply = breakdown(
            """
            {
              "categories": [
                {"id": "system_prompt", "label": "System prompt", "tokens": 2596, "color": "#fff"},
                {"id": "tool_definitions", "label": "Tool definitions", "tokens": 7172},
                {"id": "subagent_definitions", "label": "Subagent definitions", "tokens": 1131},
                {"id": "conversation", "label": "Conversation", "tokens": 525}
              ],
              "context_estimated": true,
              "context_files": [
                {"label": "SOUL.md", "est_tokens": 167, "loaded": true, "path": "/fixture/path"}
              ],
              "context_max": 256000,
              "context_used": 11424,
              "estimated_total": 11424
            }
            """.trimIndent(),
        )

        assertEquals(listOf("system_prompt", "tool_definitions", "subagent_definitions", "conversation"), reply.categories.map { it.id })
        assertEquals(listOf("System prompt", "Tool definitions", "Subagent definitions", "Conversation"), reply.categories.map { it.label })
        assertEquals(11424, reply.categories.sumOf { it.tokens })
        assertEquals(11424, reply.estimatedTotal)
        assertEquals(listOf("SOUL.md"), reply.files.map { it.label })
        assertEquals(listOf(167), reply.files.map { it.tokens })
        assertEquals(listOf(true), reply.files.map { it.isLoaded })
        assertTrue(reply.isEstimated)
        assertEquals(11424, reply.snapshot?.tokensUsed)
        assertEquals(256000, reply.snapshot?.contextLength)
    }

    @Test
    fun aReplyWithoutAnEstimateSumsItsCategories() {
        val reply = breakdown(
            """{"categories":[{"id":"a","tokens":100},{"id":"b","tokens":250}]}""",
        )

        assertEquals(350, reply.estimatedTotal)
        assertFalse(reply.isEstimated)
    }

    @Test
    fun malformedRowsAreDroppedAndDefaultsAreRead() {
        val reply = breakdown(
            """
            {
              "categories": [
                {"id": "", "tokens": 10},
                {"id": "missing-tokens"},
                {"id": "negative", "tokens": -1},
                {"label": "No id", "tokens": 20},
                {"id": "fallback-label", "label": "", "tokens": 30},
                {"id": "kept", "label": "Kept", "tokens": 40}
              ],
              "context_files": [
                {"label": "", "est_tokens": 10},
                {"est_tokens": 10},
                {"label": "Unknown.md"},
                {"label": "Skipped.md", "est_tokens": -5, "loaded": false}
              ]
            }
            """.trimIndent(),
        )

        assertEquals(listOf("fallback-label" to "fallback-label", "kept" to "Kept"), reply.categories.map { it.id to it.label })
        assertEquals(70, reply.estimatedTotal)
        assertEquals(listOf(0, 1), reply.files.map { it.id })
        assertEquals(listOf("Unknown.md", "Skipped.md"), reply.files.map { it.label })
        assertEquals(listOf(0, 0), reply.files.map { it.tokens })
        assertEquals(listOf(true, false), reply.files.map { it.isLoaded })
    }

    @Test
    fun anUnrunSessionHasNoContextWindow() {
        val reply = breakdown(
            """{"categories":[],"context_estimated":false,"context_max":0,"context_used":0,"estimated_total":0}""",
        )

        assertTrue(reply.categories.isEmpty())
        assertTrue(reply.files.isEmpty())
        assertNull(reply.snapshot)
        assertFalse(reply.isEstimated)
    }

    @Test
    fun aMissingContextWindowSizeHasNoSnapshot() {
        assertNull(breakdown("""{"context_used":5000,"context_max":0}""").snapshot)
        assertNull(breakdown("""{"context_used":5000}""").snapshot)
        assertNull(breakdown("""{"context_max":100000}""").snapshot)
        val onlySize = breakdown("""{"context_used":5000,"context_max":100000,"input":1200,"output":300}""")
        assertEquals(5000, onlySize.snapshot?.lastPromptTokens)
        assertEquals(100000, onlySize.snapshot?.contextLength)
        assertEquals(1200, onlySize.snapshot?.inputTokens)
        assertEquals(300, onlySize.snapshot?.outputTokens)
    }
}
