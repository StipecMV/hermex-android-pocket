package com.uzairansar.hermex.providerlimits

import com.uzairansar.hermex.core.model.ProviderQuotaResponse
import com.uzairansar.hermex.core.model.ProviderSummary
import com.uzairansar.hermex.core.model.ProvidersResponse
import com.uzairansar.hermex.core.network.HermesJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.util.Locale

/**
 * The Usage screen's provider limit cards (#415/#433): the pure presentation helpers, the card
 * builder, the provider selection rule and the probe classification, ported from iOS
 * `ProviderLimitCardTests.swift`. Every time-sensitive assertion passes an explicit `now` and an
 * explicit locale, so nothing here depends on the clock or the runner's region.
 */
class ProviderLimitsTest {
    private val enUS = Locale.US

    // MARK: - Pure helpers

    @Test
    fun `reset countdown across minutes hours days and the past`() {
        val now = Instant.ofEpochSecond(1_800_000_000)

        assertEquals(
            "Resets in 4h 59m",
            providerLimitResetText(now.plusSeconds(4 * 3600L + 59 * 60L), now, locale = enUS),
        )
        assertEquals(
            "Resets in 23h 35m",
            providerLimitResetText(now.plusSeconds(23 * 3600L + 35 * 60L), now, locale = enUS),
        )
        assertEquals("Resets in 45m", providerLimitResetText(now.plusSeconds(45 * 60L), now, locale = enUS))
        assertEquals("Resets in 1d 3h", providerLimitResetText(now.plusSeconds(27 * 3600L), now, locale = enUS))
        assertEquals(
            "Resets in 4 hours, 59 minutes",
            providerLimitResetText(now.plusSeconds(4 * 3600L + 59 * 60L), now, wide = true, locale = enUS),
        )
        // Past, and inside the last minute, both read as imminent rather than counting down to
        // zero or going negative.
        assertEquals("Resets soon", providerLimitResetText(now.minusSeconds(60), now, locale = enUS))
        assertEquals("Resets soon", providerLimitResetText(now.plusSeconds(30), now, locale = enUS))
        assertNull(providerLimitResetText(null, now, locale = enUS))
    }

    @Test
    fun `updated footer reads one abbreviated unit`() {
        val now = Instant.ofEpochSecond(1_800_000_000)

        assertEquals("Updated 41 sec ago", providerLimitUpdatedText(now.minusSeconds(41), now, locale = enUS))
        assertEquals("Updated 2 hr ago", providerLimitUpdatedText(now.minusSeconds(2 * 3600), now, locale = enUS))
        assertEquals("Updated 3 min ago", providerLimitUpdatedText(now.minusSeconds(3 * 60), now, locale = enUS))
        assertNull(providerLimitUpdatedText(null, now, locale = enUS))
    }

    @Test
    fun `tint tiers at the thresholds`() {
        assertEquals(ProviderLimitTint.Normal, providerLimitTint(null))
        assertEquals(ProviderLimitTint.Normal, providerLimitTint(26.0))
        assertEquals(ProviderLimitTint.Warning, providerLimitTint(25.0))
        assertEquals(ProviderLimitTint.Warning, providerLimitTint(11.0))
        assertEquals(ProviderLimitTint.Critical, providerLimitTint(10.0))
        assertEquals(ProviderLimitTint.Critical, providerLimitTint(0.0))
    }

    @Test
    fun `percent left rounds and clamps out of range values`() {
        assertEquals("2% left", providerLimitPercentLeftText(2.0))
        assertEquals("2% left", providerLimitPercentLeftText(2.4))
        assertEquals("0% left", providerLimitPercentLeftText(-3.0))
        assertEquals("100% left", providerLimitPercentLeftText(120.0))
        assertEquals(0.02, providerLimitFraction(2.0), 0.0001)
        assertEquals(0.0, providerLimitFraction(-4.0), 0.0001)
        assertEquals(1.0, providerLimitFraction(140.0), 0.0001)
    }

    @Test
    fun `costs are USD with four digits only under a cent`() {
        assertEquals("$0.00", usageFormattedCost(0.0, enUS))
        assertEquals("$10.00", usageFormattedCost(10.0, enUS))
        assertEquals("$0.0012", usageFormattedCost(0.0012, enUS))
        assertEquals("$0.03", usageFormattedCost(0.0296785, enUS))
        assertEquals("$0.00 left", providerLimitAmountLeftText(0.0, enUS))
    }

    @Test
    fun `parses both upstream timestamp shapes`() {
        assertEquals(Instant.ofEpochSecond(1_788_681_341), providerQuotaDate("2026-09-06T07:55:41Z"))
        val fractional = assertNotNullInstant("2026-09-06T02:56:37.848820Z")
        assertEquals(1_788_663_397L, fractional.epochSecond)
        assertNull(providerQuotaDate(null))
        assertNull(providerQuotaDate("   "))
        assertNull(providerQuotaDate("not a date"))
    }

