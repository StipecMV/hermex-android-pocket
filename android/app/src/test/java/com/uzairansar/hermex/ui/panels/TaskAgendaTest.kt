package com.uzairansar.hermex.ui.panels

import com.uzairansar.hermex.core.model.CronDateValue
import com.uzairansar.hermex.core.model.CronJob
import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Mirror of the iOS `TaskAgenda` rules in `HermesMobile/Features/Tasks/TaskAgenda.swift`
 * for the Android agenda/filter sweep (#161).
 */
class TaskAgendaTest {

    private val zone: ZoneId = ZoneId.of("UTC")
    private val nowMillis: Long = Instant.parse("2026-12-11T08:00:00Z").toEpochMilli()

    private fun job(
        id: String = "j1",
        name: String = id,
        enabled: Boolean? = true,
        state: String? = null,
        lastStatus: String? = null,
        lastError: String? = null,
        lastDeliveryError: String? = null,
        nextRun: Instant? = null,
    ) = CronJob(
        jobId = id,
        name = name,
        enabled = enabled,
        state = state,
        lastStatus = lastStatus,
        lastError = lastError,
        lastDeliveryError = lastDeliveryError,
        nextRunAt = nextRun?.let { CronDateValue(epochSeconds = it.epochSecond.toDouble()) },
    )

    private fun groupOf(job: CronJob, isRunning: Boolean = false) =
        taskAgendaGroup(job, isRunning, nowMillis, zone)

    @Test
    fun aRunningJobIsAlwaysNow() {
        val running = job(enabled = false, state = "paused", nextRun = Instant.parse("2030-01-01T00:00:00Z"))
        assertEquals(TaskAgendaGroup.Now, groupOf(running, isRunning = true))
    }

    @Test
    fun aFailedRunIsNeedsAttentionEvenWhenPaused() {
        assertEquals(
            TaskAgendaGroup.NeedsAttention,
            groupOf(job(enabled = false, state = "paused", lastStatus = "error")),
        )
        assertEquals(
            TaskAgendaGroup.NeedsAttention,
            groupOf(job(lastError = "boom")),
        )
        assertEquals(
            TaskAgendaGroup.NeedsAttention,
            groupOf(job(lastDeliveryError = "delivery failed")),
        )
    }

    @Test
    fun aNonLiveJobFallsToPaused() {
        assertEquals(TaskAgendaGroup.Paused, groupOf(job(enabled = false)))
        assertEquals(TaskAgendaGroup.Paused, groupOf(job(state = "paused")))
        assertEquals(TaskAgendaGroup.Paused, groupOf(job(nextRun = Instant.parse("2026-12-11T09:00:00Z"), state = "paused")))
    }

    @Test
    fun aLiveJobWithoutNextRunFallsToLater() {
        assertEquals(TaskAgendaGroup.Later, groupOf(job(nextRun = null)))
    }

    @Test
    fun overdueNextRunReadsAsLaterToday() {
        // yesterday 23:00 — the server's schedule lags behind the clock.
        assertEquals(TaskAgendaGroup.LaterToday, groupOf(job(nextRun = Instant.parse("2026-12-10T23:00:00Z"))))
    }

    @Test
    fun bucketsFollowCalendarDays() {
        // later today
        assertEquals(TaskAgendaGroup.LaterToday, groupOf(job(nextRun = Instant.parse("2026-12-11T20:00:00Z"))))
        // tomorrow
        assertEquals(TaskAgendaGroup.Tomorrow, groupOf(job(nextRun = Instant.parse("2026-12-12T12:00:00Z"))))
        // this week
        assertEquals(TaskAgendaGroup.ThisWeek, groupOf(job(nextRun = Instant.parse("2026-12-16T12:00:00Z"))))
        // beyond the seven-day horizon
        assertEquals(TaskAgendaGroup.Later, groupOf(job(nextRun = Instant.parse("2026-12-25T12:00:00Z"))))
    }

    @Test
    fun filtersMatchTheIosContract() {
        val live = job(id = "live", enabled = true, nextRun = Instant.parse("2026-12-11T09:00:00Z"))
        val paused = job(id = "paused", enabled = false)
        val broken = job(id = "broken", enabled = true, lastStatus = "error")
        val runningPaused = job(id = "running", enabled = false)

        assertTrue(taskFilterMatches(live, TaskFilter.Live, isRunning = false))
        assertTrue(taskFilterMatches(runningPaused, TaskFilter.Live, isRunning = true))
        assertFalse(taskFilterMatches(paused, TaskFilter.Live, isRunning = false))

        assertTrue(taskFilterMatches(paused, TaskFilter.Paused, isRunning = false))
        assertFalse(taskFilterMatches(live, TaskFilter.Paused, isRunning = false))
        assertFalse(taskFilterMatches(runningPaused, TaskFilter.Paused, isRunning = true))

        assertTrue(taskFilterMatches(broken, TaskFilter.Errors, isRunning = false))
        assertFalse(taskFilterMatches(live, TaskFilter.Errors, isRunning = false))

        assertTrue(taskFilterMatches(live, TaskFilter.All, isRunning = false))
        assertTrue(taskFilterMatches(paused, TaskFilter.All, isRunning = false))
    }

    @Test
    fun countsIncludeOnlyMatchingJobs() {
        val jobs = listOf(
            job(id = "a", enabled = true, nextRun = Instant.parse("2026-12-11T09:00:00Z")),
            job(id = "b", enabled = false),
            job(id = "c", enabled = true, lastStatus = "error"),
            job(id = "d", enabled = false),
        )
        val running = setOf("d")

        assertEquals(4, taskFilterCount(jobs, TaskFilter.All, running))
        assertEquals(3, taskFilterCount(jobs, TaskFilter.Live, running)) // a, c, d(running)
        assertEquals(1, taskFilterCount(jobs, TaskFilter.Paused, running)) // b (d running)
        assertEquals(1, taskFilterCount(jobs, TaskFilter.Errors, running))
    }

    @Test
    fun sectionsKeepDeclaredOrderAndSortWithinAGroup() {
        val jobs = listOf(
            job(id = "later", name = "Later job", nextRun = Instant.parse("2026-12-20T12:00:00Z")),
            job(id = "today-b", name = "B", nextRun = Instant.parse("2026-12-11T18:00:00Z")),
            job(id = "today-a", name = "A", nextRun = Instant.parse("2026-12-11T10:00:00Z")),
            job(id = "paused", name = "Paused", enabled = false),
        )

        val sections = taskAgendaSections(jobs, emptySet(), TaskFilter.All, nowMillis, zone)

        assertEquals(
            listOf(TaskAgendaGroup.LaterToday, TaskAgendaGroup.Later, TaskAgendaGroup.Paused),
            sections.map { it.group },
        )
        assertEquals(listOf("today-a", "today-b"), sections.first().jobs.map { it.jobId })
    }

    @Test
    fun anEmptyGroupIsNeverBuilt() {
        val sections = taskAgendaSections(listOf(job(enabled = false)), emptySet(), TaskFilter.All, nowMillis, zone)
        assertEquals(listOf(TaskAgendaGroup.Paused), sections.map { it.group })
    }

    @Test
    fun aFilteredOutBoardProducesNoSections() {
        val jobs = listOf(job(enabled = true, nextRun = Instant.parse("2026-12-11T09:00:00Z")))
        assertTrue(taskAgendaSections(jobs, emptySet(), TaskFilter.Paused, nowMillis, zone).isEmpty())
    }

    @Test
    fun theFilterTitleTemplatesKeepTheirPercentLldSlot() {
        assertEquals("All %lld", TaskFilter.All.titleTemplate)
        assertEquals("Live %lld", TaskFilter.Live.titleTemplate)
        assertEquals("Paused %lld", TaskFilter.Paused.titleTemplate)
        assertEquals("Errors %lld", TaskFilter.Errors.titleTemplate)
    }

    @Test
    fun dimensionsAreReadWithTheirIosFallbacks() {
        val live = job(enabled = null, state = null)
        assertTrue(live.isLive)
        assertFalse(job(enabled = false).isLive)
        assertFalse(job(state = "paused").isLive)
    }
}
