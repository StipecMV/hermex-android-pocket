package com.uzairansar.hermex.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test

/**
 * The bounded escape memo ported from iOS `MarkdownMathLayoutCache` (b3395ace / #1628):
 * 240 entries, nothing above 100 000 characters, and the same result as the uncached pass.
 */
class MarkdownMathEscaperCacheTest {
    private val pricy = "a latte is \$4 and the tip is \$1"

    @Test
    fun repeatedTextIsServedFromTheMemo() {
        val first = MarkdownMathEscaper.escapeCurrencyDollars(pricy)
        val second = MarkdownMathEscaper.escapeCurrencyDollars(pricy)

        assertSame(first, second)
        assertEquals(MarkdownMathEscaper.escapeCurrencyDollarsUncached(pricy), second)
    }

    @Test
    fun unchangedStreamingTextKeepsItsEntry() {
        // A streaming reply re-renders the same prefix until the next token arrives; while
        // the text is unchanged the scan is not repeated.
        val prefix = "step 1: cost \$12"
        val first = MarkdownMathEscaper.escapeCurrencyDollars(prefix)

        assertSame(first, MarkdownMathEscaper.escapeCurrencyDollars(prefix))
        assertNotSame(first, MarkdownMathEscaper.escapeCurrencyDollars("$prefix and \$3 more"))
    }

    @Test
    fun oversizedBodySkipsTheMemoButEscapesTheSameWay() {
        val oversized = buildString {
            while (length <= MarkdownMathEscaper.MAX_CACHED_CHARACTER_COUNT) append("price \$9 ")
        }
        val first = MarkdownMathEscaper.escapeCurrencyDollars(oversized)
        val second = MarkdownMathEscaper.escapeCurrencyDollars(oversized)

        assertNotSame(first, second)
        assertEquals(first, second)
        assertEquals(MarkdownMathEscaper.escapeCurrencyDollarsUncached(oversized), second)
    }

    @Test
    fun textWithoutADollarIsReturnedUnchangedAndUnscanned() {
        val plain = "no maths here"

        assertEquals(plain, MarkdownMathEscaper.escapeCurrencyDollars(plain))
        // The guard returns the caller's own string, so a prose-only body costs no scan.
        assertSame(plain, MarkdownMathEscaper.escapeCurrencyDollars(plain))
    }

    @Test
    fun memoKeepsAtMostTheBoundEntryCount() {
        repeat(MarkdownMathEscaper.MAX_CACHED_ENTRIES + 10) { index ->
            MarkdownMathEscaper.escapeCurrencyDollars("row ${index % 7} costs \$$index")
        }
        // The first distinct body has been evicted, so it is rebuilt instead of reused.
        val oldest = "the oldest row costs \$1"
        val first = MarkdownMathEscaper.escapeCurrencyDollars(oldest)
        repeat(MarkdownMathEscaper.MAX_CACHED_ENTRIES) { index ->
            MarkdownMathEscaper.escapeCurrencyDollars("filler $index costs \$$index")
        }
        assertNotSame(first, MarkdownMathEscaper.escapeCurrencyDollars(oldest))
    }
}
