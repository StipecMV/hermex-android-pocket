package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.MainDispatcherRule
import androidx.lifecycle.viewModelScope
import com.uzairansar.hermex.core.network.HermesApiClient
import com.uzairansar.hermex.core.network.SseStreamClient
import com.uzairansar.hermex.data.db.ServerCacheOwnership
import com.uzairansar.hermex.data.preferences.AppAppearanceStore
import com.uzairansar.hermex.data.preferences.AppThemeMode
import com.uzairansar.hermex.data.repository.ChatRepository
import com.uzairansar.hermex.data.repository.RecordingCacheDao
import com.uzairansar.hermex.data.transport.FakeChatHostTransport
import com.uzairansar.hermex.transport.HermesEvent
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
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
            assertTrue(
                "nothing was answered",
                harness.transport.sent.none {
                    it.method != HermesMethod.SessionResume && it.method != HermesMethod.SubagentList
                },
            )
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

    /**
     * #688: once the host confirms the answer (`resolved`), the server-request card has served
     * its turn and leaves — it used to stay with "Answer sent." until a cancel the canonical
     * approval flow never sends.
     */
    @Test
    fun anAnsweredApprovalClearsTheCard() = runTest {
        val harness = harness(resolved = 1)
        try {
            harness.attach(canonical = false)
            harness.viewModel.applyHostServerRequest(approval())
            assertTrue(harness.viewModel.state.value.pendingServerRequest?.pending is BotPendingRequest.Approval)

            harness.viewModel.approveServerRequest(BotApprovalRequest.Choice.Once)

            assertEquals(BotRequestResolution.Outcome.Answered, harness.awaitOutcome())
            assertNull("the card leaves once the host confirmed the answer", harness.viewModel.state.value.pendingServerRequest)
        } finally {
            harness.close()
        }
    }

    /**
     * #690: the resume reply's `info` carries the chat's own model and provider — a chat opened
     * from the list used to have none until a later `session.info` event.
     */
    @Test
    fun theResumeReplysInfoGivesTheChatItsModelAndProvider() = runTest {
        val harness = harness(
            resumeInfo = buildJsonObject {
                put("model", "deepseek-v4.1-flash")
                put("provider", "opencode")
            },
        )
        try {
            harness.attach(canonical = true)

            val deadline = System.currentTimeMillis() + 5_000
            while (harness.viewModel.state.value.sessionModel == null && System.currentTimeMillis() < deadline) {
                Thread.sleep(10)
            }
            val state = harness.viewModel.state.value
            assertEquals("deepseek-v4.1-flash", state.sessionModel)
            assertEquals("opencode", state.sessionModelProvider)
            assertEquals("deepseek-v4.1-flash", state.selectedModel?.id)
            assertEquals("opencode", state.selectedModel?.provider)
        } finally {
            harness.close()
        }
    }

    /**
     * #684: an approval the canonical host projected into a server-request envelope (after a
     * resume/reconnect) carries its execution generation: it is answered by `prompt_id`
     * (`approval.respond {session_id, prompt_id, choice, execution_generation}`), never the
     * dashboard's `request_id` shape — the canonical handler refuses any other key set — and
     * its reply names `status` ("resolved"/"already_resolved") instead of `resolved`.
     */
    @Test
    fun aCanonicalApprovalAnswersWithPromptIdAndReadsTheStatusVerdict() = runTest {
        val harness = harness(approvalStatus = "resolved")
        try {
            harness.attach(canonical = true)
            harness.viewModel.applyHostServerRequest(
                HermesServerFrame.ServerRequest(
                    id = "prompt-42",
                    method = "approval",
                    params = Json.parseToJsonElement(
                        """{"session_id":"session-1","prompt_id":"prompt-42","request_id":"prompt-42",
                           "execution_generation":7,"command":"rm -rf build",
                           "choices":["once","session","always","deny"]}""",
                    ).jsonObject,
                    executionGeneration = 7,
                ),
            )

            harness.viewModel.approveServerRequest(BotApprovalRequest.Choice.Once)
            val outcome = harness.awaitOutcome()

            val sent = requireNotNull(harness.transport.sentOf(HermesMethod.ApprovalRespond))
            assertEquals(JsonPrimitive("prompt-42"), sent.params["prompt_id"])
            assertNull("a canonical host needs prompt_id, not request_id", sent.params["request_id"])
            assertEquals(JsonPrimitive("once"), sent.params["choice"])
            assertEquals("the fence rides the canonical answer", JsonPrimitive(7), sent.params["execution_generation"])
            assertEquals(BotRequestResolution.Outcome.Answered, outcome)
        } finally {
            harness.close()
        }
    }

    /** A canonical `already_resolved` verdict is the host saying the prompt is gone. */
    @Test
    fun aCanonicalApprovalAlreadyResolvedReadsTheStatusVerdict() = runTest {
        val harness = harness(approvalStatus = "already_resolved")
        try {
            harness.attach(canonical = true)
            harness.viewModel.applyHostServerRequest(
                HermesServerFrame.ServerRequest(
                    id = "prompt-43",
                    method = "approval",
                    params = Json.parseToJsonElement(
                        """{"session_id":"session-1","prompt_id":"prompt-43","request_id":"prompt-43",
                           "execution_generation":8,"command":"rm -rf build","choices":["once","deny"]}""",
                    ).jsonObject,
                    executionGeneration = 8,
                ),
            )

            harness.viewModel.approveServerRequest(BotApprovalRequest.Choice.Once)

            assertEquals(BotRequestResolution.Outcome.AlreadyResolved, harness.awaitOutcome())
        } finally {
            harness.close()
        }
    }

    /**
     * #676: the host's `session.info` names the chat's own model and provider. A reopened
     * Hermes chat carries no model in the transcript, so without this the picker fell back to
     * the profile default without a provider — checking every same-named catalog row.
     */
    @Test
    fun theHostInfoSetsTheChatsOwnModelAndProvider() = runTest {
        val harness = harness()
        try {
            harness.attach(canonical = true)

            harness.viewModel.applyHostEvent(
                HermesEvent.SessionInfo(
                    payload = buildJsonObject {
                        put("model", "deepseek-v4.1-flash")
                        put("provider", "opencode-go")
                    },
                ),
            )

            val state = harness.viewModel.state.value
            assertEquals("deepseek-v4.1-flash", state.sessionModel)
            assertEquals("opencode-go", state.sessionModelProvider)
            assertEquals("deepseek-v4.1-flash", state.selectedModel?.id)
            assertEquals("opencode-go", state.selectedModel?.provider)
        } finally {
            harness.close()
        }
    }

    /**
     * #679: a question restored after a reconnect is keyed by its `prompt_id`, while the host's
     * `request.cancel` names the wire request (`srq-…`) — the cancel still clears the card
     * instead of leaving "Input needed" hanging after a Stop.
     */
    @Test
    fun aWireIdCancelClearsAQuestionRestoredByPromptId() = runTest {
        val harness = harness()
        try {
            harness.attach(canonical = true)
            harness.viewModel.applyHostServerRequest(
                clarify(
                    id = "prompt-42",
                    params = """{"session_id":"session-1","question":"Which branch?","choices":["main","dev"]}""",
                ),
            )
            assertTrue(harness.viewModel.state.value.pendingServerRequest?.pending is BotPendingRequest.Question)

            harness.viewModel.applyHostEvent(
                HermesEvent.RequestCancel(
                    id = "srq-abc123",
                    method = "clarify",
                    reason = "interrupted",
                    payload = buildJsonObject { },
                ),
            )

            assertNull("the question card leaves on the host's cancel", harness.viewModel.state.value.pendingServerRequest)
        } finally {
            harness.close()
        }
    }

    /** A cancel of another method (or a card of another kind) is not this card's cancel. */
    @Test
    fun aCancelOfAnotherMethodLeavesTheCard() = runTest {
        val harness = harness()
        try {
            harness.attach(canonical = false)
            harness.viewModel.applyHostServerRequest(approval())

            harness.viewModel.applyHostEvent(
                HermesEvent.RequestCancel(
                    id = "queue-1",
                    method = "clarify",
                    reason = "interrupted",
                    payload = buildJsonObject { },
                ),
            )

            assertTrue(
                "an approval card is not cleared by a clarify cancel",
                harness.viewModel.state.value.pendingServerRequest?.pending is BotPendingRequest.Approval,
            )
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

    /**
     * #706: a clarify prompt the canonical host projected carries its generation and is answered
     * by `clarify.respond` (prompt_id + fence), exactly as iOS `answer(.questions)` does — a bare
     * response frame settles nothing on the host.
     */
    @Test
    fun aCanonicalClarifyAnswersThroughClarifyRespond() = runTest {
        val harness = harness()
        try {
            harness.attach(canonical = true)
            harness.viewModel.applyHostServerRequest(projectedClarify())

            harness.viewModel.answerServerRequestQuestions(listOf(BotQuestionAnswer(questionId = null, text = "main")))
            val outcome = harness.awaitOutcome()

            val sent = requireNotNull(harness.transport.sentOf(HermesMethod.ClarifyRespond))
            assertEquals(JsonPrimitive("prompt-9"), sent.params["prompt_id"])
            assertEquals(JsonPrimitive("main"), sent.params["answer"])
            assertEquals(JsonPrimitive(7), sent.params["execution_generation"])
            assertEquals(JsonPrimitive("session-1"), sent.params["session_id"])
            assertTrue("no bare response frame for a projected prompt", harness.transport.responses.none { it.requestId == "prompt-9" })
            assertEquals(BotRequestResolution.Outcome.Answered, outcome)
            assertNull("the card leaves with the answer", harness.viewModel.state.value.pendingServerRequest)
        } finally {
            harness.close()
        }
    }

    /** #706: the card's Skip sends an empty `clarify.respond` answer (the host's documented skip). */
    @Test
    fun aCanonicalClarifySkipSendsAnEmptyAnswerThroughClarifyRespond() = runTest {
        val harness = harness()
        try {
            harness.attach(canonical = true)
            harness.viewModel.applyHostServerRequest(projectedClarify())

            harness.viewModel.skipServerRequest()
            val outcome = harness.awaitOutcome()

            val sent = requireNotNull(harness.transport.sentOf(HermesMethod.ClarifyRespond))
            assertEquals(JsonPrimitive("prompt-9"), sent.params["prompt_id"])
            assertEquals(JsonPrimitive(""), sent.params["answer"])
            assertEquals(JsonPrimitive(7), sent.params["execution_generation"])
            assertEquals(BotRequestResolution.Outcome.Answered, outcome)
            assertNull(harness.viewModel.state.value.pendingServerRequest)
        } finally {
            harness.close()
        }
    }

    /** #703/#706: Stop withdraws the projected clarify card — an empty `clarify.respond` answer. */
    @Test
    fun aStopWithdrawsTheQuestionCardWithAnEmptyAnswer() = runTest {
        val harness = harness()
        try {
            harness.attach(canonical = true)
            harness.viewModel.applyHostServerRequest(projectedClarify())

            harness.viewModel.cancel()
            val outcome = harness.awaitOutcome()

            val sent = requireNotNull(harness.transport.sentOf(HermesMethod.ClarifyRespond))
            assertEquals(JsonPrimitive("prompt-9"), sent.params["prompt_id"])
            assertEquals(JsonPrimitive(""), sent.params["answer"])
            assertEquals(BotRequestResolution.Outcome.Answered, outcome)
            assertNull("the card leaves with the withdrawal", harness.viewModel.state.value.pendingServerRequest)
        } finally {
            harness.close()
        }
    }

    /**
     * #709: the host's `clarify.settled` takes the projected card off screen — another viewer's
     * answer (or the same chat after a reconnect) used to leave it up (iOS answers those events
     * with `requests.cancel`).
     */
    @Test
    fun aSettledPromptClearsTheProjectedCard() = runTest {
        val harness = harness()
        try {
            harness.attach(canonical = true)
            harness.viewModel.applyHostServerRequest(projectedClarify())

            harness.viewModel.applyHostEvent(
                HermesEvent.PromptSettled(
                    HermesEvent.PromptSettled.Kind.Clarify,
                    "prompt-9",
                    buildJsonObject {
                        put("prompt_id", "prompt-9")
                        put("execution_generation", 7)
                    },
                ),
            )

            assertNull("the card leaves when the host settles it", harness.viewModel.state.value.pendingServerRequest)
        } finally {
            harness.close()
        }
    }

    /** #709: a settle naming another prompt (or another kind) leaves the card. */
    @Test
    fun aSettleForAnotherPromptKeepsTheCard() = runTest {
        val harness = harness()
        try {
            harness.attach(canonical = true)
            harness.viewModel.applyHostServerRequest(projectedClarify())

            harness.viewModel.applyHostEvent(
                HermesEvent.PromptSettled(
                    HermesEvent.PromptSettled.Kind.Clarify,
                    "prompt-other",
                    buildJsonObject { put("prompt_id", "prompt-other") },
                ),
            )
            assertEquals("prompt-9", harness.viewModel.state.value.pendingServerRequest?.id)

            harness.viewModel.applyHostEvent(
                HermesEvent.PromptSettled(
                    HermesEvent.PromptSettled.Kind.Approval,
                    "prompt-9",
                    buildJsonObject { put("prompt_id", "prompt-9") },
                ),
            )
            assertEquals("prompt-9", harness.viewModel.state.value.pendingServerRequest?.id)
        } finally {
            harness.close()
        }
    }

    /** #703: Stop withdraws an approval card by denying it. */
    @Test
    fun aStopWithdrawsTheApprovalCardByDenying() = runTest {
        val harness = harness(approvalStatus = "resolved")
        try {
            harness.attach(canonical = true)
            harness.viewModel.applyHostServerRequest(
                HermesServerFrame.ServerRequest(
                    id = "prompt-44",
                    method = "approval",
                    params = Json.parseToJsonElement(
                        """{"session_id":"session-1","prompt_id":"prompt-44","request_id":"prompt-44",
                           "execution_generation":9,"command":"rm -rf build",
                           "choices":["once","session","always","deny"]}""",
                    ).jsonObject,
                    executionGeneration = 9,
                ),
            )

            harness.viewModel.cancel()
            val outcome = harness.awaitOutcome()

            val sent = requireNotNull(harness.transport.sentOf(HermesMethod.ApprovalRespond))
            assertEquals(JsonPrimitive("deny"), sent.params["choice"])
            assertEquals(JsonPrimitive("prompt-44"), sent.params["prompt_id"])
            assertEquals(BotRequestResolution.Outcome.Answered, outcome)
            assertNull(harness.viewModel.state.value.pendingServerRequest)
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

    /** `set_theme` applies locally first, answers once with no card, and never shows one. */
    @Test
    fun aThemeApplyChangesAppearanceAndAnswersWithoutACard() = runTest {
        val store = RecordingAppearanceStore()
        val harness = harness(appearanceStore = store)
        try {
            harness.attach(canonical = false)
            harness.viewModel.applyHostServerRequest(
                themeRequest(
                    id = "theme-1",
                    method = "theme.apply",
                    params = """{"session_id":"session-1","mode":"dark","accent":"green"}""",
                ),
            )

            withContext(Dispatchers.Default) {
                withTimeout(5_000) {
                    harness.transport.sentOf(HermesMethod.RequestAnswer)?.let { Unit }
                        ?: harness.viewModel.state.first { it.pendingServerRequest == null && store.modes.isNotEmpty() }
                }
            }

            assertEquals("dark", store.modes.single().storageValue)
            assertEquals("#4CC96B", store.accents.single())
            assertNull(harness.viewModel.state.value.pendingServerRequest)
            val sent = requireNotNull(harness.transport.sentOf(HermesMethod.RequestAnswer))
            assertEquals(JsonPrimitive("theme-1"), sent.params["id"])
            val value = (sent.params["result"] as JsonObject)["value"]!!.jsonPrimitive.content
            val answer = Json.parseToJsonElement(value).jsonObject
            assertEquals(true, answer["success"]!!.jsonPrimitive.booleanOrNull)
            assertEquals("dark", answer["applied"]!!.jsonObject["mode"]!!.jsonPrimitive.content)
            assertEquals("green", answer["applied"]!!.jsonObject["accent"]!!.jsonPrimitive.content)

            // The same envelope again is not answered twice.
            harness.viewModel.applyHostServerRequest(
                themeRequest(
                    id = "theme-1",
                    method = "theme.apply",
                    params = """{"session_id":"session-1","mode":"light","accent":"cyan"}""",
                ),
            )
            assertEquals(1, harness.transport.sent.count { it.method == HermesMethod.RequestAnswer })
            assertEquals(1, store.modes.size)
        } finally {
            harness.close()
        }
    }

    /** `theme.pick` says to ask in the chat; an attach's `open_requests` answers it on return. */
    @Test
    fun aRestoredThemePickAnswersWithoutACard() = runTest {
        val harness = harness()
        try {
            harness.attach(canonical = false)
            harness.viewModel.applyOpenThemeRequests(
                Json.parseToJsonElement(
                    """[{"id":"pick-1","method":"theme.pick","params":{"session_id":"session-1","picker":"accent"}}]""",
                ),
            )

            withContext(Dispatchers.Default) {
                withTimeout(5_000) {
                    harness.viewModel.state.first { harness.transport.sentOf(HermesMethod.RequestAnswer) != null }
                }
            }

            assertNull(harness.viewModel.state.value.pendingServerRequest)
            val sent = requireNotNull(harness.transport.sentOf(HermesMethod.RequestAnswer))
            assertEquals(JsonPrimitive("pick-1"), sent.params["id"])
            assertEquals(
                "Hermex, the Android app, has no picker card. Ask the user in the chat which accent they want " +
                    "(green, cyan, violet, pink, red, orange or a hex colour), then call set_theme with it.",
                (sent.params["result"] as JsonObject)["said"]!!.jsonPrimitive.content,
            )
        } finally {
            harness.close()
        }
    }

    /** A theme request for another session is dropped, like every other server request. */
    @Test
    fun aThemeRequestForAnotherSessionIsDropped() = runTest {
        val harness = harness()
        try {
            harness.attach(canonical = false)
            harness.viewModel.applyHostServerRequest(
                themeRequest(
                    id = "theme-2",
                    method = "theme.apply",
                    params = """{"session_id":"other","mode":"dark"}""",
                ),
            )

            assertNull(harness.transport.sentOf(HermesMethod.RequestAnswer))
            assertNull(harness.viewModel.state.value.pendingServerRequest)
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
        /** A canonical host's `approval.respond` verdict (`status`), instead of `resolved`. */
        approvalStatus: String? = null,
        /** A canonical host's `clarify.respond` verdict (`status`), instead of `answerStatus`. */
        clarifyStatus: String = "resolved",
        /** The `info` object the resume reply carries (the chat's model/provider, #690). */
        resumeInfo: JsonObject? = null,
        answerStatus: String = "ok",
        /** The `remaining` qids a `clarify.lock` reply carries, one reply per call. */
        remaining: () -> String? = { null },
        appearanceStore: AppAppearanceStore? = null,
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
                            resumeInfo?.let { put("info", it) }
                        },
                    )

                    HermesMethod.ApprovalRespond -> HermesServerFrame.Response(
                        id = id,
                        result = buildJsonObject {
                            if (approvalStatus != null) put("status", approvalStatus) else if (resolved != null) put("resolved", resolved)
                        },
                    )

                    HermesMethod.ClarifyRespond -> HermesServerFrame.Response(
                        id = id,
                        result = buildJsonObject { put("status", clarifyStatus) },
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
        val viewModel = ChatViewModel("session-1", repository, appearanceStore = appearanceStore)
            .also { mainDispatcherRule.trackViewModel(it) }
        return Harness(viewModel = viewModel, transport = transport, server = server)
    }

    /** A clarify prompt as the canonical host projects it into `open_requests` (#706). */
    private fun projectedClarify(
        id: String = "prompt-9",
        generation: Int = 7,
    ) = HermesServerFrame.ServerRequest(
        id = id,
        method = "clarify",
        params = Json.parseToJsonElement(
            """{"session_id":"session-1","prompt_id":"$id","execution_generation":$generation,
               "question":"Which branch?","choices":["main","dev"],"multi_select":false}""",
        ).jsonObject,
        executionGeneration = generation,
    )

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

    private fun themeRequest(id: String, method: String, params: String) = HermesServerFrame.ServerRequest(
        id = id,
        method = method,
        params = Json.parseToJsonElement(params).jsonObject,
    )

    private class RecordingAppearanceStore : AppAppearanceStore {
        val modes = mutableListOf<AppThemeMode>()
        val accents = mutableListOf<String?>()
        private val storedAccent = MutableStateFlow<String?>(null)

        override val accentHex = storedAccent

        override suspend fun setAccentHex(hex: String?) {
            accents.add(hex)
            storedAccent.value = hex
        }

        override suspend fun setThemeMode(mode: AppThemeMode) {
            modes.add(mode)
        }
    }

    private fun json(body: String): MockResponse = MockResponse.Builder()
        .code(200)
        .setHeader("Content-Type", "application/json")
        .body(body)
        .build()
}
