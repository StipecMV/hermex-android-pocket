package com.uzairansar.hermex.ui.localization

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Issue #392: a `localizedString(<expression>)` call site whose argument is assembled from inline
 * string literals (`if (x) "A" else "B"`, a `when`, concatenation) never reaches the catalogue as a
 * literal key, so the static key gate cannot verify it. Each such site is now split into literal
 * `localizedString("…")` calls. Dynamic key lookups (`localizedString(key)` where `key` is a
 * runtime catalogue key) are out of scope for this scan: they carry no inline literal.
 */
class LocalizedStringExpressionSitesTest {

    @Test
    fun noLocalizedStringCallPassesAnInlineLiteralExpression() {
        val sourceRoot = sourceDir()
        val violations = mutableListOf<String>()
        var scannedCalls = 0

        sourceRoot.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .filterNot { "localization" in it.relativeTo(sourceRoot).invariantSeparatorsPath.split('/') }
            .forEach { file ->
                val text = file.readText()
                val result = scan(file.name, text)
                scannedCalls += result.first
                violations += result.second
            }

        assertTrue("Source scan found only $scannedCalls localizedString calls; the parser is broken", scannedCalls >= 1000)
        assertTrue(
            "localizedString(<expression>) sites with inline string literals (use literal localizedString(\"…\") keys):\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    private fun sourceDir(): File {
        val candidates = listOf(File("src/main/java"), File("app/src/main/java"), File("android/app/src/main/java"))
        return candidates.firstOrNull { it.isDirectory }
            ?: throw AssertionError("Cannot find the Android source root from ${File(".").absolutePath}")
    }

    private fun isIdentifierChar(character: Char): Boolean = character.isLetterOrDigit() || character == '_'

    private fun scan(fileName: String, text: String): Pair<Int, List<String>> {
        val violations = mutableListOf<String>()
        var calls = 0
        var index = 0
        val length = text.length
        while (index < length) {
            when {
                text.startsWith("//", index) -> {
                    while (index < length && text[index] != '\n') index++
                }
                text.startsWith("/*", index) -> {
                    val end = text.indexOf("*/", index + 2)
                    index = if (end < 0) length else end + 2
                }
                text[index] == '"' -> index = stringEnd(text, index)
                text.startsWith("localizedString", index) && (index == 0 || !isIdentifierChar(text[index - 1])) -> {
                    var cursor = index + "localizedString".length
                    while (cursor < length && text[cursor].isWhitespace()) cursor++
                    if (cursor < length && text[cursor] == '(') {
                        val close = matchingParen(text, cursor)
                        if (close < 0) {
                            index = length
                            continue
                        }
                        calls++
                        val first = firstArgument(text.substring(cursor + 1, close)).trim()
                        if (!isPureStringLiteral(first) && first.indexOf('"') >= 0) {
                            val line = text.substring(0, index).count { it == '\n' } + 1
                            violations += "$fileName:$line passes an inline literal expression: $first"
                        }
                        index = close + 1
                    } else {
                        index += "localizedString".length
                    }
                }
                else -> index++
            }
        }
        return calls to violations
    }

    private fun stringEnd(text: String, start: Int): Int {
        var index = start + 1
        while (index < text.length) {
            when (text[index]) {
                '\\' -> index += 2
                '"' -> return index + 1
                else -> index++
            }
        }
        return text.length
    }

    private fun matchingParen(text: String, open: Int): Int {
        var index = open + 1
        var depth = 1
        while (index < text.length && depth > 0) {
            when {
                text[index] == '"' -> index = stringEnd(text, index)
                text.startsWith("//", index) -> {
                    while (index < text.length && text[index] != '\n') index++
                }
                text.startsWith("/*", index) -> {
                    val end = text.indexOf("*/", index + 2)
                    index = if (end < 0) text.length else end + 2
                }
                text[index] == '(' -> {
                    depth++
                    index++
                }
                text[index] == ')' -> {
                    depth--
                    index++
                }
                else -> index++
            }
        }
        return if (depth == 0) index - 1 else -1
    }

    private fun firstArgument(arguments: String): String {
        var depth = 0
        var index = 0
        while (index < arguments.length) {
            val character = arguments[index]
            when {
                character == '"' -> index = stringEnd(arguments, index)
                character == '(' || character == '[' || character == '{' -> {
                    depth++
                    index++
                }
                character == ')' || character == ']' || character == '}' -> {
                    depth--
                    index++
                }
                character == ',' && depth == 0 -> return arguments.substring(0, index)
                else -> index++
            }
        }
        return arguments
    }

    private fun isPureStringLiteral(value: String): Boolean =
        value.length >= 2 && value[0] == '"' && stringEnd(value, 0) == value.length
}
