package com.uzairansar.hermex.transport

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.util.UUID

/**
 * One session write the Sessions screen makes: create, title (rename), delete or branch.
 *
 * The host has two dialects for them (iOS `HermesSessionActions`, `HermesCall.canonicalParams`):
 * the dashboard's own `session.create` / `session.title` / `session.delete` / `session.branch`,
 * and a canonical host's fenced `session.mutate`, which has no rename, delete or branch calls at
 * all. [HermesSessionWrites.request] picks the one the socket announced.
 */
sealed interface HermesSessionWrite {
    /**
     * `session.create`. `title` persists the session (the host writes no row before its first
     * prompt); `hidden` and `followProfileConfig` are the canonical Bot Chat's shape; `cwd` and
     * the model pair are `/clear`'s.
     */
    data class Create(
        val profile: String,
        val title: String? = null,
        val cwd: String? = null,
        val modelId: String? = null,
        val modelProvider: String? = null,
        val hidden: Boolean = false,
        val followProfileConfig: Boolean = false,
    ) : HermesSessionWrite

    data class Rename(val sessionId: String, val title: String) : HermesSessionWrite

    data class Delete(val profile: String, val sessionId: String) : HermesSessionWrite

    /**
     * `name` titles the branch on the dashboard, `title` on a canonical host; `count` keeps the
     * dashboard's first rows and `throughMessageId` a canonical host's rows through one saved
     * message — two hosts, two shapes of the same cut, so neither is invented for the other.
     */
    data class Branch(
        val sessionId: String,
        val name: String? = null,
        val count: Int? = null,
        val throughMessageId: Int? = null,
    ) : HermesSessionWrite
}

/**
 * What a canonical host fences one `session.mutate` by (iOS `HermesCall.SessionMutation`): the
 * Profile that routes it, the runtime `session.resume` answered with, a request id minted for
 * this one edit, and the revision (and, mid-turn, the generation) the snapshot read.
 */
data class HermesSessionFence(
    val profile: String,
    val sessionId: String,
    val requestId: String,
    val revision: Int,
    val generation: Int? = null,
)

/**
 * What a sidebar write on a stored session (`PATCH /api/sessions/{key}`, hermes-agent 1.0.6)
 * is fenced on: the counters the session row carries — its `runtime_revision` and, when the row
 * has one, its `runtime_generation`. The host refuses an unfenced write with
 * `409 client_upgrade_required` and a write that lost the race with `409 revision_conflict`
 * (or `stale_generation`), so the row is read before the write and the read's counters travel in
 * it ([HermesSessionWrites.patchFence]).
 */
data class HermesSessionRevision(
    val revision: Int,
    val generation: Int? = null,
)

/** One JSON-RPC request the sessions layer sends: the method and its params. */
data class HermesHostRequest(
    val method: String,
    val params: JsonObject,
)

/**
 * A session write the host refused, in the terms the UI needs (iOS `HermesSessionRefusal`,
 * `HermesSessionFenceRefusal`). Nothing was written; the caller keeps its state and acts again.
 */
sealed interface HermesSessionRefusal {
    /** The host's own words: a 400's `detail`, or 4022 for a title in use/too long. */
    data class Rejected(val message: String) : HermesSessionRefusal

    /** The session moved past the revision the write read, or its runtime changed under it. */
    data object Changed : HermesSessionRefusal

    /** A turn holds the session. */
    data object Busy : HermesSessionRefusal

    /** The host asks for a write identity, or a newer client, that this build doesn't send. */
    data object UpdateRequired : HermesSessionRefusal

    /** The host won't let this client edit the session at all. */
    data object Refused : HermesSessionRefusal

    /** 4023: a runtime this phone did not attach holds the session, so nothing was deleted. */
    data object HeldElsewhere : HermesSessionRefusal
}

/**
 * One failed host call: the JSON-RPC error's code, and the `reason`/`detail` its `data` carries.
 * [HermesSessionWrites.refusal] turns it into a [HermesSessionRefusal] when it is a session
 * refusal; anything else is the transport layer's to report.
 */
class HermesHostCallFailure(
    val code: Int? = null,
    val reason: String? = null,
    val detail: String? = null,
    message: String = reason?.takeIf { it.isNotBlank() } ?: detail?.takeIf { it.isNotBlank() } ?: "The host refused the call.",
) : Exception(message)

/**
 * The params-for-the-wire layer of the four session writes, in both host dialects, shaped after
 * iOS `HermesCall.params(hostVersion:)` / `canonicalParams(_:)` and `HermesSessionDeletion`.
 *
 * Callers never build a param map themselves: [request] is the one way in, and it refuses values
 * the host must not receive (an empty session, a blank title) before a frame is written.
 */
