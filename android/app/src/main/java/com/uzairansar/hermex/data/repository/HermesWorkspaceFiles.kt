package com.uzairansar.hermex.data.repository

import com.uzairansar.hermex.core.model.DirectoryListResponse
import com.uzairansar.hermex.core.model.FileResponse
import com.uzairansar.hermex.core.model.WorkspaceEntry
import com.uzairansar.hermex.core.model.WorkspaceRoot
import com.uzairansar.hermex.core.network.ApiError
import com.uzairansar.hermex.core.network.HermesApiClient
import com.uzairansar.hermex.core.network.HermesWorkspacePathPolicy
import java.util.concurrent.ConcurrentHashMap
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

/**
 * The Files screen's source on a Hermes host (#651, iOS `HermesWorkspaceFileClient`,
 * `HermesWorkspaceFileClient.swift`): `GET /api/fs/list` for a folder, `GET /api/fs/read-text`
 * for a text preview and `GET /api/fs/download` for a file's bytes — all rooted at the chat's
 * own `cwd` (the session row's folder) with the relative paths the screen shows. The webui
 * routes the screen used (`/api/list`, `/api/file`, `/api/file/raw`, `/api/workspaces`) do not
 * exist on a Hermes host: they answer `404 No such API endpoint`.
 */
class HermesWorkspaceFiles(private val client: HermesApiClient) : WorkspaceFiles {

    private data class HostContext(val cwd: String, val profile: String)

    private val contexts = ConcurrentHashMap<String, HostContext>()

    /** A Hermes host has no saved workspace registry for Files: the root is the chat's own cwd. */
    override suspend fun workspaces(): List<WorkspaceRoot> = emptyList()

    override suspend fun list(sessionId: String, path: String?): DirectoryListResponse {
        val context = context(sessionId)
        val hostPath = hermesWorkspaceHostPath(path, context.cwd)
        val reply = client.hermesFsList(hostPath)
        val entries = (reply["entries"] as? JsonArray)?.mapNotNull { element ->
            val item = element as? JsonObject ?: return@mapNotNull null
            val name = item.text("name")?.takeIf { it != "." && it != ".." && !it.contains('/') }
                ?: return@mapNotNull null
            val isDirectory = item.flag("isDirectory")
            WorkspaceEntry(
                name = name,
                path = if (path == null) name else "$path/$name",
                type = if (isDirectory) "dir" else "file",
                isDirectory = isDirectory,
            )
        }.orEmpty()
        return DirectoryListResponse(path = path, entries = entries, error = null)
    }

    override suspend fun file(sessionId: String, path: String): FileResponse {
        val context = context(sessionId)
        val hostPath = hermesWorkspaceHostPath(path, context.cwd)
        val reply = client.hermesFsReadText(hostPath)
        val binary = reply.flag("binary")
        return FileResponse(
            path = path,
            content = if (binary) null else reply.text("text"),
            language = reply.text("language"),
            size = (reply["byteSize"] as? JsonPrimitive)?.longOrNull,
            truncated = reply.flag("truncated"),
        )
    }

    override suspend fun rawFile(sessionId: String, path: String): ByteArray {
        val context = context(sessionId)
        return client.hermesFsDownload(hermesWorkspaceHostPath(path, context.cwd), context.profile)
    }

    /** The chat's folder and Profile off its host row; cached per session for the screen's reads. */
    private suspend fun context(sessionId: String): HostContext {
        contexts[sessionId]?.let { return it }
        val row = client.sessionRow(profile = "", key = sessionId)
            ?: throw ApiError.InvalidResponse("This chat is not on the host.")
        val cwd = row.cwd?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw ApiError.InvalidResponse("The host did not provide a workspace.")
        val profile = row.profile?.trim()?.takeIf { it.isNotEmpty() }
            ?: client.hermesActiveProfileName()
            ?: throw ApiError.InvalidResponse("A Profile is needed to read this workspace.")
        val context = HostContext(cwd, profile)
        if (contexts.size >= MAX_CONTEXTS) contexts.clear()
        contexts[sessionId] = context
        return context
    }

    private fun JsonObject.text(name: String): String? =
        (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.takeIf { it.isNotEmpty() }

    private fun JsonObject.flag(name: String): Boolean =
        (this[name] as? JsonPrimitive)?.booleanOrNull == true

    private companion object {
        const val MAX_CONTEXTS = 64
    }
}

/**
 * The host path of one Files-screen path (iOS `HermesWorkspaceContext.hostPath`,
 * `HermesWorkspaceFileClient.swift:82-92`): [path] is the screen's relative path (null at the
 * root), [cwd] the chat's folder. A path the host would strip (`hostWouldTrim`) — a trailing
 * whitespace selection could list a sibling's contents — an absolute path, `~`, a NUL byte or a
 * `..` component is refused before any request is made.
 */
internal fun hermesWorkspaceHostPath(path: String?, cwd: String): String {
    val root = if (cwd.length > 1 && cwd.endsWith("/")) cwd.dropLast(1) else cwd
    if (path.isNullOrEmpty() || path == ".") {
        if (HermesWorkspacePathPolicy.hostWouldTrim(root)) {
            throw ApiError.InvalidResponse("This file is unavailable.")
        }
        return root
    }
    if (HermesWorkspacePathPolicy.hostWouldTrim(path)) {
        throw ApiError.InvalidResponse("This file is unavailable.")
    }
    val parts = path.split('/')
    if (
        path.startsWith("/") ||
        path.startsWith("~") ||
        path.contains('\u0000') ||
        parts.contains("..") ||
        parts.none { it.isNotEmpty() && it != "." }
    ) {
        throw ApiError.InvalidResponse("This reference does not name a file.")
    }
    return (if (root == "/") "" else root) + "/" + path
}
