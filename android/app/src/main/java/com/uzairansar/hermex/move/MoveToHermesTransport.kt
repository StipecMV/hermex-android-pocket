package com.uzairansar.hermex.move

/**
 * The reads and writes a Move to Hermes needs, kept behind interfaces so the scan and the
 * reconcile are pure and JVM-testable: production implements them over the Hermes host's REST
 * surface (`GET /api/sessions`), tests over a fake.
 *
 * iOS splits the same surface between `APIClient.moveScanSessions` (the webui list) and
 * `BotTransport` (the Hermes host). Android addresses the host over REST today, and the
 * `session.workspace.move` write lands with issue #144, so the write half stays an interface
 * with no production implementation yet.
 */

/** One webui chat the scan listed (#1213), with what later steps need from the row. */
data class MoveToHermesSourceChat(
    val id: String,
    /** The webui Profile holding it; a legacy row without one is the root Profile, `default`. */
    val profile: String,
    val title: String? = null,
    /** The webui's count, which may be stale; only the export shows a chat's real size. */
    val messageCount: Int? = null,
    val archived: Boolean = false,
    val pinned: Boolean = false,
    val workspace: String? = null,
)

/** One row of `GET /api/sessions?all_profiles=1&include_archived=1`. */
data class MoveWebuiChatRow(
    val id: String,
    val profile: String? = null,
    val title: String? = null,
    val messageCount: Int? = null,
    val archived: Boolean? = null,
    val pinned: Boolean? = null,
    val workspace: String? = null,
    val isStreaming: Boolean? = null,
    val activeStreamId: String? = null,
) {
    /** The webui is streaming a reply into it now, so a Move waits for it (#1218). */
    val isRunning: Boolean
        get() = isStreaming == true || !activeStreamId.isNullOrEmpty()
}

/**
 * The webui's whole chat list. When [allProfiles] isn't true the server listed only
 * [activeProfile] (its isolated-Profile mode), so the other Profiles went unscanned — which is
 * not the same as empty.
 */
data class MoveWebuiListing(
    val rows: List<MoveWebuiChatRow>,
    val allProfiles: Boolean? = null,
    val activeProfile: String? = null,
)

/**
 * The page `GET /api/sessions` returns for a scan: each listed row's ids and the host's `total`.
 * A compressed chain lists its tip with `_lineage_root_id`, and both ids exist in the Profile.
 */
data class MoveHermesScanPage(
    val ids: List<String>,
    val total: Int?,
)

/** Whether one Hermes Profile holds exactly one chat id. */
sealed interface MoveRowLookup {
    data class Found(val id: String) : MoveRowLookup

    /** The host answered 404, or answered another id from a prefix match. */
    data object Absent : MoveRowLookup

    /** The read failed, timed out or was cancelled: never "absent". */
    data object Unreadable : MoveRowLookup
}

/** The fields a reconcile reads from one Hermes session row (`GET /api/sessions/{id}`). */
data class MoveSessionSnapshot(
    val title: String? = null,
    val pinned: Boolean = false,
    val hidden: Boolean = false,
    val folder: String? = null,
    val parent: String? = null,
)

/** What reading one chat's snapshot gave. */
sealed interface MoveSnapshotRead {
    data class Row(val snapshot: MoveSessionSnapshot) : MoveSnapshotRead

    /** Hermes no longer has the session. */
    data object Absent : MoveSnapshotRead

    /** Its row couldn't be read. Nothing was planned or sent, so it can be planned again. */
    data object Unreadable : MoveSnapshotRead
}

/** The reads a Move makes: the webui list, destination paging and one row. */
interface MoveToHermesReadTransport {
    /** Fails when the webui list can't be read: the only fatal read in a scan. */
    suspend fun webuiListing(): MoveWebuiListing

    /** One page of `profile`'s sessions at `offset`; fails when the page can't be read. */
    suspend fun scanPage(profile: String, offset: Int, limit: Int = MOVE_SESSION_PAGE_SIZE): MoveHermesScanPage

    /** The exact row `id` in `profile`, or [MoveRowLookup.Absent] when the Profile lacks it. */
    suspend fun sessionRow(profile: String, id: String): MoveRowLookup

    /** The snapshot of `id` in `profile`, or [MoveSnapshotRead.Absent] when the Profile lacks it. */
    suspend fun snapshot(profile: String, id: String): MoveSnapshotRead
}

/**
 * The writes a reconcile sends, one field at a time. A failure is a [MoveWriteFailure]; anything
 * else is read as a lost reply and settled by a re-read.
 */
interface MoveToHermesWrites {
    suspend fun setTitle(profile: String, id: String, title: String)

    suspend fun setPinned(profile: String, id: String, pinned: Boolean)

    /** `session.workspace.move` (#144): the `cwd` a chat opens in. */
    suspend fun moveToFolder(profile: String, id: String, folder: String)
}

/**
 * A write the host refused. [Refused] is a 4xx the host answered with a reason, or an RPC error
 * that named one; [Superseded] is the write fence (409), and [Unavailable] a timeout, rate limit or
 * lost reply, which is settled by a re-read rather than reported.
 */
sealed class MoveWriteFailure(message: String) : Exception(message) {
    class Refused(val code: Int, val reason: String) : MoveWriteFailure(reason) {
        companion object {
            /**
             * A refusal the host worded without a number (a JSON-RPC `error` with no `code`, or a
             * call this client refused to build). Nothing was written, so the words are reported
             * rather than settled like an unknown result.
             */
            const val NO_CODE = 0
        }
    }

    class Superseded : MoveWriteFailure("The session moved on before the write.")
    class Unavailable(message: String) : MoveWriteFailure(message)
    class Unsupported(field: String) : MoveWriteFailure("This client cannot write $field yet.")
}

/** iOS `HermesREST.sessionPageSize`: the host's scan page. */
const val MOVE_SESSION_PAGE_SIZE = 100
