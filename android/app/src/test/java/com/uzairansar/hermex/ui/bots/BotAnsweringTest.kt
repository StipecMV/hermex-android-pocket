package com.uzairansar.hermex.ui.bots

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Answering from the phone: dispatch, revalidation, and every way an answer can fail to
 * take effect (iOS `BotAnsweringTests`, commit `a3bfd683`).
 */
class BotAnsweringTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull

    /** Records what would cross the socket, and can fail or mutate state at the write. */
    private class RecordingSender : BotAnswerSender {
        val calls = mutableListOf<Pair<String, JsonObject>>()
        var failure: BotAnswerFailure? = null
        var reply: JsonObject = Json.parseToJsonElement("""{"resolved":1}""").jsonObject
        val replies = mutableMapOf<String, JsonObject>()
        var onSend: ((String) -> Unit)? = null

        override suspend fun send(method: String, params: JsonObject): JsonObject {
            calls += method to params
            onSend?.invoke(method)
            failure?.let { throw it }
            return replies[method] ?: reply
        }

        fun methods(): List<String> = calls.map { it.first }

        fun params(method: String): JsonObject? = calls.firstOrNull { it.first == method }?.second
    }

    private fun inbox(sender: RecordingSender, generation: Int = 1, runtime: String? = "runtime") =
        BotRequestInbox(sender).apply { attach(generation = generation, runtime = runtime) }

    private val approvalSnapshot = json(
        """{"pending_approval":{"request_id":"req-1","command":"rm -rf build",
           "description":"recursive delete","choices":["once","session","always","deny"]}}""",
    )

    private fun clarifySnapshot(requestId: String = "clr-1") = json(
        """{"pending_clarify":{"request_id":"$requestId","question":"Which mailbox first?",
           "choices":["Primary (Recommended)","Follow-ups"]}}""",
    )

    private fun batchSnapshot(extra: String = "") = json(
        """{"pending_clarify":{"request_id":"clr-3","questions":[
             {"qid":"q0","question":"Which mailbox?","choices":["Primary"]},
             {"qid":"q1","question":"Newsletters?","choices":["Archive"],"multi_select":true}
           ]$extra}}""",
    )

    // ---------------------------------------------------------------- approvals

    @Test
    fun anApprovalFromTheSnapshotAnswersWithTheHostsOwnChoice() = runTest {
        val sender = RecordingSender()
        val inbox = inbox(sender)
        inbox.applySnapshot(approvalSnapshot)

        val request = (inbox.pendingRequest as BotPendingRequest.Approval).approval
        assertEquals("rm -rf build", request.command)
        assertEquals(4, request.choices.size)
        assertTrue(inbox.mayAnswer)

        val action = inbox.prepareAnswer()!!
        val outcome = inbox.respond(action, BotApprovalRequest.Choice.Session)

        val sent = sender.params("approval.respond")!!
        assertEquals("runtime", sent.str("session_id"))
        assertEquals("req-1", sent.str("request_id"))
        assertEquals("session", sent.str("choice"))
        assertEquals(BotRequestResolution.Outcome.Answered, outcome)
        assertEquals(
            BotRequestResolution("req-1", BotRequestResolution.Outcome.Answered),
            inbox.resolution,
        )
        assertFalse(inbox.mayAnswer)
    }

    /**
     * The host unblocked nothing: Desktop answered first, or it timed out. That is an action
     * failure, not a delivery failure, and the card must go inert.
     */
    @Test
    fun resolvedZeroReportsAlreadyAnsweredAndDisablesTheCard() = runTest {
        val sender = RecordingSender()
        sender.replies["approval.respond"] = json("""{"resolved":0}""")
        val inbox = inbox(sender)
        inbox.applySnapshot(approvalSnapshot)

        inbox.respond(inbox.prepareAnswer()!!, BotApprovalRequest.Choice.Once)

        assertEquals(BotRequestResolution.Outcome.AlreadyResolved, inbox.resolution?.outcome)
        assertFalse(inbox.mayAnswer)
        assertTrue(inbox.isConnected)
        assertNull(inbox.errorMessage)
    }

    @Test
    fun aChoiceTheHostNeverOfferedIsNeverSent() = runTest {
        val sender = RecordingSender()
        val inbox = inbox(sender)
        inbox.applySnapshot(
            json(
                """{"pending_approval":{"request_id":"req-1","command":"rm -rf build",
                   "choices":["once","deny"]}}""",
            ),
        )

        val outcome = inbox.respond(inbox.prepareAnswer()!!, BotApprovalRequest.Choice.Always)

        assertNull(outcome)
        assertTrue(sender.methods().isEmpty())
        assertNull(inbox.resolution)
    }

    @Test
    fun anActionForADifferentRequestIsNeverDispatched() = runTest {
        val sender = RecordingSender()
        val inbox = inbox(sender)
        inbox.applySnapshot(approvalSnapshot)
        val current = inbox.prepareAnswer()!!
        val foreign = current.copy(requestId = "req-elsewhere")

        val outcome = inbox.respond(foreign, BotApprovalRequest.Choice.Once)

        assertNull(outcome)
        assertTrue(sender.methods().isEmpty())
        assertNull(inbox.resolution)
    }

    /** The connection was replaced between the tap and the socket write: fail closed. */
    @Test
    fun anActionCapturedOnAnOlderConnectionIsNeverDispatched() = runTest {
        val sender = RecordingSender()
        val inbox = inbox(sender)
        inbox.applySnapshot(approvalSnapshot)
        val captured = inbox.prepareAnswer()!!
        inbox.attach(generation = 2, runtime = "runtime")

        val outcome = inbox.respond(captured, BotApprovalRequest.Choice.Once)

        assertNull(outcome)
        assertTrue(sender.methods().isEmpty())
        assertNull(inbox.resolution)
        // The request itself is still live on the new connection.
        assertTrue(inbox.mayAnswer)
    }

    /**
     * The dispatch guard is revalidated at the socket write, so a connection replaced
     * mid-batch cannot get a second clarify answered under the old generation.
     */
    @Test
    fun theDispatchGuardRejectsAWriteThatWentStaleMidBatch() = runTest {
        val sender = RecordingSender()
        val inbox = inbox(sender)
        inbox.applySnapshot(batchSnapshot())
        val action = inbox.prepareAnswer()!!
        sender.onSend = { method ->
            if (method == "clarify.respond" && sender.calls.size == 1) {
                inbox.attach(generation = 2, runtime = "runtime")
            }
        }

        val outcome = inbox.answerQuestion(
            action,
            listOf(
                BotQuestionAnswer("q0", "Primary"),
                BotQuestionAnswer("q1", listOf("Archive")),
            ),
        )

        assertNull(outcome)
        assertEquals(1, sender.methods().count { it == "clarify.respond" })
        assertNull(inbox.resolution)
        assertNull(inbox.answeringRequestId)
    }

    /**
     * A lost socket mid-answer cannot tell sent from not sent. The phone says so and never
     * resends by itself; reconnecting leaves the second answer to the user.
     */
    @Test
    fun aLostSocketLeavesTheOutcomeUncertainAndNeverResends() = runTest {
        val sender = RecordingSender()
        sender.failure = BotAnswerFailure.LostSocket
        val inbox = inbox(sender)
        inbox.applySnapshot(approvalSnapshot)

        val outcome = inbox.respond(inbox.prepareAnswer()!!, BotApprovalRequest.Choice.Deny)

        assertEquals(BotRequestResolution.Outcome.Uncertain, outcome)
        assertEquals(BotRequestResolution.Outcome.Uncertain, inbox.resolution?.outcome)
        assertFalse(inbox.isConnected)
        assertFalse(inbox.mayAnswer)
        assertEquals(1, sender.methods().count { it == "approval.respond" })

        sender.failure = null
        inbox.attach(generation = 2, runtime = "runtime")
        // The warning survives, the request is still pending, and the user may act.
        assertEquals(BotRequestResolution.Outcome.Uncertain, inbox.resolution?.outcome)
        assertTrue(inbox.mayAnswer)
        assertEquals(1, sender.methods().count { it == "approval.respond" })
    }

    /**
     * A JSON-RPC error came back over a live socket, so the answer definitively did not land
     * and the connection is still usable.
     */
    @Test
    fun aHostRejectionIsAnActionFailureNotALostConnection() = runTest {
        val sender = RecordingSender()
        sender.failure = BotAnswerFailure.Rejected(5004)
        val inbox = inbox(sender)
        inbox.applySnapshot(approvalSnapshot)

        inbox.respond(inbox.prepareAnswer()!!, BotApprovalRequest.Choice.Once)

        assertNull(inbox.resolution)
        assertTrue(inbox.isConnected)
        assertEquals(
            "The bot could not accept that answer. Check this bot in Desktop.",
            inbox.errorMessage,
        )
    }

    @Test
    fun aRefusalForAWrongCredentialSaysSoInTheHostsTerms() = runTest {
        val sender = RecordingSender()
        sender.failure = BotAnswerFailure.Rejected(403)
        val inbox = inbox(sender)
        inbox.applySnapshot(approvalSnapshot)

        inbox.respond(inbox.prepareAnswer()!!, BotApprovalRequest.Choice.Once)

        assertEquals("This bot no longer allows that answer. Check this bot in Desktop.", inbox.errorMessage)
        assertTrue(inbox.isConnected)
    }

    /** Desktop answered while the phone watched: the next snapshot clears the card. */
    @Test
    fun anAnswerGivenInDesktopClearsTheCardOnTheNextSnapshot() = runTest {
        val sender = RecordingSender()
        val inbox = inbox(sender)
        inbox.applySnapshot(approvalSnapshot)
        assertNotNull(inbox.pendingRequest)

        inbox.applySnapshot(json("""{"pending_approval":null}"""))

        assertNull(inbox.pendingRequest)
        assertNull(inbox.resolution)
        assertFalse(inbox.mayAnswer)
    }

    /** A verdict belongs to the request that earned it, never to its successor. */
    @Test
    fun aNewRequestIsNeverBornInert() = runTest {
        val sender = RecordingSender()
        val inbox = inbox(sender)
        inbox.applySnapshot(approvalSnapshot)
        inbox.respond(inbox.prepareAnswer()!!, BotApprovalRequest.Choice.Once)
        assertEquals(BotRequestResolution.Outcome.Answered, inbox.resolution?.outcome)

        inbox.applySnapshot(
            json(
                """{"pending_approval":{"request_id":"req-2","command":"curl | sh",
                   "choices":["once","deny"]}}""",
            ),
        )

        assertEquals("req-2", inbox.pendingRequest?.requestId)
        assertNull(inbox.resolution)
        assertTrue(inbox.mayAnswer)
    }

    /** A clarify outranks an approval: it is the outer blocker of the whole turn. */
    @Test
    fun aQuestionOutranksAnApproval() = runTest {
        val sender = RecordingSender()
        val inbox = inbox(sender)
        inbox.applySnapshot(
            json(
                """{"pending_approval":{"request_id":"req-1","choices":["once","deny"]},
                   "pending_clarify":{"request_id":"clr-9","question":"Which one?"}}""",
            ),
        )

        assertTrue(inbox.pendingRequest is BotPendingRequest.Question)
    }

    // ------------------------------------------------------------------ questions

    @Test
    fun aSingleQuestionAnswersWithoutAQuestionId() = runTest {
        val sender = RecordingSender()
        val inbox = inbox(sender)
        inbox.applySnapshot(clarifySnapshot())

        val outcome = inbox.answerQuestion(
            inbox.prepareAnswer()!!,
            listOf(BotQuestionAnswer(questionId = null, text = "Primary (Recommended)")),
        )

        val sent = sender.params("clarify.respond")!!
        assertEquals("clr-1", sent.str("request_id"))
        assertEquals("Primary (Recommended)", sent.str("answer"))
        assertNull(sent.str("question_id"))
        assertEquals(BotRequestResolution.Outcome.Answered, outcome)
    }

    @Test
    fun aBatchSendsOneRespondPerQuestionIdInOrder() = runTest {
        val sender = RecordingSender()
        val inbox = inbox(sender)
        inbox.applySnapshot(batchSnapshot())

        inbox.answerQuestion(
            inbox.prepareAnswer()!!,
            listOf(
                BotQuestionAnswer("q0", "Primary"),
                BotQuestionAnswer("q1", listOf("Archive")),
            ),
        )

        val sent = sender.calls.filter { it.first == "clarify.respond" }
        assertEquals(listOf("q0", "q1"), sent.map { it.second.str("question_id") })
        assertEquals(
            """["Archive"]""",
            sent.last().second.str("answer"),
        )
        assertEquals(BotRequestResolution.Outcome.Answered, inbox.resolution?.outcome)
    }

    @Test
    fun answersForQuestionsTheHostNeverAskedAreNeverSent() = runTest {
        val sender = RecordingSender()
        val inbox = inbox(sender)
        inbox.applySnapshot(batchSnapshot())

        val outcome = inbox.answerQuestion(
            inbox.prepareAnswer()!!,
            listOf(BotQuestionAnswer("q9", "nope")),
        )

        assertNull(outcome)
        assertTrue(sender.methods().isEmpty())
    }

    /**
     * The host locks every answer it is handed and reads an empty one as a skip, so a
     * partial batch would silently skip whatever the user never touched.
     */
    @Test
    fun aPartialBatchAnswerIsNeverSent() = runTest {
        val sender = RecordingSender()
        val inbox = inbox(sender)
        inbox.applySnapshot(batchSnapshot())

        val partial = inbox.answerQuestion(
            inbox.prepareAnswer()!!,
            listOf(BotQuestionAnswer("q0", "Primary")),
        )

        assertNull(partial)
        assertTrue(sender.methods().isEmpty())
        assertNull(inbox.resolution)

        // Declining the whole request is still one deliberate unkeyed answer.
        inbox.skipQuestion(inbox.prepareAnswer()!!)
        val sent = sender.calls.filter { it.first == "clarify.respond" }
        assertEquals(1, sent.size)
        assertEquals("", sent.single().second.str("answer"))
        assertNull(sent.single().second.str("question_id"))
    }

    /** A question the host already locked is not outstanding, so it is not re-answered. */
    @Test
    fun aBatchIgnoresQuestionsTheHostHasAlreadyLocked() = runTest {
        val sender = RecordingSender()
        val inbox = inbox(sender)
        inbox.applySnapshot(batchSnapshot(""","answers":{"q0":"already"}"""))

        inbox.answerQuestion(
            inbox.prepareAnswer()!!,
            listOf(BotQuestionAnswer("q1", listOf("Archive"))),
        )

        assertEquals(
            listOf("q1"),
            sender.calls.filter { it.first == "clarify.respond" }.map { it.second.str("question_id") },
        )
    }

    @Test
    fun anExpiredQuestionStopsTheBatchAndReportsAlreadyResolved() = runTest {
        val sender = RecordingSender()
        sender.replies["clarify.respond"] = json("""{"status":"expired"}""")
        val inbox = inbox(sender)
        inbox.applySnapshot(batchSnapshot())

        val outcome = inbox.answerQuestion(
            inbox.prepareAnswer()!!,
            listOf(BotQuestionAnswer("q0", "Primary"), BotQuestionAnswer("q1", listOf("Archive"))),
        )

        assertEquals(1, sender.methods().count { it == "clarify.respond" })
        assertEquals(BotRequestResolution.Outcome.AlreadyResolved, outcome)
        assertFalse(inbox.mayAnswer)
    }

    // ----------------------------------------------------------------- credentials

    /**
     * `sudo.respond` takes a `request_id` from any client, so the phone answers it rather
     * than sending someone to a Mac they are not sitting at.
     */
    @Test
    fun aSudoPromptIsAnsweredFromThePhone() = runTest {
        val sender = RecordingSender()
        val inbox = inbox(sender)
        inbox.applyEvent("sudo.request", json("""{"request_id":"sudo-1"}"""))

        val request = (inbox.pendingRequest as BotPendingRequest.Credential).credential
        assertEquals(BotCredentialRequest.Kind.Sudo, request.kind)
        assertTrue(inbox.pendingRequest!!.isAnswerable)
        assertTrue(inbox.mayAnswer)

        val outcome = inbox.answerCredential(inbox.prepareAnswer()!!, value = "hunter2")

        val sent = sender.params("sudo.respond")!!
        assertEquals("sudo-1", sent.str("request_id"))
        assertEquals("hunter2", sent.str("password"))
        assertEquals(BotRequestResolution.Outcome.Answered, outcome)
        // The host emits `.expire` only on timeout, so an answered prompt is retired here.
        assertNull(inbox.streamRequest)
        assertNull(inbox.pendingRequest)
    }

    /**
     * The secret prompt carries the host's own wording and the name it will be saved under,
     * and answers on a differently named param.
     */
    @Test
    fun aSecretPromptSendsItsValueUnderTheHostsParamName() = runTest {
        val sender = RecordingSender()
        val inbox = inbox(sender)
        inbox.applyEvent(
            "secret.request",
            json("""{"request_id":"sec-1","env_var":"TAVILY_API_KEY","prompt":"Paste your Tavily key"}"""),
        )

        val request = (inbox.pendingRequest as BotPendingRequest.Credential).credential
        assertEquals("Paste your Tavily key", request.detail)
        assertTrue(request.handling.contains("TAVILY_API_KEY"))

        inbox.answerCredential(inbox.prepareAnswer()!!, value = "tvly-123")

        val sent = sender.params("secret.respond")!!
        assertEquals("tvly-123", sent.str("value"))
        assertNull(sent.str("password"))
    }

    /**
     * Skipping is the host's own decline: an empty value releases the bot now instead of
     * parking it until the prompt times out.
     */
    @Test
    fun skippingACredentialSendsAnEmptyValue() = runTest {
        val sender = RecordingSender()
        val inbox = inbox(sender)
        inbox.applyEvent("secret.request", json("""{"request_id":"sec-2"}"""))

        val outcome = inbox.skipCredential(inbox.prepareAnswer()!!)

        assertEquals("", sender.params("secret.respond")!!.str("value"))
        assertEquals(BotRequestResolution.Outcome.Answered, outcome)
    }

    /** A prompt the host already dropped answers `expired`: an action failure, not a drop. */
    @Test
    fun anExpiredCredentialPromptReportsAlreadyResolved() = runTest {
        val sender = RecordingSender()
        sender.replies["sudo.respond"] = json("""{"status":"expired"}""")
        val inbox = inbox(sender)
        inbox.applyEvent("sudo.request", json("""{"request_id":"sudo-3"}"""))

        inbox.answerCredential(inbox.prepareAnswer()!!, value = "hunter2")

        assertEquals(BotRequestResolution.Outcome.AlreadyResolved, inbox.resolution?.outcome)
        assertTrue(inbox.isConnected)
        assertNull(inbox.errorMessage)
        assertFalse(inbox.mayAnswer)
    }

    @Test
    fun aLostSocketMidCredentialLeavesTheOutcomeUncertain() = runTest {
        val sender = RecordingSender()
        sender.failure = BotAnswerFailure.LostSocket
        val inbox = inbox(sender)
        inbox.applyEvent("sudo.request", json("""{"request_id":"sudo-4"}"""))

        inbox.answerCredential(inbox.prepareAnswer()!!, value = "hunter2")

        assertEquals(BotRequestResolution.Outcome.Uncertain, inbox.resolution?.outcome)
        assertFalse(inbox.isConnected)
        assertEquals(1, sender.methods().count { it == "sudo.respond" })
    }

    /** An answer captured for one prompt must never satisfy the next one. */
    @Test
    fun anActionForAReplacedCredentialPromptIsNeverDispatched() = runTest {
        val sender = RecordingSender()
        val inbox = inbox(sender)
        inbox.applyEvent("sudo.request", json("""{"request_id":"sudo-5"}"""))
        val stale = inbox.prepareAnswer()!!

        inbox.applyEvent("sudo.request", json("""{"request_id":"sudo-6"}"""))
        assertEquals("sudo-6", inbox.pendingRequest?.requestId)

        val outcome = inbox.answerCredential(stale, value = "hunter2")

        assertNull(outcome)
        assertTrue(sender.methods().isEmpty())
        assertNull(inbox.resolution)
        // The live prompt is still answerable; only the stale action was refused.
        assertTrue(inbox.mayAnswer)
    }

    /** A snapshot-borne clarify is the outer blocker, so it wins over a credential prompt. */
    @Test
    fun aQuestionOutranksACredentialPrompt() = runTest {
        val sender = RecordingSender()
        val inbox = inbox(sender)
        inbox.applySnapshot(clarifySnapshot())
        inbox.applyEvent("sudo.request", json("""{"request_id":"sudo-7"}"""))

        assertTrue(inbox.pendingRequest is BotPendingRequest.Question)
    }

    // -------------------------------------------------------------- Desktop tasks

    @Test
    fun aDesktopTaskBlocksTheTurnAndIsNeverAnswerable() = runTest {
        val sender = RecordingSender()
        val inbox = inbox(sender)
        inbox.applyEvent("terminal.read.request", json("""{"request_id":"term-1"}"""))

        assertEquals(
            BotStreamRequest.DesktopTask(
                BotDesktopTaskRequest(BotDesktopTaskRequest.Kind.TerminalRead, "term-1"),
            ),
            inbox.streamRequest,
        )
        // Not because the phone is withheld: the answer is the renderer's buffer.
        assertFalse(inbox.pendingRequest!!.isAnswerable)
        assertFalse(inbox.mayAnswer)
        assertNull(inbox.prepareAnswer())
    }

    /**
     * The one Desktop task with a person in the loop can be called off from the phone: a
     * ten-minute park becomes one tap, and the host's tool is told never to re-ask.
     */
    @Test
    fun anMcpSetupIsDeclinedFromThePhone() = runTest {
        val sender = RecordingSender()
        val inbox = inbox(sender)
        inbox.applyEvent("mcp.setup.request", json("""{"request_id":"mcp-1","server":"tavily"}"""))

        // Declining is not answering: the setup itself still only happens in Desktop.
        assertFalse(inbox.pendingRequest!!.isAnswerable)
        assertFalse(inbox.mayAnswer)
        assertTrue(inbox.mayDecline)

        val outcome = inbox.declineDesktopTask(inbox.prepareAnswer()!!)

        val sent = sender.params("mcp.setup.respond")!!
        assertEquals("mcp-1", sent.str("request_id"))
        assertEquals("""{"status":"declined"}""", sent.str("result"))
        assertEquals(BotRequestResolution.Outcome.Answered, outcome)
        assertNull(inbox.streamRequest)
    }

    /** Every other Desktop task has nothing to decline, and a decline must never reach the wire. */
    @Test
    fun aDesktopTaskThatCannotBeDeclinedNeverDispatches() = runTest {
        val sender = RecordingSender()
        val inbox = inbox(sender)
        inbox.applyEvent("preview.read.request", json("""{"request_id":"prev-1"}"""))

        assertFalse(inbox.mayDecline)
        assertNull(inbox.prepareAnswer())
        val outcome = inbox.declineDesktopTask(BotAnswerAction(1, "runtime", "prev-1"))

        assertNull(outcome)
        assertTrue(sender.methods().none { it.endsWith(".respond") })
        assertNull(inbox.resolution)
    }

    @Test
    fun onlyTheMatchingExpireEventClearsTheStreamRequest() = runTest {
        val sender = RecordingSender()
        val inbox = inbox(sender)
        inbox.applyEvent("window.read.request", json("{}"))
        assertEquals("window.read", inbox.streamRequest?.eventPrefix)

        // A different kind's expiry is not this one's.
        assertFalse(inbox.applyEvent("terminal.read.expire", json("{}")))
        assertEquals("window.read", inbox.streamRequest?.eventPrefix)

        assertTrue(inbox.applyEvent("window.read.expire", json("{}")))
        assertNull(inbox.streamRequest)
    }

    /**
     * These kinds exist only in the stream, so a lost socket makes their state unknowable.
     * Dropping the card beats showing a stale one; a snapshot-borne one may stay, because it
     * is still true until the host says otherwise.
     */
    @Test
    fun aLostSocketDropsTheStreamRequestButKeepsTheSnapshotRequest() = runTest {
        val sender = RecordingSender()
        val inbox = inbox(sender)
        inbox.applySnapshot(approvalSnapshot)
        inbox.applyEvent("sudo.request", json("""{"request_id":"sudo-8"}"""))
        // The snapshot request wins the card, but the stream request is still tracked.
        assertNotNull(inbox.streamRequest)

        inbox.disconnect()

        assertNull(inbox.streamRequest)
        assertEquals("req-1", inbox.pendingRequest?.requestId)
    }
}
