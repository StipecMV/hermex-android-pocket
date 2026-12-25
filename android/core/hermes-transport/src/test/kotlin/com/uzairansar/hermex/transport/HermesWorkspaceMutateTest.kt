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
 * The workspace move a canonical Hermes host takes as the fenced
 * `session.mutate {operation: "workspace", payload: {cwd}}` (#651), pinned to iOS
 * `HermesChatTurnCoordinator.moveFolder` (`HermesChatTurnCoordinator.swift:619-631`) and
 * hermes-agent 1.0.6 (`tui_gateway/contracts/canonical.py:89-115`,
 * `persistence/authority/runtime.py::_parse_policy`, `gateway/session_mutations.py:452-490`).
 * The legacy `session.workspace.move` stays the fallback only: the gateway answers it
 * `-32601 unknown_method` on a canonical session.
 */
class HermesWorkspaceMutateTest {
    private val fence = HermesSessionFence(
        profile = "default",
        sessionId = "local-abc",
        requestId = "req-1",
        revision = 7,
        generation = 2,
    )

    @Test
    fun theMoveIsAFencedSessionMutateWithTheCwd() {
        val request = HermesWorkspaceMove.mutate(fence, "/home/hp-z6-workstation/workspace")

        assertEquals("session.mutate", request.method)
        assertEquals(
            """{"profile":"default","session_id":"local-abc","request_id":"req-1","expected_revision":7,""" +
                """"operation":"workspace","payload":{"cwd":"/home/hp-z6-workstation/workspace"},""" +
                """"expected_generation":2}""",
            request.params.toString(),
        )
    }

    @Test
    fun theLegacyWorkspaceMoveMethodIsNeverBuilt() {
        val request = HermesWorkspaceMove.mutate(fence, "/tmp")

        assertFalse(request.method == HermesMethod.SessionWorkspaceMove)
        assertEquals("workspace", request.params["operation"]?.jsonPrimitive?.content)
        assertEquals("""{"cwd":"/tmp"}""", request.params["payload"].toString())
    }

    @Test
    fun aRevisionConflictRetriesOnceUnderTheHostsFreshFenceAndANewRequestId() {
        val retry = HermesWorkspaceMove.retryFence(fence, "revision_conflict", revision = 9, executionGeneration = 3)

        assertEquals(9, retry?.revision)
        assertEquals(3, retry?.generation)
        assertTrue(retry?.requestId != fence.requestId)
        assertEquals("default", retry?.profile)
        assertEquals("local-abc", retry?.sessionId)

        val generation = HermesWorkspaceMove.retryFence(fence, "stale_generation", revision = null, executionGeneration = 4)
        assertEquals(7, generation?.revision)
        assertEquals(4, generation?.generation)
    }

    @Test
    fun anAdmissionConflictRetriesWithANewRequestIdUnderTheSameFence() {
        val retry = HermesWorkspaceMove.retryFence(fence, "admission_conflict", revision = null, executionGeneration = null)

        assertEquals(fence.revision, retry?.revision)
        assertEquals(fence.generation, retry?.generation)
        assertTrue(retry?.requestId != fence.requestId)
    }

    @Test
    fun aRefusalNoRetryCanAnswerStaysRefused() {
        assertNull(HermesWorkspaceMove.retryFence(fence, "revision_conflict", revision = null, executionGeneration = null))
        assertNull(HermesWorkspaceMove.retryFence(fence, "session_busy", revision = 9, executionGeneration = 3))
        assertNull(HermesWorkspaceMove.retryFence(fence, "invalid_params", revision = 9, executionGeneration = 3))
        assertNull(HermesWorkspaceMove.retryFence(fence, null, revision = 9, executionGeneration = 3))
    }

    @Test
    fun theReceiptNamesTheResolvedCwdAndOnlyAWorkspaceReplyIsAccepted() {
        val committed = Json.parseToJsonElement(
            """{"operation":"workspace","cwd":"/home/hp-z6-workstation/workspace","revision":8}""",
        ).jsonObject
        val bare = Json.parseToJsonElement("""{"revision":8}""").jsonObject
        val other = Json.parseToJsonElement("""{"operation":"model","revision":8}""").jsonObject

        assertEquals("/home/hp-z6-workstation/workspace", HermesWorkspaceMove.resolvedCwd(committed, "/tmp"))
        assertEquals("/tmp", HermesWorkspaceMove.resolvedCwd(bare, "/tmp"))
        assertTrue("a receipt without an operation is still accepted", HermesWorkspaceMove.isWorkspaceReply(bare))
        assertTrue(HermesWorkspaceMove.isWorkspaceReply(committed))
        assertFalse(HermesWorkspaceMove.isWorkspaceReply(other))
    }

    @Test
    fun aRefusalShowsFriendlyCopyAndNeverTheRawWireReason() {
        assertEquals(
            "Wait for the current response to finish before changing workspace.",
            HermesWorkspaceMove.failureMessage(code = 4001, reason = "session_busy"),
        )
        assertEquals(
            "This chat changed on the server. Reopen it and try again.",
            HermesWorkspaceMove.failureMessage(code = 4001, reason = "revision_conflict"),
        )
        assertEquals(
            HermesWorkspaceMove.failureMessage(code = 4001, reason = "revision_conflict"),
            HermesWorkspaceMove.failureMessage(code = 4001, reason = "admission_conflict"),
        )
        assertEquals(
            "Reconnect to the host and try again.",
            HermesWorkspaceMove.failureMessage(code = 4001, reason = "storage_unavailable"),
        )
        assertEquals(
            "The host's words.",
            HermesWorkspaceMove.failureMessage(code = 4001, reason = "invalid_params", detail = "The host's words."),
        )
        assertEquals("Could not change workspace.", HermesWorkspaceMove.failureMessage(code = 500, reason = "internal_error"))
        val raw = HermesWorkspaceMove.failureMessage(code = 4001, reason = "runtime_retired")
        assertFalse(raw, raw.contains("runtime_retired"))
    }
}
