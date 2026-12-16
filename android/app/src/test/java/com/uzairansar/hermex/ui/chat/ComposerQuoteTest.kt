package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.core.network.HermesJson
import java.util.UUID
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Port of iOS `ComposerQuoteTests` (`HermesMobileTests/ComposerChipTests.swift`, v2.2.0) and
 * the quote persistence/selection rules of issue #337.
 */
class ComposerQuoteTest {
    @Test
    fun formatterPreservesFullPassagesAndOrderAsMarkdownBlockquotes() {
        val quotes = listOf(
            ComposerQuote(text = "First line\n\nThird line"),
            ComposerQuote(text = "Repeated"),
            ComposerQuote(text = "Repeated"),
        )

        assertEquals(
            "> First line\n>\n> Third line\n\n> Repeated\n\n> Repeated\n\nWhat does this mean?",
            ComposerQuoteMessageFormatter.message(text = "What does this mean?", quotes = quotes),
        )
    }

    @Test
    fun formatterAllowsAQuoteOnlyMessage() {
        assertEquals(
            "> Keep trailing space ",
            ComposerQuoteMessageFormatter.message(
                text = "",
                quotes = listOf(ComposerQuote(text = "Keep trailing space ")),
            ),
        )
    }

    @Test
    fun previewCollapsesWhitespaceAndTruncatesToSeventyTwoCharacters() {
        assertEquals(
            "First line Second line",
            ComposerQuote(text = "  First line\n\nSecond   line  ").preview,
        )
        val seventyTwo = "a".repeat(72)
        assertEquals(seventyTwo, ComposerQuote(text = seventyTwo).preview)
        val seventyThree = "a".repeat(73)
        assertEquals("a".repeat(71) + "…", ComposerQuote(text = seventyThree).preview)
    }

    @Test
    fun persistenceRoundTripsQuotesAndDropsMalformedRecords() {
        val quotes = listOf(
            ComposerQuote(id = UUID.randomUUID().toString(), text = "First line\nSecond line"),
            ComposerQuote(id = UUID.randomUUID().toString(), text = "Repeated"),
            ComposerQuote(id = UUID.randomUUID().toString(), text = "Repeated"),
        )
        val encoded = ComposerQuotePersistence.encode(quotes)
        assertEquals(quotes, ComposerQuotePersistence.decode(encoded))

        val state = PersistedChatPendingState(draft = "draft", quotes = encoded)
        val decodedState = HermesJson.decodeFromString<PersistedChatPendingState>(
            HermesJson.encodeToString(state),
        )
        assertEquals(state, decodedState)
        assertEquals(quotes, ComposerQuotePersistence.decode(decodedState.quotes))
    }

    @Test
    fun persistenceDropsEachMalformedQuoteWithoutDiscardingTheRest() {
        val goodId = UUID.randomUUID().toString()
        val records = Json.parseToJsonElement(
            """
            [
              {"id": "$goodId", "text": "Keep"},
              {"id": "not-a-uuid", "text": "Bad id"},
              {"id": "${UUID.randomUUID()}", "text": ""},
              {"id": "${UUID.randomUUID()}"},
              {"text": "No id"},
              "not an object",
              {"id": "${UUID.randomUUID()}", "text": 42}
            ]
            """.trimIndent(),
        ) as kotlinx.serialization.json.JsonArray

        val decoded = ComposerQuotePersistence.decode(records)

        assertEquals(listOf(ComposerQuote(id = goodId, text = "Keep")), decoded)
    }

    @Test
    fun draftContentIsEmptyOnlyWithoutTextAndQuotes() {
        assertTrue(ComposerDraftContent.empty.isEmpty)
        assertFalse(ComposerDraftContent("text", emptyList()).isEmpty)
        assertFalse(ComposerDraftContent("", listOf(ComposerQuote(text = "quote"))).isEmpty)
    }

    @Test
    fun selectionActionTakesTheExactSelectedPassage() {
        assertEquals(
            "  First line\nSecond line  ",
            ResponseSelectionAction.selectedPassage("  First line\nSecond line  ", 0, 26),
        )
        assertEquals("line", ResponseSelectionAction.selectedPassage("First line", 10, 6))
        assertNull(ResponseSelectionAction.selectedPassage("First line", 3, 3))
        assertNull(ResponseSelectionAction.selectedPassage("First line", -1, 3))
        assertNull(ResponseSelectionAction.selectedPassage("First line", 0, 99))
        assertNull(ResponseSelectionAction.selectedPassage(null, 0, 1))
        assertTrue(ResponseSelectionAction.offersAskHermex(hasComposer = true, hasSelection = true))
        assertFalse(ResponseSelectionAction.offersAskHermex(hasComposer = false, hasSelection = true))
        assertFalse(ResponseSelectionAction.offersAskHermex(hasComposer = true, hasSelection = false))
    }

    @Test
    fun quoteOnlyDraftIsSendableAndQuotesDoNotWaitForReconnect() {
        assertTrue(ComposerSendAvailabilityPolicy.hasSendableContent("", 0, quoteCount = 1))
        assertFalse(ComposerSendAvailabilityPolicy.hasSendableContent("", 0, quoteCount = 0))
        assertFalse(
            ChatWaitingSendPolicy.holdsForConnection(
                isViewingCachedData = true,
                isStreaming = false,
                hasAttachments = false,
                hasWaitingSend = false,
                draft = "Question",
                isSlashCommand = false,
                hasQuotes = true,
            ),
        )
    }

    @Test
    fun quotesClearOnConsumedSendAndReturnOnFailedSend() {
        val quote = ComposerQuote(text = "Keep this quote")
        assertEquals(
            emptyList<ComposerQuote>(),
            quotesAfterConsuming("Question", "Question", listOf(quote)),
        )
        assertEquals(
            listOf(quote),
            quotesAfterConsuming("Newer draft", "Question", listOf(quote)),
        )
        assertEquals(
            listOf(quote),
            quotesAfterReturnedSend("", listOf(quote), emptyList()),
        )
        val newerQuote = ComposerQuote(text = "Newer quote")
        assertEquals(
            listOf(quote, newerQuote),
            quotesAfterReturnedSend(
                "typed while sending",
                listOf(quote),
                listOf(newerQuote),
            ),
        )
    }
}
