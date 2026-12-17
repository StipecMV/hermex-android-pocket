package com.uzairansar.hermex.ui.panels

import com.uzairansar.hermex.core.model.CronJob
import com.uzairansar.hermex.core.model.CronLiveExecution
import com.uzairansar.hermex.core.model.CronMissedRuns
import com.uzairansar.hermex.core.model.CronRunOutcome
import com.uzairansar.hermex.core.model.CronRunSummary

/**
 * Pure rules for stopping a running Task, missed-run handling and a stopped run's reason,
 * ported 1:1 from iOS v2.5.0 `TaskAgenda.swift` / `TaskDetailViewModel.swift` (#1872).
 */
internal data class CronRunStop(val reason: String?)

internal val CronJob.lastRunStop: CronRunStop?
    get() {
        if (latestExecutionStatus != "cancelled") return null
        return CronRunStop(reason = latestExecutionError?.firstLineSummary())
    }

internal fun String.firstLineSummary(): String? =
    lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }

/** The host reports `live_execution` on at least one job, so this Task surface tracks live runs. */
internal fun tracksLiveRuns(jobs: List<CronJob>): Boolean =
    jobs.any { it.liveExecution != CronLiveExecution.Unreported }

/** iOS `CronJobList.runningJobs`: a job is in flight from fire claim, latest status, or live execution. */
internal fun liveRunningJobIds(jobs: List<CronJob>): Set<String> =
    jobs.mapNotNull { job ->
        val executing = job.latestExecutionStatus?.lowercase() in setOf("claimed", "running") ||
            job.liveExecution == CronLiveExecution.InFlight
        val id = job.jobId ?: job.id
        if (id != null && (executing || job.isCurrentlyRunning)) id else null
    }.toSet()

internal val CronJob.isCurrentlyRunning: Boolean
    get() = running == true || latestExecutionStatus?.lowercase() in setOf("claimed", "running") ||
        liveExecution == CronLiveExecution.InFlight

/** Stop replaces Run Now while a live run is active on a host that reports live runs (#1872). */
internal fun taskOffersStop(job: CronJob, tracksLiveRuns: Boolean, hasRunningElapsed: Boolean): Boolean =
    tracksLiveRuns && hasRunningElapsed

/** The Task editor offers Missed runs once the host reports live-run support (#1872). */
internal fun taskOffersMissedRuns(tracksLiveRuns: Boolean): Boolean = tracksLiveRuns

/** The Task keeps its schedule; a successful cancel clears it from the running map. */
internal fun stopBanner(success: Boolean, jobStatus: String?): String = when {
    !success -> ""
    jobStatus.equals("cancelled", ignoreCase = true) -> "Stopped"
    else -> "Finished before it could stop"
}

/** A run history row's outcome: recorded host title first (#1779/#1872), else the legacy status. */
internal fun runOutcome(run: CronRunSummary, job: CronJob, runsAreSessions: Boolean = true): CronRunOutcome? {
    run.recordedOutcome?.let { return it }
    if (!runsAreSessions) return CronRunOutcome.Completed
    return when {
        job.lastStatus.equals("cancelled", ignoreCase = true) -> CronRunOutcome.Stopped(job.lastError?.firstLineSummary())
        job.lastStatus.equals("error", ignoreCase = true) ||
            job.lastStatus.equals("failed", ignoreCase = true) ||
            job.lastDeliveryError?.isNotBlank() == true -> CronRunOutcome.Failed(job.lastError?.firstLineSummary())
        else -> null
    }
}

internal fun CronMissedRuns.isChangedFrom(job: CronJob): Boolean = this != CronMissedRuns.from(job.catchUp)
