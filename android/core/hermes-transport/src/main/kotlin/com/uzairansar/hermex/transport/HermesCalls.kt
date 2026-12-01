package com.uzairansar.hermex.transport

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The execution fence a send may carry: it names the profile and, during a run, the
 * generation the message belongs to (iOS `HermesCall.Fence`).
 */
data class HermesFence(
    val profile: String,
    val generation: Int? = null,
) {
    fun params(): JsonObject = buildJsonObject {
        put("profile", profile)
        if (generation != null) put("execution_generation", generation)
    }
}

/** An attachment the host resolves by path; the host refuses any key but `path` and `mime`. */
data class HermesAttachment(
    val path: String,
    val mime: String,
)

/**
 * Typed params for the chat-critical host calls, shaped exactly like
 * `HermesCall.params(hostVersion:)` and `HermesCall.canonicalParams(_:)` in Hermex iOS 2.2.0.
 *
 * `canonical` selects the session-authority dialect a `gateway.ready` with
 * `session_authority` announces:
 *  - `session.resume` drops `close_on_disconnect` (a canonical session outlives the socket);
 *  - `session.events.since` carries `profile` and the session's `replay_epoch`;
 *  - `prompt.submit` carries a `submission_id` and the fence's profile;
 *  - `approval.respond` answers with `prompt_id` instead of `request_id`.
 */
object HermesCalls {
    /** The host records this as the client kind; iOS sends `gui` too. */
    const val SOURCE = "gui"

    fun sessionResume(
        profile: String,
        sessionId: String,
        omitMessages: Boolean = false,
        canonical: Boolean = false,
    ): JsonObject = buildJsonObject {
        put("profile", profile)
        put("session_id", sessionId)
        if (!canonical) put("close_on_disconnect", false)
        put("source", SOURCE)
        if (omitMessages) put("omit_messages", true)
    }

    fun sessionEventsSince(
        sessionId: String,
        lastSeen: Int,
        profile: String? = null,
        replayEpoch: String? = null,
    ): JsonObject = buildJsonObject {
        put("session_id", sessionId)
        put("last_seen", lastSeen)
        if (profile != null) put("profile", profile)
        if (replayEpoch != null) put("replay_epoch", replayEpoch)
    }

    fun sessionDetach(profile: String, sessionId: String, subscriptionId: String): JsonObject = buildJsonObject {
        put("profile", profile)
        put("session_id", sessionId)
        put("subscription_id", subscriptionId)
    }

    fun promptSubmit(
        sessionId: String,
        text: String,
        submissionId: String? = null,
        fenceProfile: String? = null,
        titlePreview: String? = null,
        attachments: List<HermesAttachment> = emptyList(),
    ): JsonObject = buildJsonObject {
        put("session_id", sessionId)
        put("text", text)
        put("queued", true)
        if (submissionId != null) put("submission_id", submissionId)
        if (fenceProfile != null) put("profile", fenceProfile)
        if (titlePreview != null) put("title_preview", titlePreview)
        if (attachments.isNotEmpty()) {
            put(
                "attachments",
                kotlinx.serialization.json.JsonArray(
                    attachments.map { attachment ->
                        buildJsonObject {
                            put("path", attachment.path)
                            put("mime", attachment.mime)
                        }
                    },
                ),
            )
        }
    }

    fun sessionSteer(sessionId: String, text: String, fence: HermesFence? = null): JsonObject =
        fenceWith(buildJsonObject {
            put("session_id", sessionId)
            put("text", text)
        }, fence)

    fun sessionRedirect(sessionId: String, text: String, fence: HermesFence? = null): JsonObject =
        fenceWith(buildJsonObject {
            put("session_id", sessionId)
            put("text", text)
        }, fence)

    fun sessionInterrupt(sessionId: String, fence: HermesFence? = null): JsonObject =
        fenceWith(buildJsonObject { put("session_id", sessionId) }, fence)

    /**
     * Answers an approval. The canonical host keys the answer by prompt, so `prompt_id` replaces
     * `request_id` there; the legacy dashboard keeps the request id it queued.
     */
    fun approvalRespond(
        sessionId: String,
        requestId: String,
        choice: String,
        promptId: String? = null,
        fence: HermesFence? = null,
    ): JsonObject {
        val canonical = promptId != null
        val params = buildJsonObject {
            put("session_id", sessionId)
            if (!canonical) put("request_id", requestId)
            if (canonical) put("prompt_id", promptId)
            put("choice", choice)
        }
        return fenceWith(params, fence)
    }

    private fun fenceWith(params: JsonObject, fence: HermesFence?): JsonObject {
        if (fence == null) return params
        return JsonObject(params + fence.params())
    }
}
