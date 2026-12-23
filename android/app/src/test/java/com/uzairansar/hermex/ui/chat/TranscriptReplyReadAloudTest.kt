package com.uzairansar.hermex.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Ported expectations from iOS `ChatView` read-aloud (#1936): a reply is read once only when
 * the chat watched its run on screen in the active scene, the screen reader is running, and
 * the completion arrived live.
 */
class TranscriptReplyReadAloudTest {

    private val reply = ChatCompletedReply(runId = "run-1", text = "Done.")

    @Test
    fun aWatchedLiveReplyIsReadOnce() {
        val tracker = TranscriptReplyReadAloudTracker()
        tracker.onActiveRunChanged(
            previousRunId = null,
            runId = "run-1",
            isOnScreen = true,
            isSceneActive = true,
        )

        assertEquals(
            "Done.",
            tracker.replyToRead(
                reply = reply,
                screenReaderRunning = true,
                isOnScreen = true,
                isSceneActive = true,
            ),
        )
        assertNull(
            "the same completion is never read twice",
            tracker.replyToRead(
                reply = reply,
                screenReaderRunning = true,
                isOnScreen = true,
                isSceneActive = true,
            ),
        )
    }

    @Test
    fun anAlreadyFinishedReplyRecoveredOnOpenIsNotRead() {
        val tracker = TranscriptReplyReadAloudTracker()

        assertNull(
            tracker.replyToRead(
                reply = reply,
                screenReaderRunning = true,
                isOnScreen = true,
                isSceneActive = true,
            ),
        )
    }

    @Test
    fun leavingTheChatOrDeactivatingTheSceneForgetsWatchedRuns() {
        val tracker = TranscriptReplyReadAloudTracker()
        tracker.onActiveRunChanged(null, "run-1", isOnScreen = true, isSceneActive = true)
        tracker.forgetWatchedRuns()
        assertNull(tracker.replyToRead(reply, screenReaderRunning = true, isOnScreen = true, isSceneActive = true))

        tracker.onActiveRunChanged(null, "run-1", isOnScreen = true, isSceneActive = true)
        assertNull(tracker.replyToRead(reply, screenReaderRunning = false, isOnScreen = true, isSceneActive = true))
        // A refused read still spends the watched run; turning the screen reader on later is silent.
        assertNull(tracker.replyToRead(reply, screenReaderRunning = true, isOnScreen = true, isSceneActive = true))
    }

    @Test
    fun anInactiveSceneNeverWatchesARunAndOpeningMidRunWatchesIt() {
        val tracker = TranscriptReplyReadAloudTracker()
        tracker.onActiveRunChanged(null, "run-1", isOnScreen = true, isSceneActive = false)
        assertNull(tracker.replyToRead(reply, screenReaderRunning = true, isOnScreen = true, isSceneActive = true))

        // Returning to a chat while the run is still going watches it for its completion.
        tracker.onActiveRunChanged(null, "run-1", isOnScreen = true, isSceneActive = true)
        assertEquals("Done.", tracker.replyToRead(reply, screenReaderRunning = true, isOnScreen = true, isSceneActive = true))
    }

    @Test
    fun aQueuedNextTurnWatchesAndReadsItsOwnReplyOnce() {
        val tracker = TranscriptReplyReadAloudTracker()
        tracker.onActiveRunChanged(null, "run-1", isOnScreen = true, isSceneActive = true)
        assertEquals(
            "First.",
            tracker.replyToRead(
                ChatCompletedReply("run-1", "First."),
                screenReaderRunning = true,
                isOnScreen = true,
                isSceneActive = true,
            ),
        )
        tracker.onActiveRunChanged("run-1", "run-2", isOnScreen = true, isSceneActive = true)
        assertEquals(
            "Second.",
            tracker.replyToRead(
                ChatCompletedReply("run-2", "Second."),
                screenReaderRunning = true,
                isOnScreen = true,
                isSceneActive = true,
            ),
        )
    }
}
