package com.uzairansar.hermex.ui.chat

/**
 * Ported 1:1 from iOS `ToolCallGroupSummary.swift` (v2.2.0).
 *
 * What a tool group's hidden rows did, for the collapsed toggle: up to two leading kinds of
 * work plus a count of every other hidden call, and how many hidden calls failed. Structured
 * so tests assert meaning; [sentence] and [accessibilityLabel] turn it into copy.
 */
internal data class ToolCallGroupSummary(
    /** At most two, in priority order: write, shell, delegate, search, read, web. */
    val parts: List<Part>,
    /** Hidden calls no part describes: lower-priority kinds, other tools, and writes that did not land. */
    val otherActionCount: Int,
    val failedCount: Int,
) {
    sealed class Part(val count: Int) {
        /** Distinct paths across successful writes that named them and landed. */
        data class ChangedFiles(val files: Int) : Part(files)

        data class Commands(val commands: Int) : Part(commands)

        data class DelegatedTasks(val tasks: Int) : Part(tasks)

        data class Searches(val searches: Int) : Part(searches)

        /** Distinct paths, when every read succeeded and named one. */
        data class ReadFiles(val files: Int) : Part(files)

        data class ReadActions(val actions: Int) : Part(actions)

        data class WebPages(val pages: Int) : Part(pages)
    }

    internal companion object {
        fun from(entries: List<ToolCallLogEntry>): ToolCallGroupSummary {
            var changedPaths = LinkedHashSet<String>()
            var writeCalls = 0
            var commands = 0
            var delegatedTasks = 0
            var searches = 0
            val readPaths = LinkedHashSet<String>()
            var readCalls = 0
            var everyReadNamesAFile = true
            var webPages = 0
            var other = 0
            var failed = 0

            for (entry in entries) {
                val status = entry.row.status
                val args = entry.toolCall.args ?: emptyMap()
                if (status == ToolCallLogStatus.FAILURE) failed += 1

                when (ToolCallSummaryFormatter.kind(entry.toolCall.name ?: entry.toolCall.function?.name)) {
                    ToolCallSummaryFormatter.Kind.WRITE -> {
                        // Only a finished, successful write whose result shows it landed changed anything.
                        val landed = status == ToolCallLogStatus.SUCCESS &&
                            !ToolCallDiff.resultReportsNoChange(entry.toolCall)
                        val paths = if (landed) ToolCallSummaryFormatter.changedPaths(args) else emptyList()
                        if (paths.isEmpty()) {
                            other += 1
                        } else {
                            changedPaths.addAll(paths)
                            writeCalls += 1
                        }
                    }
                    ToolCallSummaryFormatter.Kind.READ -> {
                        readCalls += 1
                        val path = if (status == ToolCallLogStatus.SUCCESS) {
                            ToolCallSummaryFormatter.readPath(args)
                        } else {
                            null
                        }
                        if (path != null) {
                            readPaths.add(path)
                        } else {
                            everyReadNamesAFile = false
                        }
                    }
                    ToolCallSummaryFormatter.Kind.SHELL -> commands += 1
                    ToolCallSummaryFormatter.Kind.DELEGATE -> delegatedTasks += 1
                    ToolCallSummaryFormatter.Kind.SEARCH -> searches += 1
                    ToolCallSummaryFormatter.Kind.WEB -> {
                        // The row says "Checked" for every web tool, but web_search
                        // fetched no page, so the summary counts it as a search.
                        if ((entry.toolCall.name ?: "").lowercase().contains("search")) {
                            searches += 1
                        } else {
                            webPages += 1
                        }
                    }
                    ToolCallSummaryFormatter.Kind.LIST,
                    ToolCallSummaryFormatter.Kind.SKILL,
                    ToolCallSummaryFormatter.Kind.MEMORY,
                    ToolCallSummaryFormatter.Kind.UNKNOWN,
                    -> other += 1
                }
            }

            val candidates = listOf(
                Part.ChangedFiles(changedPaths.size) to writeCalls,
                Part.Commands(commands) to commands,
                Part.DelegatedTasks(delegatedTasks) to delegatedTasks,
                Part.Searches(searches) to searches,
                (if (everyReadNamesAFile) Part.ReadFiles(readPaths.size) else Part.ReadActions(readCalls)) to readCalls,
                Part.WebPages(webPages) to webPages,
            ).filter { it.second > 0 }

            val parts = candidates.take(2).map { it.first }
            val otherCount = other + candidates.drop(2).sumOf { it.second }
            return ToolCallGroupSummary(parts, otherCount, failed)
        }
    }

    /** "Changed 2 files and ran 4 commands", or `null` when no part names the work. */
    val sentence: String?
        get() {
            if (parts.isEmpty()) return null
            val phrases = parts.map { it.phrase }.toMutableList()
            if (otherActionCount > 0) phrases.add("$otherActionCount other actions")
            val list = andList(phrases)
            return list.replaceFirstChar { it.uppercaseChar() }
        }

    /** `title` plus the hidden failure count a screen reader reads after it. */
    fun accessibilityLabel(title: String): String {
        if (failedCount <= 0) return title
        return "$title, $failedCount failed"
    }

    private fun andList(items: List<String>): String = when (items.size) {
        0 -> ""
        1 -> items[0]
        2 -> "${items[0]} and ${items[1]}"
        else -> items.dropLast(1).joinToString(", ") + ", and " + items.last()
    }
}

internal val ToolCallGroupSummary.Part.phrase: String
    get() = when (this) {
        is ToolCallGroupSummary.Part.ChangedFiles -> "changed $count files"
        is ToolCallGroupSummary.Part.Commands -> "ran $count commands"
        is ToolCallGroupSummary.Part.DelegatedTasks -> "delegated $count tasks"
        is ToolCallGroupSummary.Part.Searches -> "searched $count times"
        is ToolCallGroupSummary.Part.ReadFiles -> "read $count files"
        is ToolCallGroupSummary.Part.ReadActions -> "$count read actions"
        is ToolCallGroupSummary.Part.WebPages -> "fetched $count pages"
    }

/** iOS `ToolCallGroupSummary(entries:)` initializer. */
internal fun toolCallGroupSummary(entries: List<ToolCallLogEntry>): ToolCallGroupSummary =
    ToolCallGroupSummary.from(entries)
