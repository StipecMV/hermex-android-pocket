package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.core.model.ToolCall
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Ported 1:1 from iOS `ToolCallSummaryFormatter.swift` (v2.2.0).
 *
 * Turns settled tool calls into one-line log rows. The rules mirror the upstream web UI's
 * compact tool labels so a call reads the same on the phone and in the browser. Pure and
 * stateless so every rule is unit-testable.
 */
internal enum class ToolCallLogStatus {
    SUCCESS,
    FAILURE,
    /** The call is still in flight. */
    RUNNING,
    /** The group settled before the call ever reported completion. */
    INTERRUPTED,
}

internal data class ToolCallLogRow(
    /** SF Symbol name for the leading icon column (shared vocabulary with iOS). */
    val icon: String,
    /** The verb ("Ran", "Read", …) or, for unrecognised tools, the short tool name. */
    val summary: String,
    /** The call's target (command, file, query, skill) or the first result line. */
    val detail: String?,
    val status: ToolCallLogStatus,
    /** An edit's "+N −M", shown before the chevron once the call succeeds. */
    val diffCounts: ToolCallDiff.Counts? = null,
) {
    val isFailure: Boolean get() = status == ToolCallLogStatus.FAILURE

    val statusText: String
        get() = when (status) {
            ToolCallLogStatus.SUCCESS -> "Completed"
            ToolCallLogStatus.FAILURE -> "Failed"
            ToolCallLogStatus.RUNNING -> "Running"
            ToolCallLogStatus.INTERRUPTED -> "Interrupted"
        }

    /** What a screen reader reads for the whole row. */
    val accessibilityLabel: String
        get() = listOfNotNull(
            summary,
            detail,
            diffCounts?.let { DiffCountsSpoken.text(it.additions, it.deletions) },
            statusText,
        ).joinToString(", ")
}

internal object DiffCountsSpoken {
    /** "3 added, 1 removed", or "3 added" when deletions are unknown. */
    fun text(additions: Int, deletions: Int?): String {
        val added = "$additions added"
        if (deletions == null) return added
        return "$added, $deletions removed"
    }
}

/** A tool call paired with its log row. */
internal data class ToolCallLogEntry(
    val toolCall: ToolCall,
    val row: ToolCallLogRow,
) {
    val id: String get() = toolCall.id ?: toolCall.toString()
}

internal object ToolCallSummaryFormatter {
    enum class Kind {
        SHELL, READ, WRITE, SEARCH, WEB, LIST, SKILL, MEMORY, DELEGATE, UNKNOWN
    }

    private const val DETAIL_LIMIT = 160

    /**
     * Rows for a group, in call order. Calls with nothing to say (no name, target, or result)
     * are dropped; failures are never dropped.
     */
    fun entries(
        toolCalls: List<ToolCall>,
        isLive: Boolean,
        isCompleted: Boolean = true,
    ): List<ToolCallLogEntry> = toolCalls.mapNotNull { toolCall ->
        row(toolCall, isLive, isCompleted)?.let { ToolCallLogEntry(toolCall, it) }
    }

    /** The log row for one call, or `null` when the call carries no signal. */
    fun row(
        toolCall: ToolCall,
        isLive: Boolean,
        isCompleted: Boolean = true,
    ): ToolCallLogRow? {
        val name = nonEmpty(toolCall.name ?: toolCall.function?.name)
        val toolKind = kind(name)
        val resultText = resultText(toolCall)
        val rowStatus = status(toolCall, toolKind, resultText, isLive, isCompleted)

        val detail = targetDetail(toolKind, name, toolCall.args)
            ?: resultText?.let { firstLine(it) }

        if (rowStatus != ToolCallLogStatus.FAILURE && name == null && detail == null) {
            return null
        }

        return ToolCallLogRow(
            icon = icon(toolKind, name),
            summary = summary(toolKind, name),
            detail = detail,
            status = rowStatus,
            diffCounts = if (rowStatus == ToolCallLogStatus.SUCCESS) ToolCallDiff.resolve(toolCall)?.counts else null,
        )
    }

    /** Everything a long-press puts on the clipboard: the row line, then arguments and result. */
    fun copyText(toolCall: ToolCall): String {
        val row = row(toolCall, isLive = false)
        val lines = mutableListOf<String>()
        if (row != null) {
            lines.add(listOfNotNull(row.summary, row.detail).joinToString(" "))
        }
        val content = ToolCallDisplayFormatter.content(toolCall)
        content.argumentRows.forEach { lines.add("${it.key}: ${it.value}") }
        content.result?.let { lines.add(it.text) }
        return lines.joinToString("\n")
    }

