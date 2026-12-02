package com.uzairansar.hermex.ui.bots

import com.uzairansar.hermex.core.network.HermesJson
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The corners of the activity reducer, projection and snapshot rules from iOS `6f3abb3a`
 * that the main suite does not pin: the tool-failure verdict for every envelope shape the
 * host sends, the display-name fallback chain, replayed starts over a settled row, plan
 * truncation, and projection of work that precedes no text message.
 */
class BotActivityEdgeCaseTest {
    private fun payload(json: String): JsonElement = HermesJson.parseToJsonElement(json)

    private fun reduce(activity: BotTurnActivity, type: String, json: String?): BotTurnActivity =
        activity.reduce(type, json?.let(::payload)) ?: error("$type is activity")

    @Test
    fun everyFailureVerdictTheHostCanSendIsRead() {
        // An exit code in the envelope, numeric or string, decides on its own.
        assertEquals(false, BotTurnActivity.resultFailure(payload("""{"output":"ok","exit_code":0}""")))
        assertEquals(true, BotTurnActivity.resultFailure(payload("""{"output":"boom","exit_code":2}""")))
        assertEquals(true, BotTurnActivity.resultFailure(payload("""{"exitCode":"3"}""")))
        assertEquals(false, BotTurnActivity.resultFailure(payload("""{"exit_code":"0"}""")))

        // An error key wins even next to a zero exit code; a null error is no error.
        assertEquals(true, BotTurnActivity.resultFailure(payload("""{"error":"kaboom","exit_code":0}""")))
        assertEquals(false, BotTurnActivity.resultFailure(payload("""{"error":null,"output":"fine"}""")))

        // No verdict in the envelope: the row settles as success.
        assertEquals(false, BotTurnActivity.resultFailure(payload("""{"output":"clean"}""")))

        // Plain strings: the shell's exit marker, first-line error phrases, and noise.
        assertEquals(false, BotTurnActivity.resultFailure(JsonPrimitive("done <exited with exit code 0>")))
        assertEquals(true, BotTurnActivity.resultFailure(JsonPrimitive("oops <exited with exit code 7>")))
        assertEquals(true, BotTurnActivity.resultFailure(JsonPrimitive("Error: no such file or directory")))
        assertEquals(true, BotTurnActivity.resultFailure(JsonPrimitive("  No files found for *.md  ")))
        assertEquals(false, BotTurnActivity.resultFailure(JsonPrimitive("3 files changed, 4 insertions(+)")))

        // Nothing to judge.
        assertNull(BotTurnActivity.resultFailure(null))
        assertNull(BotTurnActivity.resultFailure(payload("null")))
        assertNull(BotTurnActivity.resultFailure(JsonPrimitive("")))
    }

    @Test
    fun aToolRowNamesItselfByNameThenPreviewLineThenId() {
        val named = BotToolRow("t1", "terminal", "git status", null, null, BotToolStatus.Running)
        assertEquals("terminal", named.displayName)

        val unnamed = BotToolRow("t2", "   ", "\n  himalaya move -f INBOX  \nsecond line", null, null, BotToolStatus.Running)
        assertEquals("himalaya move -f INBOX", unnamed.displayName)

        val longLine = BotToolRow("t3", null, "x".repeat(80), null, null, BotToolStatus.Running)
        assertEquals(48, longLine.displayName.length)

        val bare = BotToolRow("tool-42", null, null, null, null, BotToolStatus.Running)
        assertEquals("tool-42", bare.displayName)
    }

    @Test
    fun aReplayedStartOverASettledRowKeepsItsCompletion() {
        var activity = BotTurnActivity()
        activity = reduce(activity, "tool.complete", """{"tool_id":"t1","name":"terminal","duration_s":2.0,"result":"done"}""")
        assertEquals(BotToolStatus.Success, activity.toolCalls[0].status)

        // A reconnect replays the start; the row must not go back to running or lose its result.
        activity = reduce(activity, "tool.start", """{"tool_id":"t1","name":"terminal","context":"git status"}""")
        assertEquals(1, activity.toolCalls.size)
        assertEquals(BotToolStatus.Success, activity.toolCalls[0].status)
        assertEquals("done", activity.toolCalls[0].preview)
        assertEquals(2.0, activity.toolCalls[0].durationSeconds!!, 0.0001)
    }

