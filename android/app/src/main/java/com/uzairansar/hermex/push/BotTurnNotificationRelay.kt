package com.uzairansar.hermex.push

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

/** Where [BotTurnNotificationRelay] draws. An interface so the policy can be asserted with a fake. */
interface BotTurnNotificationSink {
    fun post(snapshot: BotTurnNotificationSnapshot)

    fun clear(key: BotTurnNotificationKey)
}

/**
 * Keeps one ongoing notification per running bot turn in step with the turn's state (#47).
 *
 * The relay owns the write schedule, not the notification: it drops writes that would draw the
 * same thing, coalesces a burst into a single write per
 * [BotTurnNotificationPolicy.MINIMUM_UPDATE_INTERVAL_MILLIS], posts an ask the moment it
 * arrives, and removes the notification when the turn ends.
 *
 * It deliberately holds no wake lock, no foreground service, and no timer of its own while a
 * turn is idle: the only coroutine it ever starts is the short coalescing delay, and a turn
 * that has not changed costs no work at all. A locked phone therefore keeps showing the last
 * posted state and nothing keeps the CPU awake on its behalf.
 *
 * @param clock the wall clock the throttle is measured against; injectable for tests.
 */
class BotTurnNotificationRelay(
    private val sink: BotTurnNotificationSink,
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
    private val minimumIntervalMillis: Long = BotTurnNotificationPolicy.MINIMUM_UPDATE_INTERVAL_MILLIS,
) {
    private var shown: BotTurnNotificationSnapshot? = null
    private var lastPostAtMillis: Long? = null
    private var pending: Job? = null
    private var pendingSnapshot: BotTurnNotificationSnapshot? = null

    /** The snapshot the notification currently shows; null when no turn is up. */
    val shownSnapshot: BotTurnNotificationSnapshot?
        get() = shown

    /** Offer the latest state of a turn. Safe to call for every delta the turn emits. */
    fun offer(snapshot: BotTurnNotificationSnapshot) {
        // One live bot turn at a time, as on iOS: a new turn retires the notification of
        // whichever turn this relay was showing before, so a locked screen never accumulates
        // stale "Responding" cards.
        val previous = shown
        if (previous != null && previous.key != snapshot.key) {
            sink.clear(previous.key)
            shown = null
            lastPostAtMillis = null
        }
        when (
            val decision = BotTurnNotificationPolicy.decision(
                previous = shown,
                next = snapshot,
                nowMillis = clock(),
                lastPostAtMillis = lastPostAtMillis,
                minimumIntervalMillis = minimumIntervalMillis,
            )
        ) {
            BotTurnNotificationDecision.Ignore -> Unit
            BotTurnNotificationDecision.PostNow -> {
                cancelPending()
                post(snapshot)
            }
            is BotTurnNotificationDecision.PostAfter -> schedulePost(snapshot, decision.delayMillis)
            BotTurnNotificationDecision.Finish -> finish(snapshot.key)
        }
    }

    /** The turn is over (or the surface that owned it went away): remove its notification. */
    fun finish(key: BotTurnNotificationKey) {
        cancelPending()
        sink.clear(key)
        if (shown?.key == key) {
            shown = null
            lastPostAtMillis = null
        }
    }

    /** Drop everything without touching the shade; used when the app is torn down. */
    fun stop() {
        cancelPending()
        shown = null
        lastPostAtMillis = null
    }

    /**
     * Follow a turn for as long as the returned job runs: every snapshot is offered to the
     * update policy, and `null` means the surface no longer owns the turn (the notification is
     * dropped). The chat surface owns the mapping — it holds the turn state — and this is the
     * one call it needs:
     *
     * ```
     * val relay = BotTurnNotificationRelay(AndroidBotTurnNotificationSink(context), scopeForTurn)
     * relay.attach(chatState.map { state -> state.runningBotTurn(serverId, sessionId) })
     * ```
     *
     * The caller cancels the job when the chat goes away; nothing here outlives it, so a turn
     * that is not being watched holds nothing open.
     */
    fun attach(turns: Flow<BotTurnNotificationSnapshot?>): Job =
        scope.launch {
            turns.collect { snapshot ->
                if (snapshot == null) stop() else offer(snapshot)
            }
        }

    private fun post(snapshot: BotTurnNotificationSnapshot) {
        sink.post(snapshot)
        shown = snapshot
        lastPostAtMillis = clock()
    }

    private fun schedulePost(snapshot: BotTurnNotificationSnapshot, delayMillis: Long) {
        pendingSnapshot = snapshot
        if (pending?.isActive == true) return
        pending = scope.launch {
            delay(delayMillis)
            pending = null
            val latest = pendingSnapshot
            pendingSnapshot = null
            if (latest != null) post(latest)
        }
    }

    private fun cancelPending() {
        pending?.cancel()
        pending = null
        pendingSnapshot = null
    }
}