    fun kind(rawName: String?): Kind {
        val name = normalizedName(rawName)
        if (name.isEmpty()) return Kind.UNKNOWN

        if (name == "subagent_progress" || name == "delegate_task") return Kind.DELEGATE
        if (name.contains("skill")) return Kind.SKILL
        if (name.contains("memory")) return Kind.MEMORY
        if (name.contains("terminal") || name.contains("shell") || name.contains("command") ||
            name.contains("process") || name == "execute_code"
        ) {
            return Kind.SHELL
        }
        if (name.contains("read") || name.contains("view") || name.contains("open") ||
            name == "vision_analyze"
        ) {
            return Kind.READ
        }
        if (name.contains("list") || name == "todo") return Kind.LIST
        if (name.contains("web") || name.contains("fetch") || name.contains("curl") ||
            name.contains("extract") || name.contains("browse") || name.contains("navigate")
        ) {
            return Kind.WEB
        }
        if (name.contains("search") || name.contains("grep") || name.contains("find")) return Kind.SEARCH
        if (name.contains("write") || name.contains("patch") || name.contains("edit")) return Kind.WRITE
        return Kind.UNKNOWN
    }

    private fun summary(kind: Kind, name: String?): String = when (kind) {
        Kind.SHELL -> "Ran"
        Kind.READ -> "Read"
        Kind.WRITE -> "Updated"
        Kind.SEARCH -> "Searched"
        Kind.WEB -> "Checked"
        Kind.LIST -> "Listed"
        Kind.SKILL -> "Loaded"
        Kind.MEMORY -> "Saved"
        Kind.DELEGATE -> "Delegated"
        Kind.UNKNOWN -> shortToolName(name)
    }

    private fun icon(kind: Kind, name: String?): String {
        val normalized = normalizedName(name)
        if (normalized.startsWith("mcp_")) return "powerplug"
        when (normalized) {
            "execute_code" -> return "play"
            "todo" -> return "checklist"
            "cronjob" -> return "clock"
            "send_message" -> return "bubble.left"
            "vision_analyze" -> return "eye"
            else -> Unit
        }
        return when (kind) {
            Kind.SHELL -> "terminal"
            Kind.READ -> "doc.text"
            Kind.WRITE -> "pencil.line"
            Kind.SEARCH -> "magnifyingglass"
            Kind.WEB -> "globe"
            Kind.LIST -> "list.bullet"
            Kind.SKILL -> "book"
            Kind.MEMORY -> "brain"
            Kind.DELEGATE -> "arrow.triangle.branch"
            Kind.UNKNOWN -> "wrench"
        }
    }

    /** `mcp__server__tool` reads as `server/tool`; anything else is the raw name. */
    fun shortToolName(rawName: String?): String {
        val name = nonEmpty(rawName) ?: return "Tool"
        if (name.startsWith("mcp__")) {
            val parts = name.split("__").filter { it.isNotEmpty() }
            if (parts.size > 1) return parts.drop(1).joinToString("/")
        }
        if (name.startsWith("mcp.")) {
            val parts = name.split(".").filter { it.isNotEmpty() }
            if (parts.size > 1) return parts.drop(1).joinToString("/")
        }
        return name
    }

    private fun targetDetail(kind: Kind, name: String?, args: Map<String, JsonElement>?): String? {
        if (args.isNullOrEmpty()) return null
        return when (kind) {
            Kind.SHELL -> firstString(args, listOf("cmd", "command"))
                ?.let { unwrappingShellWrapper(it) }
                ?.let { compacted(it) }
            Kind.SKILL -> firstString(args, listOf("name", "skill"))?.let { compacted(it) }
            Kind.MEMORY -> firstString(args, listOf("target", "name", "action"))?.let { compacted(it) }
            Kind.READ -> {
                val path = readPath(args) ?: return null
                val fileName = basename(path)
                if (normalizedName(name) == "read_file") {
                    val range = readRange(args)
                    if (range != null) return compacted("$range · $fileName")
                }
                compacted(fileName)
            }
            Kind.WRITE -> changedFilesPreview(args)
            Kind.SEARCH, Kind.WEB -> firstString(args, listOf("query", "pattern", "url", "uri"))
                ?.let { compacted(it) }
            Kind.LIST, Kind.DELEGATE, Kind.UNKNOWN -> firstString(
                args,
                listOf(
                    "cmd", "command", "path", "file_path", "file", "uri", "url", "query",
                    "pattern", "dir", "task", "name",
                ),
            )?.let { compacted(it) }
        }
    }

