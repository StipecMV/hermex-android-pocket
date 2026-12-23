package com.uzairansar.hermex.move

import com.uzairansar.hermex.core.network.ApiError
import com.uzairansar.hermex.core.network.HermesApiClient
import com.uzairansar.hermex.transport.HermesCalls
import com.uzairansar.hermex.transport.HermesHostRequest
import com.uzairansar.hermex.transport.HermesWorkspaceMoveRefusal
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * One host RPC a Move sends, and what came back (iOS `BotTransport.call`).
 *
 * The reconcile's two REST writes go through [HermesApiClient]; the folder move is the
 * `session.workspace.move` socket call (#144), so it needs this smaller seam: one host call and its
 * answer. Production fills it from the app's host socket
 * (`com.uzairansar.hermex.data.transport.HermesSocketMoveCalls`); a test fills it with a scripted
 * host.
 */
interface MoveHostCalls {
    suspend fun call(request: HermesHostRequest): MoveHostReply
}

/** What one [MoveHostCalls.call] gave: an answer, the host's error, or nothing sent at all. */
sealed interface MoveHostReply {
    /** The host answered a `result`; every `session.workspace.move` field is optional. */
    data class Answered(val result: JsonElement?) : MoveHostReply

    /** The host answered a JSON-RPC `error`: its `code`, `message` and any `data.detail`. */
    data class Failed(val code: Int?, val message: String?, val detail: String? = null) : MoveHostReply

    /** Nothing was sent: no socket was open and ready to carry the call. */
    data object Unsent : MoveHostReply
}

/**
 * [MoveToHermesWrites] over the Hermes host, as iOS `MoveToHermesReconcile.write` sends them:
 *
 * | change | call |
 * |---|---|
 * | title | `PATCH /api/sessions/{key}` with `{"title": …, "profile": …}` + the row's fence (#558) |
 * | pin | `PATCH /api/sessions/{key}` with `{"pinned": …, "profile": …}` + the row's fence (#558) |
 * | folder | `session.workspace.move` with `session_key`, `cwd`, `profile` (#144) |
 *
 * The host's dashboard routes (`/api/session/rename`, `/api/session/pin`) are deliberately not used:
 * they address whichever session that server has active and take no Profile, while a Move writes a
 * chat that may sit in any Profile and was never opened there.
 *
 * Every failure becomes a [MoveWriteFailure], which is what the reconcile maps to an outcome:
 * [MoveWriteFailure.Refused] for a 4xx and for an error the RPC words itself,
 * [MoveWriteFailure.Superseded] for a 409, and [MoveWriteFailure.Unavailable] for a timeout, a rate
 * limit, a 5xx, a lost reply or a socket that was not ready — the last group settled by a re-read
 * rather than resent.
 */
class HermesApiMoveWrites(
    private val client: HermesApiClient,
    private val hostCalls: MoveHostCalls,
) : MoveToHermesWrites {

    override suspend fun setTitle(profile: String, id: String, title: String) =
        patch(profile, id) { client.setHostSessionTitle(profile, id, title) }

    override suspend fun setPinned(profile: String, id: String, pinned: Boolean) =
        patch(profile, id) { client.setHostSessionPinned(profile, id, pinned) }

    override suspend fun moveToFolder(profile: String, id: String, folder: String) {
        // Refused here rather than by the params builder's `require`, which would escape the
        // reconcile's MoveWriteFailure handling as an uncaught exception.
        if (!HermesCalls.isWorkspaceMoveAdmissible(profile, id, folder)) {
            throw MoveWriteFailure.Refused(
                MoveWriteFailure.Refused.NO_CODE,
                "The chat has no folder to move it to.",
            )
        }
        when (val reply = hostCalls.call(HermesCalls.workspaceMoveRequest(profile, id, folder))) {
            is MoveHostReply.Answered ->
                // iOS ignores this answer. Decoding it keeps the move working whatever the host
                // sends back, and exercises the tolerant decoder on every success.
                HermesCalls.decodeWorkspaceMoveAnswer(reply.result)

            is MoveHostReply.Failed -> throw reply.toFailure()

            MoveHostReply.Unsent ->
                throw MoveWriteFailure.Unavailable("The host socket was not ready to move the folder.")
        }
    }

    /**
     * Runs one REST write, turning [ApiError] into the failure the reconcile reads. Cancellation is
     * never a refusal: a cancelled move stops, it does not report `Rejected`.
     */
    private suspend fun patch(profile: String, id: String, write: suspend () -> Unit) {
        if (profile.isEmpty() || id.isEmpty()) {
            throw MoveWriteFailure.Refused(
                MoveWriteFailure.Refused.NO_CODE,
                "The chat is not on a Hermes Profile.",
            )
        }
        try {
            write()
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: ApiError.SessionWriteRefused) {
            // A session refusal (#558) writes nothing: a 409 is the fence, as every other 409 is.
            throw if (error.statusCode == 409) {
                MoveWriteFailure.Superseded()
            } else {
                MoveWriteFailure.Refused(error.statusCode, error.message ?: "")
            }
        } catch (error: ApiError.Http) {
            throw error.toFailure()
        } catch (error: ApiError) {
            // A network failure, an undecodable reply or a reply over the size cap: the write may
            // have landed, so it is settled by a re-read rather than reported.
            throw MoveWriteFailure.Unavailable(error.message ?: "The host did not answer.")
        }
    }

    /** The host's own words for a failed RPC, in the shape the reconcile already maps by code. */
    private fun MoveHostReply.Failed.toFailure(): MoveWriteFailure {
        val words = detail.orWord() ?: message.orWord()
        val refusal = HermesCalls.workspaceMoveRefusal(code, message, detail)
        return when {
            // A refusal the host worded without a number: nothing was written, so its words are
            // the outcome rather than an uncertain one.
            code == null -> MoveWriteFailure.Refused(
                MoveWriteFailure.Refused.NO_CODE,
                words ?: FOLDER_REFUSED_WITHOUT_WORDS,
            )
            // 4017: the folder is gone, nothing moved. The host's words are kept when it gave any.
            refusal is HermesWorkspaceMoveRefusal.FolderMissing -> MoveWriteFailure.Refused(
                HermesCalls.ERROR_FOLDER_MISSING,
                words ?: FOLDER_MISSING_WORDS,
            )
            refusal is HermesWorkspaceMoveRefusal.Rejected -> MoveWriteFailure.Refused(code, refusal.message)
            else -> MoveWriteFailure.Unavailable(words ?: FOLDER_REFUSED_WITHOUT_WORDS)
        }
    }

    private fun ApiError.Http.toFailure(): MoveWriteFailure = when {
        statusCode == 409 -> MoveWriteFailure.Superseded()
        statusCode == 408 || statusCode == 429 || statusCode >= 500 -> MoveWriteFailure.Unavailable(message ?: "")
        statusCode in 400..499 -> MoveWriteFailure.Refused(statusCode, hostWords() ?: message ?: "")
        else -> MoveWriteFailure.Unavailable(message ?: "")
    }

    /** The host's own explanation from a refusal body, in the order it words one. */
    private fun ApiError.Http.hostWords(): String? {
        val text = body?.trim().orEmpty()
        if (!text.startsWith("{")) return null
        val payload = runCatching { tolerantJson.parseToJsonElement(text).jsonObject }.getOrNull() ?: return null
        fun field(name: String): String? =
            payload[name]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        return field("detail") ?: field("message") ?: field("error")
    }

    private companion object {
        /** A refusal body is JSON the host owns: unknown fields and odd shapes must not fail it. */
        val tolerantJson = Json { ignoreUnknownKeys = true; isLenient = true }

        /** Said only when the host's 4017 carries no words of its own. */
        const val FOLDER_MISSING_WORDS = "This host doesn't have that folder."

        /** Said only when the host refused the move and named nothing at all. */
        const val FOLDER_REFUSED_WITHOUT_WORDS = "The host refused the folder move."

        fun String?.orWord(): String? = this?.trim()?.takeIf { it.isNotEmpty() }
    }
}
