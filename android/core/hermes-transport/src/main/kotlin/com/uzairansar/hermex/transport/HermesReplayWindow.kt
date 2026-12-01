package com.uzairansar.hermex.transport

/**
 * Replay bookkeeping for one session's event stream.
 *
 * A reconnect asks for `session.events.since(last_seen)`, and a host may repeat the last event
 * around a rebuild, so the client keeps a watermark and drops anything at or below it
 * (iOS `deltasInRebuild` plus `last_seen` in `HermesChatTurnCoordinator`).
 *
 * Events without a `seq` are never dropped: an approval or a settled prompt must not vanish
 * because it arrived out of the numbered stream.
 */
class HermesReplayWindow(initialLastSeen: Int = 0) {
    var lastSeen: Int = initialLastSeen
        private set

    /** True when this event was already seen and must not be applied twice. */
    fun isDuplicate(seq: Int?): Boolean = seq != null && seq <= lastSeen

    /** Records a delivered event and returns the new watermark. */
    fun adopt(seq: Int?): Int {
        if (seq != null && seq > lastSeen) lastSeen = seq
        return lastSeen
    }

    fun reset() {
        lastSeen = 0
    }
}