    // MARK: - Card building

    @Test
    fun `account limits card keeps windows in order`() {
        val response = decodeQuota(codexPayload)
        val card = notNull(ProviderLimitCard.from("openai-codex", response, Instant.now(), locale = enUS))

        assertEquals("OpenAI Codex", card.title)
        assertEquals("Plus", card.plan)
        assertEquals(listOf("Session", "Weekly"), card.rows.map { it.label })
        assertEquals(listOf("100% left", "2% left"), card.rows.map { it.amount })
        assertEquals(0.02, card.rows[1].fraction ?: 0.0, 0.0001)
        assertEquals(providerQuotaDate("2026-09-06T07:55:41Z"), card.rows[0].resetAt)
        // The account payload carries its own timestamp; the client's is unused.
        assertEquals(providerQuotaDate("2026-09-06T02:56:37.848820Z"), card.updatedAt)
    }

    @Test
    fun `window without remaining percent keeps its reset line but loses the bar`() {
        val response = decodeQuota(
            """
            {
              "status": "available", "display_name": "Anthropic",
              "account_limits": {
                "available": true, "fetched_at": "2026-09-06T02:56:37Z",
                "windows": [
                  {"label": "Weekly", "used_percent": null, "remaining_percent": null, "reset_at": "2026-09-07T02:28:47Z"}
                ]
              }
            }
            """.trimIndent(),
        )

        val row = notNull(ProviderLimitCard.from("anthropic", response, Instant.now(), locale = enUS)?.rows?.first())

        assertEquals("Weekly", row.label)
        assertNull(row.amount)
        assertNull(row.fraction)
        assertNull(row.remainingPercent)
        assertNotNull(row.resetAt)
    }

    @Test
    fun `credits card uses the client fetch time and ratio bar`() {
        val fetchedAt = Instant.ofEpochSecond(1_800_000_000)
        val response = decodeQuota(openRouterPayload)
        val card = notNull(ProviderLimitCard.from("openrouter", response, fetchedAt, locale = enUS))

        assertEquals("OpenRouter", card.title)
        assertNull(card.plan)
        assertEquals(fetchedAt, card.updatedAt)

        val row = notNull(card.rows.firstOrNull())
        assertEquals("Credits", row.label)
        assertEquals(providerLimitAmountLeftText(0.0, enUS), row.amount)
        assertEquals(0.0, row.fraction ?: -1.0, 0.0001)
        assertEquals(ProviderLimitTint.Critical, providerLimitTint(row.remainingPercent))
        assertTrue(row.note?.contains(usageFormattedCost(10.0, enUS)) == true)
    }

    @Test
    fun `uncapped credits show usage without a bar`() {
        val response = decodeQuota(
            """{"status":"available","display_name":"OpenRouter","quota":{"limit_remaining":null,"usage":4.5,"limit":null}}""",
        )

        val row = notNull(ProviderLimitCard.from("openrouter", response, Instant.now(), locale = enUS)?.rows?.first())

        assertNull(row.amount)
        assertNull(row.fraction)
        assertEquals("${usageFormattedCost(4.5, enUS)} used", row.note)
    }

    @Test
    fun `non renderable payloads produce no card`() {
        val cases = listOf(
            """{"status": "unsupported", "supported": false, "display_name": "OpenCode Free"}""",
            """{"status": "unavailable", "display_name": "Anthropic", "account_limits": null}""",
            """{"status": "no_key", "display_name": "OpenRouter", "quota": null}""",
            """{"status": "invalid_key", "display_name": "OpenRouter", "quota": null}""",
            // Available, but with nothing worth drawing.
            """{"status": "available", "display_name": "Anthropic", "account_limits": {"available": true, "windows": []}}""",
            """{"status": "available", "display_name": "OpenRouter", "quota": {"limit_remaining": null, "usage": null, "limit": null}}""",
        )

        for (json in cases) {
            val response = decodeQuota(json)
            assertNull(json, ProviderLimitCard.from("p", response, Instant.now(), locale = enUS))
        }
    }

    // MARK: - Selection rule

    @Test
    fun `selection keeps active provider first and only keyed candidates`() {
        val selection = providerQuotaSelection(
            ProvidersResponse(
                providers = listOf(
                    ProviderSummary(id = "opencode-free", hasKey = false),
                    ProviderSummary(id = "openai-codex", hasKey = true),
                    ProviderSummary(id = "openrouter", hasKey = true),
                    ProviderSummary(id = "anthropic", hasKey = false),
                ),
                activeProvider = "opencode-free",
            ),
        )

        assertEquals(listOf("openai-codex", "openrouter"), selection)
    }

