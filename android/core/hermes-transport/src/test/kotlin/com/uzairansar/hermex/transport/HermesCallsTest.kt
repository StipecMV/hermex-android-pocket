package com.uzairansar.hermex.transport

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test

class HermesCallsTest {
    @Test
    fun completeWorkspacePathAddressesTheFolderInsteadOfTheSession() {
        val params = HermesCalls.completeWorkspacePath(
            word = "@file:Chat Notes",
            cwd = "/work/repo",
            profile = "work",
        ).toString()

        assertTrue(params.contains("\"word\":\"@file:Chat Notes\""))
        assertTrue(params.contains("\"cwd\":\"/work/repo\""))
        assertTrue(params.contains("\"profile\":\"work\""))
        assertFalse(params.contains("session_id"))
    }

    @Test
    fun aLegacyResumeClosesOnDisconnectAndACanonicalOneDoesNot() {
        val legacy = HermesCalls.sessionResume("work", "s-1").toString()
        val canonical = HermesCalls.sessionResume("work", "s-1", canonical = true).toString()

        assertTrue(legacy.contains("\"close_on_disconnect\":false"))
        assertTrue(legacy.contains("\"source\":\"gui\""))
        assertFalse(canonical.contains("close_on_disconnect"))
        assertTrue(canonical.contains("\"profile\":\"work\""))
    }

    @Test
    fun omittingMessagesIsOptIn() {
        assertTrue(
            HermesCalls.sessionResume("work", "s-1", omitMessages = true).toString()
                .contains("\"omit_messages\":true"),
        )
        assertFalse(HermesCalls.sessionResume("work", "s-1").toString().contains("omit_messages"))
    }

    @Test
    fun replayNamesTheSessionsEpochOnACanonicalHost() {
        val params = HermesCalls.sessionEventsSince(
            sessionId = "s-1",
            lastSeen = 42,
            profile = "work",
            replayEpoch = "e-9",
        ).toString()

        assertTrue(params.contains("\"last_seen\":42"))
        assertTrue(params.contains("\"profile\":\"work\""))
        assertTrue(params.contains("\"replay_epoch\":\"e-9\""))
    }

    @Test
    fun aSubmitIsQueuedAndCarriesOnlyPathAndMime() {
        val params = HermesCalls.promptSubmit(
            sessionId = "s-1",
            text = "hello",
            submissionId = "sub-1",
            fenceProfile = "work",
            attachments = listOf(HermesAttachment("/tmp/a.png", "image/png")),
        ).toString()

        assertTrue(params.contains("\"queued\":true"))
        assertTrue(params.contains("\"submission_id\":\"sub-1\""))
        assertTrue(params.contains("\"attachments\":[{\"path\":\"/tmp/a.png\",\"mime\":\"image/png\"}]"))
    }

    @Test
    fun aFenceAddsTheProfileAndGeneration() {
        val params = HermesCalls.sessionSteer(
            sessionId = "s-1",
            text = "go on",
            fence = HermesFence(profile = "work", generation = 3),
        ).toString()

        assertTrue(params.contains("\"execution_generation\":3"))
        assertTrue(params.contains("\"profile\":\"work\""))
    }

    @Test
    fun aSubagentSteerSendsTheTrimmedTextAndIds() {
        val params = HermesCalls.subagentSteer("s-1", "child", "  Use tabs\n")

        assertEquals("subagent.steer", HermesMethod.SubagentSteer)
        assertEquals("""{"session_id":"s-1","subagent_id":"child","text":"Use tabs"}""", params.toString())
    }

    @Test
    fun anInterruptWithoutAFenceIsJustTheSession() {
        assertEquals("""{"session_id":"s-1"}""", HermesCalls.sessionInterrupt("s-1").toString())
    }

    @Test
    fun anInterruptCanHoldTheQueueForAResume() {
        val params = HermesCalls.sessionInterrupt(
            sessionId = "tip",
            fence = HermesFence(profile = "default", generation = 2),
            holdQueue = true,
        ).toString()

        assertTrue(params.contains("\"hold_queue\":true"))
        assertTrue(params.contains("\"profile\":\"default\""))
        assertTrue(params.contains("\"execution_generation\":2"))
        assertFalse(HermesCalls.sessionInterrupt("tip").toString().contains("hold_queue"))
    }

