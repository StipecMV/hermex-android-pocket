package com.uzairansar.hermex.ui.panels

import java.text.DateFormatSymbols
import java.util.Calendar
import java.util.Locale

/// A cron expression rendered for people.
///
/// `recurrence` is the period on its own ("Every 15 minutes", "Weekdays"), for
/// a row that already shows the next run time beside it. `sentence` folds the
/// time of day back in ("Weekdays at 9:25 AM"), for rows with no next run and
/// for Task Detail.
data class CronScheduleDescription(
    val recurrence: String,
    val sentence: String,
)

/**
 * Turns the standard five-field cron expressions the server sends into
 * English. Port of iOS `CronScheduleHumanizer` (HermesMobile/Features/Tasks).
 *
 * Deliberately narrow: it recognises the shapes people actually schedule and
 * returns `null` for everything else, so callers fall back to the server's own
 * string. A wrong guess about when a job runs is worse than a raw expression.
 *
 * Copy is produced through [localized] with the same English template keys iOS
 * uses ("Daily", "Every %@", "%@ at %@"), all of which exist in
 * `Localizable.xcstrings`; the default localizer is the identity, so unit
 * tests assert the English base strings. Ordinal suffixes ("1st") are English
 * only: there is no ICU ordinal formatter available to plain unit tests here.
 */
internal fun CronScheduleHumanizer.describeForUi(expression: String?, scheduleText: String): String =
    CronScheduleHumanizer.describe(expression)?.sentence ?: scheduleText

object CronScheduleHumanizer {

    /**
     * Describes [expression], or `null` when it is not a five-field cron
     * expression in one of the recognised shapes.
     */
    fun describe(
        expression: String?,
        locale: Locale = Locale.US,
        localized: (template: String, arguments: List<Any>) -> String = { template, arguments ->
            applyTemplate(template, arguments)
        },
    ): CronScheduleDescription? {
        expression ?: return null

        val fields = expression.split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (fields.size != 5) return null

        val (minuteField, hourField, dayOfMonthField, monthField, dayOfWeekField) = fields

        // Anything month-scoped beyond "every month" is rare enough that the
        // raw expression is the honest answer.
        if (monthField != "*") return null

        intervalRecurrence(minuteField, hourField, dayOfMonthField, dayOfWeekField, localized)?.let { recurrence ->
            // An interval has no single time of day to append.
            return CronScheduleDescription(recurrence = recurrence, sentence = recurrence)
        }

        val minute = fixedValue(minuteField, 0..59) ?: return null
        val hour = fixedValue(hourField, 0..23) ?: return null
        val recurrence = calendarRecurrence(dayOfMonthField, dayOfWeekField, locale, localized) ?: return null

        val time = timeText(hour, minute, locale)
        return CronScheduleDescription(
            recurrence = recurrence,
            sentence = localized("%@ at %@", listOf(recurrence, time)),
        )
    }

    private fun applyTemplate(template: String, arguments: List<Any>): String {
        var index = 0
        return Regex("%(?:\\d+\\$)?(?:lld|ld|d|@)").replace(template) {
            arguments.getOrNull(index++)?.toString().orEmpty()
        }
    }

    // MARK: - Shapes

    // */15 * * * * and 0 */2 * * *: a step over an otherwise unrestricted
    // field. The hourly form requires minute zero so the phrase cannot imply
    // an offset it is not describing.
    private fun intervalRecurrence(
        minuteField: String,
        hourField: String,
        dayOfMonthField: String,
        dayOfWeekField: String,
        localized: (String, List<Any>) -> String,
    ): String? {
        if (dayOfMonthField != "*" || dayOfWeekField != "*") return null

        if (hourField == "*") {
            if (minuteField == "*") return localized("Every minute", emptyList())
            val step = stepValue(minuteField, 1..59) ?: return null
            if (step <= 1) return localized("Every minute", emptyList())
            return localized("Every %@", listOf(durationTextMinutes(step)))
        }

        if (minuteField != "0") return null
        val step = stepValue(hourField, 1..23) ?: return null
        if (step <= 1) return null // `0 */1 * * *` is just hourly; let it fall through.
        return localized("Every %@", listOf(durationTextHours(step)))
    }

