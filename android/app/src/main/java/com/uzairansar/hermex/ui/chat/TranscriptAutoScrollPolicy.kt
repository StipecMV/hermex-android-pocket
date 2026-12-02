package com.uzairansar.hermex.ui.chat

internal data class TranscriptScrollObservation(
    val isUserDragging: Boolean,
    val lastScrolledBackward: Boolean,
    val isNearBottom: Boolean,
)

internal data class TranscriptScrollMetrics(
    val observation: TranscriptScrollObservation,
    val distanceFromBottomPixels: Int,
)

internal const val TRANSCRIPT_USER_SCROLL_COOLDOWN_MILLIS = 250L

/**
 * Auto-follow as an explicit latch, ported from iOS `ChatScrollPolicy.FollowLatch`
 * (iOS 88a817d1 / #341, af09b867 / #1680). [transcriptFollowState] below stays the
 * caller-facing form the transcript already uses; the latch adds the two cases it
 * cannot express:
 *
 *  - an explicit jump (a send, Stop & send, or the scroll-to-bottom tap) must survive a
 *    fling that was still coasting when it landed — iOS `ignoresCoastingGesture`;
 *  - a gesture settling at the true bottom re-arms following, while a settle elsewhere
 *    keeps whatever the latch was, so a late settle report cannot undo the jump.
 */
internal data class TranscriptFollowLatch(
    val isFollowing: Boolean = true,
    /**
     * Set by [TranscriptFollowEvent.Reset]. Until a drag begins or a gesture settles,
     * offset changes still flagged as user scrolling belong to momentum that predates
     * the explicit action and must not switch follow off.
     */
    val ignoresCoastingGesture: Boolean = false,
)

internal sealed interface TranscriptFollowEvent {
    /** An explicit jump to the latest content: a send, Stop & send, or the arrow tap. */
    object Reset : TranscriptFollowEvent

    object UserScrollBegin : TranscriptFollowEvent

    /** A drag with no momentum after [TRANSCRIPT_USER_SCROLL_COOLDOWN_MILLIS], or deceleration at rest. */
    data class UserScrollEnd(val isAtBottom: Boolean) : TranscriptFollowEvent

    data class ContentScrolled(
        val isAtBottom: Boolean,
        val isUserScrolling: Boolean,
        val movedAwayFromBottom: Boolean = false,
        val wasNearBottom: Boolean = true,
    ) : TranscriptFollowEvent
}

internal fun resolveTranscriptFollow(
    current: TranscriptFollowLatch,
    event: TranscriptFollowEvent,
): TranscriptFollowLatch = when (event) {
    TranscriptFollowEvent.Reset -> TranscriptFollowLatch(isFollowing = true, ignoresCoastingGesture = true)
    TranscriptFollowEvent.UserScrollBegin -> TranscriptFollowLatch(isFollowing = false, ignoresCoastingGesture = false)
    is TranscriptFollowEvent.UserScrollEnd -> TranscriptFollowLatch(
        isFollowing = event.isAtBottom || current.isFollowing,
        ignoresCoastingGesture = false,
    )
    is TranscriptFollowEvent.ContentScrolled -> when {
        event.isUserScrolling ->
            if (current.ignoresCoastingGesture) current.copy() else current.copy(isFollowing = false)
        event.movedAwayFromBottom -> current.copy(isFollowing = false)
        event.isAtBottom && event.wasNearBottom -> current.copy(isFollowing = true)
        else -> current
    }
}

/** The latch a send arms: follow is on and coasting momentum cannot clear it. */
internal fun transcriptFollowAfterSend(current: TranscriptFollowLatch = TranscriptFollowLatch()): TranscriptFollowLatch =
    resolveTranscriptFollow(current, TranscriptFollowEvent.Reset)

internal fun transcriptFollowState(
    currentlyFollowing: Boolean,
    observation: TranscriptScrollObservation,
): Boolean = resolveTranscriptFollow(
    current = TranscriptFollowLatch(isFollowing = currentlyFollowing),
    event = observation.asFollowEvent(),
).isFollowing

internal fun transcriptFollowState(
    latch: TranscriptFollowLatch,
    observation: TranscriptScrollObservation,
): TranscriptFollowLatch = resolveTranscriptFollow(latch, observation.asFollowEvent())

/**
 * One layout report, expressed as the iOS event it corresponds to. A backward drag is an
 * offset change during a gesture (`contentScrolled(isUserScrolling: true)`); a forward one
 * is the gesture settling, which re-arms at the bottom and leaves the latch alone elsewhere.
 *
 * A gesture-free report carries [TranscriptScrollObservation.isNearBottom] only, so it is
 * mapped as "near bottom, not at bottom": iOS re-arms follow when a relayout *clamps* to the
 * true bottom from nearby, and that flag does not exist on this side yet. Adding it is a
 * change in the transcript's layout observer (`ChatRoute`), not in this policy.
 */
private fun TranscriptScrollObservation.asFollowEvent(): TranscriptFollowEvent = when {
    !isUserDragging -> TranscriptFollowEvent.ContentScrolled(
        isAtBottom = false,
        isUserScrolling = false,
        movedAwayFromBottom = false,
        wasNearBottom = isNearBottom,
    )
    lastScrolledBackward -> TranscriptFollowEvent.ContentScrolled(
        isAtBottom = isNearBottom,
        isUserScrolling = true,
    )
    else -> TranscriptFollowEvent.UserScrollEnd(isAtBottom = isNearBottom)
}

/** iOS `ChatScrollPolicy.showsScrollToBottomButton`: proximity hides the arrow, not the latch. */
internal fun transcriptShowsScrollToBottom(
    isNearBottom: Boolean,
    isStreaming: Boolean,
    isFollowing: Boolean,
): Boolean = !isNearBottom && (!isStreaming || !isFollowing)

internal fun shouldAutoScrollTranscript(
    followsBottom: Boolean,
    isScrollInProgress: Boolean,
    isUserScrollCooldownActive: Boolean = false,
): Boolean = followsBottom && !isScrollInProgress && !isUserScrollCooldownActive

internal fun isTranscriptNearBottom(
    totalItemsCount: Int,
    lastVisibleIndex: Int,
    lastVisibleOffset: Int,
    lastVisibleSize: Int,
    viewportEndOffset: Int,
    tolerancePixels: Int,
): Boolean = totalItemsCount == 0 || (
    lastVisibleIndex == totalItemsCount - 1 &&
        lastVisibleOffset + lastVisibleSize - viewportEndOffset <= tolerancePixels
    )

internal fun transcriptReadingOlderState(
    currentlyReadingOlder: Boolean,
    isNearBottom: Boolean,
    distanceFromBottomPixels: Int,
    nearBottomTolerancePixels: Int,
    hysteresisPixels: Int,
): Boolean = when {
    isNearBottom -> false
    currentlyReadingOlder -> true
    else -> distanceFromBottomPixels > nearBottomTolerancePixels + hysteresisPixels
}

internal fun isTranscriptBottomVisible(
    totalItemsCount: Int,
    lastVisibleIndex: Int,
    lastVisibleOffset: Int,
    lastVisibleSize: Int,
    viewportEndOffset: Int,
    tolerancePixels: Int = 2,
): Boolean = totalItemsCount == 0 || (
    lastVisibleIndex == totalItemsCount - 1 &&
        lastVisibleOffset + lastVisibleSize <= viewportEndOffset + tolerancePixels
    )