    @Test
    fun aResumeQueueNamesTheProfileAndSession() {
        val params = HermesCalls.promptResumeQueue("default", "tip").toString()

        assertEquals("""{"profile":"default","session_id":"tip"}""", params)
        assertEquals("prompt.resume_queue", HermesMethod.PromptResumeQueue)
    }

    @Test
    fun aCanonicalApprovalAnswersByPromptId() {
        val canonical = HermesCalls.approvalRespond(
            sessionId = "s-1",
            requestId = "req-1",
            choice = "approve",
            promptId = "prompt-1",
        ).toString()

        assertFalse(canonical.contains("request_id"))
        assertTrue(canonical.contains("\"prompt_id\":\"prompt-1\""))
        assertTrue(canonical.contains("\"choice\":\"approve\""))
    }

    @Test
    fun aLegacyApprovalKeepsTheRequestId() {
        val legacy = HermesCalls.approvalRespond("s-1", "req-1", "deny").toString()

        assertTrue(legacy.contains("\"request_id\":\"req-1\""))
        assertFalse(legacy.contains("prompt_id"))
    }

    @Test
    fun anApprovalSummaryIsAStatelessLlmOneshot() {
        val params = HermesCalls.approvalSummary(
            input = "Command: rm -rf build",
            language = "Slovak",
            sessionId = "s-1",
            profile = "work",
        )
        assertTrue(params.toString().contains("\"instructions\":\"Explain this flagged shell command"))
        assertTrue(params.toString().contains("plain sentences in Slovak."))
        assertTrue(params.toString().contains("\"max_tokens\":160"))
        assertTrue(params.toString().contains("\"temperature\":0.2"))
        assertTrue(params.toString().contains("\"session_id\":\"s-1\""))
        assertFalse(
            HermesCalls.approvalSummary("Command: ls", "English", null, "work").toString()
                .contains("session_id"),
        )
        assertEquals("llm.oneshot", HermesMethod.LlmOneshot)
    }

    @Test
    fun aDetachNamesTheSubscription() {
        val params = HermesCalls.sessionDetach("work", "s-1", "sub-7").toString()

        assertTrue(params.contains("\"subscription_id\":\"sub-7\""))
    }

    @Test
    fun aCancelNamesTheProfileRuntimeAndAdmission() {
        val params = HermesCalls.promptCancel("personal", "tip", "a2").toString()

        assertTrue(params.contains("\"profile\":\"personal\""))
        assertTrue(params.contains("\"session_id\":\"tip\""))
        assertTrue(params.contains("\"admission_id\":\"a2\""))
    }

    @Test
    fun aQueuedPromptSteerNamesTheAdmission() {
        val params = HermesCalls.promptSteerQueued("personal", "tip", "a2")

        assertEquals("prompt.steer_queued", HermesMethod.PromptSteerQueued)
        assertEquals("""{"profile":"personal","session_id":"tip","admission_id":"a2"}""", params.toString())
    }

    @Test
    fun aQueuedPromptReplaceCarriesOneSubmissionAndItsText() {
        val params = HermesCalls.promptReplaceQueued(
            profile = "personal",
            sessionId = "tip",
            admissionId = "a2",
            submissionId = "sub-1",
            text = "Then the lint\n@file:/a/notes.txt",
        )

        assertEquals("prompt.replace_queued", HermesMethod.PromptReplaceQueued)
        assertEquals(
            setOf("profile", "session_id", "admission_id", "submission_id", "text"),
            params.keys,
        )
        assertEquals("personal", params["profile"]?.jsonPrimitive?.content)
        assertEquals("tip", params["session_id"]?.jsonPrimitive?.content)
        assertEquals("a2", params["admission_id"]?.jsonPrimitive?.content)
        assertEquals("sub-1", params["submission_id"]?.jsonPrimitive?.content)
        assertEquals("Then the lint\n@file:/a/notes.txt", params["text"]?.jsonPrimitive?.content)
    }

    @Test
    fun theContextBreakdownNamesTheRuntimeAndProfile() {
        val params = HermesCalls.sessionContextBreakdown(sessionId = "runtime-1", profile = "personal").toString()

        assertEquals("""{"session_id":"runtime-1","profile":"personal"}""", params)
        assertEquals("session.context_breakdown", HermesMethod.SessionContextBreakdown)
    }
}
