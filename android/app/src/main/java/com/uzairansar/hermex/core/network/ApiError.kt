package com.uzairansar.hermex.core.network

import com.uzairansar.hermex.transport.HermesSessionRefusal
import com.uzairansar.hermex.transport.HermesSessionWrites
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

sealed class ApiError(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class Network(cause: Throwable) : ApiError(cause.message ?: "Network request failed.", cause)
    class Http(val statusCode: Int, val body: String?) : ApiError(httpErrorMessage(statusCode, body)) {
        /**
         * The host's own words from its JSON error payload (`error`, then `message`, then
         * `detail`), trimmed; null when the body is absent, not JSON, or names nothing.
         * Mirrors iOS `APIError.serverMessage` (`Networking/APIError.swift:85-88`).
         */
        val serverMessage: String? = serverErrorMessage(body)
    }
    /**
     * A session write the host refused with one of its session refusals (#558): a 409 whose
     * words name `client_upgrade_required`, `session_busy`, `revision_conflict` or another
     * reason [HermesSessionWrites.refusal] reads. Its message is the copy the refusal shows, in
     * the same words a socket refusal gets (`HermesSessionWrites.refusalMessage`).
     */
    class SessionWriteRefused(
        val statusCode: Int,
        val refusal: HermesSessionRefusal,
        val body: String?,
    ) : ApiError(HermesSessionWrites.refusalMessage(refusal))
    data object Unauthorized : ApiError("Unauthorized.")
    class Decoding(cause: Throwable) : ApiError(cause.message ?: "Failed to decode response.", cause)
    class InvalidResponse(message: String) : ApiError(message)
    class ResponseTooLarge(val limitBytes: Long) : ApiError("Response exceeded the ${limitBytes / (1024 * 1024)} MB safety limit.")
    class InsecureTransport(host: String) : ApiError("Plain HTTP is only allowed for local, private-network, or Tailscale servers, not $host.")
}

private fun httpErrorMessage(statusCode: Int, body: String?): String {
    val serverMessage = displayableServerMessage(body)
    return when (statusCode) {
        400 -> serverMessage?.let { "The server rejected the request: $it" } ?: "The server rejected the request."
        // A 401 that reaches here is not this app's session (that is ApiError.Unauthorized): it is
        // something in front of Hermes refusing the public route, which iOS reports as
        // `BotFailure.blocked` (#170, `HermesConnection.publicStatus`).
        401 -> serverMessage?.let { "Something in front of the server refused the request: $it" }
            ?: "Something in front of the server, such as Cloudflare Access, wants its own sign-in first."
        // A 403 is a per-request refusal (read-only session, missing permission), not a bad
        // password: 401 owns the password copy. Mirrors iOS fix 52326039 (#333).
        403 -> serverMessage?.let { "The server refused the request: $it" }
            ?: "The server refused the request. Check the server permissions and try again."
        // Server-neutral copy (iOS a8cb5b67, #1445): Hermes users don't run hermes-webui,
        // so neither the 404 nor the gateway copy names it.
        404 -> "The server endpoint was not found. Check that the URL points to your configured server."
        408 -> "The server took too long to respond."
        // hermes-webui refuses every local agent action with this 409 after `hermes update`
        // ran under it (iOS 54b1eff3 / #1005); the app cannot restart it, so say what to do.
        409 -> staleAgentRuntimeMessage(body)
            ?: serverMessage?.let { "The server rejected the request: $it" }
            ?: "HTTP 409 request failed."
        429 -> "The server is receiving too many requests. Wait a moment, then try again."
        500 -> "The Hermes server hit an internal error. Check the server logs, then try again."
        502, 503, 504 -> "Could not connect to the server. Check that it is running and your network connection is available."
        else -> serverMessage?.let { "HTTP $statusCode: $it" } ?: "HTTP $statusCode request failed."
    }
}

/**
 * `agent_runtime_stale` payload from `api/agent_runtime.py`. Decoded apart from
 * [HttpErrorPayload] so another error shape cannot hide the message.
 */
@Serializable
private data class AgentRuntimeStalePayload(
    val type: String? = null,
    @SerialName("agent_update_state") val agentUpdateState: String? = null,
)

internal fun staleAgentRuntimeMessage(body: String?): String? {
    val payload = body
        ?.let { runCatching { HermesJson.decodeFromString<AgentRuntimeStalePayload>(it) }.getOrNull() }
        ?: return null
    if (payload.type != "agent_runtime_stale") return null
    return when (payload.agentUpdateState) {
        "active" -> "Hermes is still updating on your server. Wait for it to finish, restart Hermes WebUI, then try again."
        "incomplete" -> "A Hermes update on your server did not finish. Check it, restart Hermes WebUI, then try again."
        else -> "Hermes was updated on your server. Restart Hermes WebUI there, then try again."
    }
}

@Serializable
private data class HttpErrorPayload(
    val error: String? = null,
    val message: String? = null,
    val detail: String? = null,
)

/** The structured server message, untruncated, or null when the body names none. */
private fun serverErrorMessage(body: String?): String? =
    body
        ?.let { runCatching { HermesJson.decodeFromString<HttpErrorPayload>(it) }.getOrNull() }
        ?.let { it.error ?: it.message ?: it.detail }
        ?.trim()
        ?.takeIf { it.isNotEmpty() }

/** The same message collapsed to one line and bounded, as interpolated into UI copy. */
private fun displayableServerMessage(body: String?): String? =
    serverErrorMessage(body)
        ?.replace(Regex("\\s+"), " ")
        ?.let { message ->
            if (message.length > DISPLAYED_SERVER_MESSAGE_CHARACTERS) {
                message.take(DISPLAYED_SERVER_MESSAGE_CHARACTERS) + "…"
            } else {
                message
            }
        }

// Longest server-provided message interpolated into user-facing copy (iOS limit: 200).
private const val DISPLAYED_SERVER_MESSAGE_CHARACTERS = 200
