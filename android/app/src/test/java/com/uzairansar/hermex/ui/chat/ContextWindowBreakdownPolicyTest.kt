package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.core.model.ContextWindowSnapshot
import com.uzairansar.hermex.core.model.HermesContextBreakdown
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The context ring and popover's pure presentation (iOS `ContextWindowIndicatorPresentation` /
 * `ContextWindowPopover`, `ContextWindowIndicatorView.swift`, #1933).
 */
class ContextWindowBreakdownPolicyTest {
    private fun snapshot(used: Int?, total: Int? = 100_000) = ContextWindowSnapshot(
        contextLength = total,
        lastPromptTokens = used,
    )

    private fun loaded(
        json: String,
        snapshot: ContextWindowSnapshot? = null,
    ): ContextWindowBreakdownState.Loaded = ContextWindowBreakdownState.Loaded(
        HermesContextBreakdown.fromReply(Json.parseToJsonElement(json).jsonObject).let { breakdown ->
            if (snapshot == null) breakdown else breakdown.copy(snapshot = snapshot)
        },
    )

    @Test
    fun theRingIsInteractiveFromItsPercentageORABreakdownLoader() {
        val estimated = ContextWindowBreakdownPolicy.presentation(snapshot(25_000), loadsBreakdown = false)
        assertEquals("25", estimated.percentageLabel)
        assertTrue(estimated.isInteractive)
        assertFalse(estimated.percentageLabel == CONTEXT_NO_PERCENTAGE)

        val hermesEmpty = ContextWindowBreakdownPolicy.presentation(null, loadsBreakdown = true)
        assertEquals(CONTEXT_NO_PERCENTAGE, hermesEmpty.percentageLabel)
        assertTrue(hermesEmpty.isInteractive)

        val inert = ContextWindowBreakdownPolicy.presentation(null, loadsBreakdown = false)
        assertFalse(inert.isInteractive)
    }

    @Test
    fun aWebuiKeepsItsFourUsageRowsAndAHermesChatDropsUnavailableOnes() {
        val full = ContextWindowSnapshot(
            contextLength = 8_000,
            lastPromptTokens = 2_000,
            inputTokens = 1_800,
            outputTokens = 200,
            thresholdTokens = 7_000,
            estimatedCost = 0.0123,
        )
        assertEquals(
            listOf(
                ContextWindowUsageRow("Input", "1.8K"),
                ContextWindowUsageRow("Output", "200"),
                ContextWindowUsageRow("Threshold", "7.0K"),
                ContextWindowUsageRow("Cost", "$0.0123"),
            ),
            ContextWindowBreakdownPolicy.usageRows(full, loadsBreakdown = false),
        )
        assertEquals(
            listOf(
                ContextWindowUsageRow("Input", "1.8K"),
                ContextWindowUsageRow("Output", "200"),
            ),
            ContextWindowBreakdownPolicy.usageRows(full, loadsBreakdown = true),
        )
        assertTrue(
            ContextWindowBreakdownPolicy.usageRows(
                ContextWindowSnapshot(contextLength = 8_000, lastPromptTokens = 2_000),
                loadsBreakdown = true,
            ).isEmpty(),
        )
    }

    @Test
    fun theHeadlineIsADashWhileLoadingThenTheSnapshotAndEstimatedOnlyWhileItShowsTheEstimate() {
        val estimate = snapshot(11_424, total = 256_000)
        val loadedEstimate = loaded(
            """{"categories":[{"id":"a","tokens":100}],"estimated_total":100,"context_estimated":true}""",
            snapshot = estimate,
        )

        assertEquals(ContextWindowHeadline.Loading, ContextWindowBreakdownPolicy.headline(null, ContextWindowBreakdownState.Loading))
        assertEquals(
            ContextWindowHeadline.Tokens("11.4K / 256.0K"),
            ContextWindowBreakdownPolicy.headline(null, loadedEstimate),
        )
        assertTrue(ContextWindowBreakdownPolicy.headlineIsEstimate(null, loadedEstimate))
        assertTrue(ContextWindowBreakdownPolicy.headlineIsEstimate(estimate, loadedEstimate))

        val liveUsage = snapshot(20_000, total = 256_000)
        assertEquals(
            ContextWindowHeadline.Tokens("20.0K / 256.0K"),
            ContextWindowBreakdownPolicy.headline(liveUsage, loadedEstimate),
        )
        assertFalse("live usage is not the breakdown's estimate", ContextWindowBreakdownPolicy.headlineIsEstimate(liveUsage, loadedEstimate))

        val notEstimated = loaded(
            """{"categories":[],"estimated_total":0,"context_estimated":false}""",
            snapshot = estimate,
        )
        assertFalse(ContextWindowBreakdownPolicy.headlineIsEstimate(null, notEstimated))
        assertEquals(
            ContextWindowHeadline.Unavailable,
            ContextWindowBreakdownPolicy.headline(null, ContextWindowBreakdownState.Unavailable),
        )
        assertNull(ContextWindowBreakdownPolicy.shownSnapshot(null, ContextWindowBreakdownState.Loading))
    }

    @Test
    fun tokensFormatLikeIos() {
        assertEquals("200", ContextWindowBreakdownPolicy.formatTokens(200))
        assertEquals("12.3K", ContextWindowBreakdownPolicy.formatTokens(12_345))
        assertEquals("1.5M", ContextWindowBreakdownPolicy.formatTokens(1_500_000))
    }
}
