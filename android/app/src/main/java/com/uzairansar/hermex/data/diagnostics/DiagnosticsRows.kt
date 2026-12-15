package com.uzairansar.hermex.data.diagnostics

/**
 * One row the Diagnostics page draws, derived from a [DiagnosticsStore.Entry] (iOS
 * `SettingsDiagnosticsPage.row`): a readable report's kind and payload, or "Report
 * unavailable" dated by when it was received. The title is the catalogue key so the
 * composable resolves it in the active locale.
 */
data class DiagnosticRow(
    val id: String,
    /** Null when the kept file couldn't be read ("Report unavailable"). */
    val kind: DiagnosticReport.Kind?,
    /** English catalogue key for the row title: Crash, Hang, CPU, Disk writes or Report unavailable. */
    val titleKey: String,
    val windowStartMillis: Long?,
    val windowEndMillis: Long?,
    val appBuildVersion: String?,
    val receivedAtMillis: Long,
    val text: String?,
)

object DiagnosticsRows {
    const val UNAVAILABLE_TITLE_KEY = "Report unavailable"

    fun from(entries: List<DiagnosticsStore.Entry>): List<DiagnosticRow> = entries.map { entry ->
        val report = entry.report
        DiagnosticRow(
            id = entry.id,
            kind = report?.kind,
            titleKey = report?.kind?.titleKey ?: UNAVAILABLE_TITLE_KEY,
            windowStartMillis = report?.windowStart,
            windowEndMillis = report?.windowEnd,
            appBuildVersion = report?.appBuildVersion,
            receivedAtMillis = entry.receivedAtMillis,
            text = entry.text,
        )
    }

    /**
     * The payload's time window, ordered again so a pair stored with swapped dates still
     * reads left to right (iOS `DiagnosticReport.windowDescription`). One day collapses to
     * a single date; a span joins the two with an en dash. [formatDate] renders one instant.
     */
    fun windowDescription(
        windowStartMillis: Long,
        windowEndMillis: Long,
        formatDate: (Long) -> String,
    ): String {
        val start = formatDate(minOf(windowStartMillis, windowEndMillis))
        val end = formatDate(maxOf(windowStartMillis, windowEndMillis))
        return if (start == end) start else "$start – $end"
    }
}
