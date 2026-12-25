package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.push.BotTurnNotificationKey
import com.uzairansar.hermex.push.BotTurnNotificationRelay
import com.uzairansar.hermex.push.BotTurnNotificationSnapshot
import com.uzairansar.hermex.push.BotTurnStatus
import com.uzairansar.hermex.push.BotTurnToolActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

/**
 * The one production construction site of [BotTurnNotificationRelay] (#123).
 *
 * The chat surface holds the turn, so the chat surface is what feeds the relay: [monitor]
 * follows one chat's [ChatUiState] and offers the running turn while there is one, then
 * finishes the card when the turn ends. The relay keeps its own write schedule (throttle,
 * coalescing, retire-the-previous-turn) and the sink it draws through is
 * `HermesPushNotificationGate.of(session, AndroidBotTurnNotificationSink(context))`, built by
 * `ChatRoute` — so a turn is drawn only while this phone is paired with that server.
 *
 * A chat with no turn offers nothing at all: the first frame of a cached transcript must not
 * post a notification nobody asked for.
 */
class BotTurnNotifications(
    private val serverId: String,
    private val sessionId: String,
    private val relay: BotTurnNotificationRelay,
    private val scope: CoroutineScope,
    /**
     * #623: the ChatRoute surface owns its single ongoing card through `StreamStatusNotifier`
     * (it also owns `StreamRecoveryService`), so the bot-turn relay must not draw a second one
     * for the same turn. Reading this on every delta lets a surface hand the card over cleanly;
     * bot surfaces that do not use the stream card keep the default `false`.
     */
    private val streamCardActive: () -> Boolean = { false },
) {
    private var monitoring: Job? = null
    private var shownKey: BotTurnNotificationKey? = null

    /**
     * Follows [state] for as long as the returned job runs. Reporting the same turn twice is
     * cheap: the relay drops a snapshot that would draw the same thing.
     */
    fun monitor(state: StateFlow<ChatUiState>): Job {
        monitoring?.cancel()
        return scope
            .launch {
                state.collect { current ->
                    val snapshot = if (streamCardActive()) {
                        null
                    } else {
                        current.runningBotTurnNotification(serverId, sessionId)
                    }
                    if (snapshot == null) {
                        // The turn is over (or never started), or the stream card owns the
                        // turn now: a card already on screen must go, and `finish` is the only
                        // call that removes it with a key the relay no longer remembers. `push
                        // off` still removes it — the gate forwards `clear` whatever the
                        // pairing says.
                        shownKey?.let(relay::finish)
                        shownKey = null
                    } else {
                        shownKey = snapshot.key
                        relay.offer(snapshot)
                    }
                }
            }
            .also { monitoring = it }
    }

    /**
     * The chat surface went away. Nothing may be left on the shade that no live state can
     * update, so the turn's card is removed; a turn that keeps running in the background gets
     * its card from the app-level feed once that exists (see #123's "remaining wiring").
     */
    fun release() {
        monitoring?.cancel()
        monitoring = null
        shownKey?.let(relay::finish)
        shownKey = null
        relay.stop()
    }
}

/**
 * This chat's running turn as the ongoing notification draws it, or null when it has none.
 *
 * The status is the same one `StreamStatusNotifier` shows, mapped through the policy the
 * notification already ships with: an approval or clarification ask outranks a running tool,
 * a running tool carries its bucket and line ([BotTurnToolActivity]), model reasoning reads as
 * "Thinking", and a bare stream reads as "Responding".
 *
 * Only counts and a tool *name* travel: the reply text stays off the Lock Screen.
 */
internal fun ChatUiState.runningBotTurnNotification(
    serverId: String,
    sessionId: String,
): BotTurnNotificationSnapshot? {
    if (serverId.isBlank()) return null
    val running = isStreaming || pendingApproval != null || pendingClarification != null
    if (!running) return null
    val tool = liveToolActivity?.takeIf { it.isNotBlank() }?.let(BotTurnToolActivity::forTool)
    val status = when {
        pendingApproval != null -> BotTurnStatus.WAITING_FOR_APPROVAL
        pendingClarification != null -> BotTurnStatus.WAITING_FOR_CLARIFICATION
        tool != null -> tool.status
        liveReasoning.isNotBlank() -> BotTurnStatus.THINKING
        else -> BotTurnStatus.RESPONDING
    }
    return BotTurnNotificationSnapshot.of(
        key = BotTurnNotificationKey(
            serverId = serverId,
            sessionId = sessionId,
            // One stream is one turn; a chat that has not opened a stream yet still keys on
            // the session so the card cannot collide with another chat's.
            turnId = activeStreamId?.takeIf { it.isNotBlank() } ?: sessionId,
        ),
        botName = sessionTitle,
        status = status,
        activityLine = tool?.line,
    )
}