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

    // --- Hermes-chat slash routing (#403, iOS a6c2535c) ---

    @Test
    fun aSteerWithStagedFilesOnACanonicalHostQueuesInsteadOfSendingBareText() {
        // #665: `session.steer` carries no attachments, so the files ride with a queued prompt
        // (iOS `submitHermesStreamingMessage`: steer + pendingAttachments -> queue).
        assertEquals(
            StreamingSendRoute.Queue,
            StreamingSendRouter.route(
                "look at this",
                attachmentCount = 1,
                isStreaming = true,
                behavior = StreamingSendBehavior.Steer,
                stagedFilesDropSteer = true,
            ),
        )
        assertEquals(
            "without staged files Steer stays Steer",
            StreamingSendRoute.Steer,
            StreamingSendRouter.route(
                "more",
                attachmentCount = 0,
                isStreaming = true,
                behavior = StreamingSendBehavior.Steer,
                stagedFilesDropSteer = false,
            ),
        )
        assertEquals(
            "a webui Steer keeps the files with the steer",
            StreamingSendRoute.Steer,
            StreamingSendRouter.route(
                "look at this",
                attachmentCount = 1,
                isStreaming = true,
                behavior = StreamingSendBehavior.Steer,
                stagedFilesDropSteer = false,
            ),
        )
    }

    @Test
    fun hermesSlashCommandsSendWhenIdle() {
        for (behavior in StreamingSendBehavior.entries) {
            assertEquals(
                HermesSlashRoute.Send,
                StreamingSendRouter.hermesSlashRoute(
                    hasAttachments = false,
                    isStreaming = false,
                    behavior,
                ),
            )
        }
    }

    @Test
    fun hermesInterruptRedirectsMidRunAndKeepsAttachmentsQueued() {
        // /interrupt mid-run is Stop-and-send: session.redirect with the text, staged
        // files stay staged (iOS testInterruptCommandMidRunStopsAndSends).
        assertEquals(
            HermesSlashRoute.Redirect,
            StreamingSendRouter.hermesSlashRoute(
                hasAttachments = true,
                isStreaming = true,
                StreamingSendBehavior.Interrupt,
            ),
        )
        // Steer with staged attachments queues: only a fresh turn carries files.
        assertEquals(
            HermesSlashRoute.Queue,
            StreamingSendRouter.hermesSlashRoute(
                hasAttachments = true,
                isStreaming = true,
                StreamingSendBehavior.Steer,
            ),
        )
        assertEquals(
            HermesSlashRoute.Steer,
            StreamingSendRouter.hermesSlashRoute(
                hasAttachments = false,
                isStreaming = true,
                StreamingSendBehavior.Steer,
            ),
        )
        assertEquals(
            HermesSlashRoute.Queue,
            StreamingSendRouter.hermesSlashRoute(
                hasAttachments = false,
                isStreaming = true,
                StreamingSendBehavior.Queue,
            ),
        )
    }

    @Test
    fun hermesWorkspaceWaitsMidRun() {
        assertEquals(
            HermesSlashRoute.WaitForResponse,
            StreamingSendRouter.hermesWorkspaceRoute(isStreaming = true),
        )
        assertEquals(
            HermesSlashRoute.Send,
            StreamingSendRouter.hermesWorkspaceRoute(isStreaming = false),
        )
    }
}
