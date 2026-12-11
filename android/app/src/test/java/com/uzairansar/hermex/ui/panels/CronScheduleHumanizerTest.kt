package com.uzairansar.hermex.ui.panels

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Mirror of the iOS cases in `HermesMobileTests/TaskAgendaTests.swift`
 * (humanising cron expressions) for the Android `CronScheduleHumanizer`.
 */
class CronScheduleHumanizerTest {

    private fun describe(expression: String?) = CronScheduleHumanizer.describe(expression)

    /// `DateFormat` may separate the time from AM/PM with a narrow no-break
    /// space (U+202F), mirroring iOS `Date.FormatStyle`. Fold it back so the
    /// expectations stay readable.
    private fun sentence(expression: String): String? =
        describe(expression)?.sentence?.replace('\u202f', ' ')

    @Test
    fun humanisesEveryExpressionOnTheReferenceServer() {
        val expectations = mapOf(
            "*/15 * * * *" to "Every 15 minutes",
            "0 4 * * *" to "Daily at 4:00 AM",
            "0 7 * * *" to "Daily at 7:00 AM",
            "0 8 * * *" to "Daily at 8:00 AM",
            "0 9 * * *" to "Daily at 9:00 AM",
            "0 16 1 * *" to "Monthly on the 1st at 4:00 PM",
            "0 18 * * 5" to "Weekly on Friday at 6:00 PM",
            "0 20 * * 0" to "Weekly on Sunday at 8:00 PM",
            "25 9 * * 1-5" to "Weekdays at 9:25 AM",
            "5 16 * * 1-5" to "Weekdays at 4:05 PM",
            "30 16 * * 1-5" to "Weekdays at 4:30 PM",
        )

        for ((expression, expected) in expectations) {
            assertEquals(expression, expected, sentence(expression))
        }
    }

    @Test
    fun recurrenceDropsTheTimeOfDayForRowsThatShowTheNextRun() {
        assertEquals("Daily", describe("0 7 * * *")?.recurrence)
        assertEquals("Weekdays", describe("25 9 * * 1-5")?.recurrence)
        assertEquals("Monthly on the 1st", describe("0 16 1 * *")?.recurrence)
        assertEquals("Weekly on Sunday", describe("0 20 * * 0")?.recurrence)
        // An interval has no time of day, so both forms are the same string.
        assertEquals("Every 15 minutes", describe("*/15 * * * *")?.recurrence)
    }

    @Test
    fun humanisesTheRemainingRecognisedShapes() {
        assertEquals("Every minute", sentence("* * * * *"))
        assertEquals("Every minute", sentence("*/1 * * * *"))
        assertEquals("Every 2 hours", sentence("0 */2 * * *"))
        assertEquals("Weekends at 12:00 PM", sentence("0 12 * * 0,6"))
        // Cron's day 7 is Sunday.
        assertEquals("Weekly on Sunday at 8:00 PM", sentence("0 20 * * 7"))
    }

    @Test
    fun unrecognisedExpressionsFallThroughInsteadOfGuessing() {
        val unrecognised = listOf(
            "",
            "not a cron",
            "*/15 * * *", // too few fields
            "*/15 * * * * *", // too many fields
            "0 7 * * 9", // day of week out of range
            "0 99 * * *", // hour out of range
            "*/0 * * * *", // zero step
            "0 7 1 * 1", // day-of-month and day-of-week together
            "0 7 * 3 *", // month restricted
            "0 7 * * 2-4", // a weekday range we do not name
            "0,30 7 * * *", // a minute list
        )

        for (expression in unrecognised) {
            assertNull(expression, describe(expression))
        }
        assertNull(describe(null))
    }

    @Test
    fun requiredSliceCases() {
        assertEquals("Every 15 minutes", sentence("*/15 * * * *"))
        assertEquals("Every 2 hours", sentence("0 */2 * * *"))
        assertEquals("Weekdays at 9:25 AM", sentence("25 9 * * 1-5"))
        assertEquals("Daily at 7:00 AM", sentence("0 7 * * *"))
        assertNull(describe("0 7 * 3 *"))
        assertNull(describe("*/15 * * *"))
        assertNull(describe("0 99 * * *"))
    }
}
