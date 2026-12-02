package com.uzairansar.hermex.ui.bots

import com.uzairansar.hermex.transport.HermesCalls
import com.uzairansar.hermex.transport.HermesMethod
import java.io.IOException
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Writes one call on the bot's host socket; the transport owns the socket (ADR-13). */
fun interface BotAnswerSender {
    suspend fun send(method: String, params: JsonObject): JsonObject
}

/** How one answer dispatch failed, in the three shapes the card has to tell apart. */
sealed class BotAnswerFailure(message: String) : Exception(message) {
    /**
     * The socket was lost mid-write, so sent and not-sent cannot be told apart. The phone
     * warns and never resends by itself.
     */
    object LostSocket : BotAnswerFailure("The bot connection dropped.")

    /**
     * The host answered over a live socket with a JSON-RPC error: the answer definitively
     * did not take effect and the connection is still usable.
     */
    data class Rejected(val code: Int) : BotAnswerFailure("The host rejected the answer ($code).")

    /**
     * The action no longer belongs to the request on screen — a replaced request, a
     * replaced runtime or a new connection. Rejected before the write, so nothing is in
     * doubt.
     */
    object Stale : BotAnswerFailure("The request is no longer on screen.")
}

/**
 * The identity an answer is bound to, captured when the user taps and revalidated at the
 * socket write so a stale card cannot answer a newer request or a replaced runtime
 * (iOS `BotConversation.AnswerAction`, commit `a3bfd683`).
 */
data class BotAnswerAction(
    val generation: Int,
    val runtime: String,
    val requestId: String,
)

/**
 * The blocking-request state of one bot conversation: which request is on screen, whether
 * it may be answered, and how the host took the answer.
 *
 * The bot's transcript, its turn state and its socket stay with the conversation; this
 * owns exactly the answering slice of it (iOS `BotConversation`'s request members and
 * `respond`/`answerQuestion`/`answerCredential`/`declineDesktopTask`).
 *
 * An approval or a question is snapshot-owned, so an answer given in Desktop clears it on
 * the next read. A credential or Desktop-task request lives only in the stream and is
 * retired here once answered, because the host emits `.expire` only on timeout.
 */
class BotRequestInbox(private val send: BotAnswerSender) {
    /** Bumped per connection; an action captured under an older one is stale. */
    var generation: Int = 0
        private set

    /** The host's runtime id for the attached session, which `approval.respond` carries. */
    var runtime: String? = null
        private set

    var isConnected: Boolean = false
        private set

    /**
     * The approval or question from the last snapshot's `pending_approval` /
     * `pending_clarify`. Snapshot-owned, so an answer given in Desktop clears it on the
     * next read without the phone polling for it.
     */
    var blockingRequest: BotPendingRequest? = null
        private set

    /** A credential prompt or a Desktop-renderer task. Neither appears in a snapshot. */
    var streamRequest: BotStreamRequest? = null
        private set

    /** Set while an answer is in flight, to keep the card's controls inert. */
    var answeringRequestId: String? = null
        private set

    /** The verdict on the request currently on screen, if it has one. */
    var resolution: BotRequestResolution? = null
        private set

    /** Why the host refused the answer, when it refused one. Cleared by the next attempt. */
    var errorMessage: String? = null
        private set

    /**
     * The one request blocking this conversation. A clarify or approval wins over a stream
     * request: it is the outer blocker, and the host resolves the inner one on its own
     * deadline either way.
     */
    val pendingRequest: BotPendingRequest?
        get() = blockingRequest ?: streamRequest?.pending

    /** True when the user may answer the request on screen. */
    val mayAnswer: Boolean
        get() {
            val request = pendingRequest ?: return false
            return request.isAnswerable && mayDispatchAnswer(request.requestId)
        }

    /**
     * True when the request on screen can be called off from here. Separate from
     * [mayAnswer]: a Desktop task is never answerable, but the one kind with a person in
     * the loop can still be declined rather than waited out.
     */
    val mayDecline: Boolean
        get() {
            val task = (pendingRequest as? BotPendingRequest.DesktopTask)?.task ?: return false
            return task.kind.isDeclinable && mayDispatchAnswer(task.requestId)
        }

