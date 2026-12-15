package com.uzairansar.hermex.data.diagnostics

import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest

/**
 * The kept diagnostic reports, ported from iOS `DiagnosticsStore` (#1397): one JSON file per
 * report in [directory], named by a hash of its content so a repeated delivery is stored once.
 * At most [maxCount] files, [maxAgeMillis] old and [maxBytes] in total are kept; the rest are
 * removed on every save and every read, so an idle install never shows an expired report.
 * Every call holds one lock, and a report received before a delete that covers it is dropped,
 * so a delivery still in flight can't bring a deleted report back.
 */
class DiagnosticsStore(
    private val directory: File,
    private val maxCount: Int = 10,
    private val maxAgeMillis: Long = 14L * 24 * 60 * 60 * 1000,
    private val maxBytes: Long = 2L * 1024 * 1024,
    private val now: () -> Long = { System.currentTimeMillis() },
) {
    /**
     * A kept file: its report and the exact text the Diagnostics page previews and copies,
     * or neither when the file can't be read.
     */
    data class Entry(
        val id: String,
        val receivedAtMillis: Long,
        val report: DiagnosticReport?,
        val text: String?,
    )

    private val lock = Any()
    private var clearedAtMillis = Long.MIN_VALUE
    private val deletedAtMillis = mutableMapOf<String, Long>()

    /** Writes each report not already kept, dated [receivedAtMillis]. Returns true if any was kept. */
    fun save(reports: List<DiagnosticReport>, receivedAtMillis: Long = now()): Boolean {
        var didKeep = false
        synchronized(lock) {
            directory.mkdirs()
            for (report in reports) {
                val data = encoder.encodeToString(report).toByteArray(Charsets.UTF_8)
                val id = idFor(data)
                val file = File(directory, "$id.json")
                val blockedAt = maxOf(clearedAtMillis, deletedAtMillis[id] ?: Long.MIN_VALUE)
                if (receivedAtMillis < blockedAt || file.exists()) continue
                try {
                    file.writeBytes(data)
                    file.setLastModified(receivedAtMillis)
                    didKeep = true
                } catch (_: Exception) {
                    runCatching { file.delete() }
                }
            }
            prunedEntries()
        }
        return didKeep
    }

    /** The kept reports, newest diagnostic window first, after removing any past the limits. */
    fun entries(): List<Entry> = synchronized(lock) { prunedEntries() }

    fun delete(id: String) {
        synchronized(lock) {
            runCatching { File(directory, "$id.json").delete() }
            deletedAtMillis[id] = now()
        }
    }

    fun deleteAll() {
        synchronized(lock) {
            directory.listFiles()?.forEach { file -> runCatching { file.delete() } }
            clearedAtMillis = now()
        }
    }

    private fun prunedEntries(): List<Entry> {
        val files = (directory.listFiles() ?: emptyArray())
            .filter { it.isFile }
            .map { file -> StoredFile(file = file, received = file.lastModified(), size = file.length()) }
            .sortedWith(
                compareByDescending<StoredFile> { it.received }
                    .thenByDescending { it.file.name },
            )
        val oldest = now() - maxAgeMillis
        val kept = mutableListOf<Entry>()
        var bytes = 0L
        for ((file, received, size) in files) {
            if (kept.size >= maxCount || received < oldest || bytes + size > maxBytes) {
                runCatching { file.delete() }
                continue
            }
            bytes += size
            val data = runCatching { file.readBytes() }.getOrNull()
            val text = data?.let { String(it, Charsets.UTF_8) }
            val report = text?.let {
                runCatching { decoder.decodeFromString<DiagnosticReport>(it) }.getOrNull()
            }
            kept += Entry(
                id = file.nameWithoutExtension,
                receivedAtMillis = received,
                report = report,
                text = if (report == null) null else text,
            )
        }
        // Retention goes by receipt, but one delivery can carry several windows, so the list
        // orders by when each diagnostic happened; an unreadable file falls back to its receipt.
        return kept.sortedWith(
            compareByDescending<Entry> { it.report?.windowEnd ?: it.receivedAtMillis }
                .thenByDescending { it.receivedAtMillis }
                .thenByDescending { it.id },
        )
    }

    private data class StoredFile(val file: File, val received: Long, val size: Long)

    companion object {
        private val encoder = Json {
            prettyPrint = true
            explicitNulls = false
        }
        private val decoder = Json {
            ignoreUnknownKeys = true
        }

        private fun idFor(data: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(data)
            return digest.take(8).joinToString("") { byte ->
                (byte.toInt() and 0xff).toString(16).padStart(2, '0')
            }
        }
    }
}
