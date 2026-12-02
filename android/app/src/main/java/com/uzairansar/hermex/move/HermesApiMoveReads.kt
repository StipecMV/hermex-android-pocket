package com.uzairansar.hermex.move

import com.uzairansar.hermex.core.model.SessionRowResponse
import com.uzairansar.hermex.core.network.ApiError
import com.uzairansar.hermex.core.network.HermesApiClient
import kotlinx.coroutines.CancellationException

/**
 * [MoveToHermesReadTransport] over the Hermes host's REST surface: `GET /api/sessions` for the
 * webui listing and for a destination Profile's pages, `GET /api/sessions/{id}?profile=` for one
 * row. That is the same three reads iOS makes through `APIClient.moveScanSessions` and
 * `BotTransport.sessionScanPage` / `sessionRow`; Android has no host socket client yet, so they
 * ride [HermesApiClient] pointed at the host.
 *
 * The write half is not implemented here: `session.workspace.move` and the host's `PATCH
 * /api/sessions/{id}` land with issue #144, which owns the transport module. [MoveToHermesWrites]
 * is the seam it plugs into, so the scan and the reconcile are already testable without it.
 */
class HermesApiMoveReads(private val client: HermesApiClient) : MoveToHermesReadTransport {

    override suspend fun webuiListing(): MoveWebuiListing {
        val response = client.moveScanListing()
        val rows = response.sessions
            ?: throw ApiError.InvalidResponse("The server's chat list carried no sessions.")
        return MoveWebuiListing(
            rows = rows.mapNotNull { row ->
                val id = row.sessionId?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                MoveWebuiChatRow(
                    id = id,
                    profile = row.profile,
                    title = row.title,
                    messageCount = row.messageCount,
                    archived = row.archived,
                    pinned = row.pinned,
                    workspace = row.workspace,
                    isStreaming = row.isStreaming,
                    activeStreamId = row.activeStreamId,
                )
            },
            allProfiles = response.allProfiles,
            activeProfile = response.activeProfile,
        )
    }

    override suspend fun scanPage(profile: String, offset: Int, limit: Int): MoveHermesScanPage {
        val response = client.scanSessionsPage(profile, offset, limit)
        val rows = response.sessions
            ?: throw ApiError.InvalidResponse("The scan page for $profile carried no sessions.")
        val ids = ArrayList<String>(rows.size * 2)
        rows.forEach { row ->
            row.sessionId?.takeIf { it.isNotEmpty() }?.let(ids::add)
            row.lineageRootId?.takeIf { it.isNotEmpty() }?.let(ids::add)
        }
        return MoveHermesScanPage(ids, response.total)
    }

    override suspend fun sessionRow(profile: String, id: String): MoveRowLookup {
        val row = readRow(profile, id) ?: return MoveRowLookup.Unreadable
        // The host resolves an id it lacks to a unique prefix match: another row's id is none.
        return if (row.id == id) MoveRowLookup.Found(id) else MoveRowLookup.Absent
    }

    override suspend fun snapshot(profile: String, id: String): MoveSnapshotRead {
        val row = readRow(profile, id) ?: return MoveSnapshotRead.Unreadable
        if (row.id != id) return MoveSnapshotRead.Absent
        return MoveSnapshotRead.Row(
            MoveSessionSnapshot(
                title = row.title.nonBlank(),
                pinned = row.pinned == true,
                hidden = row.hidden == true,
                folder = row.cwd.nonBlank(),
                parent = row.parentSessionId.nonBlank(),
            ),
        )
    }

    /** The row, or null when it can't be read; a 404 reads as a row with no id at all. */
    private suspend fun readRow(profile: String, id: String): SessionRowResponse? = try {
        client.sessionRow(profile, id) ?: SessionRowResponse()
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (_: Exception) {
        null
    }

    private fun String?.nonBlank(): String? = this?.trim()?.takeIf { it.isNotEmpty() }
}
