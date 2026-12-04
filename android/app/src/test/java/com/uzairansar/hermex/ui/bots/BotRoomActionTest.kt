package com.uzairansar.hermex.ui.bots

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A pending room action as `groups.state` reports it (`BotRoomAction.swift`).
 *
 * An action with an incomplete identity stays visible as attention but must never become a
 * half-addressed command: [BotRoomAction.isAnswerable] and [BotRoomAction.call] are what keep the
 * room from sending an `approve`, `retry` or `discard` the host could not fence.
 */
class BotRoomActionTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text) as JsonObject

    private fun approval(
        extra: String = "",
        body: String = """{"request_id":"req-1","command":"rm -rf build","description":"deletes a folder"}""",
    ) = json(
        """{"kind":"approval","member_id":"scout","task_id":"task-1","execution_generation":2,
            "request_id":"req-1","approval":$body$extra}""",
    )

    @Test
    fun anApprovalCarriesTheWholePendingTuple() {
        val action = BotRoomAction.fromJson(approval())

        assertEquals("approval", action.id.kind)
        assertEquals("scout", action.id.member)
        assertEquals("task-1", action.id.task)
        assertEquals(2, action.id.generation)
        assertEquals("req-1", action.id.request)
        assertTrue(action.isAnswerable)
        assertEquals("groups.approve", action.method)
        assertEquals("rm -rf build", action.approval?.command)
    }

    @Test
    fun aRoomApprovalOffersOnceAndDenyOnly() {
        val action = BotRoomAction.fromJson(approval())

        assertEquals(
            listOf(BotApprovalRequest.Choice.Once, BotApprovalRequest.Choice.Deny),
            action.approval?.choices,
        )
    }

    @Test
    fun aHostsOwnChoicesAreNarrowedToTheTwoARoomOffers() {
        val action = BotRoomAction.fromJson(
            approval(body = """{"request_id":"req-1","choices":["session","always","once","deny"]}"""),
        )

        assertEquals(
            listOf(BotApprovalRequest.Choice.Once, BotApprovalRequest.Choice.Deny),
            action.approval?.choices,
        )
    }

    @Test
    fun anApproveCallCarriesTheChoiceTheHostOffered() {
        val action = BotRoomAction.fromJson(approval())

        val once = action.call("sales", BotApprovalRequest.Choice.Once)
        val deny = action.call("sales", BotApprovalRequest.Choice.Deny)

        assertEquals("groups.approve", once?.method)
        assertEquals(
            """{"room_id":"sales","member_id":"scout","task_id":"task-1","execution_generation":2,""" +
                """"request_id":"req-1","choice":"once"}""",
            once?.params?.toString(),
        )
        assertTrue(deny?.params?.toString()?.endsWith(""""choice":"deny"}""") == true)
    }

    @Test
    fun aChoiceTheRoomDoesNotOfferIsNeverSent() {
        val action = BotRoomAction.fromJson(approval())

        assertNull(action.call("sales", BotApprovalRequest.Choice.Session))
        assertNull(action.call("sales", BotApprovalRequest.Choice.Always))
        assertNull("an approval needs an answer", action.call("sales"))
    }

    @Test
    fun anApprovalWithoutACompleteTupleIsNotAnswerable() {
        val missingGeneration = BotRoomAction.fromJson(
            json("""{"kind":"approval","member_id":"scout","task_id":"task-1","request_id":"req-1",
                     "approval":{"request_id":"req-1"}}"""),
        )
        val missingRequest = BotRoomAction.fromJson(
            json("""{"kind":"approval","member_id":"scout","task_id":"task-1","execution_generation":2,
                     "approval":{"request_id":"req-1"}}"""),
        )
        val missingBody = BotRoomAction.fromJson(
            json("""{"kind":"approval","member_id":"scout","task_id":"task-1","execution_generation":2,"request_id":"req-1"}"""),
        )

        assertFalse(missingGeneration.isAnswerable)
        assertFalse(missingRequest.isAnswerable)
        assertFalse(missingBody.isAnswerable)
        assertNull(missingGeneration.call("sales", BotApprovalRequest.Choice.Once))
        assertNull(missingBody.call("sales", BotApprovalRequest.Choice.Once))
    }

    @Test
    fun aRetrySendsRoomAndTaskOnly() {
        val action = BotRoomAction.fromJson(
            json("""{"kind":"retry","member_id":"chief, coder","task_id":"task-1","execution_generation":3}"""),
        )

        assertTrue(action.isRetry)
        assertTrue(action.isAnswerable)
        assertEquals("groups.retry", action.method)
        assertEquals(
            """{"room_id":"sales","task_id":"task-1"}""",
            action.call("sales")?.params?.toString(),
        )
    }

    @Test
    fun aRetryWithoutAValidTaskIsNotAnswerable() {
        val action = BotRoomAction.fromJson(json("""{"kind":"retry","task_id":"a task"}"""))

        assertFalse(action.isRetry)
        assertFalse(action.isAnswerable)
        assertNull(action.call("sales"))
    }

    @Test
    fun aDiscardSendsTheFenceItWasFencedBy() {
        val action = BotRoomAction.fromJson(
            json("""{"kind":"discard","member_id":"scout","task_id":"task-1","execution_generation":4}"""),
        )

        assertTrue(action.isDiscard)
        assertEquals("groups.discard", action.method)
        assertEquals(
            """{"room_id":"sales","task_id":"task-1","member_id":"scout","execution_generation":4}""",
            action.call("sales")?.params?.toString(),
        )
    }

    @Test
    fun aDiscardWithoutAGenerationIsNotAFenceAndIsNeverSent() {
        val action = BotRoomAction.fromJson(json("""{"kind":"discard","task_id":"task-1"}"""))

        assertFalse(action.isDiscard)
        assertFalse(action.isAnswerable)
        assertNull(action.call("sales"))
    }

    @Test
    fun anUnknownKindIsAttentionButNotACommand() {
        val action = BotRoomAction.fromJson(json("""{"kind":"waiting","task_id":"task-1"}"""))

        assertFalse(action.isAnswerable)
        assertNull(action.call("sales"))
        assertEquals("a pending row still names its kind", "waiting", action.id.kind)
    }
}
