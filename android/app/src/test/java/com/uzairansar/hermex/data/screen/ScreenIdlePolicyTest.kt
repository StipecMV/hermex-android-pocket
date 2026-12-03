package com.uzairansar.hermex.data.screen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration.Companion.minutes

/**
 * How long a takeover lasts with no phone input (iOS `ScreenIdlePolicy`, `ScreenControl.swift:97-106`
 * and the notification's identifier at `:212-214`). Both boundaries count: the prompt at fourteen
 * minutes exactly, the hand-back at fifteen.
 */
class ScreenIdlePolicyTest {
    private val lastInput = 1_000_000L

    @Test
    fun thePromptIsFourteenMinutesAndTheLimitFifteen() {
        assertEquals(14.minutes, ScreenIdlePolicy.PROMPT)
        assertEquals(15.minutes, ScreenIdlePolicy.LIMIT)
        assertEquals(840_000L, ScreenIdlePolicy.PROMPT.inWholeMilliseconds)
        assertEquals(900_000L, ScreenIdlePolicy.LIMIT.inWholeMilliseconds)
    }

    @Test
    fun thePromptIsDueAtFourteenMinutesExactlyAndNotAMillisecondBefore() {
        assertFalse(ScreenIdlePolicy.isPastPrompt(lastInput, lastInput + 839_999))
        assertTrue(ScreenIdlePolicy.isPastPrompt(lastInput, lastInput + 840_000))
        assertTrue(ScreenIdlePolicy.isPastPrompt(lastInput, lastInput + 840_001))
    }

    @Test
    fun theHandBackIsDueAtFifteenMinutesExactlyAndNotAMillisecondBefore() {
        assertFalse(ScreenIdlePolicy.isAtLimit(lastInput, lastInput + 899_999))
        assertTrue(ScreenIdlePolicy.isAtLimit(lastInput, lastInput + 900_000))
        assertTrue(ScreenIdlePolicy.isAtLimit(lastInput, lastInput + 900_001))
    }

    @Test
    fun theDeadlineIsFifteenMinutesAfterTheLastInput() {
        assertEquals(lastInput + 900_000, ScreenIdlePolicy.deadlineEpochMillis(lastInput))
    }

    @Test
    fun whatIsLeftNeverGoesNegative() {
        assertEquals(900_000L, ScreenIdlePolicy.remainingMillis(lastInput, lastInput))
        assertEquals(60_000L, ScreenIdlePolicy.remainingMillis(lastInput, lastInput + 840_000))
        assertEquals(0L, ScreenIdlePolicy.remainingMillis(lastInput, lastInput + 900_000))
        assertEquals(0L, ScreenIdlePolicy.remainingMillis(lastInput, lastInput + 1_000_000))
    }

    @Test
    fun theNoticeIsNamedPerServerAndProfileSoTwoScreensNeverCancelEachOther() {
        assertEquals(
            "screen-idle|https://hermes.example.test|work",
            ScreenIdlePolicy.notificationId("https://hermes.example.test", "work"),
        )
        assertEquals(
            "screen-idle|https://hermes.example.test|chat",
            ScreenIdlePolicy.notificationId("https://hermes.example.test", "chat"),
        )
    }
}
