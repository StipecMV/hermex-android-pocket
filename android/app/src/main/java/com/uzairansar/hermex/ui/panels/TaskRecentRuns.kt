package com.uzairansar.hermex.ui.panels

import com.uzairansar.hermex.core.model.CronJob

/**
 * Pure rules behind the Tasks list's "Ran Recently" group, ported from iOS 2.2.0
 * `TasksView.swift` and `CronRecentCompletion.swift`.
 *
 * Android has no `/api/crons/recent` feed, so one completion is derived from each loaded
 * job that has a `last_run_at`; that is the same source the upstream endpoint reads.
 */

/** One job's latest finished run, as the recent-runs group shows it. */
internal data class RecentRun(
    val job: CronJob,
    val displayName: String,
    val didFail: Boolean,
    val completedAt: Double,
)

/** The compact count the group shows before "Show All"; iOS `compactRecentRunCount`. */
internal const val COMPACT_RECENT_RUN_COUNT = 3

/**
 * One completion per job that has ever run, newest first. A job without a `last_run_at`
 * has no row (iOS drops a completion without a usable time the same way).
 */
internal fun recentRuns(jobs: List<CronJob>): List<RecentRun> =
    jobs.mapNotNull { job ->
        val completedAt = job.lastRunAt?.epochSeconds ?: return@mapNotNull null
        RecentRun(
            job = job,
            displayName = job.name?.trim()?.takeIf { it.isNotEmpty() } ?: job.displayName,
            didFail = job.lastStatus.equals("error", ignoreCase = true) ||
                job.lastStatus.equals("failed", ignoreCase = true),
            completedAt = completedAt,
        )
    }.sortedByDescending { it.completedAt }

/** The rows visible before the toggle: the compact prefix, or all of them. */
internal fun recentRunsVisible(runs: List<RecentRun>, showingAll: Boolean): List<RecentRun> =
    if (showingAll) runs else runs.take(COMPACT_RECENT_RUN_COUNT)
