package com.uzairansar.hermex.ui.bots

import com.uzairansar.hermex.core.network.HermesJson
import kotlinx.serialization.json.JsonElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The activity reducer, plan, snapshot projection and replay policy from iOS
 * `BotActivityTests`/`BotConversationTests` (commit `6f3abb3a`). Pure, so replay and
 * live delivery are checked without a host.
 */
class BotActivityTest {
    private fun payload(json: String): JsonElement = HermesJson.parseToJsonElement(json)

    private fun activity(vararg events: Pair<String, String>): BotTurnActivity {
        var current = BotTurnActivity()
        events.forEach { (type, json) ->
            current = current.reduce(type, payload(json)) ?: current
        }
        return current
    }

    @Test
    fun toolLifecycleUpdatesTheSameRowWithoutDuplicates() {
        var activity = BotTurnActivity()
        activity = activity.reduce(
            "tool.start",
            payload("""{"tool_id":"t1","name":"terminal","context":"git status","args":{"command":"git status"}}"""),
        ) ?: error("tool.start is activity")
        assertEquals(listOf(BotToolStatus.Running), activity.toolCalls.map { it.status })

        // A replayed start for the same id is idempotent.
        activity = activity.reduce("tool.start", payload("""{"tool_id":"t1","name":"terminal"}""")) ?: error("idempotent")
        assertEquals(1, activity.toolCalls.size)

        activity = activity.reduce(
            "tool.complete",
            payload(
                """{"tool_id":"t1","name":"terminal","duration_s":1.5,
                   "result":{"output":"clean","exit_code":0}}""",
            ),
        ) ?: error("tool.complete is activity")

        assertEquals(1, activity.toolCalls.size)
        assertEquals(BotToolStatus.Success, activity.toolCalls[0].status)
        assertEquals(1.5, activity.toolCalls[0].durationSeconds!!, 0.0001)
        assertEquals("git status", activity.toolCalls[0].args?.get("command").toString().trim('"'))
        assertEquals("terminal", activity.toolCalls[0].displayName)
    }

    @Test
    fun errorEnvelopeReadsAsFailureAndStringResultsStayText() {
        val activity = activity(
            "tool.complete" to """{"tool_id":"t1","name":"read_file","result":{"error":"No such file"}}""",
            "tool.complete" to """{"tool_id":"t2","name":"web_search","result":"plain text result"}""",
            "tool.complete" to """{"tool_id":"t3","name":"terminal","result":"boom <exited with exit code 2>"}""",
            "tool.complete" to """{"tool_id":"t4","name":"terminal","is_error":true,"result":{"output":"ok"}}""",
        )

        assertEquals(BotToolStatus.Failure, activity.toolCalls[0].status)
        assertEquals("plain text result", activity.toolCalls[1].preview)
        assertEquals(BotToolStatus.Success, activity.toolCalls[1].status)
        assertEquals(BotToolStatus.Failure, activity.toolCalls[2].status)
        assertEquals(BotToolStatus.Failure, activity.toolCalls[3].status)
    }

    @Test
    fun missingAndUnknownFieldsAreTolerated() {
        var activity = BotTurnActivity()
        activity = activity.reduce("tool.start", null) ?: error("handled")
        activity = activity.reduce("tool.start", payload("""{"name":3,"args":"not an object"}""")) ?: error("handled")
        activity = activity.reduce(
            "tool.complete",
            payload("""{"tool_id":"never-started","result":null}"""),
        ) ?: error("handled")
        activity = activity.reduce("thinking.delta", payload("""{"text":true}""")) ?: error("handled")
        activity = activity.reduce("notification.show", payload("""{"level":"info"}""")) ?: error("handled")
        activity = activity.reduce("notification.clear", payload("""[]""")) ?: error("handled")
        activity = activity.reduce("review.summary", payload("""{"text":"   "}""")) ?: error("handled")

        assertNull(activity.reduce("moa.reference", payload("""{"text":"ignored"}""")))
        assertEquals(3, activity.toolCalls.size)
        assertEquals(3, activity.toolCalls.map { it.id }.toSet().size)
        assertTrue(activity.toolCalls[2].isCompleted)
        assertEquals("", activity.reasoning)
        assertTrue(activity.notices.isEmpty())
        assertTrue(activity.memoryNotes.isEmpty())
    }

    @Test
    fun boundsDropOldestToolsAndKeepReasoningTail() {
        var activity = BotTurnActivity()
        repeat(BotTurnActivity.TOOL_LIMIT + 10) { index ->
            activity = activity.reduce("tool.start", payload("""{"tool_id":"t$index","name":"terminal"}"""))
                ?: error("handled")
        }
        assertEquals(BotTurnActivity.TOOL_LIMIT, activity.toolCalls.size)
        assertEquals("t10", activity.toolCalls.first().id)

        repeat(40) {
            activity = activity.reduce(
                "reasoning.delta",
                payload("""{"text":"${"a".repeat(1_000)}"}"""),
            ) ?: error("handled")
        }
        activity = activity.reduce("reasoning.delta", payload("""{"text":"END"}""")) ?: error("handled")
        assertEquals(BotTurnActivity.REASONING_LIMIT, activity.reasoning.length)
        assertTrue(activity.reasoning.endsWith("END"))

        activity = activity.reduce("reasoning.available", payload("""{"text":"block"}""")) ?: error("handled")
        assertTrue(activity.reasoning.endsWith("END\nblock"))

        activity = activity.clearTurnWork()
        assertFalse(activity.hasTurnWork)
    }

