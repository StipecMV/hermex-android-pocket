package com.uzairansar.hermex.core.model

import com.uzairansar.hermex.core.network.HermesJson
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * iOS `1a586d28` (#1644/#404): a host stores a canonical send's photos as its own image notes, so
 * the transcript reads those notes as chips and keeps only what the user typed. These tests fail
 * on the code before the port: the notes stayed in the text and no chip was produced.
 */
class HermesReferencesTest {

    private val saved =
        "/home/u/.hermes/cache/documents/native-inputs/3fd6e6be/dashboard_20261111_194223_195f8b19_"
    private val windows =
        """C:\Users\u\.hermes\cache\documents\native-inputs\3fd6e6be\dashboard_20261111_194229_ad25ea0b_scan.png"""

    @Test
    fun `the hosts image notes become chips and the default caption is no text`() {
        val stored = listOf(
            // Native mode: the hint after the caption, with its `[screenshot]` line.
            "What is this?\n\n[Image attached at: ${saved}photo.png]\n[screenshot]",
            // Two photos, one on a Windows host, and the host's default caption for no text.
            "What do you see in this image?\n\n[Image attached at: ${saved}a.png]\n"
                + "[Image attached at: $windows]\n[screenshot]\n[screenshot]",
            // A document's context footer is saved ahead of the hints, so the hints lift first.
            "Read @file:/h/notes.txt\n\n--- Context Warnings ---\n"
                + "- @file:/h/notes.txt: path is outside the allowed workspace\n\n"
                + "[Image attached at: ${saved}b.png]\n[screenshot]",
            // Text mode: the notes before the typed caption.
            "[The user sent an image~ Here's what I can see:\nA red square.]\n"
                + "[If you need a closer look, use vision_analyze with image_url: ${saved}c.png ~]\n\nDescribe it",
        )

        val results = stored.map { HermesReferences.inContent(it) }

        assertEquals(listOf("What is this?", "", "Read @file:/h/notes.txt", "Describe it"), results.map { it.text })
        assertEquals(
            listOf(listOf("photo.png"), listOf("a.png", "scan.png"), listOf("b.png"), listOf("c.png")),
            results.map { result -> result.attachments.map { it.name } },
        )
        assertEquals(
            listOf(
                listOf("${saved}photo.png"),
                listOf("${saved}a.png", windows),
                listOf("${saved}b.png"),
                listOf("${saved}c.png"),
            ),
            results.map { result -> result.attachments.map { it.path } },
        )
        assertTrue(results.all { result -> result.attachments.all { it.isImage == true } })
    }

    @Test
    fun `text without references comes back as it is`() {
        val plain = "Email bob@example.com about [the plan]"

        val result = HermesReferences.inContent(plain)

        assertEquals(plain, result.text)
        assertEquals(emptyList<MessageAttachment>(), result.attachments)
    }

    @Test
    fun `titles drop image notes and fall back to the first photo name`() {
        val rows = listOf(
            // A preview flattens the hint; the title cuts it short.
            "What is this?  [Image attached at: /private/var/folders/sk/6..." to "What is this?",
            // A photo-only prompt shows its photo's name, as it does for a reference.
            "What do you see in this image?  [Image attached at: ${saved}cat.png] [screenshot]" to "cat.png",
            // Text mode's note cut before its path leaves nothing to show.
            "[The user sent an image~ Here's what I can see: A small red square on a white..." to null,
            ("@file:`/Users/someone/.hermes/attachments/" +
                "1b9d6bcd-bbfd-4b2d-9b5d-ab8dfbbd4bed-report.pdf`") to "report.pdf",
            "Summarize report.pdf @file:`/Users/someone/.hermes/attach..." to "Summarize report.pdf",
            "Email bob@example.com about [the plan]" to "Email bob@example.com about [the plan]",
        )

        for ((text, shown) in rows) {
            assertEquals(text, shown, HermesReferences.title(text))
        }
        assertNull(HermesReferences.title("   "))
    }

    @Test
    fun `a stored row decodes its image notes as chips and keeps the typed text`() {
        val content = "What is this?\n\n[Image attached at: ${saved}photo.png]\n[screenshot]"
        val row = buildJsonObject {
            put("role", "user")
            put("content", content)
        }.toString()

        val decoded = HermesJson.decodeFromString<ChatMessage>(row)

        assertEquals("What is this?", decoded.content)
        assertEquals(listOf("photo.png"), decoded.attachments?.map { it.name })
        assertEquals(listOf("${saved}photo.png"), decoded.attachments?.map { it.path })
        assertEquals(listOf(true), decoded.attachments?.map { it.isImage })
    }
}
