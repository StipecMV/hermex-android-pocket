package com.uzairansar.hermex.ui.chat

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.math.floor

/**
 * Ported 1:1 from iOS `ToolCallDisplayFormatter.swift` (v2.2.0).
 *
 * What a tool card shows when opened: sorted argument rows and a readable result body,
 * unwrapping JSON envelopes, terminal output, escaped previews and up to three levels of
 * JSON-in-a-string encoding.
 */
internal data class ToolCallDisplayContent(
    val argumentRows: List<ToolCallArgumentDisplay>,
    val result: ToolCallResultDisplay?,
    /** An edit's change, drawn above the arguments it did not replace. */
    val diff: ToolCallDiff? = null,
)

internal data class ToolCallArgumentDisplay(
    val key: String,
    val value: String,
)

internal data class ToolCallResultDisplay(
    val title: String,
    val text: String,
    val isMonospaced: Boolean,
)

internal object ToolCallDisplayFormatter {

    private val TERMINAL_TOOLS = listOf("terminal", "shell", "bash", "zsh", "command", "exec")

    private val PREFERRED_KEYS = listOf(
        "result",
        "results",
        "preview",
        "content",
        "text",
        "message",
        "summary",
        "data",
        "items",
    )

    private val TERMINAL_KEYS = setOf("output", "stdout", "stderr", "exit_code", "exitCode", "error")

    fun content(toolCall: com.uzairansar.hermex.core.model.ToolCall): ToolCallDisplayContent =
        ToolCallDisplayContent(
            argumentRows = argumentRows(toolCall.args),
            result = resultDisplay(toolCall.preview, toolCall.name ?: toolCall.function?.name),
        )

    /**
     * What an opened row draws. An edit's diff stands in for the arguments it was built from,
     * and for the result when the result was its source or was cut off. `content(for:)` stays
     * whole, since long-press copies all of it.
     */
    fun openedContent(forToolCall: com.uzairansar.hermex.core.model.ToolCall): ToolCallDisplayContent {
        val content = content(forToolCall)
        val diff = ToolCallDiff.resolve(forToolCall) ?: return content
        return ToolCallDisplayContent(
            argumentRows = content.argumentRows.filter { it.key !in diff.consumedArgumentKeys },
            result = if (diff.hidesResult) null else content.result,
            diff = diff,
        )
    }

    /**
     * Whether a JSON result envelope reports failure: an `error` value, or a non-zero `exit_code`.
     * `false` when the envelope has neither signal or a zero exit code; `null` when the preview is
     * not an object envelope at all.
     */
    fun envelopeReportsFailure(preview: String?): Boolean? {
        val text = nonEmpty(preview) ?: return null
        val element = parsedJSONValue(text) as? JsonObject ?: return null

        if (errorText(element["error"]) != null) return true
        val code = exitCode(element["exit_code"] ?: element["exitCode"])
        if (code != null) return code != 0L
        return false
    }

    fun argumentRows(args: Map<String, JsonElement>?): List<ToolCallArgumentDisplay> =
        (args ?: emptyMap())
            .toSortedMap()
            .map { (key, value) -> ToolCallArgumentDisplay(key = key, value = value.toolDisplayText) }

    fun resultDisplay(preview: String?, toolName: String?): ToolCallResultDisplay? {
        val text = nonEmpty(preview) ?: return null
        val parsedValue = parsedJSONValue(text)
        val parsedText = parsedValue?.let { readableResultText(it, toolName) }
        val resultText = nonEmpty(parsedText) ?: text
        return ToolCallResultDisplay(
            title = "Result",
            text = resultText,
            isMonospaced = isTerminalTool(toolName) || resultText.contains("\n") || parsedText != null,
        )
    }

    private fun readableResultText(value: JsonElement, toolName: String?): String? = when {
        value is JsonNull -> null
        value.isJsonString() -> nonEmpty(normalizedDisplayString(value.jsonString()))
        value.isJsonNumber() || value.isJsonBool() -> value.inlineDisplayText
        value is JsonObject -> {
            if (isTerminalTool(toolName)) {
                terminalEnvelopeText(value, toolName)?.let { return it }
            }
            commonEnvelopeText(value, toolName, includeObjectFallback = false)?.let { return it }
            terminalEnvelopeText(value, toolName)
                ?: commonEnvelopeText(value, toolName, includeObjectFallback = true)
        }
        value is JsonArray -> value.toolDisplayText
        else -> null
    }

