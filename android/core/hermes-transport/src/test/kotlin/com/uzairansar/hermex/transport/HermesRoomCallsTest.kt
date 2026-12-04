package com.uzairansar.hermex.transport

import com.uzairansar.hermex.transport.HermesRoomCalls.CHOICE_DENY
import com.uzairansar.hermex.transport.HermesRoomCalls.CHOICE_ONCE
import com.uzairansar.hermex.transport.HermesRoomCalls.RoomAttempt
import com.uzairansar.hermex.transport.HermesRoomCalls.RoomCreation
import com.uzairansar.hermex.transport.HermesRoomCalls.RoomMember
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * The twelve `groups.*` wire shapes, pinned against `HermesCall.params(hostVersion:)`
 * (`HermesCall.swift:835-846`) and its admission rules (`:972-990`).
 *
 * These tests pin keys and methods, not just the builders: a key the host does not read is a
 * silent no-op on the server, so an invented one would look like success here and do nothing there.
 * They also pin every refusal, because each one is a frame this app must never write.
 */
class HermesRoomCallsTest {
    private fun params(json: JsonObject) = json.toString()

    @Test
    fun capabilitiesCarriesNoParams() {
        val request = HermesRoomCalls.capabilitiesRequest()

        assertEquals(HermesMethod.GroupsCapabilities, request.method)
        assertEquals("{}", params(request.params))
    }

    @Test
    fun listPagesAtTheHostsRoomPageSize() {
        val request = HermesRoomCalls.listRequest(offset = 500)

        assertEquals("groups.list", request.method)
        assertEquals("""{"limit":500,"offset":500}""", params(request.params))
    }

    @Test
    fun listRefusesANegativeOffset() {
        assertThrows { HermesRoomCalls.listRequest(offset = -1) }
    }

    @Test
    fun stateAndDisbandSendOnlyTheRoomId() {
        assertEquals("""{"room_id":"sales"}""", params(HermesRoomCalls.stateRequest("sales").params))
        assertEquals("groups.state", HermesRoomCalls.stateRequest("sales").method)
        assertEquals("""{"room_id":"sales"}""", params(HermesRoomCalls.disbandRequest("sales").params))
        assertEquals("groups.disband", HermesRoomCalls.disbandRequest("sales").method)
    }

    @Test
    fun logSendsTheRoomCursorAndLimit() {
        val request = HermesRoomCalls.logRequest(roomId = "sales", sinceSeq = 41, limit = 200)

        assertEquals("groups.log", request.method)
        assertEquals("""{"room_id":"sales","since_seq":41,"limit":200}""", params(request.params))
    }

    @Test
    fun logAdmitsTheWholeWindowRangeAndNothingElse() {
        HermesRoomCalls.logRequest("sales", sinceSeq = 0, limit = 1)
        HermesRoomCalls.logRequest("sales", sinceSeq = 0, limit = 500)

        assertThrows { HermesRoomCalls.logRequest("sales", sinceSeq = 0, limit = 0) }
        assertThrows { HermesRoomCalls.logRequest("sales", sinceSeq = 0, limit = 501) }
        assertThrows { HermesRoomCalls.logRequest("sales", sinceSeq = -1, limit = 200) }
        assertThrows { HermesRoomCalls.logRequest("sales room", sinceSeq = 0, limit = 200) }
    }

    @Test
    fun sendNestsTheTextAndThreadInsideThePayload() {
        val request = HermesRoomCalls.sendRequest(
            roomId = "sales",
            eventId = "event-1",
            text = "  morning  ",
            threadId = "thread-1",
        )

        assertEquals("groups.send", request.method)
        assertEquals(
            """{"room_id":"sales","event_id":"event-1","payload":{"text":"  morning  ","thread_id":"thread-1"}}""",
            params(request.params),
        )
    }

    @Test
    fun sendRefusesBlankTextAndAnOversizeBody() {
        assertThrows { HermesRoomCalls.sendRequest("sales", "event-1", "   ", "thread-1") }
        assertThrows {
            HermesRoomCalls.sendRequest("sales", "event-1", "x".repeat(64 * 1024 + 1), "thread-1")
        }
        assertThrows { HermesRoomCalls.sendRequest("sales", "event-1", "hi", "thread 1") }
    }

    @Test
    fun stopSendsTheRoomAndCancelId() {
        val request = HermesRoomCalls.stopRequest(roomId = "sales", cancelId = "cancel-1")

        assertEquals("groups.stop", request.method)
        assertEquals("""{"room_id":"sales","cancel_id":"cancel-1"}""", params(request.params))
    }

