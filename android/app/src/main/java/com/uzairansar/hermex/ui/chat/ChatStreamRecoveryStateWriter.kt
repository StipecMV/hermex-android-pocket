package com.uzairansar.hermex.ui.chat

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/**
 * The single writer for the stream's recovery chip (iOS `setRecoveryStateIfChanged`, `cf0e59ce` /
 * #296).
 *
 * On iOS every write to an observed property invalidates the view, and a streaming run wrote the
 * recovery state on every tick even when the chip already showed that value. Android's equivalent
 * of an observation write is a [ChatUiState] emission: [ChatUiState] is a data class, so a copy
 * with identical values is *not* equal and every collector — the route, the transcript list, the
 * composer — recomposes for a frame that changes nothing. The stream paths made that write often:
 * each liveness tick, each heartbeat that arrives while the chip is already idle, and each recovery
 * entry that re-states `checking` while the status check of the same attempt is still in flight.
 *
 * [set] is the port of the iOS guard: a write that would not change what the UI shows is dropped.
 * Meaningful transitions are untouched, so `idle -> checking -> reconnecting -> idle` still emits.
 * The banner in [ChatUiState.notice] belongs to the chip only while it carries the chip's own
 * label; clearing the chip never swallows a notice the composer raised.
 */
internal class ChatStreamRecoveryStateWriter(
    private val state: MutableStateFlow<ChatUiState>,
) {
    /**
     * Shows [next] on the chip and applies [also] in the same emission.
     *
     * @return true when a state was written, false when the UI already showed exactly this.
     */
    fun set(
        next: ActiveStreamRecoveryState,
        also: (ChatUiState) -> ChatUiState = { it },
    ): Boolean {
        val current = state.value
        val updated = also(current)
        val nextNotice = if (next == ActiveStreamRecoveryState.Idle) {
            // Only the chip's own banner goes away with the chip.
            if (current.activeStreamRecoveryState != ActiveStreamRecoveryState.Idle &&
                current.notice == current.activeStreamRecoveryState.label
            ) {
                null
            } else {
                current.notice
            }
        } else {
            next.label
        }

        if (
            current.activeStreamRecoveryState == next &&
            current.notice == nextNotice &&
            updated == current
        ) {
            return false
        }
        state.update { latest -> also(latest).copy(activeStreamRecoveryState = next, notice = nextNotice) }
        return true
    }
}
