package com.uzairansar.hermex.ui.push

import com.uzairansar.hermex.push.BotTurnNotificationKey
import com.uzairansar.hermex.push.BotTurnNotificationSink
import com.uzairansar.hermex.push.BotTurnNotificationSnapshot
import com.uzairansar.hermex.push.PushPairingState

/**
 * The "push is off" half of #112's acceptance: a turn's ongoing notification is drawn only
 * while this phone is paired with the server the turn belongs to.
 *
 * [com.uzairansar.hermex.push.BotTurnNotificationRelay] owns the write schedule and knows
 * nothing about pairing; the chat surface that feeds it decides which turn is a push turn.
 * This decorator is the one place that question is answered, so a relay built with it can
 * never draw a card for a server the user turned off:
 *
 *  - [post] is dropped outright while push is off — the sink is not called at all, not even
 *    to clear, because nothing this gate posted can still be on screen: the pairing document
 *    is gone, so no payload for that server decrypts (`AndroidRelayPushNotificationSink`
 *    reads the same document) and the relay has no device to address.
 *  - [clear] is always forwarded: a notification the relay posted while push was on must
 *    still be removable after it is turned off.
 *
 * @param pushEnabled read on every write, never cached, so turning push off takes effect on
 *   the next delta of a turn that is already running.
 */
class HermesPushNotificationGate(
    private val delegate: BotTurnNotificationSink,
    private val pushEnabled: () -> Boolean,
) : BotTurnNotificationSink {
    override fun post(snapshot: BotTurnNotificationSnapshot) {
        if (!pushEnabled()) return
        delegate.post(snapshot)
    }

    override fun clear(key: BotTurnNotificationKey) {
        delegate.clear(key)
    }

    companion object {
        /** Gates on a session's state: only a live pairing may draw a notification. */
        fun of(session: HermesPushPairingSession, delegate: BotTurnNotificationSink) =
            HermesPushNotificationGate(delegate) {
                // Read through the flow each time: the session is the only writer of it.
                session.state.value is PushPairingState.Paired
            }
    }
}
