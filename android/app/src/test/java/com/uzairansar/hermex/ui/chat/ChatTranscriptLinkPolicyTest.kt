package com.uzairansar.hermex.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Test

/** Chat link routing for linked HTML reports (iOS `FileReference.parse` / #1713/#1714). */
class ChatTranscriptLinkPolicyTest {
    private val root = "/Users/hermes/projects/app"

    @Test
    fun opensAnHtmlReportLinkedInsideTheWorkspaceThroughTheReportPage() {
        assertEquals(
            ChatTranscriptLinkPolicy.Outcome.OpenHTMLReport("$root/out/report.html"),
            ChatTranscriptLinkPolicy.route("sandbox:/Users/hermes/projects/app/out/report.html", root, true),
        )
        assertEquals(
            ChatTranscriptLinkPolicy.Outcome.OpenHTMLReport("$root/out/report.html"),
            ChatTranscriptLinkPolicy.route("./out/report.html", root, true),
        )
    }

    @Test
    fun opensAnHtmlReportOutsideTheFolderInAHermesChat() {
        val outside = "/Users/hermes/.hermes/cache/scratch/report.html"
        assertEquals(
            ChatTranscriptLinkPolicy.Outcome.OpenHTMLReport(outside),
            ChatTranscriptLinkPolicy.route(outside, root, true),
        )
    }

    @Test
    fun leavesWebLinksAndNonHtmlFilesToOrdinaryLinkHandling() {
        assertEquals(
            ChatTranscriptLinkPolicy.Outcome.NotHandled,
            ChatTranscriptLinkPolicy.route("https://example.com/report.html", root, true),
        )
        assertEquals(
            ChatTranscriptLinkPolicy.Outcome.NotHandled,
            ChatTranscriptLinkPolicy.route("./src/main.kt", root, true),
        )
        assertEquals(
            ChatTranscriptLinkPolicy.Outcome.NotHandled,
            ChatTranscriptLinkPolicy.route("/Users/hermes/projects/app/out/report.html", root, false),
        )
    }
}