    @Test
    fun approveSendsTheWholePendingTuple() {
        val request = HermesRoomCalls.approveRequest(
            roomId = "sales",
            memberId = "scout",
            taskId = "task-1",
            executionGeneration = 3,
            requestId = "req-1",
            choice = CHOICE_ONCE,
        )

        assertEquals("groups.approve", request.method)
        assertEquals(
            """{"room_id":"sales","member_id":"scout","task_id":"task-1","execution_generation":3,""" +
                """"request_id":"req-1","choice":"once"}""",
            params(request.params),
        )
    }

    @Test
    fun approveRefusesSessionAndAlwaysBecauseARoomOffersNeither() {
        assertThrows {
            HermesRoomCalls.approveRequest("sales", "scout", "task-1", 3, "req-1", choice = "session")
        }
        assertThrows {
            HermesRoomCalls.approveRequest("sales", "scout", "task-1", 3, "req-1", choice = "always")
        }
        assertThrows {
            HermesRoomCalls.approveRequest("sales", "scout", "task-1", 0, "req-1", choice = CHOICE_DENY)
        }
    }

    @Test
    fun retrySendsRoomAndTaskAndKeepsTheFenceOffTheWire() {
        val request = HermesRoomCalls.retryRequest(
            roomId = "sales",
            taskId = "task-1",
            attempt = RoomAttempt(memberId = "chief, coder", executionGeneration = 2),
        )

        assertEquals("groups.retry", request.method)
        // iOS names the fence but does not send it for a retry (`HermesCall.swift:842`).
        assertEquals("""{"room_id":"sales","task_id":"task-1"}""", params(request.params))
    }

    @Test
    fun retryRefusesAnInadmissibleFenceAndAdmitsNone() {
        HermesRoomCalls.retryRequest("sales", "task-1", attempt = null)
        HermesRoomCalls.retryRequest("sales", "task-1", attempt = RoomAttempt("scout", 1))

        assertThrows { HermesRoomCalls.retryRequest("sales", "task-1", RoomAttempt("", 1)) }
        assertThrows { HermesRoomCalls.retryRequest("sales", "task-1", RoomAttempt("scout", 0)) }
    }

    @Test
    fun discardMergesTheAttemptFenceIntoTheWire() {
        val request = HermesRoomCalls.discardRequest(
            roomId = "sales",
            taskId = "task-1",
            attempt = RoomAttempt(memberId = "scout", executionGeneration = 4),
        )

        assertEquals("groups.discard", request.method)
        assertEquals(
            """{"room_id":"sales","task_id":"task-1","member_id":"scout","execution_generation":4}""",
            params(request.params),
        )
    }

    @Test
    fun discardRequiresAnAdmissibleFence() {
        assertThrows {
            HermesRoomCalls.discardRequest("sales", "task-1", RoomAttempt("scout", 0))
        }
    }

    @Test
    fun createSendsTheRoomNameAndSeatedMembers() {
        val request = HermesRoomCalls.createRequest(
            RoomCreation(
                roomId = "sales",
                name = "Sales",
                members = listOf(
                    RoomMember(memberId = "scout", profile = "scout", handle = "scout", displayName = "Scout"),
                    RoomMember(memberId = "default", profile = "default", handle = "hermes"),
                ),
            ),
        )

        assertEquals("groups.create", request.method)
        assertEquals(
            """{"room_id":"sales","name":"Sales","members":[""" +
                """{"member_id":"scout","profile":"scout","handle":"scout","display_name":"Scout"},""" +
                """{"member_id":"default","profile":"default","handle":"hermes"}]}""",
            params(request.params),
        )
    }

    @Test
    fun createAdmitsTwoToSixDistinctMembers() {
        fun creation(vararg handles: String) = RoomCreation(
            roomId = "sales",
            name = "Sales",
            members = handles.map { RoomMember(memberId = it, profile = it, handle = it) },
        )

        assertTrue(creation("scout", "coder").isAdmissible)
        assertTrue(creation("a", "b", "c", "d", "e", "f").isAdmissible)
        assertFalse("one member is not a room", creation("scout").isAdmissible)
        assertFalse(creation("a", "b", "c", "d", "e", "f", "g").isAdmissible)
        assertFalse("duplicate handles", creation("scout", "scout").isAdmissible)
        assertFalse("a handle the room addresses itself by", creation("all", "scout").isAdmissible)
        assertFalse(
            "a member id that is not its Profile",
            RoomCreation("sales", "Sales", listOf(
                RoomMember(memberId = "one", profile = "scout", handle = "scout"),
                RoomMember(memberId = "coder", profile = "coder", handle = "coder"),
            )).isAdmissible,
        )
        assertFalse(
            "a handle that does not match its Profile",
            RoomCreation("sales", "Sales", listOf(
                RoomMember(memberId = "scout", profile = "scout", handle = "s"),
                RoomMember(memberId = "coder", profile = "coder", handle = "coder"),
            )).isAdmissible,
        )
    }

