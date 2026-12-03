package com.uzairansar.hermex.data.screen

import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/**
 * How long a takeover lasts with no phone input. The plugin enforces this on the host for Mac and
 * Windows; a stock host's leases never expire, so on Linux the app does it when it next runs.
 *
 * Port of iOS `ScreenIdlePolicy` (`Features/Screen/ScreenControl.swift:97-106`). Two marks, in this
 * order: at [PROMPT] the screen asks "Still there?" with a minute of the limit left, and at [LIMIT]
 * it hands the screen back by itself. Both are measured from the phone's last input, which is the
 * hold's saved `lastInput` (a killed app's deadline therefore errs early, `:33-34`).
 */
object ScreenIdlePolicy {
    /** "Still there?": fourteen minutes, one minute before the limit. */
    val PROMPT: Duration = 14.minutes

    /** The hand-back: fifteen minutes with no input. */
    val LIMIT: Duration = 15.minutes

    /** The moment [lastInputEpochMillis] runs out, in epoch milliseconds. */
    fun deadlineEpochMillis(lastInputEpochMillis: Long): Long = lastInputEpochMillis + LIMIT.inWholeMilliseconds

    /** Whether the prompt is due at [nowEpochMillis]; the boundary itself counts (`elapsed >= prompt`). */
    fun isPastPrompt(lastInputEpochMillis: Long, nowEpochMillis: Long): Boolean =
        nowEpochMillis - lastInputEpochMillis >= PROMPT.inWholeMilliseconds

    /**
     * Whether the takeover has run out at [nowEpochMillis] and must hand back. iOS compares
     * `now >= deadline`, so the boundary counts (`ScreenSession.swift:707`, `ScreenControl.swift:150`).
     */
    fun isAtLimit(lastInputEpochMillis: Long, nowEpochMillis: Long): Boolean =
        nowEpochMillis >= deadlineEpochMillis(lastInputEpochMillis)

    /** How long is left before the hand-back, never negative; zero once it is due. */
    fun remainingMillis(lastInputEpochMillis: Long, nowEpochMillis: Long): Long =
        (deadlineEpochMillis(lastInputEpochMillis) - nowEpochMillis).coerceAtLeast(0L)

    /**
     * The local notice's identifier, so a scheduled notice is cancelled by the same key: iOS
     * `"screen-idle|\(server)|\(profile)"` (`ScreenControl.swift:212-214`). One per server and
     * Profile, so two screens never cancel each other's.
     */
    fun notificationId(serverKey: String, profile: String): String = "screen-idle|$serverKey|$profile"
}
