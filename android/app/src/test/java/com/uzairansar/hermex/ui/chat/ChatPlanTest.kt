package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.core.model.ChatMessage
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * iOS 2.2.0 `HermesChatActivity` / `HermesPlanState`: a `todo.updated` payload is a
 * revision-monotonic plan, an empty list at revision >= 1 clears it, and the plan is
 * pinned only while its own turn streams and settled once the turn ends.
 */
class ChatPlanTest {

    private fun payload(json: String) = Json.parseToJsonElement(json)

    @Test
    fun `parses todos, revision and derived progress`() {
        val plan = ChatPlan.fromJson(
            payload(
                """{"revision":3,"todos":[
                    {"id":"a","content":"Read Swift","status":"completed"},
                    {"id":"b","content":"Write Kotlin","status":"in_progress"},
                    {"id":"c","content":"Test","status":"pending"}
                ]}""",
            ),
        )!!

        assertEquals(3, plan.revision)
        assertEquals(3, plan.items.size)
        assertEquals(1, plan.completedCount)
        assertEquals("b", plan.current?.id)
        assertFalse(plan.isFinished)
        assertEquals("[x] Read Swift\n[~] Write Kotlin\n[ ] Test", plan.copyText)
    }

    @Test
    fun `cancelled counts as done and unknown status reads as pending`() {
        val plan = ChatPlan.fromJson(
            payload(
                """{"revision":1,"todos":[
                    {"content":"Dropped","status":"cancelled"},
                    {"content":"Odd","status":"something-new"}
                ]}""",
            ),
        )!!

        assertTrue(plan.items[0].isDone)
        assertFalse(plan.items[1].isDone)
        assertEquals("Odd", plan.current?.content)
        assertEquals(1, plan.completedCount)
    }

    @Test
    fun `malformed or empty rows yield no plan`() {
        assertNull(ChatPlan.fromJson(null))
        assertNull(ChatPlan.fromJson(payload("""{"revision":1}""")))
        assertNull(ChatPlan.fromJson(payload("""{"revision":1,"todos":[]}""")))
        assertNull(ChatPlan.fromJson(payload("""{"revision":1,"todos":[{"content":"  "}]}""")))
    }

    @Test
    fun `state ignores older revisions and treats an empty list at revision one as a clear`() {
        val state = ChatPlanState()
        val first = state.apply(
            payload("""{"revision":2,"todos":[{"id":"a","content":"One","status":"pending"}]}"""),
        )!!
        assertEquals(2, first.revision)
        assertEquals(1, first.plan?.items?.size)

        // A late payload from an older revision must not roll the plan back.
        assertNull(first.apply(payload("""{"revision":1,"todos":[{"content":"Stale"}]}""")))

        // An empty list at revision 0 is an unused store; at revision >= 1 it clears.
        assertNull(first.apply(payload("""{"revision":0,"todos":[]}""")))
        val cleared = first.apply(payload("""{"revision":3,"todos":[]}"""))!!
        assertNull(cleared.plan)
        assertEquals(3, cleared.revision)
    }

    @Test
    fun `an unchanged payload produces no state churn`() {
        val state = ChatPlanState()
        val first = state.apply(
            payload("""{"revision":4,"todos":[{"id":"a","content":"One","status":"pending"}]}"""),
        )!!
        assertNull(
            first.apply(
                payload("""{"revision":4,"todos":[{"id":"a","content":"One","status":"pending"}]}"""),
            ),
        )
    }

    @Test
    fun `plan is pinned only during its own running turn and settles afterwards`() {
        val plan = ChatPlan.fromJson(
            payload("""{"revision":1,"todos":[{"content":"Step","status":"pending"}]}"""),
        )!!

        val running = ChatUiState(
            isStreaming = true,
            plan = plan,
            planTurnIsCurrentTurn = true,
            planTurnShowsPrompt = true,
        )
        assertEquals(plan, running.pinnedPlan)
        assertNull(running.settledPlan)

        val finishedTurn = running.copy(isStreaming = false)
        assertNull(finishedTurn.pinnedPlan)
        assertEquals(plan, finishedTurn.settledPlan?.plan)
        assertTrue(finishedTurn.settledPlan!!.followsLastPrompt)

        val otherTurn = running.copy(planTurnIsCurrentTurn = false, planTurnMessageId = "m-1")
        assertNull(otherTurn.pinnedPlan)
        assertEquals("m-1", otherTurn.settledPlan?.afterMessageId)
    }

    @Test
    fun `a finished plan is settled even while the turn still streams`() {
        val plan = ChatPlan.fromJson(
            payload("""{"revision":1,"todos":[{"content":"Step","status":"completed"}]}"""),
        )!!
        val state = ChatUiState(
            isStreaming = true,
            plan = plan,
            planTurnIsCurrentTurn = true,
            planTurnShowsPrompt = true,
        )
        assertNull(state.pinnedPlan)
        assertEquals(plan, state.settledPlan?.plan)
    }

    @Test
    fun `optimistic message ids are not stable transcript ids`() {
        val optimistic = ChatMessage(id = "optimistic-1")
        val saved = ChatMessage(id = "server-1")
        assertNull(optimistic.stableTranscriptId)
        assertEquals("server-1", saved.stableTranscriptId)
    }
}
