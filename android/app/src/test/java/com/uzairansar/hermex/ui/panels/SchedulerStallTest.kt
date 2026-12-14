package com.uzairansar.hermex.ui.panels

import com.uzairansar.hermex.core.model.CronJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Pins the stalled-scheduler rule ported from iOS `TasksViewModel.schedulerStallAge` (#400). */
class SchedulerStallTest {

    private fun job(
        id: String,
        enabled: Boolean? = true,
        heartbeatAge: Double? = null,
    ) = CronJob(
        jobId = id,
        name = id,
        enabled = enabled,
        schedulerHeartbeatAge = heartbeatAge,
    )

    @Test
    fun noJobsOrNoHeartbeatsMeansNoStall() {
        assertNull(schedulerStallAge(emptyList()))
        assertNull(schedulerStallAge(listOf(job("a"), job("b"))))
    }

    @Test
    fun tickingSchedulersUnderThreeMissedTicksAreSilent() {
        val jobs = listOf(
            job("a", heartbeatAge = 60.0),
            job("b", heartbeatAge = 179.0),
            job("c", heartbeatAge = 180.0),
        )

        assertNull(schedulerStallAge(jobs))
    }

    @Test
    fun aStalledSchedulerReportsTheLongestAgePastThreeMissedTicks() {
        val jobs = listOf(
            job("a", heartbeatAge = 240.0),
            job("b", heartbeatAge = 3723.0),
            job("c", heartbeatAge = 900.0),
        )

        assertEquals(3723.0, schedulerStallAge(jobs))
    }

    @Test
    fun pausedJobsDoNotCount() {
        val jobs = listOf(
            job("paused", enabled = false, heartbeatAge = 99_999.0),
            job("live", heartbeatAge = 181.0),
        )

        assertEquals(181.0, schedulerStallAge(jobs))
    }

    @Test
    fun theStallDurationReadsDaysHoursAndMinutesLikeFoundation() {
        // iOS formats Duration.seconds(age) with days/hours/minutes, wide, max 2 units.
        assertEquals("3 minutes", schedulerStallDurationText(181.0))
        assertEquals("1 hour, 1 minute", schedulerStallDurationText(3661.0))
        assertEquals("2 hours, 5 minutes", schedulerStallDurationText(7500.0))
        assertEquals("1 day, 2 hours", schedulerStallDurationText(93_600.0))
        assertEquals("2 days, 3 hours", schedulerStallDurationText(183_600.0))
        assertEquals("1 minute", schedulerStallDurationText(60.0))
        assertEquals("0 minutes", schedulerStallDurationText(0.0))
    }
}
