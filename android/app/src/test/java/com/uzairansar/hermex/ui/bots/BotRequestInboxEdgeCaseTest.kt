package com.uzairansar.hermex.ui.bots

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The states #36 can reach without a host: a connection that has no runtime id yet, a card
 * that is mid-answer, an announcement the stream repeats, and a Desktop task whose event
 * omitted the id it would have to be declined with.
 */
class BotRequestInboxEdgeCaseTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private class RecordingSender : BotAnswerSender {
        val calls = mutableListOf<Pair<String, JsonObject>>()
        var onSend: (suspend (String) -> Unit)? = null
        var reply: JsonObject = Json.parseToJsonElement("""{"resolved":1}""").jsonObject

        override suspend fun send(method: String, params: JsonObject): JsonObject {
            calls += method to params
            onSend?.invoke(method)
            return reply
        }
    }

    private fun inbox(
        sender: RecordingSender,
        runtime: String? = "runtime",
    ) = BotRequestInbox(sender).apply { attach(generation = 1, runtime = runtime) }

    private val approvalSnapshot = json(
        """{"pending_approval":{"request_id":"req-1","command":"rm -rf build",
           "choices":["once","session","always","deny"]}}""",
    )

    /** A resume snapshot arrives before the runtime id does; the card may show but not answer. */
    @Test
    fun aConnectionWithoutARuntimeIdShowsTheCardButCannotAddressAnAnswer() = runTest {
        val sender = RecordingSender()
        val inbox = inbox(sender, runtime = null)
        inbox.applySnapshot(approvalSnapshot)

        assertNotNull(inbox.pendingRequest)
        assertTrue(inbox.mayAnswer)
        assertNull(inbox.prepareAnswer())

        val invented = BotAnswerAction(generation = 1, runtime = "", requestId = "req-1")
        assertNull(inbox.respond(invented, BotApprovalRequest.Choice.Once))
        assertTrue(sender.calls.isEmpty())
        assertNull(inbox.resolution)
    }

    @Test
    fun theCardIsInertForTheWholeOfTheSocketWrite() = runTest {
        val sender = RecordingSender()
        val inbox = inbox(sender)
        inbox.applySnapshot(approvalSnapshot)
        var mayAnswerDuringWrite: Boolean? = null
        var answeringIdDuringWrite: String? = null
        sender.onSend = {
            mayAnswerDuringWrite = inbox.mayAnswer
            answeringIdDuringWrite = inbox.answeringRequestId
        }

        val outcome = inbox.respond(inbox.prepareAnswer()!!, BotApprovalRequest.Choice.Once)

        assertEquals(BotRequestResolution.Outcome.Answered, outcome)
        assertEquals(false, mayAnswerDuringWrite)
        assertEquals("req-1", answeringIdDuringWrite)
        // ...and the lock is released once the write returns.
        assertNull(inbox.answeringRequestId)
        assertFalse(inbox.mayAnswer)
        assertEquals(BotRequestResolution.Outcome.Answered, inbox.resolution?.outcome)
    }

    /** A double tap while the first answer is in flight must not reach the host twice. */
    @Test
    fun aSecondTapDuringTheWriteSendsOnlyOneAnswer() = runTest {
        val sender = RecordingSender()
        val inbox = inbox(sender)
        inbox.applySnapshot(approvalSnapshot)
        val action = inbox.prepareAnswer()!!
        var secondOutcome: BotRequestResolution.Outcome? = null
        sender.onSend = {
            // A second tap races the first write: no action can be prepared while answering.
            assertNull(inbox.prepareAnswer())
            secondOutcome = inbox.respond(action, BotApprovalRequest.Choice.Once)
        }

        assertEquals(
            BotRequestResolution.Outcome.Answered,
            inbox.respond(action, BotApprovalRequest.Choice.Once),
        )

        assertNull(secondOutcome)
        assertEquals(1, sender.calls.count { it.first == "approval.respond" })
    }

    @Test
    fun aRepeatedAnnouncementChangesNothing() = runTest {
        val sender = RecordingSender()
        val inbox = inbox(sender)

        assertTrue(inbox.applyEvent("secret.request", json("""{"request_id":"sec-1","env_var":"K"}""")))
        val first = inbox.streamRequest
        // The host re-sends the same event (a reconnect replaying its stream).
        assertFalse(inbox.applyEvent("secret.request", json("""{"request_id":"sec-1","env_var":"K"}""")))
        assertSame(first, inbox.streamRequest)
        assertTrue(inbox.mayAnswer)
    }

    @Test
    fun anUnrelatedEventLeavesTheCardAlone() = runTest {
        val sender = RecordingSender()
        val inbox = inbox(sender)
        inbox.applySnapshot(approvalSnapshot)
        inbox.applyEvent("sudo.request", json("""{"request_id":"sudo-1"}"""))
        val streamRequest = inbox.streamRequest

        assertFalse(inbox.applyEvent("tool.start", json("""{"request_id":"x"}""")))
        assertFalse(inbox.applyEvent("sudo.done", json("{}")))
        assertFalse(inbox.applyEvent("mcp.setup.expired", json("{}")))
        assertSame(streamRequest, inbox.streamRequest)
        assertEquals("req-1", inbox.pendingRequest?.requestId)
    }

    /** An MCP setup event with no id cannot be addressed, so it can only be waited out. */
    @Test
    fun anMcpSetupWithoutARequestIdCannotBeDeclined() = runTest {
        val sender = RecordingSender()
        val inbox = inbox(sender)
        assertTrue(inbox.applyEvent("mcp.setup.request", json("""{"server":"tavily"}""")))

        assertEquals(
            BotStreamRequest.DesktopTask(BotDesktopTaskRequest(BotDesktopTaskRequest.Kind.McpSetup, null)),
            inbox.streamRequest,
        )
        assertFalse(inbox.mayDecline)
        assertNull(inbox.prepareAnswer())
        val invented = BotAnswerAction(generation = 1, runtime = "runtime", requestId = "")
        assertNull(inbox.declineDesktopTask(invented))
        assertTrue(sender.calls.isEmpty())
    }

    @Test
    fun aDisconnectedInboxKeepsTheSnapshotRequestButAnswersNothing() = runTest {
        val sender = RecordingSender()
        val inbox = inbox(sender)
        inbox.applySnapshot(approvalSnapshot)
        val action = inbox.prepareAnswer()!!

        inbox.disconnect()

        assertEquals("req-1", inbox.pendingRequest?.requestId)
        assertFalse(inbox.isConnected)
        assertFalse(inbox.mayAnswer)
        assertNull(inbox.prepareAnswer())
        assertNull(inbox.respond(action, BotApprovalRequest.Choice.Once))
        assertTrue(sender.calls.isEmpty())
    }

    /** Desktop cleared the card between the tap and the write: the answer is refused, not sent. */
    @Test
    fun anAnswerForARequestTheSnapshotAlreadyClearedIsRefused() = runTest {
        val sender = RecordingSender()
        val inbox = inbox(sender)
        inbox.applySnapshot(approvalSnapshot)
        val action = inbox.prepareAnswer()!!

        inbox.applySnapshot(json("""{"pending_approval":null}"""))

        assertNull(inbox.respond(action, BotApprovalRequest.Choice.Once))
        assertTrue(sender.calls.isEmpty())
        assertNull(inbox.resolution)
    }

    @Test
    fun aQuestionOnScreenCannotBeAnsweredTwiceUnderTheSameAction() = runTest {
        val sender = RecordingSender()
        val inbox = inbox(sender)
        inbox.applySnapshot(
            json("""{"pending_clarify":{"request_id":"clr-1","question":"Which?","choices":["a","b"]}}"""),
        )
        val action = inbox.prepareAnswer()!!

        assertEquals(
            BotRequestResolution.Outcome.Answered,
            inbox.answerQuestion(action, listOf(BotQuestionAnswer(questionId = null, text = "a"))),
        )
        // The same captured action is now stale: the request already has a verdict.
        assertNull(inbox.answerQuestion(action, listOf(BotQuestionAnswer(questionId = null, text = "b"))))
        assertEquals(1, sender.calls.count { it.first == "clarify.respond" })
    }

    @Test
    fun aDeclineOfADesktopTaskIsScopedToThatTaskId() = runTest {
        val sender = RecordingSender()
        val inbox = inbox(sender)
        inbox.applyEvent("mcp.setup.request", json("""{"request_id":"mcp-1"}"""))
        val action = inbox.prepareAnswer()!!

        assertNull(inbox.declineDesktopTask(action.copy(requestId = "mcp-2")))
        assertTrue(sender.calls.isEmpty())

        assertEquals(BotRequestResolution.Outcome.Answered, inbox.declineDesktopTask(action))
        assertEquals("mcp.setup.respond", sender.calls.single().first)
        assertNull(inbox.streamRequest)
    }
}
