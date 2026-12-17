package com.uzairansar.hermex.ui.panels

import com.uzairansar.hermex.core.model.CronJob
import com.uzairansar.hermex.core.model.CronLatestExecution
import com.uzairansar.hermex.core.model.CronLiveExecution
import com.uzairansar.hermex.core.model.CronMissedRuns
import com.uzairansar.hermex.core.model.CronRunOutcome
import com.uzairansar.hermex.core.model.CronRunSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskStopAndRunOutcomeTest {
    @Test
    fun cancelledRecentRunShowsStoppedNotCompleted() {
        val job = CronJob(
            jobId = "j1",
            name = "Weekly",
            lastStatus = "cancelled",
            lastRunAt = com.uzairansar.hermex.core.model.CronDateValue(epochSeconds = 100.0),
        )
        val run = recentRuns(listOf(job)).single()
        assertEquals(RecentRunOutcome.Stopped, run.outcome)
        assertFalse(run.didFail)
    }

    @Test
    fun deliveryFailureAndUnknownStatusMapAsIos() {
        assertEquals(RecentRunOutcome.Failed, recentRunOutcome("delivery_failed"))
        assertEquals(RecentRunOutcome.Failed, recentRunOutcome("error"))
        assertEquals(RecentRunOutcome.Completed, recentRunOutcome("ok"))
        assertEquals(RecentRunOutcome.Unknown, recentRunOutcome("mystery"))
        assertEquals(RecentRunOutcome.Unknown, recentRunOutcome(null))
    }

    @Test
    fun hostRunTitleRecordsStoppedMissedFailedAndCompleted() {
        assertEquals(CronRunOutcome.Stopped("user stopped"), CronRunOutcome.fromHostTitle("CANCELLED · user stopped"))
        assertEquals(CronRunOutcome.Missed("host asleep"), CronRunOutcome.fromHostTitle("MISSED · host asleep"))
        assertEquals(CronRunOutcome.Failed("boom"), CronRunOutcome.fromHostTitle("FAILED · boom"))
        assertEquals(CronRunOutcome.Completed, CronRunOutcome.fromHostTitle("COMPLETED · done"))
        assertEquals(CronRunOutcome.Stopped(null), CronRunOutcome.fromHostTitle("CANCELLED ·  "))
        assertNull(CronRunOutcome.fromHostTitle("OTHER · x"))
        assertEquals(
            CronRunOutcome.Stopped("user stopped"),
            CronRunSummary(title = "CANCELLED · user stopped").recordedOutcome,
        )
    }

    @Test
    fun lastRunStoppedReasonUsesLatestExecutionErrorFirstLine() {
        val job = CronJob(
            jobId = "j1",
            latestExecution = CronLatestExecution(status = "cancelled", error = "User stopped it\nmore detail"),
        )
        assertEquals(CronRunStop("User stopped it"), job.lastRunStop)
        val noReason = CronJob(jobId = "j2", latestExecution = CronLatestExecution(status = "cancelled"))
        assertEquals(CronRunStop(null), noReason.lastRunStop)
        assertNull(CronJob(jobId = "j3", latestExecution = CronLatestExecution(status = "completed")).lastRunStop)
    }

    @Test
    fun stopReplacesRunOnlyWhenLiveRunsAreTrackedAndRunIsActive() {
        val idle = CronJob(jobId = "j1", liveExecution = CronLiveExecution.Idle)
        val inFlight = CronJob(jobId = "j2", liveExecution = CronLiveExecution.InFlight)
        assertFalse(tracksLiveRuns(listOf(CronJob(jobId = "legacy"))))
        assertTrue(tracksLiveRuns(listOf(idle)))
        assertFalse(taskOffersStop(idle, tracksLiveRuns = true, hasRunningElapsed = false))
        assertTrue(taskOffersStop(inFlight, tracksLiveRuns = true, hasRunningElapsed = true))
        assertFalse(taskOffersStop(inFlight, tracksLiveRuns = false, hasRunningElapsed = true))
    }

    @Test
    fun missedRunsCarryIosCatchUpValuesAndChangeDetection() {
        assertEquals(null, CronMissedRuns.ServerDefault.catchUp)
        assertEquals(true, CronMissedRuns.RunOnce.catchUp)
        assertEquals(false, CronMissedRuns.Skip.catchUp)
        assertEquals(CronMissedRuns.RunOnce, CronMissedRuns.from(true))
        assertEquals(CronMissedRuns.Skip, CronMissedRuns.from(false))
        assertEquals(CronMissedRuns.ServerDefault, CronMissedRuns.from(null))
        assertFalse(CronMissedRuns.ServerDefault.isChangedFrom(CronJob(catchUp = null)))
        assertTrue(CronMissedRuns.Skip.isChangedFrom(CronJob(catchUp = true)))
    }

    @Test
    fun stopBannerMatchesStopOrFinishedBeforeStop() {
        assertEquals("Stopped", stopBanner(true, "cancelled"))
        assertEquals("Finished before it could stop", stopBanner(true, "completed"))
    }
}
