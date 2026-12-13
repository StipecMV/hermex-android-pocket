package com.uzairansar.hermex.ui.panels

import com.uzairansar.hermex.core.model.CronDateValue
import com.uzairansar.hermex.core.model.CronJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pins the "Ran Recently" derivation/order ported from iOS `CronRecentCompletion` (#161). */
class TaskRecentRunsTest {

    private fun job(
        id: String,
        name: String? = id,
        lastRunSeconds: Double? = null,
        lastStatus: String? = null,
    ) = CronJob(
        jobId = id,
        name = name,
        lastRunAt = lastRunSeconds?.let { CronDateValue(epochSeconds = it) },
        lastStatus = lastStatus,
    )

    @Test
    fun onlyJobsThatHaveRunProduceACompletion() {
        val runs = recentRuns(
            listOf(
                job("never"),
                job("ran", lastRunSeconds = 100.0),
            ),
        )

        assertEquals(listOf("ran"), runs.map { it.job.jobId })
    }

    @Test
    fun completionsAreNewestFirst() {
        val runs = recentRuns(
            listOf(
                job("older", lastRunSeconds = 100.0),
                job("newest", lastRunSeconds = 300.0),
                job("middle", lastRunSeconds = 200.0),
            ),
        )

        assertEquals(listOf("newest", "middle", "older"), runs.map { it.job.jobId })
        assertEquals(listOf(300.0, 200.0, 100.0), runs.map { it.completedAt })
    }

    @Test
    fun failureIsReadFromTheLastStatus() {
        val runs = recentRuns(
            listOf(
                job("ok", lastRunSeconds = 100.0, lastStatus = "success"),
                job("error", lastRunSeconds = 200.0, lastStatus = "error"),
                job("failed", lastRunSeconds = 300.0, lastStatus = "failed"),
            ),
        ).associateBy { it.job.jobId }

        assertFalse(runs.getValue("ok").didFail)
        assertTrue(runs.getValue("error").didFail)
        assertTrue(runs.getValue("failed").didFail)
    }

    @Test
    fun displayNameComesFromTheJobName() {
        val run = recentRuns(listOf(job("id", name = "Nightly report", lastRunSeconds = 100.0))).single()

        assertEquals("Nightly report", run.displayName)
    }

    @Test
    fun compactCountAndShowAllAreThree() {
        assertEquals(3, COMPACT_RECENT_RUN_COUNT)
        val runs = recentRuns((1..5).map { job("j$it", lastRunSeconds = it.toDouble()) })

        assertEquals(listOf("j5", "j4", "j3"), recentRunsVisible(runs, showingAll = false).map { it.job.jobId })
        assertEquals(runs, recentRunsVisible(runs, showingAll = true))
    }
}
