package com.uzairansar.hermex.ui.chat

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The request-card rule ported from iOS #1941 (`b373bf7e`, `ApprovalRequestInset.swift` /
 * `ClarificationRequestCard.swift` `collapsesWhileComposing`): a pending approval,
 * clarification or Hermes request card never covers a queued prompt strip while the
 * composer is focused.
 */
class ApprovalRequestInsetPolicyTest {

    @Test
    fun anExpandedCardCollapsesWhenTheComposerTakesFocusOverQueuedPrompts() {
        assertTrue(
            ApprovalRequestInsetPolicy.collapsesWhileComposing(
                isExpanded = true,
                isComposerFocused = true,
                hasQueuedPrompts = true,
            ),
        )
    }

    @Test
    fun aRequestArrivingWhileFocusedOverQueuedPromptsStartsCollapsed() {
        assertFalse(
            ApprovalRequestInsetPolicy.startsExpanded(
                isComposerFocused = true,
                hasQueuedPrompts = true,
            ),
        )
        assertFalse(
            ApprovalRequestInsetPolicy.showsExpandedCard(
                isExpanded = true,
                isComposerFocused = true,
                hasQueuedPrompts = true,
            ),
        )
    }

    @Test
    fun focusWithoutQueuedPromptsLeavesTheCardExpanded() {
        assertFalse(
            ApprovalRequestInsetPolicy.collapsesWhileComposing(
                isExpanded = true,
                isComposerFocused = true,
                hasQueuedPrompts = false,
            ),
        )
        assertTrue(
            ApprovalRequestInsetPolicy.startsExpanded(
                isComposerFocused = true,
                hasQueuedPrompts = false,
            ),
        )
        assertTrue(
            ApprovalRequestInsetPolicy.showsExpandedCard(
                isExpanded = true,
                isComposerFocused = true,
                hasQueuedPrompts = false,
            ),
        )
    }

    @Test
    fun queuedPromptsWithoutComposerFocusLeaveTheCardExpanded() {
        assertFalse(
            ApprovalRequestInsetPolicy.collapsesWhileComposing(
                isExpanded = true,
                isComposerFocused = false,
                hasQueuedPrompts = true,
            ),
        )
        assertTrue(
            ApprovalRequestInsetPolicy.startsExpanded(
                isComposerFocused = false,
                hasQueuedPrompts = true,
            ),
        )
    }

    @Test
    fun aCollapsedCardStaysCollapsedUntilExpandedFromItsBar() {
        assertFalse(
            ApprovalRequestInsetPolicy.collapsesWhileComposing(
                isExpanded = false,
                isComposerFocused = true,
                hasQueuedPrompts = true,
            ),
        )
        // Tapping the bar dismisses the keyboard first, so focus is gone and the card can expand.
        assertTrue(
            ApprovalRequestInsetPolicy.showsExpandedCard(
                isExpanded = true,
                isComposerFocused = false,
                hasQueuedPrompts = true,
            ),
        )
    }
}
