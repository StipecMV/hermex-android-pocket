package com.uzairansar.hermex.data.repository

import com.uzairansar.hermex.core.model.DirectoryListResponse
import com.uzairansar.hermex.core.model.FileResponse
import com.uzairansar.hermex.core.model.WorkspaceRoot
import com.uzairansar.hermex.core.model.WorkspaceMutationResponse
import com.uzairansar.hermex.core.network.HermesApiClient

/**
 * The Files screen's read surface (#651): a webui host's workspace REST API ([WorkspaceRepository])
 * or a Hermes host's `/api/fs/…` file routes ([HermesWorkspaceFiles]). Everything the Files
 * screen asks for — the root list, one folder's entries, one file's text preview and its bytes.
 */
interface WorkspaceFiles {
    suspend fun workspaces(): List<WorkspaceRoot>
    suspend fun list(sessionId: String, path: String?): DirectoryListResponse
    suspend fun file(sessionId: String, path: String): FileResponse
    suspend fun rawFile(sessionId: String, path: String): ByteArray
}

class WorkspaceRepository(private val client: HermesApiClient) : WorkspaceFiles {
    override suspend fun workspaces(): List<WorkspaceRoot> {
        val response = client.workspaces()
        return response.workspaces ?: response.roots.orEmpty()
    }

    suspend fun suggestions(prefix: String): List<String> = client.workspaceSuggestions(prefix).suggestions.orEmpty()
    suspend fun add(path: String, name: String?, create: Boolean?): WorkspaceMutationResponse =
        client.addWorkspace(path, name, create)
    suspend fun remove(path: String): WorkspaceMutationResponse = client.removeWorkspace(path)
    suspend fun rename(path: String, name: String): WorkspaceMutationResponse = client.renameWorkspace(path, name)
    suspend fun reorder(paths: List<String>): WorkspaceMutationResponse = client.reorderWorkspaces(paths)
    override suspend fun list(sessionId: String, path: String?): DirectoryListResponse = client.directoryList(sessionId, path)
    override suspend fun file(sessionId: String, path: String): FileResponse = client.file(sessionId, path)
    override suspend fun rawFile(sessionId: String, path: String): ByteArray = client.rawFile(sessionId, path)
}
