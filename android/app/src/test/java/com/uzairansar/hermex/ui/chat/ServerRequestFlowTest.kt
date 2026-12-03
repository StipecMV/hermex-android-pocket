package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.MainDispatcherRule
import androidx.lifecycle.viewModelScope
import com.uzairansar.hermex.core.network.HermesApiClient
import com.uzairansar.hermex.core.network.SseStreamClient
import com.uzairansar.hermex.data.db.ServerCacheOwnership
import com.uzairansar.hermex.data.repository.ChatRepository
import com.uzairansar.hermex.data.repository.RecordingCacheDao
import com.uzairansar.hermex.data.transport.FakeChatHostTransport
import com.uzairansar.hermex.transport.HermesMethod
import com.uzairansar.hermex.transport.HermesServerFrame
import com.uzairansar.hermex.ui.bots.BotApprovalRequest
import com.uzairansar.hermex.ui.bots.BotDesktopTaskRequest
import com.uzairansar.hermex.ui.bots.BotPendingRequest
import com.uzairansar.hermex.ui.bots.BotQuestionAnswer
import com.uzairansar.hermex.ui.bots.BotRequestResolution
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.util.concurrent.atomic.AtomicInteger
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * A legacy host's `approval` / `clarify` server request, and the answer each host reads
 * (#241, #242; iOS `HermesChatRequests.receive` / `deliver` and
 * `HermesConversation.answer`).
 *
 * The chat is driven through its public entry points over a scripted host socket, so the
 * frames asserted here are the ones a dashboard or a canonical host would actually receive.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ServerRequestFlowTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    @Test
    fun aRequestForAnotherSessionIsIgnored() = runTest {
        val harness = harness()
        try {
            harness.attach(canonical = false)

            harness.viewModel.applyHostServerRequest(approval(sessionId = "another-session"))

            assertNull(harness.viewModel.state.value.pendingServerRequest)
            assertTrue("nothing was answered", harness.transport.sent.none { it.method != HermesMethod.SessionResume })
        } finally {
            harness.close()
        }
    }

    /**
     * A legacy approval renders the same card a canonical prompt does, with the host's own
     * choices: a smart-denied prompt offers no Session or Always, and the phone must not add
     * them (iOS `BotApprovalRequest` keeps `choices` as sent).
     */
    @Test
    fun aLegacyApprovalRendersTheCardWithTheHostsChoices() = runTest {
        val harness = harness()
        try {
            harness.attach(canonical = false)

            harness.viewModel.applyHostServerRequest(approval(choices = """["once","deny"]"""))

            val pending = harness.viewModel.state.value.pendingServerRequest?.pending
            assertTrue(pending is BotPendingRequest.Approval)
            val card = (pending as BotPendingRequest.Approval).approval
            assertEquals("queue-1", card.requestId)
            assertEquals("rm -rf build", card.command)
            assertEquals(
                listOf(BotApprovalRequest.Choice.Once, BotApprovalRequest.Choice.Deny),
                card.choices,
            )
        } finally {
            harness.close()
        }
    }

    @Test
    fun aLegacyClarifyRendersTheQuestionCardKeyedByTheEnvelopeId() = runTest {
        val harness = harness()
        try {
            harness.attach(canonical = false)

            harness.viewModel.applyHostServerRequest(
                clarify(
                    id = "clr-7",
                    params = """{"session_id":"session-1","question":"Which mailbox first?","choices":["Primary"]}""",
                ),
            )

            val pending = harness.viewModel.state.value.pendingServerRequest?.pending
            assertTrue(pending is BotPendingRequest.Question)
            val card = (pending as BotPendingRequest.Question).question
            assertEquals("clr-7", card.requestId)
            assertEquals("Which mailbox first?", card.questions.single().prompt)
        } finally {
            harness.close()
        }
    }

    /** iOS `answer(.approval)`: `approval.respond` by the queue id, and `resolved` is the verdict. */
    @Test
    fun anApprovalOnANonCanonicalHostAnswersWithApprovalRespond() = runTest {
        val harness = harness(resolved = 1)
        try {
            harness.attach(canonical = false)
            harness.viewModel.applyHostServerRequest(approval())

            harness.viewModel.approveServerRequest(BotApprovalRequest.Choice.Once)
            val outcome = harness.awaitOutcome()

            val sent = requireNotNull(harness.transport.sentOf(HermesMethod.ApprovalRespond))
            assertEquals(JsonPrimitive("session-1"), sent.params["session_id"])
            assertEquals(JsonPrimitive("queue-1"), sent.params["request_id"])
            assertEquals(JsonPrimitive("once"), sent.params["choice"])
            assertNull("a non-canonical prompt is not keyed by prompt_id", sent.params["prompt_id"])
            assertEquals(BotRequestResolution.Outcome.Answered, outcome)
        } finally {
            harness.close()
        }
    }

    /**
     * A Desktop task on the chat's request slot names Hermes, not a bot: the host itself is
     * acting, and the card's copy follows the subject the surface sets (#260, #1141).
     */
    @Test
    fun aDesktopTaskInAHermesChatNamesHermes() = runTest {
        val harness = harness()
        try {
            harness.attach(canonical = false)

            harness.viewModel.applyHostServerRequest(desktopTask("tour", id = "task-1"))

            val pending = harness.viewModel.state.value.pendingServerRequest?.pending
            assertTrue(pending is BotPendingRequest.DesktopTask)
            val task = (pending as BotPendingRequest.DesktopTask).task
            assertEquals("task-1", task.requestId)
            assertEquals(BotDesktopTaskRequest.Kind.Tour, task.kind)
            assertEquals(BotDesktopTaskRequest.Subject.Hermes, task.subject)
        } finally {
            harness.close()
        }
    }

    /** iOS `answer(.value)` on a dashboard: `request.answer`, whose `expired` means "already gone". */
    @Test
    fun anExpiredRequestAnswerShowsAlreadyResolved() = runTest {
        val harness = harness(answerStatus = "expired")
        try {
            harness.attach(canonical = false)
            harness.viewModel.applyHostServerRequest(sudo(id = "sudo-9"))

            harness.viewModel.answerServerRequest("hunter2")
            val outcome = harness.awaitOutcome()

            val sent = requireNotNull(harness.transport.sentOf(HermesMethod.RequestAnswer))
            assertEquals(JsonPrimitive("sudo-9"), sent.params["id"])
            assertEquals("""{"value":"hunter2"}""", (sent.params["result"] as JsonObject).toString())
            assertEquals(BotRequestResolution.Outcome.AlreadyResolved, outcome)
        } finally {
            harness.close()
        }
    }

    /** iOS `answer(.value)` on a canonical host: the bare response frame is the answer. */
    @Test
    fun aCanonicalHostTakesTheBareResponseFrame() = runTest {
        val harness = harness()
        try {
            harness.attach(canonical = true)
            harness.viewModel.applyHostServerRequest(sudo(id = "sudo-9"))

            harness.viewModel.answerServerRequest("hunter2")
            val outcome = harness.awaitOutcome()

            val response = requireNotNull(harness.transport.responses.singleOrNull())
            assertEquals("sudo-9", response.requestId)
            assertEquals("""{"value":"hunter2"}""", response.result.toString())
            assertNull(
                "a canonical host does not read request.answer",
                harness.transport.sentOf(HermesMethod.RequestAnswer),
            )
            assertEquals(BotRequestResolution.Outcome.Answered, outcome)
        } finally {
            harness.close()
        }
    }

    /** iOS `.questions` for the single unkeyed shape: one `request.answer` carrying the text. */
    @Test
    fun aSingleQuestionAnswersThroughRequestAnswer() = runTest {
        val harness = harness()
        try {
            harness.attach(canonical = false)
            harness.viewModel.applyHostServerRequest(
                clarify(id = "clr-7", params = """{"session_id":"session-1","question":"Which branch?"}"""),
            )

            harness.viewModel.answerServerRequestQuestions(listOf(BotQuestionAnswer(questionId = null, text = "dev")))
            val outcome = harness.awaitOutcome()

            val sent = requireNotNull(harness.transport.sentOf(HermesMethod.RequestAnswer))
            assertEquals(JsonPrimitive("clr-7"), sent.params["id"])
            assertEquals("""{"answer":"dev"}""", (sent.params["result"] as JsonObject).toString())
            assertEquals(BotRequestResolution.Outcome.Answered, outcome)
        } finally {
            harness.close()
        }
    }

    /** iOS `.questions` for a batch: one `clarify.lock` per `qid`, and the last `remaining` settles it. */
    @Test
    fun aBatchQuestionLocksEachQuestionById() = runTest {
        val locksSeen = AtomicInteger()
        val harness = harness(
            remaining = {
                // The host holds the rest of the batch until the last question is locked.
                if (locksSeen.incrementAndGet() < 2) """["q2"]""" else "[]"
            },
        )
        try {
            harness.attach(canonical = false)
            harness.viewModel.applyHostServerRequest(
                clarify(
                    id = "clr-8",
                    params = """{"session_id":"session-1","questions":[
                        {"qid":"q1","question":"Which branch?"},
                        {"qid":"q2","question":"Which remote?"}]}""",
                ),
            )

            harness.viewModel.answerServerRequestQuestions(
                listOf(
                    BotQuestionAnswer(questionId = "q1", text = "dev"),
                    BotQuestionAnswer(questionId = "q2", text = "origin"),
                ),
            )
            val outcome = harness.awaitOutcome()

            val locks = harness.transport.sent.filter { it.method == HermesMethod.ClarifyLock }
            assertEquals(2, locks.size)
            assertEquals(JsonPrimitive("clr-8"), locks[0].params["request_id"])
            assertEquals(JsonPrimitive("q1"), locks[0].params["question_id"])
            assertEquals(JsonPrimitive("dev"), locks[0].params["answer"])
            assertEquals(JsonPrimitive("q2"), locks[1].params["question_id"])
            assertEquals(BotRequestResolution.Outcome.Answered, outcome)
        } finally {
            harness.close()
        }
    }

    /** A reply that says neither `ok` nor `expired` is no verdict at all (iOS throws `unsupported`). */
    @Test
    fun aReceiptOtherThanOkOrExpiredIsNoVerdict() = runTest {
        val harness = harness(answerStatus = "weird")
        try {
            harness.attach(canonical = false)
            harness.viewModel.applyHostServerRequest(sudo(id = "sudo-9"))

            harness.viewModel.answerServerRequest("hunter2")

            assertEquals(BotRequestResolution.Outcome.Uncertain, harness.awaitOutcome())
        } finally {
            harness.close()
        }
    }

    /** A verdict belongs to the request it names: a newer request starts without one. */
    @Test
    fun aSecondRequestDoesNotInheritTheFirstVerdict() = runTest {
        val harness = harness(answerStatus = "expired")
        try {
            harness.attach(canonical = false)
            harness.viewModel.applyHostServerRequest(sudo(id = "sudo-9"))
            harness.viewModel.answerServerRequest("hunter2")
            assertEquals(BotRequestResolution.Outcome.AlreadyResolved, harness.awaitOutcome())

            harness.viewModel.applyHostServerRequest(sudo(id = "sudo-10"))

            assertNull(harness.viewModel.state.value.serverRequestResolution)
        } finally {
            harness.close()
        }
    }

    private class Harness(
        val viewModel: ChatViewModel,
        val transport: FakeChatHostTransport,
        private val server: MockWebServer,
    ) {
        /** Waits for the socket to open, then lets the host finish its handshake. */
        fun attach(canonical: Boolean) {
            val deadline = System.currentTimeMillis() + 5_000
            while (transport.opened == 0 && System.currentTimeMillis() < deadline) Thread.sleep(5)
            check(transport.opened > 0) { "the chat never opened the host socket" }
            transport.ready(canonical = canonical)
        }

        suspend fun awaitOutcome(): BotRequestResolution.Outcome {
            val state = withContext(Dispatchers.Default) {
                withTimeout(5_000) {
                    viewModel.state.first {
                        it.serverRequestResolution != null && it.answeringServerRequestId == null
                    }
                }
            }
            return requireNotNull(state.serverRequestResolution).outcome
        }

        fun close() {
            viewModel.viewModelScope.cancel()
            server.close()
        }
    }

    private fun harness(
        resolved: Int? = null,
        answerStatus: String = "ok",
        /** The `remaining` qids a `clarify.lock` reply carries, one reply per call. */
        remaining: () -> String? = { null },
    ): Harness {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.url.encodedPath) {
                "/api/session" -> json(
                    """{"session":{"session_id":"session-1","title":"Live","messages":[]}}""",
                )

                "/api/profiles" -> json("""{"profiles":[{"name":"personal"}],"active":"personal"}""")
                "/api/models" -> json("""{"models":[]}""")
                "/api/workspaces" -> json("""{"workspaces":[]}""")
                "/api/reasoning" -> json("""{"supported_efforts":[]}""")
                "/api/commands" -> json("""{"commands":[]}""")
                "/api/skills" -> json("""{"skills":[]}""")
                "/api/session/yolo" -> json("""{"yolo_enabled":false}""")
                else -> json("{}")
            }
        }
        server.start()

        // The host session is driven by the real repository, so the answer's dialect is the one
        // the socket actually attached with.
        val transport = FakeChatHostTransport().apply {
            answer = { method, id ->
                when (method) {
                    HermesMethod.SessionResume -> HermesServerFrame.Response(
                        id = id,
                        result = buildJsonObject {
                            put("session_id", "session-1")
                            put("subscription_id", "sub-1")
                        },
                    )

                    HermesMethod.ApprovalRespond -> HermesServerFrame.Response(
                        id = id,
                        result = buildJsonObject { if (resolved != null) put("resolved", resolved) },
                    )

                    HermesMethod.RequestAnswer, HermesMethod.ClarifyLock -> HermesServerFrame.Response(
                        id = id,
                        result = buildJsonObject {
                            put("status", answerStatus)
                            remaining()?.let { put("remaining", Json.parseToJsonElement(it)) }
                        },
                    )

                    else -> null
                }
            }
        }
        val repository = ChatRepository(
            client = HermesApiClient(server.url("/"), OkHttpClient()),
            cacheDao = RecordingCacheDao(),
            cacheOwnership = ServerCacheOwnership(),
            sse = SseStreamClient(server.url("/"), OkHttpClient()) { emptyList() },
            hostTransport = transport,
        )
        val viewModel = ChatViewModel("session-1", repository)
            .also { mainDispatcherRule.trackViewModel(it) }
        return Harness(viewModel = viewModel, transport = transport, server = server)
    }

    private fun approval(
        id: String = "env-1",
        sessionId: String = "session-1",
        choices: String = """["once","session","always","deny"]""",
    ) = HermesServerFrame.ServerRequest(
        id = id,
        method = "approval",
        params = Json.parseToJsonElement(
            """{"session_id":"$sessionId","request_id":"queue-1","command":"rm -rf build","choices":$choices}""",
        ).jsonObject,
    )

    private fun clarify(id: String, params: String) = HermesServerFrame.ServerRequest(
        id = id,
        method = "clarify",
        params = Json.parseToJsonElement(params).jsonObject,
    )

    private fun sudo(id: String) = HermesServerFrame.ServerRequest(
        id = id,
        method = "sudo",
        params = buildJsonObject { put("session_id", "session-1") },
    )

    private fun desktopTask(method: String, id: String) = HermesServerFrame.ServerRequest(
        id = id,
        method = method,
        params = buildJsonObject { put("session_id", "session-1") },
    )

    private fun json(body: String): MockResponse = MockResponse.Builder()
        .code(200)
        .setHeader("Content-Type", "application/json")
        .body(body)
        .build()
}
