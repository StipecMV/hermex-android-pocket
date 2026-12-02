package com.uzairansar.hermex.ui.chat

import kotlinx.coroutines.CompletableDeferred

/**
 * The one stream recovery allowed to run for a stream and run generation
 * (iOS `ChatStreamCoordinator.reconnectTask`, `a6aaf599` / #314).
 *
 * Two callers can ask to recover the same suspended stream at once. The liveness monitor polls
 * `/api/chat/stream/status` after the transport goes quiet, and the transport-error retry wakes up
 * after its backoff; a session load (back-to-chat, foreground) is a third. Each of them used to run
 * its own status check and its own restart, so one wake-up could check the status twice, reload the
 * transcript twice and open a second SSE connection over the first. [recover] gives them one
 * attempt: the first caller owns it, the rest wait for it and then return without doing the work
 * again — iOS `reconnectIfNeeded`'s `await reconnectTask.task.value`.
 *
 * Ownership is also fenced in time, the way iOS fences by `runGeneration`: a new run, a new stream,
 * a finished turn or a session load that no longer shows the stream calls [newGeneration] (or
 * [fenceUnlessStream]) and drops the attempt. Every result is checked with [isCurrent] before it
 * touches the UI, so a status answer that arrives after a replacement stream took over is discarded
 * instead of restarting the wrong run.
 */
internal class ChatStreamRecoveryCoordinator {
    /** One owning caller's ticket. Identity is [id]; [generation] is the run it belongs to. */
    internal data class Claim(
        val id: Long,
        val streamId: String,
        val generation: Long,
    )

    private class Attempt(val claim: Claim) {
        /** Completed when the owner stops running, so a joining caller can return. */
        val completed = CompletableDeferred<Unit>()
    }

    private val lock = Any()

    @Volatile
    private var generation = 0L
    private var attempt: Attempt? = null
    private var lastClaimId = 0L

    /** The run generation a caller captures before starting a recovery. */
    fun generation(): Long = generation

    /**
     * Starts a new run: bumps the generation and fences whatever recovery is still running.
     * A joining caller waiting on the fenced attempt is released immediately.
     */
    fun newGeneration(): Long = synchronized(lock) {
        generation += 1
        val stale = attempt
        attempt = null
        stale?.completed?.complete(Unit)
        generation
    }

    /**
     * A session load finished: keep a recovery that belongs to the stream the load now shows, and
     * fence one that belongs to a stream it replaced or to a run that has ended
     * (iOS `invalidateReconnectTaskIfItDoesNotMatchCurrentStream`, `a6aaf599`).
     */
    fun fenceUnlessStream(activeStreamId: String?) {
        val current = synchronized(lock) { attempt } ?: return
        if (current.claim.streamId == activeStreamId) return
        newGeneration()
    }

    /**
     * Runs [block] as the single recovery attempt for [streamId], or waits for the attempt already
     * in flight. A joining caller does not run [block]: the owner's status check and stream restart
     * cover it, exactly like iOS's shared reconnect task.
     */
    suspend fun recover(
        streamId: String,
        runGeneration: Long = generation(),
        block: suspend (Claim) -> Unit,
    ) {
        var replaced: Attempt? = null
        val entry: Pair<Attempt, CompletableDeferred<Unit>?> = synchronized(lock) {
            val existing = attempt
            if (existing != null && existing.claim.streamId == streamId) {
                existing to existing.completed
            } else {
                // iOS keeps exactly one reconnect task: a recovery for another stream takes the
                // slot, and the attempt it replaces is fenced and its joiners released.
                replaced = existing
                val created = Attempt(Claim(++lastClaimId, streamId, runGeneration))
                attempt = created
                created to null
            }
        }
        // Outside the lock: completing resumes waiters, which may re-enter this class.
        replaced?.completed?.complete(Unit)
        val owner = entry.first
        val joined = entry.second
        if (joined != null) {
            joined.await()
            return
        }

        try {
            block(owner.claim)
        } finally {
            // A newer attempt may already own the slot (a start during the block bumps the
            // generation); only this attempt may clear itself.
            synchronized(lock) {
                if (attempt === owner) attempt = null
            }
            owner.completed.complete(Unit)
        }
    }

    /** True while [claim] still owns recovery: same attempt, same generation, not superseded. */
    fun isCurrent(claim: Claim): Boolean = synchronized(lock) {
        val current = attempt
        current != null && current.claim.id == claim.id && claim.generation == generation
    }

    /** True while any recovery attempt holds [streamId] — a session load must not duplicate it. */
    fun isRecovering(streamId: String): Boolean = synchronized(lock) {
        attempt?.claim?.streamId == streamId
    }
}
