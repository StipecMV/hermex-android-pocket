package com.uzairansar.hermex.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Test

/** Ports the iOS `ReasoningSummaryFormatter` rules (`ReasoningSummaryFormatter.swift`). */
class ReasoningSummaryFormatterTest {
    @Test
    fun summaryStripsLeadingMarkersAndInlineMarkup() {
        val text = "## Heading\n> a **bold** line with `code` and [label](https://x.test)"
        assertEquals("Heading a bold line with code and label", ReasoningSummaryFormatter.summary(text))
    }

    @Test
    fun summaryKeepsLiteralStarBetweenWords() {
        assertEquals("2 * 3 and 2*3", ReasoningSummaryFormatter.summary("2 * 3 and 2*3"))
    }

    @Test
    fun summaryCollapsesNewlinesToSingleSpaces() {
        assertEquals("one two three", ReasoningSummaryFormatter.summary("one\n\ntwo\nthree"))
    }

    @Test
    fun summaryCutsPastEightyCharactersWithEllipsis() {
        val summary = ReasoningSummaryFormatter.summary("a".repeat(120))
        assertEquals(80, summary.removeSuffix("...").length)
        assertEquals("...", summary.takeLast(3))
    }

    @Test
    fun latestThoughtPrefersNewestBoldHeading() {
        val text = "**First** heading paragraph.\n\n**Second** heading is newer."
        assertEquals("Second", ReasoningSummaryFormatter.latestThought(text))
    }

    @Test
    fun latestThoughtKeepsInlineCodeStarsInsideAHeading() {
        assertEquals(
            "Inspecting **kwargs handling",
            ReasoningSummaryFormatter.latestThought("**Inspecting `**kwargs` handling**"),
        )
        assertEquals(
            "Inspecting **kwargs handling",
            ReasoningSummaryFormatter.latestThought("**Inspecting ```**kwargs``` handling**"),
        )
    }

    @Test
    fun latestThoughtFallsBackToFirstSentenceOfNewestParagraph() {
        val text = "old paragraph\n\nNewest sentence here. A second one."
        assertEquals("Newest sentence here.", ReasoningSummaryFormatter.latestThought(text))
    }

    @Test
    fun latestThoughtKeepsDottedVersionsWhole() {
        assertEquals("Upgraded to v1.2 now.", ReasoningSummaryFormatter.latestThought("Upgraded to v1.2 now. Then more."))
    }

    @Test
    fun latestThoughtReadsOnlyTheTail() {
        val text = "x".repeat(3000) + "\n\nNewest sentence."
        assertEquals("Newest sentence.", ReasoningSummaryFormatter.latestThought(text))
    }
}
