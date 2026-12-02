package com.uzairansar.hermex.move

import kotlinx.coroutines.CancellationException

/** What a transfer did with a draft (iOS `ChatDraftTransfer`). */
enum class MoveDraftTransfer {
    MOVED,

    /** The destination already held it, so only the source was removed. */
    ALREADY_MOVED,

    /** The source held no text, so there was nothing to carry over. */
    NOTHING_TO_MOVE,

    /** The destination holds another draft, or one side changed mid-move: both stay. */
    CONFLICT,
}

/** What became of one chat's draft (iOS `MoveToHermesReconcile.DraftOutcome`). */
sealed interface MoveDraftOutcome {
    data class Moved(val transfer: MoveDraftTransfer) : MoveDraftOutcome

    /**
     * Its Hermes key couldn't be verified (`Plan.draftSession`), or the row now has a parent or is
     * hidden, so the draft stays on the webui.
     */
    data object Unverified : MoveDraftOutcome

    /** Hermes no longer has the session, so the draft stays on the webui. */
    data object Missing : MoveDraftOutcome

    /**
     * Not moved this time: the row couldn't be read or the store refused. Both drafts are kept, and
     * moving it again is safe.
     */
    data object Failed : MoveDraftOutcome
}

/**
 * Where a draft lives: a server and a chat on it, plus the Hermes connection and Profile a
 * destination draft is scoped to (iOS `ChatDraftKey`'s `serverID` + `context`).
 *
 * The two extra fields are null for a webui chat's draft, which is keyed by its server and its id
 * alone; a Hermes session's draft is keyed by the connection and Profile as well, because the same
 * session key can exist under two of them.
 */
data class MoveDraftKey(
    val server: String,
    val sessionId: String,
    val connectionId: String? = null,
    val profile: String? = null,
)

/**
 * The draft store a Move reads and transfers through (iOS `ChatDraftStore`'s `draft(for:)` and
 * `transferDraft(from:to:)`).
 *
 * Android has no equivalent yet: a draft is the chat screen's own state, persisted per session with
 * no server, connection or Profile in its key. The seam is here so the decision this object ports
 * is complete and tested; implementing it is the draft-ownership work, not a Move concern.
 */
interface MoveDraftStore {
    suspend fun hasDraft(key: MoveDraftKey): Boolean

    /** Moves `from` to `to`; a conflict or an already-present draft leaves both sides as they are. */
    suspend fun transferDraft(from: MoveDraftKey, to: MoveDraftKey): MoveDraftTransfer
}

/**
 * Move to Hermes's draft step (#1216): carries each planned chat's webui draft to its Hermes
 * session's draft.
 *
 * The port covers the whole decision: a chat with no draft is `nothingToMove` even when its key
 * couldn't be verified; a chat whose key the plan didn't verify is `unverified`; and the row is read
 * again first, because a plan can be old — a row deleted since then (`missing`) or one that now has
 * a parent or is hidden (`unverified`) keeps its draft on the webui. Only a verified, still-visible
 * row is transferred, and a store failure is `failed`: both drafts stay, so a later run is safe.
 */
object MoveToHermesDrafts {
    /** The servers a Move carries drafts between; iOS takes the same three as URLs and a UUID. */
    data class Route(
        /** The webui server's draft identity. */
        val webuiServer: String,
        /** The Hermes server's draft identity. */
        val hermesServer: String,
        /** The Hermes connection the destination draft is keyed by. */
        val connectionId: String,
    )

    /** The key a chat's draft has on the webui. */
    fun source(route: Route, chatId: String): MoveDraftKey = MoveDraftKey(route.webuiServer, chatId)

    /** The key the same draft has as a Hermes session's draft. */
    fun destination(route: Route, profile: String, session: String): MoveDraftKey =
        MoveDraftKey(route.hermesServer, session, route.connectionId, profile)

    /**
     * Moves each of `plans`' drafts, keyed by chat id. [canTransfer] is asked just before each
     * transfer; false keeps the draft (`failed`), as when the Hermes server is being removed while
     * its row was read.
     */
    suspend fun move(
        plans: List<MoveToHermesReconcile.Plan>,
        route: Route,
        store: MoveDraftStore,
        transport: MoveToHermesReadTransport,
        canTransfer: () -> Boolean = { true },
    ): Map<String, MoveDraftOutcome> {
        val outcomes = LinkedHashMap<String, MoveDraftOutcome>()
        for (plan in plans) {
            val id = plan.target.chat.id
            outcomes[id] = moveOne(plan, route, store, transport, canTransfer)
        }
        return outcomes
    }

    private suspend fun moveOne(
        plan: MoveToHermesReconcile.Plan,
        route: Route,
        store: MoveDraftStore,
        transport: MoveToHermesReadTransport,
        canTransfer: () -> Boolean,
    ): MoveDraftOutcome {
        val id = plan.target.chat.id
        val source = source(route, id)
        if (!store.hasDraft(source)) return MoveDraftOutcome.Moved(MoveDraftTransfer.NOTHING_TO_MOVE)
        // The plan verified no key for this chat, so there is nowhere to put the draft yet.
        val session = plan.draftSession ?: return MoveDraftOutcome.Unverified
        when (val read = transport.snapshot(plan.target.profile, session)) {
            is MoveSnapshotRead.Row -> {
                val row = read.snapshot
                if (row.hidden || row.parent != null) return MoveDraftOutcome.Unverified
            }
            MoveSnapshotRead.Absent -> return MoveDraftOutcome.Missing
            MoveSnapshotRead.Unreadable -> return MoveDraftOutcome.Failed
        }
        val destination = destination(route, plan.target.profile, session)
        if (!canTransfer()) return MoveDraftOutcome.Failed
        return try {
            MoveDraftOutcome.Moved(store.transferDraft(source, destination))
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            MoveDraftOutcome.Failed
        }
    }
}