    /** The day-of-week and day-of-month shapes that pair with a fixed time. */
    private fun calendarRecurrence(
        dayOfMonthField: String,
        dayOfWeekField: String,
        locale: Locale,
        localized: (String, List<Any>) -> String,
    ): String? {
        if (dayOfMonthField == "*") {
            if (dayOfWeekField == "*") return localized("Daily", emptyList())

            val days = dayOfWeekSet(dayOfWeekField) ?: return null
            if (days == setOf(1, 2, 3, 4, 5)) return localized("Weekdays", emptyList())
            if (days == setOf(0, 6)) return localized("Weekends", emptyList())
            if (days.size != 1) return null
            val day = days.first()
            // A separate frame from the interval one: "Every %@" has to read
            // correctly for "15 minutes" in every language, and a weekday would
            // force a different article or case in several of them.
            return localized("Weekly on %@", listOf(weekdayName(day, locale)))
        }

        // A day-of-month and a day-of-week together mean different things on
        // different cron implementations, so only the unambiguous form counts.
        if (dayOfWeekField != "*") return null
        val day = fixedValue(dayOfMonthField, 1..31) ?: return null
        val ordinal = ordinalText(day) ?: return null

        return localized("Monthly on the %@", listOf(ordinal))
    }

    // MARK: - Field parsing

    /// A single literal number, e.g. `25`. Lists, ranges and steps are not
    /// fixed values.
    private fun fixedValue(field: String, range: IntRange): Int? {
        val value = field.toIntOrNull() ?: return null
        return value.takeIf { it in range }
    }

    /// The `N` of `*/N`, valid only when the rest of the field is unrestricted.
    private fun stepValue(field: String, range: IntRange): Int? {
        if (!field.startsWith("*/")) return null
        val step = field.substring(2).toIntOrNull() ?: return null
        return step.takeIf { it in range }
    }

    /**
     * Day-of-week as Sunday-zero indices. Accepts `3`, `1-5` and `0,6`; cron's
     * `7` is Sunday. Anything else is unrecognised.
     */
    private fun dayOfWeekSet(field: String): Set<Int>? {
        fun normalized(token: String): Int? {
            val value = token.toIntOrNull() ?: return null
            if (value !in 0..7) return null
            return value % 7
        }

        if (field.contains("-")) {
            val bounds = field.split("-")
            if (bounds.size != 2) return null
            val lower = normalized(bounds[0]) ?: return null
            val upper = normalized(bounds[1]) ?: return null
            if (lower > upper) return null
            return (lower..upper).toSet()
        }

        val tokens = field.split(",")
        if (tokens.isEmpty()) return null

        val days = mutableSetOf<Int>()
        for (token in tokens) {
            val day = normalized(token) ?: return null
            days.add(day)
        }
        return days
    }

    // MARK: - Locale-aware pieces

    private fun timeText(hour: Int, minute: Int, locale: Locale): String {
        val calendar = Calendar.getInstance(locale)
        calendar.isLenient = false
        calendar.set(2001, Calendar.JANUARY, 1, hour, minute, 0)
        calendar.set(Calendar.MILLISECOND, 0)
        val date = try {
            calendar.time
        } catch (_: IllegalArgumentException) {
            return "%02d:%02d".format(hour, minute)
        }

        // Pin locale to the one the components were built in, so the rendered
        // clock time is the one cron will actually fire at.
        val formatter = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT, locale)
        formatter.timeZone = calendar.timeZone
        return formatter.format(date)
    }

    // iOS lets Foundation's Duration formatter own the plural rules ("15
    // minutes" in every language). The English base here is always plural:
    // both callers guard step > 1 before asking, matching the iOS shapes.
    private fun durationTextMinutes(minutes: Int): String = "$minutes minutes"

    private fun durationTextHours(hours: Int): String = "$hours hours"

    /// Sunday-zero index to a standalone weekday name in [locale].
    private fun weekdayName(day: Int, locale: Locale): String {
        val symbols = DateFormatSymbols(locale).weekdays
        // java.text weekday symbols are Sunday-indexed with an empty slot 0.
        val index = day + 1
        if (index !in symbols.indices) return day.toString()
        return symbols[index]
    }

    private fun ordinalText(value: Int): String? {
        val suffix = when {
            value % 100 in 11..13 -> "th"
            value % 10 == 1 -> "st"
            value % 10 == 2 -> "nd"
            value % 10 == 3 -> "rd"
            else -> "th"
        }
        return "$value$suffix"
    }
}