object HermesSessionWrites {
    /** The host's title limit; a longer one is 4022 with the host's own words. */
    const val TITLE_LIMIT = 100

    /** The Profile a write names when the screen has none: the host's own default. */
    const val DEFAULT_PROFILE = "default"

    /** The dashboard's method for `write`. */
    fun method(write: HermesSessionWrite): String = when (write) {
        is HermesSessionWrite.Create -> HermesMethod.SessionCreate
        is HermesSessionWrite.Rename -> HermesMethod.SessionTitle
        is HermesSessionWrite.Delete -> HermesMethod.SessionDelete
        is HermesSessionWrite.Branch -> HermesMethod.SessionBranch
    }

    /** The dashboard's params for `write`. */
    fun params(write: HermesSessionWrite): JsonObject = when (write) {
        is HermesSessionWrite.Create -> HermesCalls.sessionCreate(
            profile = write.profile,
            title = write.title,
            cwd = write.cwd,
            modelId = write.modelId,
            modelProvider = write.modelProvider,
            hidden = write.hidden,
            followProfileConfig = write.followProfileConfig,
        )
        is HermesSessionWrite.Rename -> HermesCalls.sessionTitle(write.sessionId, write.title)
        is HermesSessionWrite.Delete -> HermesCalls.sessionDelete(write.profile, write.sessionId)
        is HermesSessionWrite.Branch -> HermesCalls.sessionBranch(write.sessionId, write.name, write.count)
    }

    /** Whether the host must never see `write` from this app. */
    fun isAdmissible(write: HermesSessionWrite): Boolean = when (write) {
        is HermesSessionWrite.Create -> write.profile.isNotBlank() &&
            write.title?.isBlank() != true &&
            write.cwd?.isBlank() != true &&
            write.modelId?.isBlank() != true &&
            (write.modelId == null || write.modelProvider?.isBlank() == false)
        is HermesSessionWrite.Rename -> write.sessionId.isNotBlank() && write.title.isNotBlank()
        is HermesSessionWrite.Delete -> write.profile.isNotBlank() && write.sessionId.isNotBlank()
        is HermesSessionWrite.Branch -> write.sessionId.isNotBlank() &&
            write.name?.isBlank() != true &&
            (write.count ?: 1) > 0 &&
            (write.throughMessageId ?: 1) > 0
    }

    /** The session a write names, nil for a create, which names none. */
    fun sessionId(write: HermesSessionWrite): String? = when (write) {
        is HermesSessionWrite.Create -> null
        is HermesSessionWrite.Rename -> write.sessionId
        is HermesSessionWrite.Delete -> write.sessionId
        is HermesSessionWrite.Branch -> write.sessionId
    }

    /** Whether the write needs a canonical fence: every write but a create, whose params both dialects share. */
    fun requiresFence(write: HermesSessionWrite): Boolean = write !is HermesSessionWrite.Create

    /**
     * The request for `write`: the dashboard's own call when `fence` is nil, else the canonical
     * host's `session.mutate` under it. A create is `session.create` in both dialects.
     */
    fun request(write: HermesSessionWrite, fence: HermesSessionFence? = null): HermesHostRequest {
        require(isAdmissible(write)) { "a session write this app must never send: $write" }
        if (fence == null || write is HermesSessionWrite.Create) {
            return HermesHostRequest(method(write), params(write))
        }
        val operation = when (write) {
            is HermesSessionWrite.Rename -> HermesCalls.MUTATION_RENAME
            is HermesSessionWrite.Delete -> HermesCalls.MUTATION_DELETE
            is HermesSessionWrite.Branch -> HermesCalls.MUTATION_BRANCH
            is HermesSessionWrite.Create -> error("a create carries no mutation")
        }
        val payload = when (write) {
            is HermesSessionWrite.Rename -> buildJsonObject { put("title", write.title) }
            is HermesSessionWrite.Delete -> JsonObject(emptyMap())
            is HermesSessionWrite.Branch -> buildJsonObject {
                if (write.name != null) put("title", write.name)
                if (write.throughMessageId != null) put("through_message_id", write.throughMessageId)
            }
            is HermesSessionWrite.Create -> error("a create carries no payload")
        }
        return HermesHostRequest(
            HermesMethod.SessionMutate,
            HermesCalls.sessionMutate(
                profile = fence.profile,
                sessionId = fence.sessionId,
                requestId = fence.requestId,
                revision = fence.revision,
                operation = operation,
                payload = payload,
                generation = fence.generation,
            ),
        )
    }

