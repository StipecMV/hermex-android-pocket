package com.uzairansar.hermex.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Ported from iOS `FileReferenceTests.swift` (v2.5.0, #1714). */
class FileReferenceTest {
    private fun parse(destination: String, root: String = "/Users/hermes/projects/app") =
        FileReference.parse(destination, root)

    @Test
    fun `sandbox link is its absolute path`() {
        assertEquals(
            FileReference(path = "out/report.html", line = null, column = null),
            parse("sandbox:/Users/hermes/projects/app/out/report.html"),
        )
    }

    @Test
    fun `reads file urls absolute paths and relative paths with line and column`() {
        assertEquals(
            FileReference(path = "README.md", line = 8, column = null),
            parse("file:///Users/hermes/projects/app/README.md#l8"),
        )
        assertEquals(
            FileReference(path = "out/report.html", line = 12, column = 3),
            parse("/Users/hermes/projects/app/out/report.html:12:3"),
        )
        assertEquals(
            FileReference(path = "src/main.kt", line = null, column = null),
            parse("./src/../src/main.kt"),
        )
        assertEquals(
            FileReference(path = "src/main.kt", line = 4, column = 7),
            parse("/Users/hermes/projects/app/src/main.kt#L4C7"),
        )
    }

    @Test
    fun `rejects paths outside the workspace and bare relative destinations`() {
        assertNull(parse("/Users/hermes/other/report.html"))
        assertNull(parse("README.md"))
        assertNull(parse("https://example.com/report.html"))
    }

    @Test
    fun `absolute media path resolves bare relative paths against the workspace`() {
        assertEquals(
            "/work/widget.html",
            FileReference.absoluteMediaPath("widget.html", "/work", resolvesBarePaths = true),
        )
        assertEquals(
            "/work/charts/a b.htm",
            FileReference.absoluteMediaPath("charts/a b.htm", "/work", resolvesBarePaths = true),
        )
        assertNull(FileReference.absoluteMediaPath("widget.html", "/work"))
        assertNull(FileReference.absoluteMediaPath("a.html", null, resolvesBarePaths = true))
    }
}
