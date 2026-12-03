package com.uzairansar.hermex.transport

import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HermesEventParserTest {
    private fun event(json: String) = HermesFrameCodec.decode(json) as HermesServerFrame.Event

    @Test
    fun aDeltaCarriesItsTextAndSeq() {
        val parsed = HermesEventParser.parse(
            event("""{"method":"event","params":{"type":"message.delta","seq":12,"payload":{"text":"hi"}}}"""),
        )

        assertEquals(HermesEvent.MessageDelta("hi", 12, JsonObject(mapOf("text" to kotlinx.serialization.json.JsonPrimitive("hi")))), parsed)
    }

    @Test
    fun aStartCarriesTheAdmission() {
        val parsed = HermesEventParser.parse(
            event("""{"method":"event","params":{"type":"message.start","admission_id":"adm-1","payload":{}}}"""),
        )

        assertTrue(parsed is HermesEvent.MessageStart)
        assertEquals("adm-1", (parsed as HermesEvent.MessageStart).admissionId)
    }

    @Test
    fun toolEventsKnowWhetherTheyFinished() {
        val start = HermesEventParser.parse(
            event("""{"method":"event","params":{"type":"tool.start","payload":{"name":"web_search"}}}"""),
        ) as HermesEvent.ToolEvent
        val complete = HermesEventParser.parse(
            event("""{"method":"event","params":{"type":"tool.complete","payload":{"name":"web_search"}}}"""),
        ) as HermesEvent.ToolEvent

        assertEquals("web_search", start.name)
        assertFalse(start.completed)
        assertTrue(complete.completed)
    }

    @Test
    fun aWithdrawnAdmissionCompletesWithoutAGeneration() {
        val parsed = HermesEventParser.parse(
            event("""{"method":"event","params":{"type":"message.complete","admission_id":"adm-1","execution_generation":null,"payload":{}}}"""),
        ) as HermesEvent.MessageComplete

        assertEquals("adm-1", parsed.admissionId)
        assertFalse(parsed.hasGeneration)
    }

    @Test
    fun approvalsAndClarificationsAreDistinguished() {
        val approval = HermesEventParser.parse(
            event("""{"method":"event","params":{"type":"approval.request","payload":{"prompt_id":"p1"}}}"""),
        )
        val settled = HermesEventParser.parse(
            event("""{"method":"event","params":{"type":"clarify.settled","payload":{"prompt_id":"p2"}}}"""),
        ) as HermesEvent.PromptSettled

        assertTrue(approval is HermesEvent.PromptRequest)
        assertEquals(HermesEvent.PromptRequest.Kind.Approval, (approval as HermesEvent.PromptRequest).kind)
        assertEquals(HermesEvent.PromptSettled.Kind.Clarify, settled.kind)
        assertEquals("p2", settled.promptId)
    }

    @Test
    fun anErrorKeepsTheHostMessage() {
        val parsed = HermesEventParser.parse(
            event("""{"method":"event","params":{"type":"error","payload":{"message":"model refused"}}}"""),
        ) as HermesEvent.ErrorEvent

        assertEquals("model refused", parsed.message)
    }

    @Test
    fun sessionInfoIsKeptForTheChatsPendingProjection() {
        val parsed = HermesEventParser.parse(
            event(
                """{"method":"event","params":{"type":"session.info",
                   "payload":{"running":false,"pending":[{"status":"queued","admission_id":"adm-1","text":"hi"}]}}}""",
            ),
        ) as HermesEvent.SessionInfo

        assertTrue(parsed.payload["pending"] is kotlinx.serialization.json.JsonArray)
    }

    @Test
    fun anUnknownEventIsKeptRatherThanDropped() {
        val parsed = HermesEventParser.parse(
            event("""{"method":"event","params":{"type":"todo.archived","payload":{"items":[]}}}"""),
        )

        assertTrue(parsed is HermesEvent.Other)
        assertEquals("todo.archived", (parsed as HermesEvent.Other).type)
    }

    @Test
    fun aCancelledRequestNamesItsEnvelopeAndReason() {
        val parsed = HermesEventParser.parse(
            event(
                """{"method":"event","params":{"type":"request.cancel",
                   "payload":{"id":"env-1","method":"approval","reason":"timeout"}}}""",
            ),
        ) as HermesEvent.RequestCancel

        assertEquals("env-1", parsed.id)
        assertEquals("approval", parsed.method)
        assertEquals("timeout", parsed.reason)
    }

    @Test
    fun aCancelWithoutAnEnvelopeIsNotAddressed() {
        val parsed = HermesEventParser.parse(
            event("""{"method":"event","params":{"type":"request.cancel","payload":{"method":"approval"}}}"""),
        )

        assertTrue(parsed is HermesEvent.Other)
    }
}