    private fun terminalEnvelopeText(objectValue: JsonObject, toolName: String?): String? {
        if (!isTerminalTool(toolName) && objectValue.keys.none { it in TERMINAL_KEYS }) return null

        val sections = mutableListOf<String>()
        firstNonEmptyString(listOf("output", "stdout"), objectValue)?.let { sections.add(it) }
        nonEmptyString(objectValue["stderr"])?.let { sections.add(it) }
        errorText(objectValue["error"])?.let { sections.add("Error: $it") }
        exitCode(objectValue["exit_code"] ?: objectValue["exitCode"])?.let { code ->
            if (code != 0L || sections.isEmpty()) sections.add("Exit code: $code")
        }
        return nonEmpty(sections.joinToString("\n"))
    }

    private fun commonEnvelopeText(
        objectValue: JsonObject,
        toolName: String?,
        includeObjectFallback: Boolean = true,
    ): String? {
        for (key in PREFERRED_KEYS) {
            val value = objectValue[key] ?: continue
            val text = readableEnvelopeValue(value, toolName) ?: continue
            return text
        }
        errorText(objectValue["error"])?.let { return "Error: $it" }
        if (!includeObjectFallback) return null
        return if (objectValue.isEmpty()) null else objectValue.toolDisplayText
    }

    private fun readableEnvelopeValue(value: JsonElement, toolName: String?): String? = when {
        value is JsonNull -> null
        value.isJsonString() -> {
            val normalized = normalizedDisplayString(value.jsonString())
            val parsed = parsedJSONValue(normalized)
            if (parsed != null) {
                readableResultText(parsed, toolName)?.let { return it }
            }
            nonEmpty(normalized)
        }
        value.isJsonNumber() || value.isJsonBool() -> value.inlineDisplayText
        value is JsonObject -> readableResultText(value, toolName) ?: value.toolDisplayText
        value is JsonArray -> readableTextArrayValue(value) ?: value.toolDisplayText
        else -> null
    }

    private fun readableTextArrayValue(value: JsonArray): String? {
        if (value.isEmpty()) return null
        val texts = value.map { item ->
            val obj = item as? JsonObject ?: return null
            nonEmptyString(obj["text"])
                ?: nonEmptyString(obj["content"])
                ?: nonEmptyString(obj["message"])
                ?: return null
        }
        if (texts.isEmpty()) return null
        return nonEmpty(texts.joinToString("\n"))
    }

    private fun firstNonEmptyString(keys: List<String>, objectValue: JsonObject): String? {
        for (key in keys) {
            nonEmptyString(objectValue[key])?.let { return it }
        }
        return null
    }

    private fun nonEmptyString(value: JsonElement?): String? {
        if (value == null || value is JsonNull) return null
        return when {
            value.isJsonString() -> nonEmpty(normalizedDisplayString(value.jsonString()))
            value.isJsonNumber() || value.isJsonBool() -> value.inlineDisplayText
            value is JsonObject || value is JsonArray -> nonEmpty(value.toolDisplayText)
            else -> null
        }
    }

    private fun errorText(value: JsonElement?): String? {
        if (value == null || value is JsonNull) return null
        return nonEmptyString(value)
    }

    fun exitCode(value: JsonElement?): Long? {
        if (value == null || value is JsonNull) return null
        val primitive = value as? JsonPrimitive ?: return null
        if (primitive.isString) {
            return primitive.content.trim().toLongOrNull()
        }
        if (primitive.isJsonBool()) return null
        val number = primitive.content.toDoubleOrNull() ?: return null
        if (!number.isFinite()) return null
        val truncated = if (number >= 0) floor(number) else -floor(-number)
        if (truncated < Long.MIN_VALUE.toDouble() || truncated > Long.MAX_VALUE.toDouble()) return null
        return truncated.toLong()
    }

    /**
     * The preview as JSON, tolerating escaped quotes and up to three levels of JSON-in-a-string
     * encoding. Null for plain text and cut-off JSON.
     */
    fun parsedJSONValue(text: String): JsonElement? {
        for (candidate in jsonCandidates(text)) {
            val value = decodedJSONValue(candidate) ?: continue
            return unwrappedNestedJSONValue(value)
        }
        return null
    }

    private fun jsonCandidates(text: String): List<String> {
        val trimmed = text.trim()
        val candidates = mutableListOf(trimmed)

        if (trimmed.contains("\\\"")) {
            val normalizedQuotes = trimmed.replace("\\\"", "\"")
            if (normalizedQuotes != trimmed) candidates.add(normalizedQuotes)
        }

        val decodedString = runCatching { Json.parseToJsonElement(trimmed) }.getOrNull()
        if (decodedString is JsonPrimitive && decodedString.isString) {
            candidates.add(decodedString.content)
        }
        return candidates
    }

