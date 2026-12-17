package com.uzairansar.hermex.ui.chat

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The prompt cache timer (#1919, iOS `PromptCacheClock` / `HermesChatTurnCoordinator.promptCache`):
 * the minute-by-minute countdown to cold, and the deadline read from every frame that carries one.
 */
class PromptCachePolicyTest {
    private fun frame(json: String): JsonObject = Json.parseToJsonElement(json) as JsonObject

    @Test
    fun `the clock steps once per minute until cold`() {
        val start = 1_790_000_000_000L
        val clock = PromptCacheClock(warmUntilMillis = start + 125_000L)
        val entries = mutableListOf(start)
        while (true) {
            val next = clock.nextChangeAfter(entries.last()) ?: break
            entries += next
        }

        assertEquals(
            listOf(
                PromptCacheState.Live(minutesLeft = 2),
                PromptCacheState.Live(minutesLeft = 1),
                PromptCacheState.Live(minutesLeft = 0),
                PromptCacheState.Cold,
            ),
            entries.map(clock::stateAt),
        )
        assertEquals(
            "the last tick still reads cold when it wakes slightly early",
            PromptCacheState.Cold,
            clock.stateAt(entries.last() - 100L),
        )
        assertEquals("0m", formatPromptCacheDuration(0))
        assertEquals("2m", formatPromptCacheDuration(2))
        assertEquals("1h 5m", formatPromptCacheDuration(65))
    }

    @Test
    fun `the deadline follows resume usage and cold frames`() {
        val warmUntilSeconds = 1_790_000_300.0
        assertEquals(
            PromptCacheReport.WarmUntil(1_790_000_300_000L),
            PromptCachePolicy.read(
                frame("""{"usage":{"calls":3,"cache_warm_until":$warmUntilSeconds}}"""),
            ),
        )

        assertNull(
            "a partial frame keeps the window",
            PromptCachePolicy.read(frame("""{"compression_count":1}""")),
        )
        assertNull(
            "an out-of-range end is ignored",
            PromptCachePolicy.read(frame("""{"prompt_cache_warm_until":1e300}""")),
        )
        assertEquals(
            PromptCacheReport.WarmUntil(0L),
            PromptCachePolicy.read(frame("""{"prompt_cache_warm_until":0}""")),
        )
        assertEquals(
            "a complete payload without a window means it is unknown",
            PromptCacheReport.Unknown,
            PromptCachePolicy.read(frame("""{"usage":{"calls":4}}""")),
        )
    }

    @Test
    fun `the top level deadline wins over the nested usage window`() {
        assertEquals(
            PromptCacheReport.WarmUntil(1_790_000_500_000L),
            PromptCachePolicy.read(
                frame("""{"prompt_cache_warm_until":1790000500,"usage":{"calls":1,"cache_warm_until":1790000100}}"""),
            ),
        )
        assertNull(PromptCachePolicy.read(null))
    }
}
