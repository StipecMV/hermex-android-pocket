package com.uzairansar.hermex.ui.chat

/**
 * Whether a pending request card stays expanded over the transcript, ported from iOS #1941
 * (`b373bf7e`, `ApprovalRequestInset.swift` / `ClarificationRequestCard.swift`
 * `collapsesWhileComposing`).
 *
 * iOS keeps an expanded approval, clarification or Hermes request card off the screen while the
 * composer is focused because its bottom-overlay card can cover queued prompt rows; tapping the
 * collapsed bar dismisses the keyboard before expanding. Android renders those cards in the top
 * `ChatStatusStack` overlay, where they can cover the queued prompt strip only when the strip is
 * present, so the same collapse rule keys on the visible queued prompts.
 */
internal object ApprovalRequestInsetPolicy {
    /** The expanded card would cover queued prompts the focused composer leaves on screen. */
    fun overlapsQueuedPrompts(isComposerFocused: Boolean, hasQueuedPrompts: Boolean): Boolean =
        isComposerFocused && hasQueuedPrompts

    /** A request that arrives while the composer is focused over queued prompts starts collapsed. */
    fun startsExpanded(isComposerFocused: Boolean, hasQueuedPrompts: Boolean): Boolean =
        !overlapsQueuedPrompts(isComposerFocused, hasQueuedPrompts)

    /** Composer focus collapses an already-expanded card; blur alone never expands it again. */
    fun collapsesWhileComposing(
        isExpanded: Boolean,
        isComposerFocused: Boolean,
        hasQueuedPrompts: Boolean,
    ): Boolean = isExpanded && overlapsQueuedPrompts(isComposerFocused, hasQueuedPrompts)

    /** Draw the full card only while it cannot cover the queued prompt strip. */
    fun showsExpandedCard(
        isExpanded: Boolean,
        isComposerFocused: Boolean,
        hasQueuedPrompts: Boolean,
    ): Boolean = isExpanded && !overlapsQueuedPrompts(isComposerFocused, hasQueuedPrompts)
}
