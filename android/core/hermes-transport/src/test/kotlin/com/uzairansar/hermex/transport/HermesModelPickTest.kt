package com.uzairansar.hermex.transport

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The model/provider pick a Hermes host takes as the fenced `session.mutate {operation: "model"}`
 * (#563), pinned to iOS `HermesCall.SessionMutation.Operation.model` (`HermesCall.swift:183-187`)
 * and hermes-agent 1.0.6 (`persistence/authority/runtime.py::_parse_model`,
 * `gateway/session_mutation_model.py`).
 */
class HermesModelPickTest {
    private val fence = HermesSessionFence(
        profile = "personal",
        sessionId = "local-abc",
        requestId = "req-1",
        revision = 7,
        generation = 2,
    )

    @Test
    fun thePickIsAFencedSessionMutateWithTheModelAndProvider() {
        val request = HermesModelPick.mutate(fence, modelId = "gpt-5", provider = "openai")

        assertEquals("session.mutate", request.method)
        assertEquals(
            """{"profile":"personal","session_id":"local-abc","request_id":"req-1","expected_revision":7,""" +
                """"operation":"model","payload":{"model":"gpt-5","provider":"openai"},"expected_generation":2}""",
            request.params.toString(),
        )
    }

    @Test
    fun noLegacyConfigSetIsEverBuilt() {
        val request = HermesModelPick.mutate(fence, modelId = "gpt-5", provider = "openai")

        assertFalse(request.method == HermesMethod.ConfigSet)
        assertFalse(request.params.toString().contains("--provider"))
        assertFalse(request.params.toString().contains("--session"))
        assertEquals("model", request.params["operation"]?.jsonPrimitive?.content)
    }

    @Test
    fun aConfirmationTokenTravelsInThePayloadWhenTheHostAsked() {
        val request = HermesModelPick.mutate(fence, modelId = "gpt-5", provider = "openai", confirm = "tok-9")

        assertEquals(
            """{"model":"gpt-5","provider":"openai","confirm":"tok-9"}""",
            request.params["payload"].toString(),
        )
        assertEquals(
            """{"model":"gpt-5","provider":"openai"}""",
            HermesModelPick.payload("gpt-5", "openai", confirm = " ").toString(),
        )
        assertEquals(
            """{"model":"gpt-5","provider":"openai","reasoning":"high"}""",
            HermesModelPick.payload("gpt-5", "openai", reasoning = "high").toString(),
        )
    }

    @Test
    fun aRevisionConflictRetriesOnceUnderTheHostsFreshFenceAndANewRequestId() {
        val retry = HermesModelPick.retryFence(fence, "revision_conflict", revision = 9, executionGeneration = 3)

        assertEquals(9, retry?.revision)
        assertEquals(3, retry?.generation)
        assertTrue(retry?.requestId != fence.requestId)
        assertEquals("personal", retry?.profile)
        assertEquals("local-abc", retry?.sessionId)

        val generation = HermesModelPick.retryFence(fence, "stale_generation", revision = null, executionGeneration = 4)
        assertEquals(7, generation?.revision)
        assertEquals(4, generation?.generation)
    }

    @Test
    fun anAdmissionConflictRetriesWithANewRequestIdUnderTheSameFence() {
        val retry = HermesModelPick.retryFence(fence, "admission_conflict", revision = null, executionGeneration = null)

        assertEquals(fence.revision, retry?.revision)
        assertEquals(fence.generation, retry?.generation)
        assertTrue(retry?.requestId != fence.requestId)
    }

    @Test
    fun aRefusalNoRetryCanAnswerStaysRefused() {
        assertNull(HermesModelPick.retryFence(fence, "revision_conflict", revision = null, executionGeneration = null))
        assertNull(HermesModelPick.retryFence(fence, "session_busy", revision = 9, executionGeneration = 3))
        assertNull(HermesModelPick.retryFence(fence, "invalid_params", revision = 9, executionGeneration = 3))
        assertNull(HermesModelPick.retryFence(fence, null, revision = 9, executionGeneration = 3))
    }

    @Test
    fun theConfirmationAskCarriesTheHostsOwnWords() {
        val ask = Json.parseToJsonElement(
            """{"status":"confirmation_required","confirm":"tok","confirm_message":"This model costs more."}""",
        ).jsonObject

        assertEquals("This model costs more.", HermesModelPick.confirmationMessage(ask))
        assertEquals(
            "Confirm this model change on the host.",
            HermesModelPick.confirmationMessage(
                Json.parseToJsonElement("""{"status":"confirmation_required"}""").jsonObject,
            ),
        )
        assertNull(HermesModelPick.confirmationMessage(Json.parseToJsonElement("""{"status":"deferred"}""").jsonObject))
        assertNull(HermesModelPick.confirmationMessage(Json.parseToJsonElement("""{"format":"x"}""").jsonObject))
    }

    @Test
    fun theReceiptNamesTheResolvedModelAndADeferredPickIsStillAModelReply() {
        val committed = Json.parseToJsonElement("""{"operation":"model","model":"gpt-5","revision":8}""").jsonObject
        val deferred = Json.parseToJsonElement("""{"operation":"model","status":"deferred","model":"gpt-5"}""").jsonObject
        val other = Json.parseToJsonElement("""{"operation":"reasoning","revision":8}""").jsonObject

        assertEquals("gpt-5", HermesModelPick.resolvedModel(committed, "requested"))
        assertEquals("gpt-5", HermesModelPick.resolvedModel(deferred, "requested"))
        assertEquals("requested", HermesModelPick.resolvedModel(Json.parseToJsonElement("""{"operation":"model"}""").jsonObject, "requested"))
        assertTrue(HermesModelPick.isModelReply(committed))
        assertTrue(HermesModelPick.isModelReply(deferred))
        assertTrue("a receipt that names no operation is still accepted", HermesModelPick.isModelReply(Json.parseToJsonElement("""{"model":"gpt-5"}""").jsonObject))
        assertFalse(HermesModelPick.isModelReply(other))
    }

    @Test
    fun aRefusalShowsFriendlyCopyAndNeverTheRawWireReason() {
        val busy = HermesModelPick.failureMessage(code = 4001, reason = "session_busy")
        assertEquals("This chat is still responding. Try again when it finishes.", busy)

        val changed = HermesModelPick.failureMessage(code = 4001, reason = "revision_conflict")
        assertEquals("This chat changed on the server. Reopen it and try again.", changed)
        assertEquals(changed, HermesModelPick.failureMessage(code = 4001, reason = "admission_conflict"))

        val legacy = HermesModelPick.failureMessage(code = 4001, reason = "use_session_mutation_model")
        assertFalse(legacy, legacy.contains("use_session_mutation_model"))
        assertEquals("Update the host or the app to change models.", legacy)

        assertEquals("The host's words.", HermesModelPick.failureMessage(code = 4001, reason = "invalid_params", detail = "The host's words."))
        assertEquals("Could not switch models.", HermesModelPick.failureMessage(code = 500, reason = "internal_error"))
    }
}
