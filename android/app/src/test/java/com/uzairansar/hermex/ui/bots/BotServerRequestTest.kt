package com.uzairansar.hermex.ui.bots

import com.uzairansar.hermex.transport.HermesServerFrame
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Classifying a server→client request by its method, the way iOS `BotServerRequest.init`
 * does (`Features/Bots/BotPendingRequest.swift:39-73`, issue #223).
 *
 * The method vocabulary is the host's, never a response method invented here: `sudo` and
 * `secret` raise the credential card, the Desktop-task methods raise the wait card, and
 * `connector`, `mcp` and anything unknown produce no card at all.
 */
class BotServerRequestTest {
    private fun params(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private fun request(method: String, id: String = "req-1", params: JsonObject = params("""{"session_id":"s-1"}""")) =
        BotServerRequest.from(HermesServerFrame.ServerRequest(id = id, method = method, params = params))

    @Test
    fun sudoRaisesTheCredentialCardKeyedByTheEnvelopeId() {
        val pending = request("sudo", id = "sudo-9")?.pending

        assertTrue(pending is BotPendingRequest.Credential)
        val credential = (pending as BotPendingRequest.Credential).credential
        assertEquals(BotCredentialRequest.Kind.Sudo, credential.kind)
        assertEquals("sudo-9", credential.requestId)
        assertNull(credential.envVar)
        assertNull(credential.prompt)
        assertTrue(credential.detail.orEmpty().isNotEmpty())
        assertTrue(credential.handling.orEmpty().isNotEmpty())
        assertEquals("Administrator password needed", credential.kind.title)
    }

    @Test
    fun secretCarriesTheEnvVarAndTheHostsOwnPrompt() {
        val pending = request(
            "secret",
            id = "sec-2",
            params = params("""{"session_id":"s-1","env_var":"OPENAI_API_KEY","prompt":"Paste the key"}"""),
        )?.pending as BotPendingRequest.Credential

        assertEquals(BotCredentialRequest.Kind.Secret, secret(pending).kind)
        assertEquals("OPENAI_API_KEY", secret(pending).envVar)
        assertEquals("Paste the key", secret(pending).prompt)
        assertEquals("sec-2", secret(pending).requestId)
    }

    /** A Desktop task is unanswerable by design: the card reports the wait and offers Stop. */
    @Test
    fun desktopTaskMethodsRaiseTheWaitCard() {
        listOf(
            "tour",
            "terminal.read",
            "window.read",
            "preview.read",
            "preview.act",
        ).forEach { method ->
            val pending = request(method, id = "task-1")?.pending

            assertTrue("$method raises a Desktop-task card", pending is BotPendingRequest.DesktopTask)
            val task = (pending as BotPendingRequest.DesktopTask).task
            assertEquals(BotDesktopTaskRequest.Kind.fromWire(method), task.kind)
            assertEquals("task-1", task.requestId)
            // The wire names no subject: a card read without a surface reads as `.bot`.
            assertEquals(BotDesktopTaskRequest.Subject.Bot, task.subject)
            assertFalse(pending.isAnswerable)
        }
    }

    /**
     * `connector` and `mcp` are a connection operation carried elsewhere in iOS, not a
     * server request: the frame is classified, its `pending` is nil, and nobody answers it.
     */
    @Test
    fun connectorAndMcpHaveNoCard() {
        assertEquals(null, request("connector")?.pending)
        assertEquals(null, request("mcp")?.pending)
    }

    /**
     * `mcp.setup` is not a Desktop task in iOS 2.2.0 (`BotPendingRequest.swift:311-346`); it
     * was invented in the port, and no host method raises a card for it (issue #243).
     */
    @Test
    fun mcpSetupIsNotADesktopTask() {
        assertNull(request("mcp.setup")?.pending)
        assertNull(BotDesktopTaskRequest.Kind.fromWire("mcp.setup"))
        assertEquals(
            listOf("tour", "terminal.read", "window.read", "preview.read", "preview.act"),
            BotDesktopTaskRequest.Kind.entries.map { it.wire },
        )
    }

    @Test
    fun anUnknownMethodHasNoCard() {
        assertEquals(null, request("vault.unlock")?.pending)
        assertEquals(null, request("sudo.respond")?.pending)
    }

    /** iOS keys a server request's question by the envelope id, which its payload omits. */
    @Test
    fun clarifyIsKeyedByTheEnvelopeId() {
        val pending = request(
            "clarify",
            id = "clr-7",
            params = params("""{"session_id":"s-1","question":"Which mailbox first?","choices":["Primary"]}"""),
        )?.pending

        assertTrue(pending is BotPendingRequest.Question)
        assertEquals("clr-7", (pending as BotPendingRequest.Question).question.requestId)
        assertEquals("Which mailbox first?", pending.question.questions.single().prompt)
    }

    /** An approval keeps the host's queue id, which is not the envelope id. */
    @Test
    fun approvalKeepsTheHostsQueueId() {
        val pending = request(
            "approval",
            id = "env-1",
            params = params("""{"session_id":"s-1","request_id":"queue-1","command":"rm -rf build"}"""),
        )?.pending

        assertTrue(pending is BotPendingRequest.Approval)
        assertEquals("queue-1", (pending as BotPendingRequest.Approval).approval.requestId)
        assertEquals("rm -rf build", pending.approval.command)
    }

    /** The envelope carries the generation a canonical prompt's answer echoes. */
    @Test
    fun theExecutionGenerationIsKept() {
        val parsed = BotServerRequest.from(
            HermesServerFrame.ServerRequest(
                id = "req-1",
                method = "sudo",
                params = params("""{"session_id":"s-1"}"""),
                executionGeneration = 12,
            ),
        )

        assertEquals(12, parsed?.executionGeneration)
        assertEquals("s-1", parsed?.sessionId)
    }

    /** iOS's initializer requires a session id; without one there is nothing to route. */
    @Test
    fun aRequestWithoutASessionIdIsNotARequest() {
        assertNull(BotServerRequest.from(HermesServerFrame.ServerRequest(id = "req-1", method = "sudo")))
        assertNull(
            BotServerRequest.from(
                HermesServerFrame.ServerRequest(id = "req-1", method = "sudo", params = params("""{"session_id":" "}""")),
            ),
        )
    }

    private fun secret(pending: BotPendingRequest.Credential) = pending.credential
}
