package com.uzairansar.hermex.ui.chat

internal object StreamingWordDrainPolicy {
    fun unitCount(text: String): Int {
        var count = 0
        var hasSeenNonWhitespace = false
        var previousWasWhitespace = false
        text.forEach { character ->
            val isWhitespace = character.isWhitespace()
            if (count == 0) {
                count = 1
            } else if (previousWasWhitespace && !isWhitespace && hasSeenNonWhitespace) {
                count += 1
            }
            if (!isWhitespace) hasSeenNonWhitespace = true
            previousWasWhitespace = isWhitespace
        }
        return count
    }

    fun splitAtUnitBoundary(text: String, unitCount: Int): Pair<String, String> {
        if (unitCount <= 0 || text.isEmpty()) return "" to text

        var unitsSeen = 0
        var hasSeenNonWhitespace = false
        var previousWasWhitespace = false
        text.forEachIndexed { index, character ->
            val isWhitespace = character.isWhitespace()
            if (unitsSeen == 0) {
                unitsSeen = 1
            } else if (previousWasWhitespace && !isWhitespace && hasSeenNonWhitespace) {
                unitsSeen += 1
                if (unitsSeen > unitCount) return text.substring(0, index) to text.substring(index)
            }
            if (!isWhitespace) hasSeenNonWhitespace = true
            previousWasWhitespace = isWhitespace
        }
        return text to ""
    }

    fun drainQuota(backlogUnitCount: Int, cadenceMillis: Long, maximumLagMillis: Long): Int {
        if (backlogUnitCount <= 1) return 1
        if (cadenceMillis <= 0 || maximumLagMillis <= 0) return backlogUnitCount
        val quota = kotlin.math.ceil(
            backlogUnitCount.toDouble() * cadenceMillis.toDouble() / maximumLagMillis.toDouble(),
        ).toInt()
        return quota.coerceIn(1, backlogUnitCount)
    }
}

/**
 * The pace buffer between what a stream has delivered and what the transcript row draws.
 *
 * #97: a terminal apply and the reveal tick that the pacing job had already scheduled both empty
 * this buffer. The old code copied the pending text into a local, then wrote the remainder back,
 * so a flush landing inside that window made the tick draw the tail the flush had just drawn a
 * second time — the transcript ended "… is ready. And so on And ".
 *
 * Here a slice is taken and handed to [draw] inside one critical section, so the characters can be
 * drawn by exactly one caller and always in the order they were taken. That also covers the host
 * socket path (`applyHostEvent`), which hands text in from whatever thread the socket runs on
 * while the pacing job ticks on the main dispatcher.
 *
 * [draw] runs under the lock: it must record the slice, never suspend or call back into here.
 */
internal class StreamingRevealBuffer {
    private val lock = Any()
    private var pending = ""

    fun append(text: String) {
        if (text.isEmpty()) return
        synchronized(lock) { pending += text }
    }

    fun isEmpty(): Boolean = synchronized(lock) { pending.isEmpty() }

    /** What has been received but not drawn yet — the replay matcher's pending-pace baseline. */
    fun pendingText(): String = synchronized(lock) { pending }

    /** Draws the slice a paced tick reveals for the current backlog. False when nothing was left. */
    fun revealPaced(
        cadenceMillis: Long,
        maximumLagMillis: Long,
        draw: (String) -> Unit,
    ): Boolean = synchronized(lock) {
        revealLocked(
            quota = StreamingWordDrainPolicy.drainQuota(
                backlogUnitCount = StreamingWordDrainPolicy.unitCount(pending),
                cadenceMillis = cadenceMillis,
                maximumLagMillis = maximumLagMillis,
            ),
            draw = draw,
        )
    }

    /** Draws everything left, for a terminal apply. False when nothing was left. */
    fun revealAll(draw: (String) -> Unit): Boolean = synchronized(lock) {
        revealLocked(quota = Int.MAX_VALUE, draw = draw)
    }

    fun clear() {
        synchronized(lock) { pending = "" }
    }

    private fun revealLocked(quota: Int, draw: (String) -> Unit): Boolean {
        if (pending.isEmpty()) return false
        val (head, tail) = StreamingWordDrainPolicy.splitAtUnitBoundary(pending, quota)
        if (head.isEmpty()) return false
        pending = tail
        draw(head)
        return true
    }
}