    @Test
    fun noticesReplaceByKeyClearByKeyAndMemoryNotesAccumulate() {
        var activity = activity(
            "notification.show" to """{"key":"credits","text":"Low credits","level":"warn"}""",
            "notification.show" to """{"key":"credits","text":"Credits restored","level":"success"}""",
            "notification.show" to """{"id":"agent","text":"Still starting"}""",
        )
        assertEquals(listOf("Credits restored", "Still starting"), activity.notices.map { it.text })
        assertFalse(activity.notices[0].isWarning)

        activity = activity.reduce("notification.clear", payload("""{"key":"agent"}""")) ?: error("handled")
        assertEquals(listOf("credits"), activity.notices.map { it.id })

        repeat(BotTurnActivity.NOTICE_LIMIT + 2) { index ->
            activity = activity.reduce("review.summary", payload("""{"text":"note $index"}""")) ?: error("handled")
        }
        assertEquals(BotTurnActivity.NOTICE_LIMIT, activity.memoryNotes.size)
        assertEquals("note 2", activity.memoryNotes.first())
    }

    @Test
    fun planParsesTolerantlyAndSkipsMalformedItems() {
        val plan = BotPlan.fromJson(
            payload(
                """{"revision":3,"todos":[
                    {"id":"a","content":"Archive newsletters","status":"completed"},
                    {"content":"Draft replies","status":"in_progress"},
                    {"id":"c","content":" ","status":"pending"},
                    "garbage",
                    {"id":"d","content":"Report","status":"weird"}
                ]}""",
            ),
        )

        assertNotNull(plan)
        assertEquals(3, plan!!.revision)
        assertEquals(listOf("Archive newsletters", "Draft replies", "Report"), plan.items.map { it.content })
        assertEquals("plan-1", plan.items[1].id)
        assertEquals(1, plan.completedCount)
        assertEquals("Draft replies", plan.current?.content)
        assertFalse(plan.isFinished)

        assertNull(BotPlan.fromJson(payload("""{"revision":1,"todos":[]}""")))
        assertNull(BotPlan.fromJson(payload("""{"todos":"nope"}""")))
        assertNull(BotPlan.fromJson(null))
    }

    @Test
    fun olderPlanRevisionNeverReplacesANewerOne() {
        var state = BotActivityState()
        state = state.applyEvent("todo.updated", payload("""{"revision":3,"todos":[{"content":"three"}]}"""))!!.state
        assertEquals(3, state.plan?.revision)

        state = state.applyEvent("todo.updated", payload("""{"revision":2,"todos":[{"content":"two"}]}"""))!!.state
        assertEquals(3, state.plan?.revision)
        assertEquals("three", state.plan?.items?.first()?.content)

        state = state.applyEvent("todo.updated", payload("""{"revision":3,"todos":[{"content":"same"}]}"""))!!.state
        assertEquals("same", state.plan?.items?.first()?.content)
    }

    @Test
    fun snapshotProjectionAnchorsWorkToTheMessageItPrecedesWithStableIDs() {
        val history = payload(
            """[
                {"role":"user","text":"Clear the inbox"},
                {"role":"assistant","reasoning":"Archive first"},
                {"role":"tool","name":"terminal","context":"himalaya move","args":{"command":"himalaya move"}},
                {"role":"tool","name":"write_file","context":"draft.md"},
                {"role":"assistant","text":"Archived 14 newsletters.","reasoning_content":"Done"},
                {"role":"system","text":"hidden"},
                {"role":"tool","name":"read_file"},
                {"role":"mystery","text":"dropped"}
            ]""",
        )

        val transcript = BotTranscriptProjection.project(
            (history as kotlinx.serialization.json.JsonArray).toList(),
            root = "root",
        )

        assertEquals(listOf("root/0", "root/4"), transcript.messages.map { it.messageId })
        assertEquals(listOf("Clear the inbox", "Archived 14 newsletters."), transcript.messages.map { it.content })
        assertEquals(listOf("root/1/activity", "root/6/activity"), transcript.activity.map { it.id })
        assertEquals("root/4", transcript.activity[0].anchorMessageId)
        assertEquals("Archive first\n\nDone", transcript.activity[0].reasoning)
        assertEquals(listOf("terminal", "write_file"), transcript.activity[0].toolCalls.map { it.name })
        assertEquals(listOf("root/2", "root/3"), transcript.activity[0].toolCalls.map { it.id })
        assertTrue(transcript.activity[0].toolCalls.all { it.isCompleted })
        assertNull(transcript.activity[1].anchorMessageId)
    }

