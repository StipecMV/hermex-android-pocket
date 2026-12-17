package com.uzairansar.hermex.ui.chat

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

/**
 * How long a Hermes chat's prompt cache stays warm (iOS `PromptCacheState`,
 * `ContextWindowIndicatorView.swift:142-175`, #1919).
 */
sealed interface PromptCacheState {
    /** The cache is warm for [minutesLeft] whole minutes (0 reads as `<1m`). */
    data class Live(val minutesLeft: Int) : PromptCacheState

    /** The cache is cold: the next message re-processes the full prompt. */
    data object Cold : PromptCacheState
}

/**
 * The countdown clock for one prompt-cache deadline (iOS `PromptCacheClock`,
 * `ContextWindowIndicatorView.swift:177-189`). The badge steps once a minute and turns cold at
 * the deadline; [nextChangeAfter] lands half a second after each boundary so a wake slightly
 * early still reads the new state.
 */
data class PromptCacheClock(val warmUntilMillis: Long) {
    fun stateAt(nowMillis: Long): PromptCacheState {
        val remaining = warmUntilMillis - nowMillis
        return if (remaining > 0) {
            PromptCacheState.Live(minutesLeft = (remaining / 60_000L).toInt())
        } else {
            PromptCacheState.Cold
        }
    }

    fun nextChangeAfter(nowMillis: Long): Long? {
        val state = stateAt(nowMillis) as? PromptCacheState.Live ?: return null
        return warmUntilMillis + 500L - state.minutesLeft * 60_000L
    }
}

/** What one host frame says about the prompt cache's deadline (iOS `HermesPromptCacheReport`). */
sealed interface PromptCacheReport {
    data class WarmUntil(val warmUntilMillis: Long) : PromptCacheReport
    data object Unknown : PromptCacheReport
}

/**
 * Reads the prompt cache deadline from every frame that carries one (iOS
 * `HermesChatTurnCoordinator.promptCache`, `HermesChatTurnCoordinator.swift:1679-1686`, #1919):
 *
 * - `prompt_cache_warm_until` at the top level of `session.usage` (the cold frame a compaction,
 *   model switch or reset publishes is top-level only);
 * - `cache_warm_until` inside the nested `usage` of `session.usage`, `message.complete` and the
 *   `usage` of `session.info` / `session.resume`.
 *
 * A complete `usage` (it always carries `calls`) without a deadline means the window is unknown
 * and clears the last value; a partial frame returns null and keeps it. A deadline at or beyond
 * Swift's `Date.distantFuture` (or not finite) is ignored, matching iOS.
 */
object PromptCachePolicy {
    /** Swift `Date.distantFuture.timeIntervalSince1970` (4001-01-01T00:00:00Z). */
    private const val DistantFutureEpochSeconds = 64_092_211_200.0

    fun read(frame: JsonObject?): PromptCacheReport? {
        if (frame == null) return null
        val usage = frame["usage"] as? JsonObject
        val end = number(frame["prompt_cache_warm_until"]) ?: number(usage?.get("cache_warm_until"))
        if (end != null && end.isFinite() && end < DistantFutureEpochSeconds) {
            return PromptCacheReport.WarmUntil(warmUntilMillis = (end * 1_000.0).toLong())
        }
        val calls = number(usage?.get("calls"))
        return if (calls == null) null else PromptCacheReport.Unknown
    }

    private fun number(element: JsonElement?): Double? = (element as? JsonPrimitive)?.doubleOrNull
}
