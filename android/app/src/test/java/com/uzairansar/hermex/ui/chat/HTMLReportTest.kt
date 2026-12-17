package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.core.model.TranscriptMediaReference
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Inline HTML reports in Hermes replies (iOS `HTMLReportTests.swift`, #1623). These fail before
 * the port: there was no HTML report candidate, model, navigation policy or theme.
 */
class HTMLReportTest {
    @Test
    fun `an HTML file renders in place only in a settled Hermes reply`() {
        val hermes = TranscriptHTMLReportLoader()
        val report = TranscriptMediaReference("/tmp/out/weekly.HTML")
        val remote = TranscriptMediaReference("https://example.com/r/report.htm?token=1")

        assertTrue(report.isHTMLReportCandidate)
        assertTrue(remote.isHTMLReportCandidate)
        assertTrue(HTMLReport.rendersInline(report, hermes, isStreaming = false))
        assertTrue(HTMLReport.rendersInline(remote, hermes, isStreaming = false))
        // webui publishes no loader, and a streaming reply keeps its card until it settles.
        assertFalse(HTMLReport.rendersInline(report, null, isStreaming = false))
        assertFalse(HTMLReport.rendersInline(report, hermes, isStreaming = true))
        assertFalse(
            HTMLReport.rendersInline(
                TranscriptMediaReference("/tmp/out/weekly.pdf"),
                hermes,
                isStreaming = false,
            ),
        )
    }

    @Test
    fun `a file over the inline limit stays a card`() = runTest {
        val loader = TranscriptHTMLReportLoader { throw HTMLReportLoadFailure.TooLarge }
        val model = TranscriptHTMLReportModel()

        model.load(TranscriptMediaReference("/tmp/big.html"), loader)

        assertEquals(TranscriptHTMLReportModel.Phase.Oversized, model.phase)
    }

    @Test
    fun `a report waits for the chat to attach instead of failing`() = runTest {
        val loader = TranscriptHTMLReportLoader { throw HTMLReportLoadFailure.Stale }
        val model = TranscriptHTMLReportModel()

        model.load(TranscriptMediaReference("/tmp/report.html"), loader)

        assertEquals(TranscriptHTMLReportModel.Phase.Waiting, model.phase)
    }

    @Test
    fun `a report that failed to render loads again on retry`() = runTest {
        val loader = TranscriptHTMLReportLoader { "<p>ok</p>".encodeToByteArray() }
        val model = TranscriptHTMLReportModel()
        val report = TranscriptMediaReference("/tmp/report.html")
        model.load(report, loader)
        model.renderFailed()

        model.retry()
        model.load(report, loader)

        assertEquals(TranscriptHTMLReportModel.Phase.Ready, model.phase)
        assertEquals("<p>ok</p>", model.html)
    }

    @Test
    fun `a rewritten report at the same path is measured as new content`() = runTest {
        val report = TranscriptMediaReference("/tmp/report.html")
        var page = "<p>short</p>"
        val loader = TranscriptHTMLReportLoader { page.encodeToByteArray() }
        val first = TranscriptHTMLReportModel()
        first.load(report, loader)

        page = "<p>longer, rewritten by the agent</p>"
        val second = TranscriptHTMLReportModel()
        second.load(report, loader)

        assertNotNull(first.contentTag)
        assertNotEquals(first.contentTag, second.contentTag)
    }

    @Test
    fun `the top frame never navigates and tapped links go to the router`() {
        val link = "https://github.com/uzairansaruzi/hermex/issues/1623"
        val blank = "about:blank"

        assertEquals(
            HTMLReportNavigationDecision.Allow,
            HTMLReportNavigation.decision(blank, isMainFrame = true, isLinkTap = false, hasLoaded = false),
        )
        assertEquals(
            HTMLReportNavigationDecision.Open(link),
            HTMLReportNavigation.decision(link, isMainFrame = true, isLinkTap = true, hasLoaded = true),
        )
        // A script can't move the page, to the web or back to a blank page.
        assertEquals(
            HTMLReportNavigationDecision.Cancel,
            HTMLReportNavigation.decision(link, isMainFrame = true, isLinkTap = false, hasLoaded = true),
        )
        assertEquals(
            HTMLReportNavigationDecision.Cancel,
            HTMLReportNavigation.decision(blank, isMainFrame = true, isLinkTap = false, hasLoaded = true),
        )
        // WebKit hands an in-page anchor over as a new page; the app scrolls to it instead.
        assertEquals(
            HTMLReportNavigationDecision.Anchor("totals"),
            HTMLReportNavigation.decision(
                "about:blank%23totals",
                isMainFrame = true,
                isLinkTap = true,
                hasLoaded = true,
            ),
        )
        assertEquals(
            HTMLReportNavigationDecision.Cancel,
            HTMLReportNavigation.decision(
                "data:text/html,hi",
                isMainFrame = true,
                isLinkTap = true,
                hasLoaded = true,
            ),
        )
        // Frames inside the page, such as an embedded chart, load freely.
        assertEquals(
            HTMLReportNavigationDecision.Allow,
            HTMLReportNavigation.decision(link, isMainFrame = false, isLinkTap = false, hasLoaded = true),
        )
    }

    @Test
    fun `the theme reaches the page as variables the pages own styles override`() {
        val palette = HTMLReportPalette(
            background = 0xFF1F1E1CL,
            foreground = 0xFFF2F0ECL,
            card = 0xFF262523L,
            muted = 0xFF2E2C2AL,
            mutedForeground = 0xFFB8B2AAL,
            border = 0xFF3A3733L,
            primary = 0xFFE0A25EL,
            onPrimary = 0xFF1F1E1CL,
        )
        val css = HTMLReportTheme(palette, isDark = true, bodySizePx = 16f).css

        assertTrue(css, css.contains("--background:rgb(31 30 28 / 1.00)"))
        assertTrue(css, css.contains("--primary:rgb(224 162 94 / 1.00)"))
        // Pages built on shadcn-style tokens (e.g. ephemeral-ui cards) also need these two.
        assertTrue(css, css.contains("--primary-foreground:rgb("))
        assertTrue(css, css.contains("--muted:rgb("))
        assertTrue(css, css.contains("color-scheme:dark"))
        // Every rule is zero-specificity, so any rule of the page's own wins.
        val selectors = css.split("\n").map { line -> line.takeWhile { it != '{' } }
        assertTrue(css, selectors.all { selector -> selector.startsWith(":where(") })
    }

    @Test
    fun `a new text size or font measures the report again`() {
        HTMLReportCache.removeAll()
        val report = TranscriptMediaReference("/tmp/report.html")
        fun key(family: String, size: Float) =
            HTMLReportCache.key("server-a", report, 390, family, size)

        HTMLReportCache.store(
            HTMLReportMeasurement(height = 600f, isClipped = false),
            key(HTMLReportTheme.SYSTEM_FONT_STACK, 1f),
        )

        assertNotNull(HTMLReportCache.measurement(key(HTMLReportTheme.SYSTEM_FONT_STACK, 1f)))
        assertNull(HTMLReportCache.measurement(key(HTMLReportTheme.SYSTEM_FONT_STACK, 1.3f)))
        assertNull(HTMLReportCache.measurement(key(HTMLReportTheme.MONO_FONT_STACK, 1f)))
    }

    @Test
    fun `an HTML fence offers View only when settled and its source is the page`() {
        assertEquals(DrawableFence.Html, DrawableFence.from("html", isStreaming = false))
        assertEquals(DrawableFence.Html, DrawableFence.from("htm", isStreaming = false))
        assertEquals(DrawableFence.Html, DrawableFence.from("HTML", isStreaming = false))
        assertNull(DrawableFence.from("html", isStreaming = true))
        assertNull(DrawableFence.from("htm", isStreaming = true))
        assertNull(DrawableFence.from("python", isStreaming = false))
        assertNull(DrawableFence.from(null, isStreaming = false))

        val source = "<!doctype html><html><body><h1>Hi</h1></body></html>"
        assertEquals(source, DrawableFence.Html.page("\n$source\n", width = 390))
        assertNull(DrawableFence.Html.page(" \n ", width = 390))
    }

    @Test
    fun `the bootstrap style precedes the pages own head`() {
        val page = HTMLReportDocument.bootstrap(
            "<!doctype html><html><head><style>body{color:red}</style></head><body>x</body></html>",
            ":where(:root){color-scheme:dark}",
        )

        assertTrue(page.indexOf("id=\"hermex-theme\"") < page.indexOf("body{color:red}"))
        assertTrue(page.contains("name=\"viewport\""))
    }
}