    @Test
    fun conversationEventsAreNotActivityAndSkipNothing() {
        val state = BotActivityState()
        listOf("message.delta", "message.complete", "message.updated", "turn.end", "moa.reference").forEach { type ->
            assertNull("$type must not be consumed by the activity reducer", state.applyEvent(type, payload("""{"text":"hi"}""")))
        }

        // A consumed event reports itself activity-only, which is what suppresses a snapshot read.
        val status = state.applyEvent("status.update", payload("""{"text":"Compacting"}"""))!!
        assertTrue(status.isActivityOnly)
        assertEquals("Compacting", status.state.workStatus)
    }

    @Test
    fun aReadyStatusAndAMissingStatusTextBothClearTheWorkingLabel() {
        val working = BotActivityState().applyEvent("status.update", payload("""{"text":"Compressing"}"""))!!.state
        assertEquals("Compressing", working.workStatus)

        assertNull(
            working.applyEvent("status.update", payload("""{"text":"Compressing","kind":"ready"}"""))!!.state.workStatus,
        )
        assertNull(working.applyEvent("status.update", payload("""{}"""))!!.state.workStatus)
        assertNull(working.applyEvent("status.update", payload("""{"text":"   "}"""))!!.state.workStatus)
    }

    @Test
    fun thePlanKeepsFiftyItemsAndIgnoresNegatives() {
        val todos = (0 until 60).joinToString(",") { """{"id":"i$it","content":"task $it","status":"pending"}""" }
        val plan = BotPlan.fromJson(payload("""{"revision":-4,"todos":[$todos]}"""))!!

        assertEquals(BotPlan.ITEM_LIMIT, plan.items.size)
        assertEquals("task 0", plan.items.first().content)
        assertEquals("task 49", plan.items.last().content)
        assertEquals(0, plan.revision)
        assertEquals("task 0", plan.current?.content)
        assertFalse(plan.isFinished)
    }

    @Test
    fun aSnapshotPlanOlderThanTheLiveOneDoesNotRegress() {
        val live = BotActivityState()
            .applyEvent("todo.updated", payload("""{"revision":5,"todos":[{"content":"live"}]}"""))!!.state

        val after = live.afterSnapshot(
            transcript = null,
            todoState = payload("""{"revision":4,"todos":[{"content":"stale"}]}"""),
            isRunning = true,
            isFullSnapshot = false,
        )
        assertEquals(5, after.plan?.revision)
        assertEquals("live", after.plan?.items?.single()?.content)

        val newer = after.afterSnapshot(
            transcript = null,
            todoState = payload("""{"revision":6,"todos":[{"content":"snapshot"}]}"""),
            isRunning = true,
            isFullSnapshot = false,
        )
        assertEquals(6, newer.plan?.revision)
        assertEquals("snapshot", newer.plan?.items?.single()?.content)
    }

    @Test
    fun workWithNoTrailingMessageAnchorsAfterTheLastRow() {
        val history = (payload(
            """[
                {"role":"user","text":"Do it"},
                {"role":"assistant","reasoning":"Plan first"},
                {"role":"tool","name":"terminal","context":"ls"},
                {"role":"assistant","text":"Done"},
                {"role":"tool","context":"no name here"},
                {"role":"assistant","reasoning_content":"Final look"}
            ]""",
        ) as kotlinx.serialization.json.JsonArray).toList()

        val transcript = BotTranscriptProjection.project(history, root = "bot")

        assertEquals(listOf("Do it", "Done"), transcript.messages.map { it.content })
        // The first block anchors to the message it precedes; the second has no message after it.
        assertEquals(listOf("bot/1/activity", "bot/4/activity"), transcript.activity.map { it.id })
        assertEquals("bot/3", transcript.activity[0].anchorMessageId)
        assertEquals("Plan first", transcript.activity[0].reasoning)
        assertNull(transcript.activity[1].anchorMessageId)
        assertEquals("Final look", transcript.activity[1].reasoning)
        assertEquals("bot/4", transcript.activity[1].toolCalls.single().id)
        assertEquals("no name here", transcript.activity[1].toolCalls.single().displayName)
    }
}
