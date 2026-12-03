package com.uzairansar.hermex.ui.chat

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.Locale

/**
 * iOS 2.2.0 `HermesTurnOutcome.swift` and `HermesTurnOutcomeRow.swift`, ported: which
 * `message.complete` frames produce an outcome, the title each failure earns, when Retry is
 * offered, and which billing links survive.
 */
class HermesTurnOutcomeTest {

    private val now = Instant.parse("2026-03-03T12:00:00Z")

    @Test
    fun anOrdinaryCompletionCarriesNoOutcome() {
        val payload = obj("""{"status":"completed","text":"all done"}""")

        assertNull(HermesTurnOutcome.completion(payload))
        assertNull(HermesTurnOutcome.failure(payload))
    }

    @Test
    fun aFailedTurnCarriesItsErrorAndItsSurface() {
        val payload = obj(
            """
            {"status":"error","text":"rate limited","error":"429 from provider",
             "error_surface":{"layer":"provider","code":"rate_limit","retryable":true,
             "provider":"anthropic","resets_at":${now.epochSecond + 60}}}
            """.trimIndent(),
        )

        val failure = HermesTurnOutcome.failure(payload)

        assertNotNull(failure)
        assertEquals("429 from provider", failure?.error)
        assertEquals("anthropic", failure?.surface?.provider)
        assertEquals(Instant.ofEpochSecond(now.epochSecond + 60), failure?.surface?.resetsAt)
        assertEquals("The model provider is rate-limiting requests", failure?.titleKey)
        assertTrue(failure?.offersRetry == true)
    }

    @Test
    fun theHostsOwnSentenceIsTheTitleWhenItSendsOne() {
        val payload = obj(
            """{"error":"quota","error_surface":{"layer":"provider","code":"rate_limit","message":"Free tier limit reached"}}""",
        )

        assertEquals("Free tier limit reached", HermesTurnOutcome.failure(payload)?.titleKey)
    }

    @Test
    fun aCustomEndpointFailureNamesTheEndpointRatherThanTheProvider() {
        val payload = obj("""{"error":"timeout","error_surface":{"layer":"endpoint","retryable":true}}""")

        assertEquals("Your custom model endpoint did not answer", HermesTurnOutcome.failure(payload)?.titleKey)
    }

    @Test
    fun eachCodeWhoseFixDiffersGetsItsOwnTitle() {
        val titles = mapOf(
            "rate_limit" to "The model provider is rate-limiting requests",
            "upstream_rate_limit" to "The model provider is rate-limiting requests",
            "context_overflow" to "The conversation is too long for this model",
            "payload_too_large" to "The request was too large for this model",
            "model_not_found" to "The model provider does not know this model",
            "content_policy_blocked" to "The model provider refused this request (content policy)",
            "timeout" to "The model provider did not answer in time",
            "overloaded" to "The model provider is overloaded",
            "server_error" to "The model provider had an internal error",
        )

        titles.forEach { (code, title) ->
            val payload = obj("""{"error":"failed","error_surface":{"layer":"provider","code":"$code"}}""")
            assertEquals(code, title, HermesTurnOutcome.failure(payload)?.titleKey)
        }
    }

    @Test
    fun theLayerNamesTheTitleWhenNoCodeDoes() {
        val titles = mapOf(
            "auth" to "The model provider rejected the API key",
            "billing" to "The model provider reports no credit left",
            "streaming" to "The connection to the model provider dropped mid-reply",
            "disk" to "The disk is full, so Hermes could not save the turn",
            "gateway" to "Hermes hit an internal error while running this turn",
            "provider" to "The model provider returned an error",
            "runtime" to "The turn failed",
        )

        titles.forEach { (layer, title) ->
            val payload = obj("""{"error":"failed","error_surface":{"layer":"$layer"}}""")
            assertEquals(layer, title, HermesTurnOutcome.failure(payload)?.titleKey)
        }
        assertEquals("The turn failed", HermesTurnOutcome.failure(obj("""{"error":"failed"}"""))?.titleKey)
    }

    @Test
    fun aBillingFailureReasonAloneFallsBackToTheGenericTitle() {
        // iOS `HermesTurnOutcomeRow.title` switches on `surface.code`/`failureReason`
        // (rate_limit, context_overflow, …) and then on `surface.layer`; a bare
        // `failure_reason: "billing"` is in neither table, so the generic title stands.
        val payload = obj("""{"error":"no credit","failure_reason":"billing"}""")

        assertEquals("The turn failed", HermesTurnOutcome.completion(payload)?.titleKey)
    }

