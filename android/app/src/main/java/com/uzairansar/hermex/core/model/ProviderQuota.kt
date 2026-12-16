package com.uzairansar.hermex.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * `GET /api/provider/quota?provider=<id>` — one provider's subscription limits or prepaid credits
 * (#415/#433, iOS `ProviderQuotaResponse` in `APIClient+ProviderQuota.swift`). Shape verified
 * against upstream `api/providers.py` (`get_provider_quota`, `_serialize_account_usage_snapshot`,
 * `_sanitize_openrouter_quota`).
 *
 * The handler answers with one of two payload families and never fails the request: OAuth-backed
 * providers carry `account_limits` (Codex, Anthropic), OpenRouter carries `quota`, and everything
 * else answers with a non-`available` `status` and both null. `status` values seen live:
 * `available`, `unsupported`, `unavailable`, `no_key`, `invalid_key`. Every field is optional and
 * decoded lossily so a partial or future payload decodes instead of throwing; `pool` — the
 * per-credential breakdown Hermex deliberately does not show — is ignored.
 */
@Serializable
data class ProviderQuotaResponse(
    @Serializable(with = LossyNullableBooleanSerializer::class) val ok: Boolean? = null,
    @Serializable(with = LossyNullableStringSerializer::class) val provider: String? = null,
    @Serializable(with = LossyNullableStringSerializer::class) @SerialName("display_name") val displayName: String? = null,
    @Serializable(with = LossyNullableBooleanSerializer::class) val supported: Boolean? = null,
    @Serializable(with = LossyNullableStringSerializer::class) val status: String? = null,
    @Serializable(with = LossyNullableStringSerializer::class) val label: String? = null,
    @Serializable(with = LossyNullableStringSerializer::class) val message: String? = null,
    val quota: ProviderQuotaCredits? = null,
    @SerialName("account_limits") val accountLimits: ProviderAccountLimits? = null,
)

/**
 * The OpenRouter credits family. All three numbers are null when the key has no spending cap, so a
 * card renders from whichever ones arrived.
 */
@Serializable
data class ProviderQuotaCredits(
    @Serializable(with = LossyNullableDoubleSerializer::class) @SerialName("limit_remaining") val limitRemaining: Double? = null,
    @Serializable(with = LossyNullableDoubleSerializer::class) val usage: Double? = null,
    @Serializable(with = LossyNullableDoubleSerializer::class) val limit: Double? = null,
)

/**
 * The account-limits family (`openai-codex`, `anthropic`). `available` is false whenever upstream
 * attached an `unavailable_reason`, and `windows` is empty when the probe found nothing to report
 * — both hide the card.
 */
@Serializable
data class ProviderAccountLimits(
    @Serializable(with = LossyNullableStringSerializer::class) val plan: String? = null,
    @Serializable(with = LossyNullableStringSerializer::class) val title: String? = null,
    @Serializable(with = LossyNullableBooleanSerializer::class) val available: Boolean? = null,
    @Serializable(with = LossyNullableStringSerializer::class) @SerialName("unavailable_reason") val unavailableReason: String? = null,
    @Serializable(with = LossyNullableStringSerializer::class) @SerialName("fetched_at") val fetchedAt: String? = null,
    val windows: List<ProviderQuotaWindow>? = null,
    val details: List<String>? = null,
)

/**
 * One rate-limit window. `remaining_percent` is null whenever upstream could not read
 * `used_percent`, which is why the bar is optional and the row still shows its label and reset
 * time.
 */
@Serializable
data class ProviderQuotaWindow(
    @Serializable(with = LossyNullableStringSerializer::class) val label: String? = null,
    @Serializable(with = LossyNullableDoubleSerializer::class) @SerialName("used_percent") val usedPercent: Double? = null,
    @Serializable(with = LossyNullableDoubleSerializer::class) @SerialName("remaining_percent") val remainingPercent: Double? = null,
    @Serializable(with = LossyNullableStringSerializer::class) @SerialName("reset_at") val resetAt: String? = null,
    @Serializable(with = LossyNullableStringSerializer::class) val detail: String? = null,
)
