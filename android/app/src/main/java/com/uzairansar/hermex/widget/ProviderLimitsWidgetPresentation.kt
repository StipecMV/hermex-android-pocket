package com.uzairansar.hermex.widget

import java.text.NumberFormat
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Android sizes the Limits widget maps iOS's widget families onto (small and medium). */
enum class ProviderLimitsWidgetSize {
    Small,
    Medium,
}

object ProviderLimitsWidgetLayout {
    /**
     * iOS offers `.systemSmall` and `.systemMedium` (and the Lock Screen rectangle); Android has
     * no WidgetKit families, so the size follows the widget's own width in dp, as the Bot widget
     * does. The Lock Screen rectangle has no Android counterpart beyond the ongoing notification
     * surface and is not drawn.
     */
    fun size(widthDp: Int, heightDp: Int = 0): ProviderLimitsWidgetSize =
        if (widthDp >= 250) ProviderLimitsWidgetSize.Medium else ProviderLimitsWidgetSize.Small
}

/** One window as the widget draws it. */
data class ProviderLimitReading(
    val provider: ProviderLimitsSnapshot.Provider,
    val window: ProviderLimitsSnapshot.Window,
    /** Null once the window expired. */
    val percent: Double?,
)

/**
 * The window with the least left that still shows a percentage, else the one with the least left
 * when it was measured, shown as expired. iOS `ProviderLimitsWidgetView.tightest`.
 */
fun ProviderLimitsSnapshot.tightestReading(at: Instant): ProviderLimitReading? {
    val readings = providers.flatMap { provider ->
        provider.windows.map { window ->
            ProviderLimitReading(provider, window, provider.remainingPercent(of = window, at = at))
        }
    }
    return readings.filter { it.percent != null }.minByOrNull { it.window.remainingPercent }
        ?: readings.minByOrNull { it.window.remainingPercent }
}

/** "12%" for the small widget's large figure. */
fun providerLimitWidgetPercentText(percent: Double, locale: Locale = Locale.getDefault()): String {
    val format = NumberFormat.getPercentInstance(locale).apply {
        minimumFractionDigits = 0
        maximumFractionDigits = 0
    }
    return format.format(clampedPercent(percent).roundToInt() / 100.0)
}

/** "3:40 PM" today, "Thu" within the week, "Nov 12" beyond. iOS `shortMoment`. */
fun providerLimitWidgetShortMoment(
    date: Instant,
    now: Instant,
    zone: ZoneId = ZoneId.systemDefault(),
    locale: Locale = Locale.getDefault(),
): String {
    val dateZoned = date.atZone(zone)
    val nowZoned = now.atZone(zone)
    if (dateZoned.toLocalDate() == nowZoned.toLocalDate()) {
        return DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale).format(dateZoned)
    }
    if (abs(Duration.between(now, date).seconds) < 6 * 86_400) {
        return DateTimeFormatter.ofPattern("EEE", locale).format(dateZoned)
    }
    return DateTimeFormatter.ofPattern("MMM d", locale).format(dateZoned)
}

/**
 * The reset, or for a stale value still showing, when it was measured. iOS `WindowFootnote`.
 */
fun providerLimitWidgetFootnote(
    reading: ProviderLimitReading,
    now: Instant,
    zone: ZoneId = ZoneId.systemDefault(),
    locale: Locale = Locale.getDefault(),
    translate: (String) -> String = { it },
): String? {
    val provider = reading.provider
    if (reading.percent != null && provider.isStale) {
        val measured = provider.updatedAt?.toInstantFromEpochSeconds()
        if (measured != null) {
            return translate("As of %@").replaceFirst("%@", providerLimitWidgetShortMoment(measured, now, zone, locale))
        }
    }
    val reset = reading.window.resetAt?.toInstantFromEpochSeconds() ?: return null
    val moment = providerLimitWidgetShortMoment(reset, now, zone, locale)
    return if (!reset.isAfter(now)) {
        translate("Reset at %@").replaceFirst("%@", moment)
    } else {
        translate("Resets %@").replaceFirst("%@", moment)
    }
}

/**
 * The medium widget's header: the oldest measurement shown, because a newer publication never
 * makes it look fresh.
 */
fun providerLimitWidgetUpdatedHeader(
    providers: List<ProviderLimitsSnapshot.Provider>,
    now: Instant,
    zone: ZoneId = ZoneId.systemDefault(),
    locale: Locale = Locale.getDefault(),
    translate: (String) -> String = { it },
): String? {
    val measured = providers.mapNotNull { it.updatedAt?.toInstantFromEpochSeconds() }.minOrNull() ?: return null
    return translate("Updated %@").replaceFirst("%@", providerLimitWidgetShortMoment(measured, now, zone, locale))
}

internal fun clampedPercent(percent: Double): Double = min(max(percent, 0.0), 100.0)
