package com.uzairansar.hermex.ui.panels

import com.uzairansar.hermex.core.model.CronJob
import java.time.Instant
import java.time.ZoneId

/**
 * The segments above the Tasks list, ported 1:1 from iOS 2.2.0 `TaskAgenda.swift`.
 * Selection is view state: it is never persisted and never travels between servers.
 */
internal enum class TaskFilter {
    All,
    Live,
    Paused,
    Errors,
    ;

    /** The catalogue key for the segment label; the count fills its `%lld` slot. */
    val titleTemplate: String
        get() = when (this) {
            All -> "All %lld"
            Live -> "Live %lld"
            Paused -> "Paused %lld"
            Errors -> "Errors %lld"
        }
}

/**
 * Agenda buckets, declared in the order they appear on screen: what is happening now,
 * then what happens next, then what is broken, then what is dormant.
 */
internal enum class TaskAgendaGroup(val title: String) {
    Now("Now"),
    LaterToday("Later Today"),
    Tomorrow("Tomorrow"),
    ThisWeek("This Week"),
    Later("Later"),
    NeedsAttention("Needs Attention"),
    Paused("Paused"),
}

/** One rendered group. Empty groups are never built, so a section always has rows. */
internal data class TaskAgendaSection(
    val group: TaskAgendaGroup,
    val jobs: List<CronJob>,
)

/**
 * The single group a job belongs to.
 *
 * Precedence keeps the buckets disjoint: a running job is always Now, a failed last run is
 * always Needs Attention whatever the job's enabled state, and everything neither running nor
 * scheduled falls to Paused.
 */
internal fun taskAgendaGroup(
    job: CronJob,
    isRunning: Boolean,
    nowMillis: Long,
    zone: ZoneId = ZoneId.systemDefault(),
): TaskAgendaGroup {
    if (isRunning) return TaskAgendaGroup.Now
    if (job.hasFailedRun) return TaskAgendaGroup.NeedsAttention
    if (!job.isLive) return TaskAgendaGroup.Paused
    val next = job.nextRunAt?.epochSeconds ?: return TaskAgendaGroup.Later

    val today = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate()
    val startOfToday = today.atStartOfDay(zone).toInstant().toEpochMilli()
    val startOfTomorrow = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    val startOfDayAfterTomorrow = today.plusDays(2).atStartOfDay(zone).toInstant().toEpochMilli()
    val weekHorizon = today.plusDays(7).atStartOfDay(zone).toInstant().toEpochMilli()
    val nextMillis = (next * 1000).toLong()

    // An overdue next run — the server's schedule lagging behind the clock — still reads as
    // today's business rather than sinking to Later.
    if (nextMillis < startOfTomorrow) return TaskAgendaGroup.LaterToday
    if (nextMillis < startOfDayAfterTomorrow) return TaskAgendaGroup.Tomorrow
    if (nextMillis < weekHorizon) return TaskAgendaGroup.ThisWeek
    return TaskAgendaGroup.Later
}

/** Whether a job survives the selected filter. */
internal fun taskFilterMatches(job: CronJob, filter: TaskFilter, isRunning: Boolean): Boolean = when (filter) {
    TaskFilter.All -> true
    TaskFilter.Live -> isRunning || job.isLive
    TaskFilter.Paused -> !isRunning && !job.isLive
    TaskFilter.Errors -> job.hasFailedRun
}

internal fun taskFilterCount(jobs: List<CronJob>, filter: TaskFilter, runningJobIds: Set<String>): Int =
    jobs.count { taskFilterMatches(it, filter, it.isRunningIn(runningJobIds)) }

/**
 * The filtered, grouped, sorted agenda. Groups keep their declared order; within a group jobs
 * sort by next run, soonest first, then by name.
 */
internal fun taskAgendaSections(
    jobs: List<CronJob>,
    runningJobIds: Set<String>,
    filter: TaskFilter,
    nowMillis: Long,
    zone: ZoneId = ZoneId.systemDefault(),
): List<TaskAgendaSection> {
    val grouped = mutableMapOf<TaskAgendaGroup, MutableList<CronJob>>()
    for (job in jobs) {
        val running = job.isRunningIn(runningJobIds)
        if (!taskFilterMatches(job, filter, running)) continue
        grouped.getOrPut(taskAgendaGroup(job, running, nowMillis, zone)) { mutableListOf() }.add(job)
    }

    return TaskAgendaGroup.entries.mapNotNull { group ->
        val members = grouped[group] ?: return@mapNotNull null
        if (members.isEmpty()) return@mapNotNull null
        TaskAgendaSection(group, members.sortedWith(::taskAgendaPrecedes))
    }
}

private fun taskAgendaPrecedes(left: CronJob, right: CronJob): Int {
    val leftNext = left.nextRunAt?.epochSeconds
    val rightNext = right.nextRunAt?.epochSeconds
    return when {
        leftNext != null && rightNext != null && leftNext != rightNext -> leftNext.compareTo(rightNext)
        leftNext != null && rightNext == null -> -1
        leftNext == null && rightNext != null -> 1
        else -> String.CASE_INSENSITIVE_ORDER.compare(left.displayName, right.displayName)
    }
}

private fun CronJob.isRunningIn(runningJobIds: Set<String>): Boolean =
    jobId?.let { it in runningJobIds } == true ||
        id?.let { it in runningJobIds } == true

/** Live means the server will fire this job again; `enabled` and `state` are the same fact twice. */
internal val CronJob.isLive: Boolean
    get() = enabled != false && state != "paused"

/** True when the last run, or its delivery, failed. */
internal val CronJob.hasFailedRun: Boolean
    get() = lastStatus == "error" ||
        lastError?.isNotBlank() == true ||
        lastDeliveryError?.isNotBlank() == true
