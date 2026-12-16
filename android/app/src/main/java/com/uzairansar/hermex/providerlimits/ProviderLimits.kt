package com.uzairansar.hermex.providerlimits

import com.uzairansar.hermex.core.model.ProviderQuotaResponse
import com.uzairansar.hermex.core.model.ProvidersResponse
import java.text.NumberFormat
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import java.util.Currency
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * One provider's quota card on the Usage screen (#415, ported #433): built from
 * `GET /api/provider/quota`; nothing about it is persisted, so switching servers simply rebuilds
 * the screen with that server's providers. iOS `ProviderLimitCard` (`InsightsModels.swift`).
 */
data class ProviderLimitCard(
    /** The provider slug, which is also the card's stable list identity. */
    val id: String,
    /** The server's `display_name`, shown verbatim. */
    val title: String,
    /** The subscription plan capsule ("Plus"). Absent on credits cards. */
    val plan: String?,
    val rows: List<ProviderLimitRow>,
    /**
     * `account_limits.fetched_at` for account cards, or the client's fetch time for credits cards,
     * whose payload carries no timestamp.
     */
    val updatedAt: Instant?,
) {
    companion object {
        /**
         * Builds the card for one `GET /api/provider/quota` response, or null when there is
         * nothing worth a card. Only `status == "available"` with either a non-empty set of
         * windows or a usable credits object renders; every other status (`unsupported`,
         * `unavailable`, `no_key`, `invalid_key`) and every empty payload hides silently.
         *
         * [fetchedAt] is the client's request time, used as the credits card's footer timestamp —
         * that payload carries none of its own.
         */
        fun from(
            provider: String,
            response: ProviderQuotaResponse,
            fetchedAt: Instant,
            translate: (String) -> String = { it },
            locale: Locale = Locale.getDefault(),
        ): ProviderLimitCard? {
            if (response.status?.trim()?.lowercase(Locale.ROOT) != "available") return null

            val title = response.displayName?.trim()
            val resolvedTitle = title?.takeIf { it.isNotEmpty() } ?: provider

            val limits = response.accountLimits
            if (limits != null && limits.available != false) {
                val rows = limits.windows.orEmpty().mapIndexedNotNull { index, window ->
                    val label = window.label?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapIndexedNotNull null
                    ProviderLimitRow(
                        id = "$provider-$index-$label",
                        label = label,
                        amount = window.remainingPercent?.let { providerLimitPercentLeftText(it, translate) },
                        fraction = window.remainingPercent?.let(::providerLimitFraction),
                        remainingPercent = window.remainingPercent,
                        resetAt = providerQuotaDate(window.resetAt),
                        note = null,
                    )
                }
                if (rows.isEmpty()) return null

                val plan = limits.plan?.trim()
                return ProviderLimitCard(
                    id = provider,
                    title = resolvedTitle,
                    plan = plan?.takeIf { it.isNotEmpty() },
                    rows = rows,
                    updatedAt = providerQuotaDate(limits.fetchedAt),
                )
            }

            // Credits. A quota object whose every number is null describes nothing, so it hides
            // like any other unusable payload.
            val quota = response.quota
            if (quota == null || (quota.limitRemaining == null && quota.usage == null)) return null

            // Only a positive cap makes a meaningful bar; an uncapped key shows the balance and
            // what it has spent, with nothing to fill.
            val fraction: Double? = run {
                val remaining = quota.limitRemaining
                val limit = quota.limit
                if (remaining == null || limit == null || limit <= 0.0) null
                else min(max(remaining / limit, 0.0), 1.0)
            }

            val note: String? = quota.usage?.let { usage ->
                val limit = quota.limit
                if (limit != null) {
                    fillTemplate(
                        translate("%@ used of %@"),
                        usageFormattedCost(usage, locale),
                        usageFormattedCost(limit, locale),
                    )
                } else {
                    fillTemplate(translate("%@ used"), usageFormattedCost(usage, locale))
                }
            }

            return ProviderLimitCard(
                id = provider,
                title = resolvedTitle,
                plan = null,
                rows = listOf(
                    ProviderLimitRow(
                        id = "$provider-credits",
                        label = translate("Credits"),
                        amount = quota.limitRemaining?.let { providerLimitAmountLeftText(it, locale, translate) },
                        fraction = fraction,
                        remainingPercent = fraction?.let { it * 100 },
                        resetAt = null,
                        note = note,
                    ),
                ),
                updatedAt = fetchedAt,
            )
        }
    }
}

/**
 * One line inside a limit card: a rate-limit window, or the single "Credits" row of a prepaid
 * provider. iOS `ProviderLimitRow`.
 */