    @Test
    fun createRefusesAnInadmissibleRoom() {
        assertThrows {
            HermesRoomCalls.createRequest(RoomCreation(roomId = "sales", name = "Sales", members = emptyList()))
        }
        assertThrows {
            HermesRoomCalls.createRequest(
                RoomCreation(
                    roomId = "sales",
                    name = "  ",
                    members = listOf(
                        RoomMember("scout", "scout", "scout"),
                        RoomMember("coder", "coder", "coder"),
                    ),
                ),
            )
        }
    }

    @Test
    fun renameSendsTheRoomEventAndName() {
        val request = HermesRoomCalls.renameRequest(roomId = "sales", eventId = "event-1", name = "Sales EU")

        assertEquals("groups.rename", request.method)
        assertEquals(
            """{"room_id":"sales","event_id":"event-1","name":"Sales EU"}""",
            params(request.params),
        )
        assertThrows { HermesRoomCalls.renameRequest("sales", "event-1", "   ") }
    }

    @Test
    fun everyGroupsMethodOnTheTransportHasABuilder() {
        val built = listOf(
            HermesRoomCalls.capabilitiesRequest().method,
            HermesRoomCalls.listRequest(0).method,
            HermesRoomCalls.stateRequest("sales").method,
            HermesRoomCalls.logRequest("sales", 0, 200).method,
            HermesRoomCalls.sendRequest("sales", "event-1", "hi", "thread-1").method,
            HermesRoomCalls.stopRequest("sales", "cancel-1").method,
            HermesRoomCalls.approveRequest("sales", "scout", "task-1", 1, "req-1", CHOICE_ONCE).method,
            HermesRoomCalls.retryRequest("sales", "task-1").method,
            HermesRoomCalls.discardRequest("sales", "task-1", RoomAttempt("scout", 1)).method,
            HermesRoomCalls.createRequest(
                RoomCreation(
                    "sales",
                    "Sales",
                    listOf(RoomMember("scout", "scout", "scout"), RoomMember("coder", "coder", "coder")),
                ),
            ).method,
            HermesRoomCalls.renameRequest("sales", "event-1", "Sales").method,
            HermesRoomCalls.disbandRequest("sales").method,
        )

        assertEquals(
            listOf(
                HermesMethod.GroupsCapabilities,
                HermesMethod.GroupsList,
                HermesMethod.GroupsState,
                HermesMethod.GroupsLog,
                HermesMethod.GroupsSend,
                HermesMethod.GroupsStop,
                HermesMethod.GroupsApprove,
                HermesMethod.GroupsRetry,
                HermesMethod.GroupsDiscard,
                HermesMethod.GroupsCreate,
                HermesMethod.GroupsRename,
                HermesMethod.GroupsDisband,
            ),
            built,
        )
    }

    @Test
    fun roomIdsStartWithAnAsciiAlphanumericAndStopAt128Characters() {
        assertTrue(RoomRpc.validId("a"))
        assertTrue(RoomRpc.validId("sales.EU_1:west-2"))
        assertTrue(RoomRpc.validId("a".repeat(128)))

        assertFalse(RoomRpc.validId("a".repeat(129)))
        assertFalse(RoomRpc.validId(""))
        assertFalse(RoomRpc.validId(".sales"))
        assertFalse(RoomRpc.validId("-sales"))
        assertFalse(RoomRpc.validId("sales room"))
        assertFalse(RoomRpc.validId("predajňa"))
    }

    @Test
    fun textStopsAt64KiBAndNameAtTwoHundredScalars() {
        assertTrue(RoomRpc.validText("hi"))
        assertFalse(RoomRpc.validText("   "))
        assertFalse(RoomRpc.validText("x".repeat(64 * 1024 + 1)))

        assertTrue(RoomRpc.validName("Sales"))
        assertFalse(RoomRpc.validName(" "))
        // Swift counts unicode scalars, so one emoji is one character, not two UTF-16 units.
        assertTrue(RoomRpc.validName("🤖".repeat(200)))
        assertFalse(RoomRpc.validName("🤖".repeat(201)))
    }

    private fun assertThrows(block: () -> Unit) {
        try {
            block()
            fail("expected the request to be refused before it reached the wire")
        } catch (expected: IllegalArgumentException) {
            // The refusal is the assertion.
        }
    }
}