    /**
     * The `session.resume` read a canonical write's fence comes from (iOS
     * `BotTransport.mutateStoredSession`): `omit_messages`, so the host answers the snapshot's
     * `session_id`, `revision` and `execution_generation` without the transcript.
     */
    fun fenceReadParams(profile: String, sessionId: String): JsonObject =
        HermesCalls.sessionResume(profile, sessionId, omitMessages = true, canonical = true)

    /**
     * The fence a `PATCH /api/sessions/{key}` body carries (hermes-agent
     * `_mutate_session_request`): a request id minted for this one attempt, the row's
     * `runtime_revision`, and its `runtime_generation` when the row carries one. A `session_id`
     * is never part of it — the path names the row.
     */
    fun patchFence(revision: HermesSessionRevision, requestId: String = newRequestId()): JsonObject =
        buildJsonObject {
            put("request_id", requestId)
            put("expected_revision", revision.revision)
            revision.generation?.let { put("expected_generation", it) }
        }

    /**
     * A fresh request id for one fenced attempt: the host keeps a receipt per id and an exact
     * retry replays it, so a second attempt must never reuse the first one's id.
     */
    fun newRequestId(): String = UUID.randomUUID().toString()

    /**
     * The refusal a `PATCH /api/sessions/{key}` 409 names, nil for every other status or words.
     * The dashboard words its sidebar refusals as `{"detail": "<reason>"}`:
     * `client_upgrade_required: …` (an unfenced client), `session_busy` (a turn holds the
     * session), `revision_conflict` / `stale_generation` (the row moved past the fence),
     * `mutation_identity_required` (half a fence).
     */
    fun httpRefusal(statusCode: Int, body: String?): HermesSessionRefusal? {
        if (statusCode != 409) return null
        return refusal(reason = httpDetail(body) ?: return null)
    }

    /** The copy a refused session write shows (iOS `HermesSessionFenceRefusal`). */
    fun refusalMessage(refusal: HermesSessionRefusal): String = when (refusal) {
        is HermesSessionRefusal.Rejected -> refusal.message
        HermesSessionRefusal.Changed -> "This chat changed while you were editing it. Reload and try again."
        HermesSessionRefusal.Busy -> "This chat is still responding. Try again when it finishes."
        HermesSessionRefusal.UpdateRequired -> "Update the host or the app to make this change."
        HermesSessionRefusal.HeldElsewhere -> "Another device is running this chat. Try again there."
        HermesSessionRefusal.Refused -> "The host refused that change."
    }

    /** The refusal body is JSON the host owns: unknown fields and odd shapes must not fail it. */
    private val refusalJson = Json { ignoreUnknownKeys = true; isLenient = true }

    /** The host's own reason from a refusal body (`detail`, else `reason`), nil for anything else. */
    private fun httpDetail(body: String?): String? {
        val text = body?.trim().orEmpty()
        if (!text.startsWith("{")) return null
        val payload = runCatching { refusalJson.parseToJsonElement(text).jsonObject }.getOrNull() ?: return null
        fun field(name: String): String? =
            (payload[name] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        return field("detail") ?: field("reason")
    }

    /**
     * The refusal `code`, `reason` and `detail` name, nil for a failure that is not one of the
     * host's session refusals (a missing method, a broken frame). `reason` is the canonical
     * host's `error.data.reason`; `detail` a dashboard 400's body.
     */
    fun refusal(code: Int? = null, reason: String? = null, detail: String? = null): HermesSessionRefusal? {
        when (reason) {
            "revision_conflict", "stale_generation", "admission_conflict" -> return HermesSessionRefusal.Changed
            "session_busy" -> return HermesSessionRefusal.Busy
            "mutation_identity_required" -> return HermesSessionRefusal.UpdateRequired
            // hermes-agent 1.0.6's refusal of `config.set {key: "model"}`: a model pick is the
            // fenced `session.mutate` operation (#563). The code must never reach the screen.
            "use_session_mutation_model" -> return HermesSessionRefusal.UpdateRequired
            "not_found", "permission_denied" -> return HermesSessionRefusal.Refused
        }
        if (reason?.startsWith("client_upgrade_required") == true) return HermesSessionRefusal.UpdateRequired
        return when (code) {
            4023 -> HermesSessionRefusal.HeldElsewhere
            4022 -> HermesSessionRefusal.Rejected(detail?.trim()?.takeIf { it.isNotBlank() }
                ?: "The host refused the session title.")
            400 -> detail?.trim()?.takeIf { it.isNotBlank() }?.let(HermesSessionRefusal::Rejected)
            else -> null
        }
    }
}
