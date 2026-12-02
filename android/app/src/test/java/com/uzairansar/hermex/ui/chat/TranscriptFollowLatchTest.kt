package com.uzairansar.hermex.ui.chat

import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The follow latch as iOS `ChatScrollPolicy.resolveFollow` states it (af09b867 / #1680):
 * an explicit jump outlives the fling that was still coasting when it landed, and a
 * gesture settling away from the bottom does not undo it.
 */
class TranscriptFollowLatchTest {
    private val observationDraggingUp = TranscriptScrollObservation(
        isUserDragging = true,
        lastScrolledBackward = true,
        isNearBottom = false,
    )

    @Test
    fun sendKeepsFollowingThroughCoastingMomentum() {
        // Reader parked above the end, sends: follow is on and stays on while the old
        // fling keeps reporting backward offsets under a live gesture.
        val parked = TranscriptFollowLatch(isFollowing = false)
        val afterSend = transcriptFollowAfterSend(parked)

        assertTrue(afterSend.isFollowing)
        assertTrue(afterSend.ignoresCoastingGesture)

        val coasting = transcriptFollowState(afterSend, observationDraggingUp)
        assertTrue(coasting.isFollowing)
    }

    @Test
    fun newDragAfterSendTakesOwnershipBack() {
        val afterSend = transcriptFollowAfterSend()
        val dragging = resolveTranscriptFollow(afterSend, TranscriptFollowEvent.UserScrollBegin)

        assertFalse(dragging.isFollowing)
        assertFalse(dragging.ignoresCoastingGesture)

        // The backward offset that follows a *fresh* drag does clear follow.
        assertFalse(transcriptFollowState(dragging, observationDraggingUp).isFollowing)
    }

    @Test
    fun lateSettleSlightlyAboveTheEndDoesNotUndoTheJump() {
        val afterSend = transcriptFollowAfterSend()
        // The gesture that was coasting at send time settles a few pixels above the
        // true bottom: isAtBottom is false, so the latch keeps following.
        val settled = resolveTranscriptFollow(afterSend, TranscriptFollowEvent.UserScrollEnd(isAtBottom = false))

        assertTrue(settled.isFollowing)
        assertFalse(settled.ignoresCoastingGesture)
    }

    @Test
    fun settleAtTrueBottomReArmsFollowForAParkedReader() {
        val parked = TranscriptFollowLatch(isFollowing = false)
        val settled = resolveTranscriptFollow(parked, TranscriptFollowEvent.UserScrollEnd(isAtBottom = true))

        assertTrue(settled.isFollowing)
    }

    @Test
    fun gestureFreeScrollAwayFromTheBottomClearsFollow() {
        val following = TranscriptFollowLatch(isFollowing = true)
        val scrolledAway = resolveTranscriptFollow(
            following,
            TranscriptFollowEvent.ContentScrolled(
                isAtBottom = false,
                isUserScrolling = false,
                movedAwayFromBottom = true,
            ),
        )

        assertFalse(scrolledAway.isFollowing)
    }

    @Test
    fun gestureFreeLayoutGrowthDoesNotClearFollow() {
        val following = TranscriptFollowLatch(isFollowing = true)
        val grew = resolveTranscriptFollow(
            following,
            TranscriptFollowEvent.ContentScrolled(isAtBottom = false, isUserScrolling = false),
        )

        assertTrue(grew.isFollowing)
    }

    @Test
    fun arrowShowsOnlyWhenTheReaderIsAwayAndNotBeingFollowed() {
        // Away from the bottom while a reply streams: shown once the reader owns the view.
        assertTrue(transcriptShowsScrollToBottom(isNearBottom = false, isStreaming = true, isFollowing = false))
        // Same distance, but follow is latched on: streaming content hides the jitter.
        assertFalse(transcriptShowsScrollToBottom(isNearBottom = false, isStreaming = true, isFollowing = true))
        // Not streaming: proximity alone decides.
        assertTrue(transcriptShowsScrollToBottom(isNearBottom = false, isStreaming = false, isFollowing = false))
        assertFalse(transcriptShowsScrollToBottom(isNearBottom = true, isStreaming = false, isFollowing = false))
    }

    @Test
    fun cachedEscapeReturnsTheSameInstanceForUnchangedText() {
        val body = "the total is $5 and the rate is $10 per hour"
        val first = MarkdownMathEscaper.escapeCurrencyDollars(body)
        val second = MarkdownMathEscaper.escapeCurrencyDollars(body)

        // A memo hit returns the stored string, not a freshly built one.
        assertSame(first, second)
    }
}
