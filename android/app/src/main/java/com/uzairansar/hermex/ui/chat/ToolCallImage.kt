package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.core.model.ToolCall
import com.uzairansar.hermex.core.model.TranscriptMediaReference
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Ported 1:1 from iOS `ToolCallImage.swift` (v2.6.0, #1934): the image a successful tool call
 * looked at or created, read from its completion image path, arguments or result JSON.
 */
internal object ToolCallImage {
    private val resultImageKeys = listOf("image_path", "screenshot_path")
    private val resultLinkKeys = listOf("image_url", "url", "path", "image_path")
    private val argumentLinkKeys = listOf("image_url", "url", "path")

    private val shareableScreenshot = Regex(
        """\(shareable screenshot saved to (/[^\r\n]*?computer_use_[0-9a-f]{32}\.(?:png|jpe?g))\)""",
        RegexOption.IGNORE_CASE,
    )

    fun reference(toolCall: ToolCall, status: ToolCallLogStatus): TranscriptMediaReference? {
        if (status != ToolCallLogStatus.SUCCESS) return null

        val args = toolCall.args.orEmpty()
        val parsed = toolCall.preview?.let { ToolCallDisplayFormatter.parsedJSONValue(it) }
        val result = parsed as? JsonObject ?: JsonObject(emptyMap())
        val meta = result["meta"] as? JsonObject ?: JsonObject(emptyMap())

        val candidates = mutableListOf<JsonElement?>()
        candidates += toolCall.imagePath?.let { JsonPrimitive(it) }
        when (toolCall.name) {
            "vision_analyze" -> candidates += args["image_url"]
            "image_generate" -> {
                candidates += result["image"]
                candidates += meta["image"]
            }
        }
        if ((toolCall.name ?: "").lowercase().replace(" ", "_") == "computer_use") {
            val summary = toolCall.preview?.replace("\\/", "/")
            candidates += summary?.let { shareableScreenshot.find(it) }
                ?.groupValues
                ?.getOrNull(1)
                ?.let { JsonPrimitive(it) }
        }
        resultImageKeys.forEach { key ->
            candidates += result[key]
            candidates += meta[key]
        }
        resultLinkKeys.forEach { key -> candidates += result[key] }
        argumentLinkKeys.forEach { key -> candidates += args[key] }
        return candidates.asSequence().mapNotNull { image(it) }.firstOrNull()
    }

    private fun image(value: JsonElement?): TranscriptMediaReference? {
        if (value == null || value is JsonNull) return null
        val primitive = value as? JsonPrimitive ?: return null
        if (!primitive.isString) return null
        val trimmed = primitive.content.trim()
        if (trimmed.isEmpty() || trimmed.lowercase().startsWith("data:")) return null
        val reference = TranscriptMediaReference(trimmed)
        if (!reference.isRasterImageCandidate || reference.isExtensionlessRemoteMediaCandidate) return null
        return reference
    }
}