data class ProviderLimitRow(
    val id: String,
    /** The window `label` verbatim, or the localized "Credits". */
    val label: String,
    /**
     * The bold right-hand amount ("2% left", "$0.00 left"). Null when the server reported no
     * usable number.
     */
    val amount: String?,
    /**
     * Remaining share of the bar, 0...1. Null hides the bar entirely — a window with a null
     * `remaining_percent`, or credits with no spending cap.
     */
    val fraction: Double?,
    /** Drives the tint tier. Null tints with the accent. */
    val remainingPercent: Double?,
    /**
     * The reset instant. The countdown line is rendered from it at draw time so nothing has to
     * tick.
     */
    val resetAt: Instant?,
    /**
     * A static secondary line ("$10.03 used of $10.00"), used by credits rows in place of a
     * countdown.
     */
    val note: String?,
)

/**
 * How urgent a remaining balance is. Accent normally, orange at 25% or less, red at 10% or less.
 * iOS `ProviderLimitTint`.
 */
enum class ProviderLimitTint {
    Normal,
    Warning,
    Critical,
}

/**
 * Tiers a remaining percentage. A null percentage has no signal to tier on and stays neutral
 * rather than alarming.
 */
fun providerLimitTint(remainingPercent: Double?): ProviderLimitTint {
    if (remainingPercent == null) return ProviderLimitTint.Normal
    if (remainingPercent <= 10) return ProviderLimitTint.Critical
    if (remainingPercent <= 25) return ProviderLimitTint.Warning
    return ProviderLimitTint.Normal
}

/**
 * "2% left" from a server 0–100 remaining percentage. Rounded to a whole percent to match the
 * reference design, and clamped so a server that reports out-of-range never renders "-3% left".
 */
fun providerLimitPercentLeftText(
    remainingPercent: Double,
    translate: (String) -> String = { it },
): String {
    val clamped = min(max(remainingPercent, 0.0), 100.0)
    return fillTemplate(translate("%lld%% left"), clamped.roundToInt())
}

/** "$0.00 left" from a credits balance, in the user's locale. */
fun providerLimitAmountLeftText(
    amount: Double,
    locale: Locale = Locale.getDefault(),
    translate: (String) -> String = { it },
): String = fillTemplate(translate("%@ left"), usageFormattedCost(amount, locale))

/** The bar's fill, 0...1, from a server 0–100 remaining percentage. */
fun providerLimitFraction(remainingPercent: Double): Double = min(max(remainingPercent / 100, 0.0), 1.0)

/**
 * "Resets in 4h 59m" under 24 hours, "Resets in 1d 3h" beyond it, and "Resets soon" once the
 * window has turned over or is under a minute out. [wide] is iOS's `.wide` width for VoiceOver,
 * which reads "4 hours, 59 minutes" instead of spelling out "m".
 */
fun providerLimitResetText(
    resetAt: Instant?,
    now: Instant,
    wide: Boolean = false,
    translate: (String) -> String = { it },
    @Suppress("UNUSED_PARAMETER") locale: Locale = Locale.getDefault(),
): String? {
    val instant = resetAt ?: return null

    val remaining = Duration.between(now, instant).seconds
    if (remaining < 60) return translate("Resets soon")

    val text = if (remaining < 24 * 60 * 60) {
        val totalMinutes = remaining / 60
        val hours = totalMinutes / 60
        val minutes = totalMinutes % 60
        joinUnits(
            listOfNotNull(
                hours.takeIf { it > 0 }?.let { unitText(it, "hour", "hours", "h", wide) },
                minutes.takeIf { it > 0 }?.let { unitText(it, "minute", "minutes", "m", wide) },
            ),
            wide,
        )
    } else {
        val totalHours = remaining / 3600
        val days = totalHours / 24
        val hours = totalHours % 24
        joinUnits(
            listOfNotNull(
                days.takeIf { it > 0 }?.let { unitText(it, "day", "days", "d", wide) },
                hours.takeIf { it > 0 }?.let { unitText(it, "hour", "hours", "h", wide) },
            ),
            wide,
        )
    }
    return fillTemplate(translate("Resets in %@"), text)
}

/**
 * "Updated 41 sec ago" — the card footer. One unit only, so a stale card reads "Updated 2 hr ago"
 * rather than a running clock. Computed at render; nothing schedules a refresh of it.
 */
fun providerLimitUpdatedText(
    fetchedAt: Instant?,
    now: Instant,
    translate: (String) -> String = { it },
    @Suppress("UNUSED_PARAMETER") locale: Locale = Locale.getDefault(),
): String? {
    val instant = fetchedAt ?: return null

    val elapsed = max(0L, Duration.between(instant, now).seconds)
    val text = when {
        elapsed < 60 -> "$elapsed sec"
        elapsed < 3600 -> "${elapsed / 60} min"
        elapsed < 86400 -> "${elapsed / 3600} hr"
        else -> {
            val days = elapsed / 86400
            if (days == 1L) "1 day" else "$days days"
        }
    }
    return fillTemplate(translate("Updated %@ ago"), text)
}

