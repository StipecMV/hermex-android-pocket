package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.core.model.ApprovalChoice
import com.uzairansar.hermex.transport.HermesEvent
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HostPromptCoordinatorTest {
    private fun payload(json: String): JsonObject =
        kotlinx.serialization.json.Json.parseToJsonElement(json) as JsonObject

    private fun request(kind: HermesEvent.PromptRequest.Kind, json: String) =
        HermesEvent.PromptRequest(kind, payload(json))

    private fun settled(kind: HermesEvent.PromptSettled.Kind, promptId: String?) =
        HermesEvent.PromptSettled(kind, promptId, if (promptId == null) JsonObject(emptyMap()) else payload("""{"prompt_id":"$promptId"}"""))

    @Test
    fun aCanonicalApprovalIsKeyedByPromptId() {
        val event = request(
            HermesEvent.PromptRequest.Kind.Approval,
            """{"prompt_id":"p-1","execution_generation":2,"title":"Shell",
               "body":"Run a destructive command","command":"rm -rf build"}""",
        )
        val prompt = requireNotNull(HostPrompts.request(event))

        assertEquals("p-1", prompt.promptId)
        assertEquals(HostPromptKind.Approval, prompt.kind)
        assertTrue(prompt.canonical)
        assertEquals("Shell", prompt.title)
        assertEquals("Run a destructive command", prompt.body)
        assertEquals("p-1", prompt.pendingApproval.normalizedApprovalId)

        val params = HostPrompts.approvalParams("s-1", prompt, ApprovalChoice.Once)
        assertEquals(JsonPrimitive("p-1"), params["prompt_id"])
        assertNull(params["request_id"])
        assertEquals(JsonPrimitive("once"), params["choice"])
        assertEquals(JsonPrimitive("s-1"), params["session_id"])
        // #684: the canonical answer carries the prompt's execution generation.
        assertEquals(JsonPrimitive(2), params["execution_generation"])
    }

    @Test
    fun aSandboxApprovalCarriesItsTargetAndDropsSession() {
        val prompt = requireNotNull(
            HostPrompts.request(
                request(
                    HermesEvent.PromptRequest.Kind.Approval,
                    """{"prompt_id":"p-2","kind":"network","host":"api.example","label":"",
                       "risk":"Sends a request.","choices":["once","session","always","deny"]}""",
                ),
            ),
        )

        assertEquals(
            com.uzairansar.hermex.ui.bots.BotApprovalRequest.Target.Site("api.example"),
            prompt.target,
        )
        assertEquals("Sends a request.", prompt.risk)
        assertEquals(listOf("once", "always", "deny"), prompt.choices)
        assertNull(prompt.scopeLine)
    }

    @Test
    fun aLegacyApprovalKeepsItsRequestId() {
        val event = request(
            HermesEvent.PromptRequest.Kind.Approval,
            """{"request_id":"req-9","description":"Write a file","command":"touch out.txt"}""",
        )
        val prompt = requireNotNull(HostPrompts.request(event))

        assertEquals("req-9", prompt.promptId)
        assertFalse(prompt.canonical)
        assertEquals("Write a file", prompt.pendingApproval.description)

        val params = HostPrompts.approvalParams("s-1", prompt, ApprovalChoice.Deny)
        assertEquals(JsonPrimitive("req-9"), params["request_id"])
        assertNull(params["prompt_id"])
        assertEquals(JsonPrimitive("deny"), params["choice"])
    }

    @Test
    fun aCanonicalClarifyAnswersWithPromptId() {
        val prompt = requireNotNull(
            HostPrompts.request(
                request(
                    HermesEvent.PromptRequest.Kind.Clarify,
                    """{"prompt_id":"c-1","execution_generation":3,"question":"Which branch?","choices":["main","dev"]}""",
                ),
            ),
        )

        assertEquals("Which branch?", prompt.body)
        assertEquals(listOf("main", "dev"), prompt.choices)
        val params = requireNotNull(HostPrompts.clarifyParams("s-1", prompt, "  dev  "))
        assertEquals(JsonPrimitive("c-1"), params["prompt_id"])
        assertEquals(JsonPrimitive("dev"), params["answer"])
        assertEquals(JsonPrimitive("s-1"), params["session_id"])
        assertNull(params["request_id"])
        assertEquals(JsonPrimitive(3), params["execution_generation"])
    }

    @Test
    fun aLegacyClarifyHasNoCanonicalAnswer() {
        val prompt = requireNotNull(
            HostPrompts.request(
                request(
                    HermesEvent.PromptRequest.Kind.Clarify,
                    """{"request_id":"req-1","question":"Which branch?"}""",
                ),
            ),
        )

        assertNull(HostPrompts.clarifyParams("s-1", prompt, "dev"))
    }

    @Test
    fun aPromptWithoutAnIdCannotBeAnswered() {
        assertNull(HostPrompts.request(request(HermesEvent.PromptRequest.Kind.Approval, """{"title":"Shell"}""")))
    }

    @Test
    fun aSettledEventClearsThePromptOnScreen() {
        val slot = HostPromptSlot()
        slot.receive(
            request(
                HermesEvent.PromptRequest.Kind.Approval,
                """{"prompt_id":"p-1","description":"Write a file"}""",
            ),
        )
        assertEquals("p-1", slot.pending?.promptId)

        assertTrue(slot.settle(settled(HermesEvent.PromptSettled.Kind.Approval, "p-1")))
        assertNull(slot.pending)
    }

    @Test
    fun aSettlementForAnotherPromptLeavesThisOneOnScreen() {
        val slot = HostPromptSlot()
        slot.receive(
            request(
                HermesEvent.PromptRequest.Kind.Approval,
                """{"prompt_id":"p-1","description":"Write a file"}""",
            ),
        )

        assertFalse(slot.settle(settled(HermesEvent.PromptSettled.Kind.Approval, "p-2")))
        assertEquals("p-1", slot.pending?.promptId)

        // A clarification settling says nothing about the approval that is on screen.
        assertFalse(slot.settle(settled(HermesEvent.PromptSettled.Kind.Clarify, "p-1")))
        assertEquals("p-1", slot.pending?.promptId)

        // A settlement that names no id clears the kind it settles.
        assertTrue(slot.settle(settled(HermesEvent.PromptSettled.Kind.Approval, null)))
        assertNull(slot.pending)
    }

    @Test
    fun aSettlementWithNoPromptOnScreenChangesNothing() {
        val slot = HostPromptSlot()

        assertFalse(slot.settle(settled(HermesEvent.PromptSettled.Kind.Clarify, "c-1")))
        assertNull(slot.pending)
    }

    private fun cancel(method: String, reason: String?): HermesEvent.RequestCancel =
        HermesEvent.RequestCancel(
            id = "env-1",
            method = method,
            reason = reason,
            payload = JsonObject(emptyMap()),
        )

    @Test
    fun aWithdrawnApprovalLeavesANoteInItsSlot() {
        val slot = HostPromptSlot()
        slot.receive(
            request(
                HermesEvent.PromptRequest.Kind.Approval,
                """{"prompt_id":"p-1","description":"Write a file"}""",
            ),
        )

        val outcome = slot.withdraw(cancel("approval", "timeout"))
        val note = requireNotNull(outcome.note)

        assertTrue(outcome.cleared)
        assertNull(slot.pending)
        assertEquals(RequestWithdrawal.Family.Approval, note.family)
        assertEquals(RequestWithdrawal.Reason.Timeout, note.reason)
        assertEquals(note, slot.withdrawal)
    }

    @Test
    fun aCancelForAnotherKindLeavesTheCardAlone() {
        val slot = HostPromptSlot()
        slot.receive(
            request(
                HermesEvent.PromptRequest.Kind.Approval,
                """{"prompt_id":"p-1","description":"Write a file"}""",
            ),
        )

        val outcome = slot.withdraw(cancel("clarify", "timeout"))
        assertFalse(outcome.cleared)
        assertNull(outcome.note)
        assertEquals("p-1", slot.pending?.promptId)
        assertNull(slot.withdrawal)
    }

    @Test
    fun aCancelWithNoCardOnScreenStaysSilent() {
        val slot = HostPromptSlot()

        val outcome = slot.withdraw(cancel("approval", "timeout"))
        assertFalse(outcome.cleared)
        assertNull(outcome.note)
        assertNull(slot.withdrawal)
    }

    @Test
    fun aStopOfOurOwnLeavesNoNote() {
        val slot = HostPromptSlot()
        slot.receive(
            request(
                HermesEvent.PromptRequest.Kind.Clarify,
                """{"prompt_id":"c-1","question":"Which branch?"}""",
            ),
        )

        val outcome = slot.withdraw(cancel("clarify", "interrupted"), isStoppingHere = true)

        // #679: the prompt is gone even though our own Stop leaves no note (the caller must
        // still drop the card, not treat the missing note as "nothing happened").
        assertTrue(outcome.cleared)
        assertNull(outcome.note)
        assertNull(slot.pending)
        assertNull(slot.withdrawal)
    }

    @Test
    fun aResolvedCancelOrALiveRequestClearsTheNote() {
        val slot = HostPromptSlot()
        slot.receive(
            request(
                HermesEvent.PromptRequest.Kind.Approval,
                """{"prompt_id":"p-1","description":"Write a file"}""",
            ),
        )
        slot.withdraw(cancel("approval", "timeout"))
        assertEquals(RequestWithdrawal.Reason.Timeout, slot.withdrawal?.reason)

        // A cancel that matches no card on screen is not the note's business, so it stays
        // (iOS only writes the slot when the cancelled envelope was the one shown).
        assertNull(slot.withdraw(cancel("approval", "resolved")).note)
        assertEquals(RequestWithdrawal.Reason.Timeout, slot.withdrawal?.reason)

        slot.receive(
            request(
                HermesEvent.PromptRequest.Kind.Approval,
                """{"prompt_id":"p-2","description":"Write another file"}""",
            ),
        )
        assertNull(slot.withdrawal)
    }

    @Test
    fun theHostAcceptingAPromptRetiresTheNote() {
        val slot = HostPromptSlot()
        slot.receive(
            request(
                HermesEvent.PromptRequest.Kind.Approval,
                """{"prompt_id":"p-1","description":"Write a file"}""",
            ),
        )
        slot.withdraw(cancel("approval", "timeout"))

        slot.promptAccepted()

        assertNull(slot.withdrawal)
    }

    /** #703: a skipped clarify keeps the canonical envelope with an empty answer. */
    @Test
    fun clarifySkipParamsCarriesAnEmptyAnswerAndTheGeneration() {
        val prompt = HostPrompt(
            promptId = "prompt-7",
            kind = HostPromptKind.Clarify,
            canonical = true,
            title = null,
            body = "Which branch?",
            command = null,
            choices = emptyList(),
            pendingCount = 1,
            executionGeneration = 4,
        )

        val params = HostPrompts.clarifySkipParams("session-1", prompt)

        assertEquals(
            buildJsonObject {
                put("session_id", "session-1")
                put("prompt_id", "prompt-7")
                put("answer", "")
                put("execution_generation", 4)
            },
            params,
        )
        assertNull("a non-canonical prompt has no canonical envelope to skip", HostPrompts.clarifySkipParams("session-1", prompt.copy(canonical = false)))
    }
}