    /**
     * A resolved or expired request stays inert; an uncertain one is actionable again
     * once reconnected, because a second deliberate tap is the user's decision, not an
     * automatic replay.
     */
    private fun mayDispatchAnswer(requestId: String?): Boolean {
        if (!isConnected || answeringRequestId != null) return false
        val id = requestId ?: return false
        val verdict = resolution
        return if (verdict != null && verdict.requestId == id) !verdict.blocksFurtherAnswers else true
    }

    /** A new connection: a new generation, and the runtime answers are addressed to. */
    fun attach(generation: Int, runtime: String?) {
        this.generation = generation
        this.runtime = runtime
        isConnected = true
        answeringRequestId = null
    }

    /**
     * A lost socket makes a stream request unknowable — it exists only in the stream — so
     * the card goes rather than lying about it. An approval or question is snapshot-owned
     * and may stay: it is still true until the host says otherwise.
     */
    fun disconnect() {
        streamRequest = null
        answeringRequestId = null
        isConnected = false
    }

    /**
     * Installs the snapshot's pending approval or question. A clarify outranks an approval
     * because approvals resolve inside a tool batch while a clarify blocks the whole turn.
     * A different request id drops the previous request's verdict so a new card is never
     * born inert.
     */
    fun applySnapshot(snapshot: JsonObject) {
        val question = BotQuestionRequest.fromJson(snapshot["pending_clarify"])
            ?.let(BotPendingRequest::Question)
        val approval = BotApprovalRequest.fromJson(snapshot["pending_approval"])
            ?.let(BotPendingRequest::Approval)
        val next = question ?: approval
        if (next?.requestId != blockingRequest?.requestId) {
            answeringRequestId = null
            if (resolution?.requestId != next?.requestId) resolution = null
        }
        blockingRequest = next
    }

    /**
     * Tracks the credential or Desktop-task request the event stream is announcing or
     * tearing down. These never reach a resume snapshot, so the stream is the only record
     * of them. Returns true when the current one changed, which is the caller's cue to
     * read a fresh snapshot.
     */
    fun applyEvent(type: String, payload: JsonElement?): Boolean {
        val announced = BotStreamRequest.requested(type, payload)
        if (announced != null) {
            if (streamRequest == announced) return false
            // A new prompt inherits nothing from the one it replaces.
            answeringRequestId = null
            if (resolution?.requestId != announced.pending.requestId) resolution = null
            streamRequest = announced
            return true
        }
        val expired = BotStreamRequest.expiredPrefix(type)
        if (expired != null && streamRequest?.eventPrefix == expired) {
            streamRequest = null
            return true
        }
        return false
    }

    /**
     * Captures what an answer or a decline is validated against, or null when the request
     * on screen cannot be acted on right now.
     */
    fun prepareAnswer(): BotAnswerAction? {
        if (!mayAnswer && !mayDecline) return null
        val runtime = runtime ?: return null
        val requestId = pendingRequest?.requestId ?: return null
        return BotAnswerAction(generation = generation, runtime = runtime, requestId = requestId)
    }

    /**
     * Answers a command approval with one of the choices the host itself offered. Returns
     * the host's verdict, or null when nothing was dispatched.
     */
    suspend fun respond(action: BotAnswerAction, choice: BotApprovalRequest.Choice): BotRequestResolution.Outcome? {
        val request = (pendingRequest as? BotPendingRequest.Approval)?.approval ?: return null
        if (request.requestId != action.requestId) return null
        if (choice !in request.choices) return null
        if (action != prepareAnswer()) return null
        return deliver(action) {
            val reply = dispatch(
                HermesMethod.ApprovalRespond,
                HermesCalls.approvalRespond(
                    sessionId = action.runtime,
                    requestId = action.requestId,
                    choice = choice.wire,
                ),
                action,
            )
            // `resolved` counts what the host actually unblocked. Zero means the queue no
            // longer held this request: an action failure, not a delivery one.
            if ((reply.int("resolved") ?: 0) > 0) {
                BotRequestResolution.Outcome.Answered
            } else {
                BotRequestResolution.Outcome.AlreadyResolved
            }
        }
    }

