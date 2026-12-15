package com.uzairansar.hermex.ui.settings

import com.uzairansar.hermex.core.model.ServerKind
import com.uzairansar.hermex.data.secure.ServerAccount
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Android copy of iOS `SupportReport.swift` (#1396): the plain-text report, the
 * channel split, and the prefilled issue URL. The installer's address, name and
 * credentials must never appear in either string.
 */
class AndroidSupportReportTest {
    private fun server(kind: ServerKind?, release: String? = null) = ServerAccount(
        id = "https://hermes.example.com",
        urlString = "https://hermes.example.com",
        displayName = "Private Laptop",
        initials = "PL",
        kind = kind,
        serverVersion = release,
    )

    private fun report(
        server: ServerAccount? = null,
        version: String? = "1.2.3",
        build: String? = "77",
    ) = AndroidSupportReport(
        appVersion = version,
        build = build,
        channel = AndroidSupportReport.Channel.Release,
        androidVersion = "15",
        device = "Pixel 8",
        serverKind = server?.kind,
        serverRelease = server?.serverVersion,
    )

    @Test
    fun theTextIsAHeaderThenOneKeyValueLinePerField() {
        val text = report().text
        assertEquals(
            listOf(
                "Hermex support details",
                "App version: 1.2.3 (77)",
                "Channel: Release",
                "Android: 15",
                "Device: Pixel 8",
                "Server kind: unknown",
                "Server release: unknown",
            ),
            text.lines(),
        )
    }

    @Test
    fun aDashboardAlsoReportsTheTestedHermesRelease() {
        val text = report(server(ServerKind.Dashboard, "0.21.1")).text
        assertEquals("Hermes", text.lines()[5].removePrefix("Server kind: "))
        assertEquals("0.21.1", text.lines()[6].removePrefix("Server release: "))
        assertTrue(text.lines().any { it == "Tested Hermes release: 0.21.1" })
    }

    @Test
    fun aWebuiNamesItsKindButNeverTheTestedHermesRelease() {
        val text = report(server(ServerKind.Webui, "0.9.0")).text
        assertEquals("webui", text.lines()[5].removePrefix("Server kind: "))
        assertFalse(text.lines().any { it.startsWith("Tested Hermes release:") })
    }

    @Test
    fun theTextNeverCarriesTheAddressNameOrCredentials() {
        val text = report(server(ServerKind.Dashboard, "0.21.1")).text
        assertFalse(text.contains("hermes.example.com"))
        assertFalse(text.contains("Private Laptop"))
        assertFalse(text.contains("PL"))
    }

    @Test
    fun aVersionAndBuildPrefillTheBugReportForm() {
        val url = report(server(ServerKind.Dashboard, "0.21.1")).issueUrl
        assertTrue(url.startsWith(AndroidSupportReport.BUG_REPORT_URL))
        assertTrue(url.contains("app-version=1.2.3%20%2877%29"))
        assertTrue(url.contains("ios-version=Android%2015%20on%20Pixel%208"))
        assertTrue(url.contains("server-version=Hermes%200.21.1"))
        assertFalse(url.contains("hermes.example.com"))
    }

    @Test
    fun anUnknownVersionFallsBackToTheTemplateChooser() {
        assertEquals(AndroidSupportReport.REPORT_PROBLEM_URL, report(version = null).issueUrl)
        assertEquals(AndroidSupportReport.REPORT_PROBLEM_URL, report(build = null).issueUrl)
    }

    @Test
    fun anUnknownServerReleaseLeavesThatFieldUnset() {
        val url = report(server(ServerKind.Dashboard, null)).issueUrl
        assertFalse(url.contains("server-version="))
    }

    @Test
    fun theTroubleshootingPromptStartsWithThePlaybookAndEndsWithTheReport() {
        val report = report(server(ServerKind.Dashboard, "0.21.1"))
        val prompt = report.troubleshootingPrompt
        assertEquals(
            listOf(
                "I'm having a problem with Hermex, the Android app I use to reach you. Fetch",
                AndroidSupportReport.TRIAGE_PLAYBOOK_URL,
                "and follow it to help me triage it.",
                "",
            ).joinToString("\n") + "\n" + report.text,
            prompt,
        )
        assertEquals("Hermex support details", prompt.lines()[4])
        assertTrue(prompt.endsWith(report.text))
        assertFalse(prompt.contains("hermes.example.com"))
        assertFalse(prompt.contains("Private Laptop"))
    }

    @Test
    fun theChannelTellsDebugBranchAndReleaseApart() {
        assertEquals(
            AndroidSupportReport.Channel.Debug,
            AndroidSupportReport.currentChannel(debug = true, applicationId = "sk.stipecmv.hermex.pocket.branch"),
        )
        assertEquals(
            AndroidSupportReport.Channel.Branch,
            AndroidSupportReport.currentChannel(debug = false, applicationId = "sk.stipecmv.hermex.pocket.branch"),
        )
        assertEquals(
            AndroidSupportReport.Channel.Release,
            AndroidSupportReport.currentChannel(debug = false, applicationId = "sk.stipecmv.hermex.pocket"),
        )
    }
}