    /** `L12-40 · File.swift` style range for `read_file` offset/limit arguments. */
    private fun readRange(args: Map<String, JsonElement>): String? {
        val offset = integer(args["offset"]) ?: return null
        if (offset <= 0) return null
        val limitValue = args["limit"] ?: return "L$offset"
        val limit = integer(limitValue) ?: return null
        if (limit <= 0) return null
        if (limit <= 1) return "L$offset"
        val end = offset + (limit - 1)
        if (end < offset || end > Int.MAX_VALUE) return null
        return "L$offset-$end"
    }

    /** The file a read call names, as given. */
    fun readPath(args: Map<String, JsonElement>): String? =
        firstString(args, listOf("path", "file_path", "file", "target", "name"))

    /** First changed file plus `+N more`, from [changedPaths]. */
    fun changedFilesPreview(args: Map<String, JsonElement>): String? {
        val paths = changedPaths(args)
        val first = paths.firstOrNull() ?: return null
        val remaining = paths.size - 1
        if (remaining <= 0) return compacted(basename(first))
        return compacted("${basename(first)} +$remaining more")
    }

    /** A write call's unique full paths in argument order. */
    fun changedPaths(args: Map<String, JsonElement>): List<String> {
        val paths = mutableListOf<String>()
        fun append(value: JsonElement?) {
            val string = string(value) ?: return
            if (string !in paths) paths.add(string)
        }
        for (key in listOf("path", "file_path", "file", "target", "destination", "name")) {
            append(args[key])
        }
        val pathsElement = args["paths"]
        if (pathsElement is JsonArray) pathsElement.forEach(::append)
        val edits = args["edits"]
        if (edits is JsonArray) {
            for (edit in edits) {
                if (edit is JsonObject) append(edit["path"])
            }
        }
        return paths
    }

    /** `bash -lc "git status"`, `pwsh -Command "…"`, and `cmd /c …` read as the inner command. */
    fun unwrappingShellWrapper(command: String): String {
        val trimmed = command.trim()
        val split = trimmed.indexOfFirst { it.isWhitespace() }
        if (split < 0) return command

        val executable = executableBasename(trimmed.substring(0, split))
        val rest = trimmed.substring(split).trim()
        if (rest.isEmpty()) return command

        val flagPattern = when (executable) {
            "pwsh", "powershell" -> Regex("(?:^|\\s)-command\\s+", RegexOption.IGNORE_CASE)
            "cmd" -> Regex("(?:^|\\s)/c\\s+", RegexOption.IGNORE_CASE)
            "bash", "sh", "zsh" -> Regex("(?:^|\\s)-(?:l)?c\\s+", RegexOption.IGNORE_CASE)
            else -> return command
        }

        val match = flagPattern.find(rest) ?: return command
        val inner = rest.substring(match.range.last + 1).trim()
        if (inner.isEmpty()) return command
        val unquoted = trimmingMatchingOuterQuotes(inner)
        return if (unquoted.isEmpty()) command else unquoted
    }

    private fun executableBasename(executable: String): String {
        var name = executable.split('/', '\\').lastOrNull() ?: executable
        name = name.lowercase()
        if (name.endsWith(".exe")) name = name.dropLast(4)
        return name
    }

    private fun trimmingMatchingOuterQuotes(value: String): String {
        if (value.length < 2) return value
        val first = value.first()
        val last = value.last()
        if (first != last || (first != '"' && first != '\'')) return value
        return value.drop(1).dropLast(1).trim()
    }

    private fun status(
        toolCall: ToolCall,
        kind: Kind,
        resultText: String?,
        isLive: Boolean,
        isCompleted: Boolean,
    ): ToolCallLogStatus {
        when (toolCall.isError) {
            true -> return ToolCallLogStatus.FAILURE
            false -> Unit
            null -> {
                val envelopeFailure = ToolCallDisplayFormatter.envelopeReportsFailure(toolCall.preview)
                if (envelopeFailure != null) {
                    if (envelopeFailure) return ToolCallLogStatus.FAILURE
                } else if (resultText != null && kind != Kind.SEARCH && kind != Kind.WEB &&
                    looksLikeFailure(resultText)
                ) {
                    return ToolCallLogStatus.FAILURE
                }
            }
        }
        if (!isCompleted) return if (isLive) ToolCallLogStatus.RUNNING else ToolCallLogStatus.INTERRUPTED
        return ToolCallLogStatus.SUCCESS
    }