    @Test
    fun `selection does not duplicate an active candidate`() {
        val selection = providerQuotaSelection(
            ProvidersResponse(
                providers = listOf(
                    ProviderSummary(id = "openai-codex", hasKey = true),
                    ProviderSummary(id = "openrouter", hasKey = true),
                ),
                activeProvider = "OpenAI-Codex",
            ),
        )

        assertEquals(listOf("openai-codex", "openrouter"), selection)
    }

    @Test
    fun `selection always probes the keyed active provider`() {
        val selection = providerQuotaSelection(
            ProvidersResponse(
                providers = listOf(
                    ProviderSummary(id = "openai", hasKey = true),
                    ProviderSummary(id = "anthropic", hasKey = true),
                ),
                activeProvider = "openai",
            ),
        )

        assertEquals(listOf("openai", "anthropic"), selection)
    }

    // MARK: - Probe classification and tolerant decoding

    @Test
    fun `probe calls unsupported statuses gone and unavailable failed`() {
        val fetchedAt = Instant.now()
        assertTrue(ProviderLimitProbe.from("p", decodeQuota("""{"status":"unsupported"}"""), fetchedAt) is ProviderLimitProbe.Gone)
        assertTrue(ProviderLimitProbe.from("p", decodeQuota("""{"status":"no_key"}"""), fetchedAt) is ProviderLimitProbe.Gone)
        assertTrue(ProviderLimitProbe.from("p", decodeQuota("""{"status":"invalid_key"}"""), fetchedAt) is ProviderLimitProbe.Gone)
        assertTrue(ProviderLimitProbe.from("p", decodeQuota("""{"status":"unavailable"}"""), fetchedAt) is ProviderLimitProbe.Failed)
        assertTrue(ProviderLimitProbe.from("p", decodeQuota("""{}"""), fetchedAt) is ProviderLimitProbe.Failed)
        assertTrue(
            ProviderLimitProbe.from("openrouter", decodeQuota(openRouterPayload), fetchedAt, locale = enUS) is ProviderLimitProbe.Card,
        )
    }

    @Test
    fun `unknown fields and string numbers decode without throwing`() {
        val response = decodeQuota(
            """
            {
              "status": "available", "display_name": "OpenRouter", "future_field": {"nested": true},
              "quota": {"limit_remaining": "0", "usage": "4.5", "limit": "10"}
            }
            """.trimIndent(),
        )

        assertEquals("available", response.status)
        assertEquals(0.0, response.quota?.limitRemaining ?: -1.0, 0.0001)
        assertEquals(4.5, response.quota?.usage ?: -1.0, 0.0001)
        assertNotNull(ProviderLimitCard.from("openrouter", response, Instant.now(), locale = enUS))
        assertFalse(response.accountLimits != null)
    }

    private fun <T> notNull(value: T?, message: String = "expected non-null"): T = value ?: throw AssertionError(message)

    private fun assertNotNullInstant(raw: String): Instant =
        providerQuotaDate(raw) ?: throw AssertionError("expected $raw to parse")

    private fun decodeQuota(json: String): ProviderQuotaResponse =
        HermesJson.decodeFromString(ProviderQuotaResponse.serializer(), json)

    private companion object {
        val codexPayload = """
            {
              "ok": true, "provider": "openai-codex", "display_name": "OpenAI Codex",
              "supported": true, "status": "available", "label": "Account limits", "quota": null,
              "account_limits": {
                "plan": "Plus", "title": "Account limits", "available": true, "unavailable_reason": null,
                "fetched_at": "2026-09-06T02:56:37.848820Z",
                "windows": [
                  {"label": "Session", "used_percent": 0.0, "remaining_percent": 100.0, "reset_at": "2026-09-06T07:55:41Z", "detail": "Best of 1 available credentials"},
                  {"label": "Weekly",  "used_percent": 98.0, "remaining_percent": 2.0,  "reset_at": "2026-09-07T02:28:47Z", "detail": null}
                ],
                "details": ["1/1 credentials available", "Plans: Plus"],
                "pool": { "total_credentials": 1, "queried_credentials": 0 }
              },
              "message": "OpenAI Codex account limits loaded."
            }
        """.trimIndent()

        val openRouterPayload = """
            {
              "ok": true, "provider": "openrouter", "display_name": "OpenRouter",
              "supported": true, "status": "available", "label": "OpenRouter credits",
              "quota": {"limit_remaining": 0, "usage": 10.0296785, "limit": 10},
              "message": "OpenRouter quota status loaded."
            }
        """.trimIndent()
    }
}