/** Locale-aware USD cost formatting, iOS `usageFormattedCost`. */
fun usageFormattedCost(value: Double, locale: Locale = Locale.getDefault()): String {
    val fractionDigits = if (value > 0 && value < 0.01) 4 else 2
    val format = NumberFormat.getCurrencyInstance(locale).apply {
        currency = Currency.getInstance("USD")
        minimumFractionDigits = fractionDigits
        maximumFractionDigits = fractionDigits
    }
    return format.format(value)
}

/**
 * Parses the ISO-8601 instants upstream emits for `reset_at` and `fetched_at`. Both shapes appear
 * live: whole seconds ("2026-09-06T07:55:41Z") and microsecond precision
 * ("2026-09-06T02:56:37.848820Z"), the latter more precise than some parsers take — so the
 * fraction is dropped and re-parsed rather than failing the row.
 */
fun providerQuotaDate(raw: String?): Instant? {
    val trimmed = raw?.trim().orEmpty()
    if (trimmed.isEmpty()) return null

    runCatching { OffsetDateTime.parse(trimmed).toInstant() }.getOrNull()?.let { return it }
    runCatching { Instant.parse(trimmed) }.getOrNull()?.let { return it }

    val dot = trimmed.indexOf('.')
    if (dot < 0) return null
    val zoneStart = (dot until trimmed.length).firstOrNull { i ->
        val c = trimmed[i]
        c == 'Z' || c == 'z' || c == '+' || c == '-'
    } ?: return null
    val withoutFraction = trimmed.substring(0, dot) + trimmed.substring(zoneStart)
    return runCatching { OffsetDateTime.parse(withoutFraction).toInstant() }.getOrNull()
}

/**
 * The providers worth probing for quota beyond whichever one is active. Upstream implements
 * account limits for the OAuth providers and credits for OpenRouter; everything else answers
 * `unsupported`, so probing it would only cost a round trip.
 */
val providerQuotaCandidates: List<String> = listOf("openai-codex", "anthropic", "openrouter")

/**
 * The selection rule: the active provider first, then the known quota providers, deduplicated,
 * keeping only entries `/api/providers` reports with a configured key. Order is stable so cards do
 * not reshuffle between loads.
 */
fun providerQuotaSelection(from: ProvidersResponse): List<String> {
    val keyed = from.providers.orEmpty()
        .filter { it.hasKey == true }
        .mapNotNull { normalizedProviderSlug(it.id) }
        .toSet()

    val candidates = listOfNotNull(normalizedProviderSlug(from.activeProvider)) + providerQuotaCandidates

    val seen = mutableSetOf<String>()
    return candidates.filter { candidate -> keyed.contains(candidate) && seen.add(candidate) }
}

/**
 * `active_provider` comes from config while entry `id`s are canonical slugs, so both sides are
 * trimmed and lowercased before they are compared.
 */
fun normalizedProviderSlug(raw: String?): String? =
    raw?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }

/**
 * What one refresh learned about one provider's limits (#1408, iOS `LimitProbe`). Only a status
 * saying the server can't report this provider removes its card: `unsupported`, `no_key` or
 * `invalid_key`. Anything else that is not a usable card is a failure and keeps the last one: a
 * thrown request, an unknown status or empty payload, and `unavailable`, which both servers also
 * answer when the provider's own API can't be reached.
 */
sealed interface ProviderLimitProbe {
    data class Card(val card: ProviderLimitCard) : ProviderLimitProbe
    data object Gone : ProviderLimitProbe
    data object Failed : ProviderLimitProbe

    companion object {
        fun from(
            provider: String,
            response: ProviderQuotaResponse,
            fetchedAt: Instant,
            translate: (String) -> String = { it },
            locale: Locale = Locale.getDefault(),
        ): ProviderLimitProbe {
            ProviderLimitCard.from(provider, response, fetchedAt, translate, locale)?.let { return Card(it) }

            return when (response.status?.trim()?.lowercase(Locale.ROOT)) {
                "unsupported", "no_key", "invalid_key" -> Gone
                else -> Failed
            }
        }
    }
}

private val PLACEHOLDER = Regex("%%|%(?:\\d+\\$)?(?:lld|ld|d|@)")

private fun fillTemplate(template: String, vararg arguments: Any?): String {
    var index = 0
    return PLACEHOLDER.replace(template) { match ->
        if (match.value == "%%") "%" else arguments.getOrNull(index++)?.toString().orEmpty()
    }
}

private fun unitText(value: Long, singular: String, plural: String, abbreviation: String, wide: Boolean): String =
    if (wide) "$value ${if (value == 1L) singular else plural}" else "$value$abbreviation"

private fun joinUnits(parts: List<String>, wide: Boolean): String =
    parts.joinToString(if (wide) ", " else " ")
