package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.core.model.ContextWindowSnapshot
import com.uzairansar.hermex.core.model.HermesContextBreakdown
import java.util.Locale

internal const val CONTEXT_NO_PERCENTAGE = "–"

/**
 * The ring's state (iOS `ContextWindowIndicatorPresentation`, `ContextWindowIndicatorView.swift:3-20`,
 * #1933): a Hermes chat opens the popover even before its first usage snapshot, showing a dash
 * until the breakdown's estimate lands.
 */
internal data class ContextWindowIndicatorPresentation(
    val percentage: Double?,
    val loadsBreakdown: Boolean,
) {
    val percentageLabel: String
        get() = percentage?.let { (it * 100).toInt().toString() } ?: CONTEXT_NO_PERCENTAGE

    val isInteractive: Boolean
        get() = percentage != null || loadsBreakdown
}

/** The popover's one read of `session.context_breakdown` per opening (iOS `BreakdownState`). */
internal sealed interface ContextWindowBreakdownState {
    data object Loading : ContextWindowBreakdownState
    data object Unavailable : ContextWindowBreakdownState
    data class Loaded(val breakdown: HermesContextBreakdown) : ContextWindowBreakdownState
}

/** One usage row: the catalogue key for its label, and its formatted value (null = Unavailable). */
internal data class ContextWindowUsageRow(
    val labelKey: String,
    val value: String?,
)

internal sealed interface ContextWindowHeadline {
    data class Tokens(val label: String) : ContextWindowHeadline
    data object Loading : ContextWindowHeadline
    data object Unavailable : ContextWindowHeadline
}

/**
 * The indicator and popover's pure presentation (iOS `ContextWindowFormatter` +
 * `ContextWindowPopover`, #1933). Hermes chats show only their own non-null Input/Output rows and
 * no always-"Unavailable" Threshold/Cost rows; a webui keeps all four.
 */
internal object ContextWindowBreakdownPolicy {
    fun presentation(snapshot: ContextWindowSnapshot?, loadsBreakdown: Boolean): ContextWindowIndicatorPresentation =
        ContextWindowIndicatorPresentation(percentage = snapshot?.percentage, loadsBreakdown = loadsBreakdown)

    fun formatTokens(count: Int): String = when {
        count >= 1_000_000 -> String.format(Locale.US, "%.1fM", count / 1_000_000.0)
        count >= 1_000 -> String.format(Locale.US, "%.1fK", count / 1_000.0)
        else -> count.toString()
    }

    fun tokensLabel(snapshot: ContextWindowSnapshot): String {
        val used = snapshot.tokensUsed ?: return "Unavailable"
        val total = snapshot.contextLength ?: return "Unavailable"
        return "${formatTokens(used)} / ${formatTokens(total)}"
    }

    fun usageRows(snapshot: ContextWindowSnapshot?, loadsBreakdown: Boolean): List<ContextWindowUsageRow> {
        if (snapshot == null) return emptyList()
        if (!loadsBreakdown) {
            return listOf(
                ContextWindowUsageRow("Input", snapshot.inputTokens?.let(::formatTokens)),
                ContextWindowUsageRow("Output", snapshot.outputTokens?.let(::formatTokens)),
                ContextWindowUsageRow(
                    "Threshold",
                    snapshot.thresholdTokens?.takeIf { it > 0 }?.let(::formatTokens),
                ),
                ContextWindowUsageRow(
                    "Cost",
                    snapshot.estimatedCost?.let { String.format(Locale.US, "$%.4f", it) },
                ),
            )
        }
        return listOfNotNull(
            snapshot.inputTokens?.let { ContextWindowUsageRow("Input", formatTokens(it)) },
            snapshot.outputTokens?.let { ContextWindowUsageRow("Output", formatTokens(it)) },
        )
    }

    fun shownSnapshot(
        snapshot: ContextWindowSnapshot?,
        state: ContextWindowBreakdownState,
    ): ContextWindowSnapshot? =
        snapshot ?: (state as? ContextWindowBreakdownState.Loaded)?.breakdown?.snapshot

    fun headline(
        snapshot: ContextWindowSnapshot?,
        state: ContextWindowBreakdownState,
    ): ContextWindowHeadline {
        val shown = shownSnapshot(snapshot, state)
        if (shown != null) return ContextWindowHeadline.Tokens(tokensLabel(shown))
        return if (state is ContextWindowBreakdownState.Loading) {
            ContextWindowHeadline.Loading
        } else {
            ContextWindowHeadline.Unavailable
        }
    }

    fun headlineIsEstimate(
        snapshot: ContextWindowSnapshot?,
        state: ContextWindowBreakdownState,
    ): Boolean {
        val loaded = (state as? ContextWindowBreakdownState.Loaded)?.breakdown ?: return false
        if (!loaded.isEstimated) return false
        val estimate = loaded.snapshot ?: return false
        return shownSnapshot(snapshot, state) == estimate
    }
}
