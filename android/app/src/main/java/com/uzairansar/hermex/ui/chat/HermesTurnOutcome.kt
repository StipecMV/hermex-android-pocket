package com.uzairansar.hermex.ui.chat

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import java.net.URI
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/**
 * How a Hermes turn ended, read tolerantly from what the host already sends about it
 * (iOS `HermesTurnOutcome.swift`): a failed `message.complete`'s `error` and `error_surface`,
 * plus the billing link and warning only a live `message.complete` carries.
 *
 * Every field is optional, so an older or newer host decodes to whatever it sent.
 * [HermesTurnOutcomeCard] reads it under the turn, in every Hermes chat.
 */
data class HermesTurnOutcome(
    /** The host's raw error text; null on a turn that did not fail. */
    val error: String? = null,
    /** The host's advisory `error_surface`: which layer failed, why, and whether retrying helps. */
    val surface: Surface? = null,
    /** True on every failure the host retains; the retry verdict for a host without a surface. */
    val recoverable: Boolean? = null,
    /** The provider's billing page, only as an `https` URL (`message.complete` only). */
    val billingUrl: String? = null,
    /** The classified reason sent with a billing wall (`message.complete` only). */
    val failureReason: String? = null,
    /**
     * A free-form host warning, such as a reply that was shown but not saved
     * (`message.complete` only). It can arrive on a successful turn.
     */
    val warning: String? = null,
) {
    /** The host's advisory `error_surface`; unknown keys are ignored. */
    data class Surface(
        /** `provider`, `endpoint`, `streaming`, `auth`, `billing`, `gateway`, `disk` or `runtime`. */
        val layer: String? = null,
        /** The failure reason, such as `rate_limit` or `context_overflow`. */
        val code: String? = null,
        val retryable: Boolean? = null,
        val provider: String? = null,
        /** When a rate limit lifts, if the provider said. */
        val resetsAt: Instant? = null,
        /** The host's own sentence for the failure (sent for `free_tier_*` codes). */
        val message: String? = null,
    )

    /**
     * Whether retrying unchanged can help: the host's own verdict, or, from a host that sends no
     * surface, whether it kept the failure as recoverable (iOS `offersRetry`).
     */
    val offersRetry: Boolean get() = surface?.retryable ?: (recoverable == true)

    /**
     * Hermex's title for a failure, as the catalogue's English key (iOS
     * `HermesTurnOutcomeRow.title(for:)`): the host's own sentence when it sends one, then the
     * custom endpoint when that is what failed, then a title for the code where the fix differs,
     * then one for the layer that failed.
     */
    val titleKey: String
        get() {
            surface?.message?.let { return it }
            // The host files a custom or local endpoint's timeout under `endpoint` so the user
            // checks that endpoint, not the provider.
            if (surface?.layer == "endpoint") return "Your custom model endpoint did not answer"
            when (surface?.code ?: failureReason) {
                "rate_limit", "upstream_rate_limit" -> return "The model provider is rate-limiting requests"
                "context_overflow" -> return "The conversation is too long for this model"
                "payload_too_large" -> return "The request was too large for this model"
                "model_not_found" -> return "The model provider does not know this model"
                "content_policy_blocked" -> return "The model provider refused this request (content policy)"
                "timeout" -> return "The model provider did not answer in time"
                "overloaded" -> return "The model provider is overloaded"
                "server_error" -> return "The model provider had an internal error"
            }
            return when (surface?.layer) {
                "auth" -> "The model provider rejected the API key"
                "billing" -> "The model provider reports no credit left"
                "streaming" -> "The connection to the model provider dropped mid-reply"
                "disk" -> "The disk is full, so Hermes could not save the turn"
                "gateway" -> "Hermes hit an internal error while running this turn"
                "provider" -> "The model provider returned an error"
                else -> "The turn failed"
            }
        }

    /**
     * "Limit resets at …" without the sentence around it: the shortened time in the user's
     * locale, with the date when the reset is not today (iOS `resetLine`). Null at or after the
     * reset time, so a stale limit drops as soon as the card redraws against the current time.
     */
    fun resetTime(now: Instant, zone: ZoneId, locale: Locale): String? {
        val resetsAt = surface?.resetsAt?.takeIf { it.isAfter(now) } ?: return null
        val resets = resetsAt.atZone(zone)
        val time = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale).format(resets)
        if (resets.toLocalDate() == now.atZone(zone).toLocalDate()) return time
        val date = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale).format(resets)
        return "$date, $time"
    }

    companion object {
        /**
         * How long the card must wait before [resetsAt] passes, so it can redraw then and let
         * [resetTime] drop the line (iOS re-checks `resetsAt > Date()` on every redraw). Null
         * when there is no reset or it has already passed: nothing left to wait for.
         */
        fun resetWait(now: Instant, resetsAt: Instant?): Duration? {
            val reset = resetsAt ?: return null
            return Duration.between(now, reset).takeIf { !it.isNegative && !it.isZero }
        }

        /**
         * The failure `message.complete` reports: its `error` and `error_surface`. Nil when it
         * carries no error, as after a success or a Stop (iOS `HermesTurnOutcome(inflight:)`).
         */
        fun failure(payload: JsonObject?): HermesTurnOutcome? {
            val fields = payload ?: return null
            if (!fields.hasValue("error")) return null
            return fromFailureFields(fields)
        }

        /**
         * A `message.complete` payload (iOS `HermesTurnOutcome(complete:)`): the failure fields,
         * the billing page and the host's warning. Nil when it carries nothing beyond the reply,
         * which is every ordinary turn.
         */
        fun completion(payload: JsonObject?): HermesTurnOutcome? {
            val fields = payload ?: return null
            val next = fromFailureFields(fields).copy(
                billingUrl = billingUrl(fields),
                failureReason = nonEmpty(fields["failure_reason"]),
                warning = nonEmpty(fields["warning"]),
            )
            if (!fields.hasValue("error") && !fields.hasValue("billing") && next.warning == null) return null
            return next
        }

        /**
         * The failed turn's prompt as the host received it (`inflight.user`), which Retry
         * resends: iOS `HermesChatActivity.readSnapshot` (`:280`) keeps it as `failedPrompt`,
         * trimmed, and nil when it is blank. Null on a snapshot or frame that carries none.
         */
        fun retainedPrompt(payload: JsonObject?): String? = nonEmpty(payload?.get("user"))

        private fun fromFailureFields(fields: JsonObject): HermesTurnOutcome {
            val surface = fields["error_surface"] as? JsonObject
            return HermesTurnOutcome(
                error = nonEmpty(fields["error"]),
                recoverable = (fields["recoverable"] as? JsonPrimitive)?.booleanOrNull,
                surface = surface?.let { inner ->
                    Surface(
                        layer = nonEmpty(inner["layer"]),
                        code = nonEmpty(inner["code"]),
                        retryable = (inner["retryable"] as? JsonPrimitive)?.booleanOrNull,
                        provider = nonEmpty(inner["provider"]),
                        resetsAt = (inner["resets_at"] as? JsonPrimitive)
                            ?.doubleOrNull
                            ?.takeIf { it.isFinite() }
                            ?.let { seconds -> Instant.ofEpochMilli((seconds * 1_000).toLong()) },
                        message = nonEmpty(inner["message"]),
                    )
                },
            )
        }

        private fun billingUrl(fields: JsonObject): String? {
            val text = nonEmpty((fields["billing"] as? JsonObject)?.get("billing_url")) ?: return null
            val uri = runCatching { URI(text) }.getOrNull() ?: return null
            return text.takeIf { uri.scheme?.equals("https", ignoreCase = true) == true }
        }

        /** A key the host sent with something in it; a missing key and a JSON null are the same. */
        private fun JsonObject.hasValue(key: String): Boolean =
            containsKey(key) && this[key] !is JsonNull

        private fun nonEmpty(value: JsonElement?): String? =
            (value as? JsonPrimitive)
                ?.takeIf { it.isString }
                ?.contentOrNull
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
    }
}
