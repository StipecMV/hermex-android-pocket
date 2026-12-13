package com.uzairansar.hermex.ui.panels

import com.uzairansar.hermex.core.model.CronRunSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CronRunHistoryPagingTest {
    @Test
    fun remainingCountUsesServerTotalNotRowsOnScreen() {
        val runs = List(CRON_HISTORY_PAGE_SIZE) { CronRunSummary(filename = "run-$it.md") }
        val state = PanelsUiState(
            selectedCronRuns = runs,
            cronRunTotal = 62,
            cronRunOffset = CRON_HISTORY_PAGE_SIZE,
        )

        assertEquals(12, state.remainingCronRunCount)
        assertTrue(state.canLoadMoreCronRuns)
    }

    @Test
    fun loadMoreStopsAtTotalEvenWhenAPageReturnedFewerRows() {
        assertTrue(cronRunHistoryCanLoadMore(offset = CRON_HISTORY_PAGE_SIZE, total = 62))
        assertFalse(cronRunHistoryCanLoadMore(offset = 62, total = 62))
        assertFalse(cronRunHistoryCanLoadMore(offset = 50, total = null))
    }

    @Test
    fun remainingCountNeverGoesNegative() {
        assertEquals(0, cronRunHistoryRemainingCount(total = 10, loadedCount = 50))
        assertEquals(0, cronRunHistoryRemainingCount(total = null, loadedCount = 50))
    }
}
