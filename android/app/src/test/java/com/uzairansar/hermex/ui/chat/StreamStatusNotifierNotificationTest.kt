package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.push.BotTurnNotificationKey
import kotlinx.coroutines.Job
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** #623: one live stream card per running chat turn, with the chat title and a clean release. */
class StreamStatusNotifierNotificationTest {
    private val labels = StreamStatusLabels(
        responding = "Responding",
        streaming = "Streaming",
        checking = "Checking stream",
        reconnectingTitle = "Hermes is reconnecting the response stream",
        reconnectingContent = "Reconnecting stream",
    )

    private data class StreamStatusLabels(
        val responding: String,
        val streaming: String,
        val checking: String,
        val reconnectingTitle: String,
        val reconnectingContent: String,
    )

    private fun copy(
        sessionTitle: String? = null,
        recoveryLabel: String? = null,
        toolActivity: String? = null,
        preview: String? = null,
    ) = streamStatusNotificationCopy(
        sessionTitle = sessionTitle,
        recoveryLabel = recoveryLabel,
        toolActivity = toolActivity,
        preview = preview,
        respondingLabel = labels.responding,
        streamingLabel = labels.streaming,
        checkingLabel = labels.checking,
        reconnectingTitleLabel = labels.reconnectingTitle,
        reconnectingContentLabel = labels.reconnectingContent,
    )

    @Test
    fun theRunningCardUsesTheChatTitle() {
        val copy = copy(sessionTitle = "Nightly build", toolActivity = "Reading files")

        assertEquals("Nightly build", copy.title)
        assertEquals("Reading files", copy.content)
    }

    @Test
    fun aChatWithoutATitleFallsBackToTheExistingStreamCopy() {
        val copy = copy(sessionTitle = "   ")

        assertEquals("Responding", copy.title)
        assertEquals("Streaming", copy.content)
    }

    @Test
    fun recoveryLabelsStayOnTheCardWhileTheChatTitleStaysTheTitle() {
        val checking = copy(sessionTitle = "Nightly build", recoveryLabel = "Checking background response")
        assertEquals("Nightly build", checking.title)
        assertEquals("Checking stream", checking.content)

        val reconnecting = copy(sessionTitle = "Nightly build", recoveryLabel = "Reconnecting")
        assertEquals("Nightly build", reconnecting.title)
        assertEquals("Reconnecting stream", reconnecting.content)

        val untitled = copy(recoveryLabel = "Checking background response")
        assertEquals("Checking stream", untitled.title)
        assertEquals("Checking stream", untitled.content)
    }

    @Test
    fun releaseCancelsTheMonitorAndClearsItsNotification() {
        val cleared = mutableListOf<Pair<String, String>>()
        val registry = StreamStatusMonitorRegistry { serverId, sessionId ->
            cleared += serverId to sessionId
        }
        val job = Job()
        registry.register("server", "session", Any(), job)

        registry.release("server", "session")

        assertTrue("the monitor job must be cancelled", job.isCancelled)
        assertEquals(listOf("server" to "session"), cleared)
    }

    @Test
    fun releaseClearsEvenWhenTheMonitorAlreadyStopped() {
        val cleared = mutableListOf<Pair<String, String>>()
        val registry = StreamStatusMonitorRegistry { serverId, sessionId ->
            cleared += serverId to sessionId
        }

        registry.release("server", "session")

        assertEquals(listOf("server" to "session"), cleared)
    }

    /** #648: a turn handed to the app-level watch keeps its card on leaving the chat. */
    @Test
    fun aHandedOverReleaseCancelsTheMonitorButKeepsTheCard() {
        val cleared = mutableListOf<Pair<String, String>>()
        val registry = StreamStatusMonitorRegistry { serverId, sessionId ->
            cleared += serverId to sessionId
        }
        val job = Job()
        registry.register("server", "session", Any(), job)

        registry.release("server", "session", clear = false)

        assertTrue("the chat surface's monitor still stops", job.isCancelled)
        assertTrue("the app-level watch owns the card now", cleared.isEmpty())
    }

    /** #648: the watch writes its own body ("Working for 12s" / "Waiting for you"). */
    @Test
    fun theWatchContentOverridesTheCardBody() {
        val copy = streamStatusNotificationCopy(
            sessionTitle = "Nightly build",
            recoveryLabel = null,
            toolActivity = null,
            preview = null,
            respondingLabel = labels.responding,
            streamingLabel = labels.streaming,
            checkingLabel = labels.checking,
            reconnectingTitleLabel = labels.reconnectingTitle,
            reconnectingContentLabel = labels.reconnectingContent,
            contentOverride = "Working for 12s",
        )

        assertEquals("Nightly build", copy.title)
        assertEquals("Working for 12s", copy.content)
    }

    @Test
    fun theStreamCardAndTheBotTurnCardNeverShareANotificationId() {
        val server = "https://example.com/"
        val streamId = notificationIdentifier("stream", server, "session")

        assertNotEquals(
            streamId,
            BotTurnNotificationKey(server, "session", "turn-1").notificationId,
        )
        assertEquals(
            "the stream card keeps one stable id per chat even as streams change",
            streamId,
            notificationIdentifier("stream", server, "session"),
        )
    }
}