    private fun decodedJSONValue(text: String): JsonElement? {
        val element = runCatching { Json.parseToJsonElement(text) }.getOrNull() ?: return null
        if (element is JsonPrimitive && !element.isString) {
            val content = element.content
            val isValidLiteral = content == "true" || content == "false" || content == "null" ||
                JSON_NUMBER.matches(content)
            if (!isValidLiteral) return null
        }
        return element
    }

    private val JSON_NUMBER = Regex("-?(?:0|[1-9]\\d*)(?:\\.\\d+)?(?:[eE][+-]?\\d+)?")

    private fun unwrappedNestedJSONValue(value: JsonElement): JsonElement {
        var current = value
        for (iteration in 0 until 3) {
            if (current !is JsonPrimitive || !current.isString) return current
            val parsed = decodedJSONValue(current.content.trim()) ?: return current
            current = parsed
        }
        return current
    }

    private fun isTerminalTool(toolName: String?): Boolean {
        val name = toolName?.lowercase() ?: ""
        return TERMINAL_TOOLS.any { name.contains(it) }
    }

    fun nonEmpty(value: String?): String? {
        val trimmed = value?.trim()
        return if (trimmed.isNullOrEmpty()) null else trimmed
    }

    /** Undoes common escaped newline/tab sequences and normalizes CRLF. */
    fun normalizedDisplayString(value: String): String {
        var text = value
        text = text.replace("\r\n", "\n")
        text = text.replace("""\\r\\n""", "\n")
        text = text.replace("""\r\n""", "\n")
        text = text.replace("""\\n""", "\n")
        text = text.replace("""\n""", "\n")
        text = text.replace("""\\t""", "\t")
        text = text.replace("""\t""", "\t")
        return text
    }
}

internal fun JsonElement.isJsonString(): Boolean = this is JsonPrimitive && isString

internal fun JsonElement.isJsonBool(): Boolean =
    this is JsonPrimitive && !isString && (content == "true" || content == "false")

internal fun JsonElement.isJsonNumber(): Boolean =
    this is JsonPrimitive && !isString && content != "null" && !isJsonBool()

internal fun JsonElement.jsonString(): String = (this as JsonPrimitive).content

internal fun JsonElement.jsonStringOrNull(): String? =
    (this as? JsonPrimitive)?.takeIf { it.isString }?.content

internal fun JsonElement.jsonBoolOrNull(): Boolean? =
    (this as? JsonPrimitive)?.takeIf { it.isJsonBool() }?.content?.toBooleanStrictOrNull()

internal val JsonElement.inlineDisplayText: String?
    get() = when {
        this is JsonNull -> "null"
        isJsonString() -> {
            val text = ToolCallDisplayFormatter.normalizedDisplayString(jsonString())
            if (text.contains("\n")) null else text
        }
        isJsonNumber() -> {
            val content = (this as JsonPrimitive).content
            val number = content.toDoubleOrNull()
            if (number != null && number.isFinite() && number == floor(number) &&
                number >= Long.MIN_VALUE.toDouble() && number <= Long.MAX_VALUE.toDouble()
            ) {
                number.toLong().toString()
            } else {
                content
            }
        }
        isJsonBool() -> if ((this as JsonPrimitive).content == "true") "true" else "false"
        this is JsonObject -> if (isEmpty()) "{}" else null
        this is JsonArray -> if (isEmpty()) "[]" else null
        else -> null
    }

internal val JsonElement.toolDisplayText: String
    get() = multilineDisplayText(0)

private fun JsonElement.multilineDisplayText(indentation: Int): String {
    val indent = " ".repeat(indentation)
    inlineDisplayText?.let { return "$indent$it" }

    return when (this) {
        is JsonObject -> entries
            .sortedBy { it.key }
            .map { (key, value) ->
                val inline = value.inlineDisplayText
                if (inline != null) {
                    "$indent$key: $inline"
                } else {
                    "$indent$key:\n${value.multilineDisplayText(indentation + 2)}"
                }
            }
            .joinToString("\n")
        is JsonArray -> map { item ->
            val inline = item.inlineDisplayText
            if (inline != null) {
                "$indent- $inline"
            } else {
                "$indent-\n${item.multilineDisplayText(indentation + 2)}"
            }
        }.joinToString("\n")
        is JsonPrimitive -> {
            val text = ToolCallDisplayFormatter.normalizedDisplayString(content)
            text.split("\n").joinToString("\n") { "$indent$it" }
        }
        else -> "$indent${inlineDisplayText.orEmpty()}"
    }
}
