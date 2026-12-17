package com.uzairansar.hermex.ui.chat

/**
 * Rate limit for the streaming pulse (iOS `ChatHaptics.StreamingPulseThrottle`): at most one tick
 * per [intervalMillis], so a fast token stream feels like a faint ticker instead of a buzz.
 */
class StreamingPulseThrottle(
    val intervalMillis: Long = DEFAULT_INTERVAL_MILLIS,
) {
    private var lastPulseAtMillis: Long? = null

    /** Records a token arrival. Returns `true` when enough time has passed for a pulse. */
    fun shouldPulse(nowMillis: Long): Boolean {
        val last = lastPulseAtMillis
        if (last != null && nowMillis - last < intervalMillis) return false
        lastPulseAtMillis = nowMillis
        return true
    }

    fun reset() {
        lastPulseAtMillis = null
    }

    companion object {
        const val DEFAULT_INTERVAL_MILLIS: Long = 320L
    }
}

/** Whether a view-model pulse bump should play, honoring both Settings toggles. */
object StreamingPulsePolicy {
    fun shouldPulse(
        previousTrigger: Int,
        currentTrigger: Int,
        hapticsEnabled: Boolean,
        streamingPulseEnabled: Boolean,
    ): Boolean = currentTrigger > previousTrigger && hapticsEnabled && streamingPulseEnabled
}
