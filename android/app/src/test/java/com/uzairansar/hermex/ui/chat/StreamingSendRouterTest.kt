package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.data.preferences.StreamingSendBehavior
import org.junit.Assert.assertEquals
import org.junit.Test

class StreamingSendRouterTest {
    @Test
    fun anEmptyComposerIsIgnored() {
        assertEquals(
            StreamingSendRoute.Ignore,
            StreamingSendRouter.route("", 0, isStreaming = true, StreamingSendBehavior.Steer),
        )
    }

    @Test
    fun idlingComposerSends() {
        assertEquals(
            StreamingSendRoute.Send,
            StreamingSendRouter.route("hello", 0, isStreaming = false, StreamingSendBehavior.Steer),
        )
    }

    @Test
    fun aFileOnlyDraftIsAlwaysQueuedMidRun() {
        for (behavior in StreamingSendBehavior.entries) {
            assertEquals(
                "file-only draft must queue for $behavior",
                StreamingSendRoute.QueueOnly,
                StreamingSendRouter.route("   ", 2, isStreaming = true, behavior),
            )
        }
    }

    @Test
    fun textFollowsTheConfiguredBehavior() {
        assertEquals(
            StreamingSendRoute.Steer,
            StreamingSendRouter.route("more", 0, isStreaming = true, StreamingSendBehavior.Steer),
        )
        assertEquals(
            StreamingSendRoute.Queue,
            StreamingSendRouter.route("more", 1, isStreaming = true, StreamingSendBehavior.Queue),
        )
        assertEquals(
            StreamingSendRoute.Interrupt,
            StreamingSendRouter.route("more", 0, isStreaming = true, StreamingSendBehavior.Interrupt),
        )
    }
}