    /** Splits a trailing `<exited with exit code N>` marker off tool output. */
    fun strippingTrailingExitCode(text: String): Pair<String?, Int?> {
        val trimmed = text.trim()
        val match = TRAILING_EXIT_CODE.find(trimmed)
            ?: return nonEmpty(trimmed) to null
        val output = match.groupValues[1].trim()
        val code = match.groupValues[2].toIntOrNull()
        return (if (output.isEmpty()) null else output) to code
    }

    private val TRAILING_EXIT_CODE = Regex(
        "^([\\s\\S]*?)(?:\\s*<exited with exit code (\\d+)>)\\s*$",
        RegexOption.IGNORE_CASE,
    )

    /** Text-only failure signals for a call with no server verdict and no JSON envelope. */
    fun looksLikeFailure(text: String): Boolean {
        val (output, exitCode) = strippingTrailingExitCode(text)
        if (exitCode != null) return exitCode != 0

        val firstLine = (output.orEmpty())
            .lineSequence()
            .firstOrNull()
            ?.trim()
            ?.lowercase()
            ?: return false

        if (firstLine.startsWith("error:")) return true

        val phrases = listOf(
            "file not found", "no files found", "enoent", "no such file or directory", "no such file",
            "commandnotfoundexception", "command not found",
            "is not recognized as the name of a cmdlet",
            "a parameter cannot be found that matches parameter name",
        )
        if (phrases.any { firstLine.contains(it) }) return true
        if (firstLine.contains("cannot find path") || firstLine.contains("because it does not exist")) return true
        if (firstLine.contains("is not recognized") || firstLine.contains("the term '")) return true
        return false
    }

    private fun resultText(toolCall: ToolCall): String? =
        ToolCallDisplayFormatter.resultDisplay(
            toolCall.preview,
            toolCall.name ?: toolCall.function?.name,
        )?.text

    private fun firstLine(text: String): String? {
        val (output, _) = strippingTrailingExitCode(text)
        val stripped = output ?: text
        for (line in stripped.lineSequence()) {
            compacted(line)?.let { return it }
        }
        return null
    }

    /** Collapses whitespace to single spaces and caps the length for one line. */
    private fun compacted(text: String): String? {
        val collapsed = text.split(WHITESPACE).filter { it.isNotEmpty() }.joinToString(" ")
        if (collapsed.isEmpty()) return null
        if (collapsed.length <= DETAIL_LIMIT) return collapsed
        return collapsed.take(DETAIL_LIMIT - 1) + "…"
    }

    private val WHITESPACE = Regex("\\s+")

    private fun basename(path: String): String {
        val trimmed = path.trim()
        return trimmed.split('/', '\\').lastOrNull()?.takeIf { it.isNotEmpty() } ?: trimmed
    }

    private fun normalizedName(rawName: String?): String {
        val lowered = (rawName ?: "").lowercase()
        val result = StringBuilder()
        var pendingUnderscore = false
        for (char in lowered) {
            if (char in 'a'..'z' || char in '0'..'9') {
                if (pendingUnderscore && result.isNotEmpty()) result.append('_')
                pendingUnderscore = false
                result.append(char)
            } else {
                pendingUnderscore = true
            }
        }
        return result.toString()
    }

    private fun firstString(args: Map<String, JsonElement>, keys: List<String>): String? {
        for (key in keys) {
            string(args[key])?.let { return it }
        }
        return null
    }

    private fun string(value: JsonElement?): String? {
        if (value == null || value is JsonNull) return null
        if (value !is JsonPrimitive || !value.isString) return null
        return nonEmpty(value.content)
    }

    private fun integer(value: JsonElement?): Int? {
        if (value == null || value is JsonNull) return null
        val primitive = value as? JsonPrimitive ?: return null
        if (primitive.isString) return primitive.content.trim().toIntOrNull()
        if (primitive.isJsonBool()) return null
        val number = primitive.content.toDoubleOrNull() ?: return null
        if (!number.isFinite() || number != kotlin.math.floor(number)) return null
        if (number < Int.MIN_VALUE.toDouble() || number > Int.MAX_VALUE.toDouble()) return null
        return number.toInt()
    }

    private fun nonEmpty(value: String?): String? {
        val trimmed = value?.trim()
        return if (trimmed.isNullOrEmpty()) null else trimmed
    }
}