    @Test
    fun idleSnapshotClearsLiveWorkOnlyWhenTheFullRowsArrive() {
        val started = BotActivityState()
            .applyEvent("tool.start", payload("""{"tool_id":"t1","name":"terminal"}"""))!!.state
            .applyEvent("status.update", payload("""{"text":"Compacting","kind":"working"}"""))!!.state
        assertEquals("Compacting", started.workStatus)

        val settled = BotTranscript(
            messages = emptyList(),
            activity = emptyList(),
        )

        val inflightOnly = started.afterSnapshot(
            transcript = null,
            todoState = null,
            isRunning = false,
            isFullSnapshot = false,
        )
        assertNull(inflightOnly.workStatus)
        assertTrue(inflightOnly.live.hasTurnWork)

        val fullRead = started.afterSnapshot(
            transcript = settled,
            todoState = null,
            isRunning = false,
            isFullSnapshot = true,
        )
        assertFalse(fullRead.live.hasTurnWork)
    }

    @Test
    fun messageStartResetsTheTurnAndActivityEventsSkipTheSnapshotRead() {
        var state = BotActivityState()
            .applyEvent("tool.start", payload("""{"tool_id":"t1","name":"terminal"}"""))!!.state
            .applyEvent("notification.show", payload("""{"key":"credits","text":"Low credits"}"""))!!.state

        val plan = state.applyEvent("todo.updated", payload("""{"revision":1,"todos":[{"content":"one"}]}"""))!!
        assertTrue(plan.isActivityOnly)
        state = plan.state

        val status = state.applyEvent("status.update", payload("""{"text":"Compressing"}"""))!!
        assertTrue(status.isActivityOnly)
        assertEquals("Compressing", status.state.workStatus)

        val start = state.applyEvent("message.start", payload("""{}"""))!!
        assertFalse(start.isActivityOnly)
        assertFalse(start.state.live.hasTurnWork)
        assertNull(start.state.workStatus)
        // A new turn starts with an empty reducer, notices included (iOS resets the whole one).
        assertTrue(start.state.live.notices.isEmpty())

        val ready = start.state.applyEvent("status.update", payload("""{"text":"Working","kind":"ready"}"""))!!
        assertNull(ready.state.workStatus)
    }

    @Test
    fun replayAppliesAContinuousSequenceAndRebuildsTheCurrentTurnAfterAGap() {
        val events = listOf(
            BotActivityEvent(1, "message.start", payload("""{}""")),
            BotActivityEvent(2, "tool.start", payload("""{"tool_id":"old","name":"terminal"}""")),
            BotActivityEvent(3, "message.complete", payload("""{}""")),
            BotActivityEvent(4, "message.start", payload("""{}""")),
            BotActivityEvent(5, "tool.start", payload("""{"tool_id":"new","name":"read_file"}""")),
        )

        val continuous = BotActivityReplay.window(events, lastSequence = 1, latestSequence = 5, truncated = false, epochChanged = false)
        assertFalse(continuous.wasReset)
        assertEquals(listOf(2L, 3L, 4L, 5L), continuous.events.map { it.seq })
        val rebuilt = BotActivityReplay.rebuild(BotActivityState(), continuous)
        assertEquals(listOf("new"), rebuilt.live.toolCalls.map { it.id })

        // A gap rebuilds from the last message.start the ring still holds.
        val gapped = BotActivityReplay.window(
            events.filterNot { it.seq == 2L || it.seq == 3L },
            lastSequence = 1,
            latestSequence = 5,
            truncated = false,
            epochChanged = false,
        )
        assertTrue(gapped.wasReset)
        assertEquals(listOf(4L, 5L), gapped.events.map { it.seq })

        // No message.start in the window: live rows are dropped rather than shown stale.
        val lostStart = BotActivityReplay.window(
            events.filterNot { it.seq == 4L },
            lastSequence = 1,
            latestSequence = 5,
            truncated = false,
            epochChanged = false,
        )
        assertTrue(lostStart.wasReset)
        assertTrue(lostStart.events.isEmpty())
        assertFalse(BotActivityReplay.rebuild(BotActivityState(), lostStart).live.hasTurnWork)
    }

    @Test
    fun presentationCopiesThePlanWithStateMarkers() {
        val plan = BotPlan.fromJson(
            payload(
                """{"revision":1,"todos":[
                    {"content":"Archive","status":"completed"},
                    {"content":"Draft","status":"in_progress"},
                    {"content":"Report","status":"pending"},
                    {"content":"Skip","status":"cancelled"}
                ]}""",
            ),
        )!!

        assertEquals("[x] Archive\n[~] Draft\n[ ] Report\n[-] Skip", BotActivityPresentation.planCopyText(plan))
        assertEquals("Done", BotActivityPresentation.planStatusKey("completed"))
        assertEquals("Cancelled", BotActivityPresentation.planStatusKey("cancelled"))
        assertEquals("In progress", BotActivityPresentation.planStatusKey("in_progress"))
        assertEquals("Pending", BotActivityPresentation.planStatusKey("weird"))
        assertEquals("Working", BotActivityPresentation.workLabel(null))
        assertEquals("Compacting", BotActivityPresentation.workLabel("  Compacting "))
    }
}