    @Test
    fun onlyAnHttpsBillingPageSurvives() {
        val secure = obj(
            """{"error":"no credit","billing":{"billing_url":"https://console.example.com/billing"}}""",
        )
        val insecure = obj(
            """{"error":"no credit","billing":{"billing_url":"http://console.example.com/billing"}}""",
        )

        assertEquals(
            "https://console.example.com/billing",
            HermesTurnOutcome.completion(secure)?.billingUrl,
        )
        assertNull(HermesTurnOutcome.completion(insecure)?.billingUrl)
    }

    @Test
    fun aWarningWalksThroughASuccessfulTurn() {
        val payload = obj("""{"status":"completed","text":"reply","warning":"Reply shown but not saved."}""")

        val notice = HermesTurnOutcome.completion(payload)

        assertEquals("Reply shown but not saved.", notice?.warning)
        assertNull(HermesTurnOutcome.failure(payload))
    }

    @Test
    fun aResetThatAlreadyPassedIsNotShown() {
        val future = obj("""{"error":"x","error_surface":{"layer":"provider","resets_at":${now.epochSecond + 600}}}""")
        val past = obj("""{"error":"x","error_surface":{"layer":"provider","resets_at":${now.epochSecond - 600}}}""")

        assertEquals(
            "12:10 PM",
            HermesTurnOutcome.failure(future)?.resetTime(now, ZoneOffset.UTC, Locale.US),
        )
        assertNull(HermesTurnOutcome.failure(past)?.resetTime(now, ZoneOffset.UTC, Locale.US))
    }

    @Test
    fun theLineDropsExactlyWhenTheResetArrives() {
        val at = obj("""{"error":"x","error_surface":{"layer":"provider","resets_at":${now.epochSecond}}}""")

        assertNull(HermesTurnOutcome.failure(at)?.resetTime(now, ZoneOffset.UTC, Locale.US))
        assertNull("nothing left to wait for", HermesTurnOutcome.resetWait(now, now))
        assertNull(HermesTurnOutcome.resetWait(now, now.minusSeconds(1)))
        assertNull(HermesTurnOutcome.resetWait(now, null))
        assertEquals(
            Duration.ofSeconds(600),
            HermesTurnOutcome.resetWait(now, now.plusSeconds(600)),
        )
    }

    @Test
    fun aResetTheNextDayKeepsTheDate() {
        val tomorrow = obj(
            """{"error":"x","error_surface":{"layer":"provider","resets_at":${now.epochSecond + 24 * 3_600}}}""",
        )

        val line = HermesTurnOutcome.failure(tomorrow)?.resetTime(now, ZoneOffset.UTC, Locale.US)

        assertTrue(line.orEmpty(), line.orEmpty().endsWith("12:00 PM"))
        assertTrue(line.orEmpty(), line.orEmpty().contains("Mar"))
    }

    @Test
    fun retryFollowsTheHostsVerdictThenRecoverable() {
        val hostSaysYes = obj("""{"error":"x","error_surface":{"layer":"provider","retryable":true}}""")
        val hostSaysNo = obj("""{"error":"x","recoverable":true,"error_surface":{"layer":"provider","retryable":false}}""")
        val noSurface = obj("""{"error":"x","recoverable":true}""")
        val noVerdict = obj("""{"error":"x"}""")

        assertTrue(HermesTurnOutcome.failure(hostSaysYes)?.offersRetry == true)
        assertFalse(HermesTurnOutcome.failure(hostSaysNo)?.offersRetry == true)
        assertTrue(HermesTurnOutcome.failure(noSurface)?.offersRetry == true)
        assertFalse(HermesTurnOutcome.failure(noVerdict)?.offersRetry == true)
    }

    @Test
    fun blankFieldsAreNotContent() {
        // iOS `HermesTurnOutcome.init(complete:)` keeps the outcome whenever `billing`
        // is present (it only guards null); the blank URL and warning are then dropped
        // by `nonEmpty`, so the card stays hidden but the value is not nil.
        val payload = obj(
            """{"status":"completed","error":null,"warning":"   ","billing":{"billing_url":"  "}}""",
        )

        val outcome = HermesTurnOutcome.completion(payload)
        assertNotNull(outcome)
        assertNull(outcome?.billingUrl)
        assertNull(outcome?.warning)
        assertNull(HermesTurnOutcome.failure(obj("""{"error":"   "}"""))?.error)
    }

    private fun obj(json: String): JsonObject =
        kotlinx.serialization.json.Json.parseToJsonElement(json) as JsonObject

    @Test
    fun aPrimitiveError_isNotMistakenForAFailureSurface() {
        val payload = JsonObject(mapOf("error" to JsonPrimitive("boom"), "error_surface" to JsonPrimitive("provider")))

        assertNull(HermesTurnOutcome.failure(payload)?.surface)
        assertEquals("The turn failed", HermesTurnOutcome.failure(payload)?.titleKey)
    }
}
