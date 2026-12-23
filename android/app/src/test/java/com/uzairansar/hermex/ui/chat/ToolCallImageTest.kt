package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.core.model.ChatMessage
import com.uzairansar.hermex.core.model.PersistedToolCall
import com.uzairansar.hermex.core.model.ToolCall
import com.uzairansar.hermex.core.model.ToolCallGroupResolver
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Ported expectations from iOS `ToolCallImageTests.swift` (v2.6.0, #1934). */
class ToolCallImageTest {

    @Test
    fun aStoredVisionAnalyzeRowShowsTheImageItLookedAt() {
        val messages = listOf(
            ChatMessage(role = "user", content = "Look at /fixture/workspace/shot.png"),
            ChatMessage(role = "assistant", content = "Let me look at it."),
            ChatMessage(role = "tool", content = "{\"success\":true,\"analysis\":\"OK.\"}", toolCallId = "call_2"),
        )
        val groups = ToolCallGroupResolver.groups(
            messages = messages,
            messagesOffset = 0,
            persistedToolCalls = listOf(
                PersistedToolCall(
                    name = "vision_analyze",
                    snippet = "{\"success\":true,\"analysis\":\"OK.\"}",
                    tid = "call_2",
                    assistantMsgIdx = 1,
                    args = mapOf("image_url" to JsonPrimitive("/fixture/workspace/shot.png")),
                ),
            ),
        )
        val toolCall = groups.single().tools.single()

        assertNull(toolCall.imagePath)
        assertEquals("/fixture/workspace/shot.png", reference(toolCall)?.rawReference)
    }

    @Test
    fun aStoredComputerUseRowShowsItsShareableScreenshot() {
        val path = "/home/user/.hermes/cache/computer_use/computer_use_0123456789abcdef0123456789abcdef.png"
        val content = """
            [{"type":"text","text":"capture mode=som 1280x800\n3 interactable element(s):\n  (shareable screenshot saved to $path)"},
             {"type":"image_url","image_url":{"url":"data:image/png;base64,AAAA"}}]
        """.trimIndent()
        val toolCall = ToolCall(
            name = "computer_use",
            preview = content,
            args = mapOf("action" to JsonPrimitive("capture")),
        )

        assertEquals(path, reference(toolCall)?.rawReference)
    }

    @Test
    fun aCompletionImagePathWinsForACallThatCreatedAnImage() {
        val toolCall = ToolCall(
            name = "image_generate",
            preview = "{\"image\":\"/result/shot.png\"}",
            imagePath = "/completion/shot.png",
        )

        assertEquals("/completion/shot.png", reference(toolCall)?.rawReference)
    }

    @Test
    fun resultAndMetaImagesResolveForImageGenerate() {
        val fromResult = ToolCall(
            name = "image_generate",
            preview = "{\"image\":\"/result/shot.png\"}",
        )
        val fromMeta = ToolCall(
            name = "image_generate",
            preview = "{\"meta\":{\"image\":\"/meta/shot.webp\"}}",
        )

        assertEquals("/result/shot.png", reference(fromResult)?.rawReference)
        assertEquals("/meta/shot.webp", reference(fromMeta)?.rawReference)
    }

    @Test
    fun readingASourceFileShowsNoImage() {
        val toolCall = ToolCall(
            name = "read_file",
            preview = "print(1)",
            args = mapOf("path" to JsonPrimitive("/srv/app/main.py")),
        )

        assertNull(reference(toolCall))
    }

    @Test
    fun aFailedCallShowsNoImage() {
        val toolCall = ToolCall(
            name = "vision_analyze",
            preview = "{\"success\": false, \"error\": \"unreadable\"}",
            args = mapOf("image_url" to JsonPrimitive("/srv/shot.png")),
            isError = true,
            imagePath = "/srv/shot.png",
        )

        assertNull(reference(toolCall))
    }

    @Test
    fun aDataUrlOrExtensionlessRemoteImageIsNotShown() {
        val dataUrl = ToolCall(name = "vision_analyze", args = mapOf("image_url" to JsonPrimitive("data:image/png;base64,AAAA")))
        val extensionless = ToolCall(name = "image_generate", preview = "{\"image\":\"https://example.com/image\"}")

        assertNull(reference(dataUrl))
        assertNull(reference(extensionless))
    }

    private fun reference(toolCall: ToolCall) =
        ToolCallSummaryFormatter.row(toolCall, isLive = false)?.let { row ->
            ToolCallImage.reference(toolCall, row.status)
        }
}
