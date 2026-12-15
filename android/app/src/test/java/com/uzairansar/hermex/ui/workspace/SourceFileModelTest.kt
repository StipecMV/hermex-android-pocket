package com.uzairansar.hermex.ui.workspace

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceFileModelTest {
    @Test
    fun linesDropTheTrailingNewlineStripCarriageReturnsAndExpandTabs() {
        assertEquals(listOf("a", "    b", "c"), SourceFileRows.lines("a\n\tb\r\nc\n"))
        assertEquals(listOf(""), SourceFileRows.lines(""))
        assertEquals(listOf(""), SourceFileRows.lines("\n"))
        assertEquals(listOf("a", ""), SourceFileRows.lines("a\n\n"))
    }

    @Test
    fun rowsUseStableLineIDs() {
        assertEquals("source:line:0", SourceFileRows.rowID(0))
        assertEquals("source:line:12", SourceFileRows.rowID(12))
        assertEquals("source", SourceFileRows.fileID)
    }

    @Test
    fun languageResolutionPrefersTheServerThenTheExtension() {
        assertEquals("swift", SourceHighlightLanguage.resolve("a/b.swift", null))
        assertEquals("ruby", SourceHighlightLanguage.resolve("Podfile", "ruby"))
        assertEquals(
            "typescript",
            SourceHighlightLanguage.resolve("x.tsx", "typescriptreact"),
        )
        assertEquals("c", SourceHighlightLanguage.resolve("lib.h", null))
        assertNull(SourceHighlightLanguage.resolve("notes.txt", "text"))
        assertNull(SourceHighlightLanguage.resolve("LICENSE", null))
    }

    @Test
    fun runsByLineSplitsColourRunsAtNewlinesWithLineLocalOffsets() {
        val text = "ab\ncde\n\nf"
        val ranges = listOf(
            SourceColorRange(start = 1, end = 5, color = 0xFFFF0000.toInt()),
            SourceColorRange(start = 8, end = 9, color = 0xFF0000FF.toInt()),
        )

        val runs = SourceHighlighter.runsByLine(text, ranges, 4)

        assertEquals(4, runs.size)
        assertEquals(listOf(SourceHighlightRun(1, 2, 0xFFFF0000.toInt())), runs[0])
        assertEquals(listOf(SourceHighlightRun(0, 2, 0xFFFF0000.toInt())), runs[1])
        assertEquals(emptyList<SourceHighlightRun>(), runs[2])
        assertEquals(listOf(SourceHighlightRun(0, 1, 0xFF0000FF.toInt())), runs[3])
    }

    @Test
    fun highlightReturnsColourForJsonAndBlanksOverLongLines() {
        val long = "x".repeat(SourceHighlighter.MAX_LINE_LENGTH + 1)
        val lines = listOf("{\"key\": 1,", long, "\"flag\": true}")

        val runs = SourceHighlighter().highlight(lines, "json", isDark = false)

        assertNotNull(runs)
        runs!!
        assertEquals(3, runs.size)
        assertFalse("A JSON key should get at least one colour run.", runs[0].isEmpty())
        assertTrue("Over-long lines are not tokenized.", runs[1].isEmpty())
        assertFalse(runs[2].isEmpty())
        for (lineIndex in runs.indices) {
            for (run in runs[lineIndex]) {
                assertTrue(run.start >= 0)
                assertTrue(run.end > run.start)
                assertTrue(run.end <= lines[lineIndex].length)
            }
        }
    }

    @Test
    fun unsupportedLanguageDrawsPlainText() {
        assertNull(SourceHighlighter().highlight(listOf("hello"), "txt", isDark = false))
        assertNull(SourceHighlighter().highlight(listOf("hello"), "ruby", isDark = false))
        val rust = SourceHighlightLanguage.resolve("main.rs", null)
        assertEquals("rust", rust)
        assertNull(SourceHighlightLanguage.grammarName(rust!!))
    }

    @Test
    fun darkAndLightThemesUseDifferentColours() {
        val lines = listOf("fun main() {", "  println(\"hi\")", "}")
        val light = SourceHighlighter().highlight(lines, "kotlin", isDark = false)!!
        val dark = SourceHighlighter().highlight(lines, "kotlin", isDark = true)!!
        val lightFirst = light.flatten().first()
        val darkFirst = dark.flatten().first()
        assertNotEquals(lightFirst.color, darkFirst.color)
    }
}