    /**
     * Answers a clarify question. A batch sends one `clarify.respond` per question id in
     * order; the host locks each answer and the last one releases the turn.
     */
    suspend fun answerQuestion(
        action: BotAnswerAction,
        answers: List<BotQuestionAnswer>,
    ): BotRequestResolution.Outcome? {
        val request = (pendingRequest as? BotPendingRequest.Question)?.question ?: return null
        if (request.requestId != action.requestId) return null
        if (answers.isEmpty()) return null
        if (action != prepareAnswer()) return null
        val offered = request.questions.mapNotNull { it.wireId }.toSet()
        val everyAnswerAddressed = answers.all { answer ->
            answer.questionId?.let(offered::contains) ?: !request.isBatch
        }
        if (!everyAnswerAddressed) return null
        // The host locks every answer it is handed and reads an empty one as a skip, so a
        // partial batch would silently skip the questions the user never touched. All of
        // them, or none: [skipQuestion] is the none.
        if (request.isBatch) {
            val outstanding = request.questions.filter { !it.isAnswered }.mapNotNull { it.wireId }.toSet()
            if (answers.mapNotNull { it.questionId }.toSet() != outstanding) return null
        }
        return dispatchAnswers(answers, action)
    }

    /**
     * Declines to answer, the way Desktop's cancel does: one unkeyed empty answer releases
     * the whole request, batch or not. It is a real answer, so it is deliberate and never
     * automatic.
     */
    suspend fun skipQuestion(action: BotAnswerAction): BotRequestResolution.Outcome? {
        val request = (pendingRequest as? BotPendingRequest.Question)?.question ?: return null
        if (request.requestId != action.requestId) return null
        if (action != prepareAnswer()) return null
        return dispatchAnswers(listOf(BotQuestionAnswer(questionId = null, text = "")), action)
    }

    /**
     * Sends the value the user typed for a `sudo.request` or `secret.request`. The value is
     * passed straight to the dispatch and never stored on the model, so nothing retains it
     * once the write completes.
     */
    suspend fun answerCredential(action: BotAnswerAction, value: String): BotRequestResolution.Outcome? {
        val request = (pendingRequest as? BotPendingRequest.Credential)?.credential ?: return null
        if (request.requestId != action.requestId) return null
        if (action != prepareAnswer()) return null
        return deliver(action) {
            val reply = dispatch(
                request.kind.respondMethod,
                buildJsonObject {
                    put("request_id", action.requestId)
                    put(request.kind.valueKey, value)
                },
                action,
            )
            // The host tolerates a late answer to a prompt it already dropped and says so
            // rather than erroring; nothing was applied.
            if (reply.text("status") == "expired") {
                BotRequestResolution.Outcome.AlreadyResolved
            } else {
                BotRequestResolution.Outcome.Answered
            }
        }
    }

    /**
     * Declines to supply the value. An empty string is the host's own skip: the secret tool
     * records a skip and the sudo command is left to fail, which is the honest outcome and
     * far better than parking the bot until it times out.
     */
    suspend fun skipCredential(action: BotAnswerAction): BotRequestResolution.Outcome? =
        answerCredential(action, value = "")

    /**
     * Calls off a Desktop task the phone cannot answer but can decline. The host reads
     * `declined` as a final no and its tool is told never to re-ask, so the bot moves on
     * now instead of parking for the full deadline.
     */
    suspend fun declineDesktopTask(action: BotAnswerAction): BotRequestResolution.Outcome? {
        val task = (pendingRequest as? BotPendingRequest.DesktopTask)?.task ?: return null
        if (task.requestId != action.requestId) return null
        if (!task.kind.isDeclinable) return null
        if (action != prepareAnswer()) return null
        return deliver(action) {
            val reply = dispatch(
                task.kind.respondMethod,
                buildJsonObject {
                    put("request_id", action.requestId)
                    put("result", BotDesktopTaskRequest.DECLINED_RESULT)
                },
                action,
            )
            if (reply.text("status") == "expired") {
                BotRequestResolution.Outcome.AlreadyResolved
            } else {
                BotRequestResolution.Outcome.Answered
            }
        }
    }

