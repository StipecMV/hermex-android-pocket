package com.uzairansar.hermex.data.transport

import com.uzairansar.hermex.transport.HermesCalls
import com.uzairansar.hermex.transport.HermesHostRequest
import com.uzairansar.hermex.transport.HermesMethod
import com.uzairansar.hermex.ui.bots.BotProfileReply
import com.uzairansar.hermex.ui.chat.ComposerFilePathMatch
import com.uzairansar.hermex.ui.workspace.WorkspaceFileSearch
import com.uzairansar.hermex.ui.workspace.WorkspaceFileSearchPolicy
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject

/** Where one chat's workspace sits on the host: the folder `complete.path` searches in. */
data class WorkspaceSearchContext(
    /** The host path of the folder. Never shown, logged or persisted. */
    val cwd: String,
    val profile: String,
    /**
     * The chat's stored session key (#651): the gateway's `complete.path` resolves its folder
     * from the session (`authority.sessions[session_id]`) and answers an empty list without a
     * session id — the cwd-only form this search used to send (`completeWorkspacePath`) finds
     * nothing on a Hermes host.
     */
    val sessionId: String = "",
)

/** The host could not answer the workspace search; Files shows "Workspace search unavailable". */
class WorkspaceFileSearchUnavailable : Exception("Workspace search unavailable.")

/**
 * Files' workspace-wide search over the host's `/api/ws` gateway (#352, iOS
 * `HermesChatTurnCoordinator.searchWorkspaceFiles(_:in:)`,
 * `HermesChatTurnCoordinator.swift:847-859`): one `complete.path` with the `@` panel's whole-folder
 * word, addressed by the chat's folder `cwd` and `profile` instead of its runtime, so it works
 * while the chat is detached under Files.
 *
 * A fresh [HostProfileSession] per search dials the socket, waits for `gateway.ready`, sends the
 * request and closes the socket as soon as the answer lands — the chat's own socket is never
 * touched. A missing folder, a refusal, a socket that never becomes ready or an answer after
 * [timeoutMillis] throws [WorkspaceFileSearchUnavailable], which Files draws as unavailable
 * rather than "No Matches".
 */
class HostWorkspaceFileSearch(
    private val loadContext: suspend () -> WorkspaceSearchContext?,
    private val openTransport: () -> ChatHostTransport,
    private val timeoutMillis: Long = READ_TIMEOUT_MILLIS,
) : WorkspaceFileSearch {

    override suspend fun search(query: String): List<ComposerFilePathMatch> {
        val context = loadContext() ?: throw WorkspaceFileSearchUnavailable()
        val word = WorkspaceFileSearchPolicy.panelWord(query)
        val request = HermesHostRequest(
            method = HermesMethod.CompletePath,
            params = if (context.sessionId.isNotBlank()) {
                HermesCalls.completePath(word = word, sessionId = context.sessionId, profile = context.profile)
            } else {
                HermesCalls.completeWorkspacePath(word = word, cwd = context.cwd, profile = context.profile)
            },
        )
        val reply = withTimeoutOrNull(timeoutMillis) {
            val session = HostProfileSession(openTransport())
            try {
                session.call(request)
            } finally {
                session.close()
            }
        } ?: throw WorkspaceFileSearchUnavailable()
        return when (reply) {
            is BotProfileReply.Answered -> {
                val result = reply.result as? JsonObject ?: return emptyList()
                WorkspaceFileSearchPolicy.matchesFromReply(result)
            }
            is BotProfileReply.Refused -> throw WorkspaceFileSearchUnavailable()
        }
    }

    private companion object {
        /** iOS's `completeWorkspacePath` times out locally; a host silent this long is unavailable. */
        const val READ_TIMEOUT_MILLIS = 10_000L
    }
}
