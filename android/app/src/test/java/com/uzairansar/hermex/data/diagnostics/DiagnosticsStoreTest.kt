package com.uzairansar.hermex.data.diagnostics

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * The Android copy of iOS `DiagnosticsStore` (#1397): retention by count, age and bytes,
 * content-hashed dedupe, the delete/clear guards for deliveries in flight, and unreadable
 * files surfacing as "Report unavailable".
 */
class DiagnosticsStoreTest {
    private lateinit var directory: File
    private var now = 1_000_000L

    @Before
    fun setUp() {
        directory = Files.createTempDirectory("hermex-diagnostics-test").toFile()
    }

    @After
    fun tearDown() {
        directory.deleteRecursively()
    }

    private fun store(
        maxCount: Int = 10,
        maxAgeMillis: Long = 14L * 24 * 60 * 60 * 1000,
        maxBytes: Long = 2L * 1024 * 1024,
    ) = DiagnosticsStore(
        directory = directory,
        maxCount = maxCount,
        maxAgeMillis = maxAgeMillis,
        maxBytes = maxBytes,
        now = { now },
    )

    private fun report(
        timestamp: Long,
        build: String = "77",
        exception: String = "java.lang.IllegalStateException",
    ) = DiagnosticReport(
        kind = DiagnosticReport.Kind.Crash,
        windowStart = timestamp,
        windowEnd = timestamp,
        appVersion = "1.2.3",
        appBuildVersion = build,
        exceptionType = exception,
        thread = "main",
        frames = listOf(DiagnosticReport.Frame("Hermex.kt", "com.example.Hermex.run", 12)),
    )

    @Test
    fun savedReportsReadBackWithTheirExactJsonText() {
        val kept = store().save(listOf(report(1000)), receivedAtMillis = 2000)
        assertTrue(kept)

        val entries = store().entries()
        assertEquals(1, entries.size)
        val entry = entries.single()
        assertEquals(2000L, entry.receivedAtMillis)
        assertNotNull(entry.report)
        assertEquals(DiagnosticReport.Kind.Crash, entry.report?.kind)
        assertEquals("77", entry.report?.appBuildVersion)
        assertTrue(entry.text.orEmpty().contains("\"exceptionType\": \"java.lang.IllegalStateException\""))
        assertTrue(entry.text.orEmpty().contains("\"build\": \"77\"") || entry.text.orEmpty().contains("\"appBuildVersion\": \"77\""))
    }

    @Test
    fun aRepeatedReportIsStoredOnce() {
        val diagnostics = store()
        val first = report(1000)
        assertTrue(diagnostics.save(listOf(first), receivedAtMillis = 2000))
        assertFalse(diagnostics.save(listOf(first), receivedAtMillis = 3000))
        assertEquals(1, diagnostics.entries().size)
    }

    @Test
    fun entriesAreOrderedByDiagnosticWindowNewestFirst() {
        val diagnostics = store()
        diagnostics.save(listOf(report(1000)), receivedAtMillis = 5000)
        diagnostics.save(listOf(report(4000)), receivedAtMillis = 6000)
        val entries = diagnostics.entries()
        assertEquals(listOf(4000L, 1000L), entries.map { it.report?.windowEnd })
    }

    @Test
    fun reportsOlderThanFourteenDaysAreRemovedOnRead() {
        val diagnostics = store()
        now = 1_700_000_000_000L
        val receivedAt = now - 15L * 24 * 60 * 60 * 1000
        diagnostics.save(listOf(report(receivedAt)), receivedAtMillis = receivedAt)
        assertTrue(directory.listFiles().isNullOrEmpty())
        assertTrue(diagnostics.entries().isEmpty())
    }

    @Test
    fun onlyTheTenNewestReportsAreKept() {
        val diagnostics = store()
        for (index in 0 until 12) {
            diagnostics.save(listOf(report(1000L + index)), receivedAtMillis = 5000L + index)
        }
        val entries = diagnostics.entries()
        assertEquals(10, entries.size)
        assertEquals((2 until 12).map { 1000L + it }.reversed(), entries.map { it.report?.windowEnd })
    }

    @Test
    fun maxBytesDropsReportsThatDoNotFit() {
        val diagnostics = store(maxBytes = 400)
        diagnostics.save(listOf(report(1000)), receivedAtMillis = 2000)
        diagnostics.save(listOf(report(3000)), receivedAtMillis = 4000)
        val entries = diagnostics.entries()
        assertEquals(1, entries.size)
        assertEquals(3000L, entries.single().report?.windowEnd)
    }

    @Test
    fun deleteDropsAReportAndBlocksADeliveryReceivedBeforeTheDelete() {
        val diagnostics = store()
        now = 5000
        val report = report(1000)
        diagnostics.save(listOf(report), receivedAtMillis = 4000)
        val id = diagnostics.entries().single().id
        diagnostics.delete(id)
        assertTrue(diagnostics.entries().isEmpty())

        assertFalse(diagnostics.save(listOf(report), receivedAtMillis = 4500))
        assertTrue(diagnostics.entries().isEmpty())
        assertTrue(diagnostics.save(listOf(report), receivedAtMillis = 6000))
        assertEquals(1, diagnostics.entries().size)
    }

    @Test
    fun deleteAllClearsReportsAndDropsAnEarlierDelivery() {
        val diagnostics = store()
        now = 7000
        diagnostics.save(listOf(report(1000)), receivedAtMillis = 6500)
        diagnostics.deleteAll()
        assertTrue(diagnostics.entries().isEmpty())

        assertFalse(diagnostics.save(listOf(report(1000)), receivedAtMillis = 6000))
        assertTrue(diagnostics.entries().isEmpty())
        assertTrue(diagnostics.save(listOf(report(1000)), receivedAtMillis = 8000))
        assertEquals(1, diagnostics.entries().size)
    }

    @Test
    fun anUnreadableFileBecomesAnUnavailableEntryAndRow() {
        now = 20_000
        val broken = File(directory, "abcdef.json")
        broken.writeText("not json")
        broken.setLastModified(15_000)
        val entries = store().entries()
        assertEquals(1, entries.size)
        assertNull(entries.single().report)
        assertNull(entries.single().text)
        val row = DiagnosticsRows.from(entries).single()
        assertEquals("Report unavailable", row.titleKey)
        assertNull(row.kind)
        assertEquals(15_000L, row.receivedAtMillis)
    }
}
