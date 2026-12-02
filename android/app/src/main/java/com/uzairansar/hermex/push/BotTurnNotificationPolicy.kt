package com.uzairansar.hermex.push

/**
 * What the relay should do with one turn snapshot.
 *
 * iOS reaches the same three outcomes inside `AgentLiveActivityManager.update(_:)` +
 * `scheduleUpdate(_:immediate:)`: a write that changes nothing is dropped, a write inside the
 * minimum interval is coalesced, and an ask or a final state skips the throttle. Keeping the
 * decision pure is what makes "unchanged state never re-notifies" testable without a device.
 */
sealed interface BotTurnNotificationDecision {
    /** The turn shows exactly what is already posted: nothing to write. */
    data object Ignore : BotTurnNotificationDecision

    /** Write now. */
    data object PostNow : BotTurnNotificationDecision

    /** Coalesce: the throttle window is still open, write this snapshot when it closes. */
    data class PostAfter(val delayMillis: Long) : BotTurnNotificationDecision

    /** The turn ended: drop the ongoing notification instead of drawing a stale one. */
    data object Finish : BotTurnNotificationDecision
}

/**
 * The update policy for the ongoing bot-turn notification (#47).
 *
 * Rules, in the order iOS applies them:
 *  - a different turn (or a turn never shown) posts at once, and a turn that already ended
 *    before it was ever shown posts nothing;
 *  - a snapshot whose [BotTurnPresentation] equals the posted one does nothing — this is the
 *    "unchanged state means no re-notify" rule, and it also stops a stream that repeats its
 *    status from buzzing a locked phone;
 *  - a final status ends the notification;
 *  - an ask (approval or clarification) skips the throttle, so a locked phone hears about it
 *    as soon as the turn stops for the user;
 *  - a phase change (another tool, another status) posts at once, the way iOS marks every
 *    write but reply tokens and chip counts `immediate: true`;
 *  - the text a turn streams — a longer reply preview, newer count chips — is coalesced to one
 *    write per [MINIMUM_UPDATE_INTERVAL_MILLIS], so streaming does not become one notification
 *    write per frame.
 */
object BotTurnNotificationPolicy {
    /** iOS `AgentLiveActivityManager.minimumUpdateInterval`. */
    const val MINIMUM_UPDATE_INTERVAL_MILLIS = 1_500L

    /**
     * Whether a turn may be shown at all: the per-server preference is on and Android lets
     * this app post on the bot-turn channel (Android 13+ `POST_NOTIFICATIONS`, plus the user
     * not muting the channel in system settings).
     */
    fun canPost(preferenceEnabled: Boolean, canPostNotifications: Boolean): Boolean =
        preferenceEnabled && canPostNotifications

    fun decision(
        previous: BotTurnNotificationSnapshot?,
        next: BotTurnNotificationSnapshot,
        nowMillis: Long,
        lastPostAtMillis: Long?,
        minimumIntervalMillis: Long = MINIMUM_UPDATE_INTERVAL_MILLIS,
    ): BotTurnNotificationDecision {
        if (previous == null || previous.key != next.key) {
            return if (next.isFinal) BotTurnNotificationDecision.Finish else BotTurnNotificationDecision.PostNow
        }
        if (previous.presented == next.presented) {
            return if (next.isFinal) BotTurnNotificationDecision.Finish else BotTurnNotificationDecision.Ignore
        }
        if (next.isFinal) return BotTurnNotificationDecision.Finish
        if (next.status.asksForInput) return BotTurnNotificationDecision.PostNow
        if (previous.status.isFinal) return BotTurnNotificationDecision.PostNow
        // A phase change (a new tool, a new status) is a real event and writes at once, the
        // way iOS passes `immediate: true` for everything but reply tokens and chip counts.
        // Only text that grew inside the same phase waits for the throttle window.
        if (previous.status != next.status) return BotTurnNotificationDecision.PostNow
        if (lastPostAtMillis == null) return BotTurnNotificationDecision.PostNow
        val elapsed = nowMillis - lastPostAtMillis
        if (elapsed >= minimumIntervalMillis) return BotTurnNotificationDecision.PostNow
        return BotTurnNotificationDecision.PostAfter(
            delayMillis = (minimumIntervalMillis - elapsed).coerceAtLeast(0L),
        )
    }
}