    private suspend fun dispatchAnswers(
        answers: List<BotQuestionAnswer>,
        action: BotAnswerAction,
    ): BotRequestResolution.Outcome? = deliver(action) {
        for (answer in answers) {
            val params = buildJsonObject {
                put("request_id", action.requestId)
                put("answer", answer.text)
                answer.questionId?.let { put("question_id", it) }
            }
            val reply = dispatch(HermesMethod.ClarifyRespond, params, action)
            // A late answer to a prompt the host already dropped comes back as `expired`;
            // nothing was locked, so the rest have nothing to lock either.
            if (reply.text("status") == "expired") return@deliver BotRequestResolution.Outcome.AlreadyResolved
        }
        BotRequestResolution.Outcome.Answered
    }

    /**
     * Revalidates at the socket write, after any executor delay: the same connection, the
     * same runtime, and still the same request on screen.
     */
    private suspend fun dispatch(method: String, params: JsonObject, action: BotAnswerAction): JsonObject {
        if (generation != action.generation) throw BotAnswerFailure.Stale
        if (runtime != action.runtime) throw BotAnswerFailure.Stale
        if (pendingRequest?.requestId != action.requestId) throw BotAnswerFailure.Stale
        return send.send(method, params)
    }

    /**
     * Runs one answer dispatch under the rules every request kind shares. The block returns
     * the host's verdict; a throw is a delivery problem, and only a lost socket leaves the
     * outcome unknown.
     */
    private suspend fun deliver(
        action: BotAnswerAction,
        body: suspend () -> BotRequestResolution.Outcome,
    ): BotRequestResolution.Outcome? {
        answeringRequestId = action.requestId
        errorMessage = null
        return try {
            val outcome = body()
            answeringRequestId = null
            resolution = BotRequestResolution(action.requestId, outcome)
            // Snapshots clear an approval or question; a stream request has no snapshot to
            // clear it, so an answered one is retired here or the card would outlive it.
            if (streamRequest?.pending?.requestId == action.requestId) streamRequest = null
            outcome
        } catch (_: BotAnswerFailure.Stale) {
            answeringRequestId = null
            null
        } catch (rejected: BotAnswerFailure.Rejected) {
            answeringRequestId = null
            errorMessage = if (rejected.code in REJECTED_MESSAGES) {
                REJECTED_MESSAGES.getValue(rejected.code)
            } else {
                ANSWER_NOT_ACCEPTED
            }
            null
        } catch (_: BotAnswerFailure.LostSocket) {
            loseOutcome(action)
        } catch (_: IOException) {
            loseOutcome(action)
        }
    }

    private fun loseOutcome(action: BotAnswerAction): BotRequestResolution.Outcome {
        answeringRequestId = null
        resolution = BotRequestResolution(action.requestId, BotRequestResolution.Outcome.Uncertain)
        disconnect()
        return BotRequestResolution.Outcome.Uncertain
    }

    private companion object {
        /** The copy a host refusal shows; per-code wording where the host named the cause. */
        const val ANSWER_NOT_ACCEPTED = "The bot could not accept that answer. Check this bot in Desktop."
        const val ANSWER_FORBIDDEN = "This bot no longer allows that answer. Check this bot in Desktop."
        const val ANSWER_UNSUPPORTED = "This bot's host does not support answering here."

        val REJECTED_MESSAGES = mapOf(
            401 to ANSWER_FORBIDDEN,
            403 to ANSWER_FORBIDDEN,
            -32601 to ANSWER_UNSUPPORTED,
        )
    }
}
