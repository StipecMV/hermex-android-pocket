package com.uzairansar.hermex.ui.chat

/**
 * How the composer's model pill and its two mode pills share their row (#612).
 *
 * The model pill used to be the row's only weighted child beside the reasoning pill (min 84dp),
 * the Fast pill and three 48dp buttons, so on a narrow phone the fixed children took the row and
 * `Modifier.weight(1f)` left the model pill 0dp — the pill (and with it the chosen model) simply
 * vanished. The buttons now sit on their own row below, and the mode pills share the model's row
 * only when a readable model width remains; otherwise they wrap onto the line below.
 */
internal object ComposerPillLayout {
    /** The narrowest the model pill may be while still showing the chosen model's name. */
    const val MODEL_PILL_MIN_WIDTH_DP = 96

    /** The reasoning pill's min width (`HermexSelectorPill(minWidth = 84.dp)`). */
    const val REASONING_PILL_WIDTH_DP = 84

    /** The Fast pill's width: "Normal" with its horizontal padding. */
    const val FAST_PILL_WIDTH_DP = 64

    /** The gap between the pills in a row (and between the stacked rows). */
    const val PILL_GAP_DP = 4

    /** The width the row's horizontal padding takes from the composer on both sides. */
    const val HORIZONTAL_PADDING_DP = 10

    private fun modePillWidths(showsReasoning: Boolean, showsFast: Boolean): List<Int> = listOfNotNull(
        REASONING_PILL_WIDTH_DP.takeIf { showsReasoning },
        FAST_PILL_WIDTH_DP.takeIf { showsFast },
    )

    private fun rowContentWidthDp(screenWidthDp: Int): Int =
        (screenWidthDp.coerceAtLeast(0) - 2 * HORIZONTAL_PADDING_DP).coerceAtLeast(0)

    /**
     * Whether the mode pills fit beside a readable model pill in a composer [screenWidthDp] wide:
     * true only when the model pill keeps at least [MODEL_PILL_MIN_WIDTH_DP] after the pills and
     * their gaps inside the row's horizontal padding.
     */
    fun modePillsShareModelRow(
        screenWidthDp: Int,
        showsReasoning: Boolean,
        showsFast: Boolean,
    ): Boolean {
        val modes = modePillWidths(showsReasoning, showsFast)
        val needed = MODEL_PILL_MIN_WIDTH_DP + modes.sum() + PILL_GAP_DP * modes.size
        return rowContentWidthDp(screenWidthDp) >= needed
    }

    /**
     * The width the model pill gets in a composer [screenWidthDp] wide: the row's leftover beside
     * the mode pills when they share its row, else the whole row content once they wrap below.
     * Never below [MODEL_PILL_MIN_WIDTH_DP] for any phone-width screen that can hold it.
     */
    fun modelPillWidthDp(
        screenWidthDp: Int,
        showsReasoning: Boolean,
        showsFast: Boolean,
    ): Int {
        val content = rowContentWidthDp(screenWidthDp)
        if (!modePillsShareModelRow(screenWidthDp, showsReasoning, showsFast)) return content
        val modes = modePillWidths(showsReasoning, showsFast)
        return (content - modes.sum() - PILL_GAP_DP * modes.size).coerceAtLeast(0)
    }
}
