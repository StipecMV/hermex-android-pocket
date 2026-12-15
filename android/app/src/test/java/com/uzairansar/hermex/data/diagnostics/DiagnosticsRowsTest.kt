package com.uzairansar.hermex.data.diagnostics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Diagnostics rows and crash-report projection, the pure Android part of iOS #1397. */
class DiagnosticsRowsTest {
    @Test
    fun rowsNameEachKindByItsCatalogueKeyAndKeepItsWindowAndBuild() {
        val entries = listOf(
            DiagnosticsStore.Entry(
                id = "crash",
                receivedAtMillis = 2000,
                report = DiagnosticReport(
                    kind = DiagnosticReport.Kind.Crash,
                    windowStart = 1000,
                    windowEnd = 1000,
                    appBuildVersion = "77",
                ),
                text = "{}",
            ),
            DiagnosticsStore.Entry(
                id = "hang",
                receivedAtMillis = 3000,
                report = DiagnosticReport(
                    kind = DiagnosticReport.Kind.Hang,
                    windowStart = 1500,
                    windowEnd = 1600,
                    appBuildVersion = "78",
                ),
                text = "{}",
            ),
            DiagnosticsStore.Entry(id = "broken", receivedAtMillis = 4000, report = null, text = null),
        )
        val rows = DiagnosticsRows.from(entries)

        assertEquals(listOf("Crash", "Hang", "Report unavailable"), rows.map { it.titleKey })
        assertEquals(listOf(DiagnosticReport.Kind.Crash, DiagnosticReport.Kind.Hang, null), rows.map { it.kind })
        assertEquals("77", rows[0].appBuildVersion)
        assertEquals(1000L, rows[0].windowEndMillis)
        assertEquals(1600L, rows[1].windowEndMillis)
        assertEquals("{}", rows[0].text)
    }

    @Test
    fun windowDescriptionOrdersSwappedDatesAndCollapsesOneDay() {
        val labels = mapOf(1000L to "Oct 27", 2000L to "Oct 28")
        val format: (Long) -> String = { labels.getValue(it) }

        assertEquals("Oct 27 – Oct 28", DiagnosticsRows.windowDescription(2000, 1000, format))
        assertEquals("Oct 28", DiagnosticsRows.windowDescription(2000, 2000, format))
    }

    @Test
    fun crashReportKeepsClassAndFramesButNeverTheMessage() {
        val failure = IllegalStateException("Bearer secret-token in message")
        failure.stackTrace = arrayOf(
            StackTraceElement("com.example.Hermex", "run", "Hermex.kt", 42),
        )

        val report = DiagnosticReport.crash(
            throwable = failure,
            threadName = "main",
            timestampMillis = 12_345,
            appVersion = "1.2.3",
            appBuildVersion = "77",
        )

        assertEquals(DiagnosticReport.Kind.Crash, report.kind)
        assertEquals("java.lang.IllegalStateException", report.exceptionType)
        assertEquals(1, report.frames.size)
        assertEquals("com.example.Hermex.run", report.frames.single().symbol)
        assertEquals("Hermex.kt", report.frames.single().binaryName)
        assertEquals(42, report.frames.single().line)
        val serialized = listOf(report.exceptionType, report.thread, report.frames.toString()).joinToString(" ")
        assertFalse(serialized.contains("secret-token"))
    }

    @Test
    fun crashReportBoundsFramesAcrossTheCauseChain() {
        val root = RuntimeException("root")
        root.stackTrace = Array(200) { StackTraceElement("com.example.Root", "frame$it", "Root.kt", it) }
        val outer = IllegalStateException("outer", root)
        outer.stackTrace = Array(200) { StackTraceElement("com.example.Outer", "frame$it", "Outer.kt", it) }

        val report = DiagnosticReport.crash(
            throwable = outer,
            threadName = "worker",
            timestampMillis = 1,
            appVersion = "1",
            appBuildVersion = "1",
        )

        assertEquals(DiagnosticReport.FRAME_BUDGET, report.frames.size)
        assertTrue(report.frames.first().symbol.startsWith("com.example.Outer."))
    }
}
