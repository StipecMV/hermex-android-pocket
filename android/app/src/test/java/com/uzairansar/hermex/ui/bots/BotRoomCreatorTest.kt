package com.uzairansar.hermex.ui.bots

import com.uzairansar.hermex.data.repository.BotRoomHost
import com.uzairansar.hermex.data.repository.BotRoomHostReply
import com.uzairansar.hermex.transport.HermesHostRequest
import com.uzairansar.hermex.transport.HermesMethod
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The New Group Chat sheet's create attempt (#390, iOS `BotRoomCreator`, `BotRoomCreator.swift`)
 * and the room reader's rename/disband gating (`BotRoomReader.swift:265-269`).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BotRoomCreatorTest {
    @Test
    fun createReadsCapabilitiesSendsOneCreationAndAcceptsItsRoom() = runTest {
        var createdId = ""
        val host = ScriptedRoomHost()
        host.answers["groups.capabilities"] = { BotRoomHostReply.Answered(capsJson()) }
        host.answers["groups.create"] = { params ->
            createdId = params.str("room_id")
            BotRoomHostReply.Answered(
                buildJsonObject { put("room", roomJson(createdId, name = params.str("name"))) },
            )
        }
        val creator = creatorFor(host, "a", "b")
        creator.create()

        val state = creator.state.value
        assertEquals(createdId, state.created?.id)
        assertFalse(state.busy)
        val create = host.calls.single { it.method == HermesMethod.GroupsCreate }
        assertEquals("Group Chat", create.params.str("name"))
        assertEquals(2, (create.params["members"] as JsonArray).size)
        assertEquals(listOf("groups.capabilities", "groups.create"), host.calls.map { it.method })
    }

    @Test
    fun retryReusesTheSameRoomIdAfterARefusedReply() = runTest {
        val ids = mutableListOf<String>()
        var attempts = 0
        val host = ScriptedRoomHost()
        host.answers["groups.capabilities"] = { BotRoomHostReply.Answered(capsJson()) }
        host.answers["groups.create"] = { params ->
            ids += params.str("room_id")
            attempts += 1
            if (attempts == 1) {
                BotRoomHostReply.Failed(code = 5000, reason = "boom")
            } else {
                BotRoomHostReply.Answered(buildJsonObject { put("room", roomJson(ids.last())) })
            }
        }
        val creator = creatorFor(host, "a", "b")
        creator.create()

        assertNull(creator.state.value.created)
        assertNotNull(creator.state.value.attempt)
        assertEquals("The host refused the group creation.", creator.state.value.message)
        assertFalse("the name is frozen once an attempt was sent", run {
            creator.setName("Another name")
            creator.state.value.name == "Another name"
        })

        creator.create()

        assertEquals("a retry never makes a second room", 1, ids.toSet().size)
        assertEquals(ids.first(), creator.state.value.created?.id)
    }

    @Test
    fun aBotThatCanNoLongerJoinIsDroppedBeforeSending() = runTest {
        val host = ScriptedRoomHost()
        host.answers["groups.capabilities"] = { BotRoomHostReply.Answered(capsJson(seatable = listOf("a"))) }
        val creator = creatorFor(host, "a", "b")
        creator.create()

        assertTrue(host.calls.none { it.method == HermesMethod.GroupsCreate })
        val state = creator.state.value
        assertEquals(listOf("a"), state.selected.map { it.id })
        assertEquals(setOf("a"), state.seatable)
        assertEquals(
            "A bot you chose can’t join group chats on this Hermes any more. Go back and choose again.",
            state.message,
        )
    }

    @Test
    fun aRefusedCreateIsReconciledAgainstTheRoomList() = runTest {
        val host = ScriptedRoomHost()
        var dispatchedId = ""
        host.answers["groups.capabilities"] = { BotRoomHostReply.Answered(capsJson()) }
        host.answers["groups.create"] = { params ->
            dispatchedId = params.str("room_id")
            BotRoomHostReply.Failed(code = 4110, reason = "already_exists")
        }
        host.answers["groups.list"] = {
            BotRoomHostReply.Answered(
                buildJsonObject {
                    put("rooms", buildJsonArray { add(roomJson(dispatchedId)) })
                    put("next_offset", JsonNull)
                },
            )
        }
        var reconciled: List<BotGroupRoom> = emptyList()
        val creator = BotRoomCreator(
            roster = listOf(bot("a"), bot("b")),
            hostFactory = { host },
            onReconciled = { reconciled = it },
        )
        creator.select(bot("a"))
        creator.select(bot("b"))
        creator.create()

        assertEquals(dispatchedId, creator.state.value.created?.id)
        assertNull(creator.state.value.message)
        assertTrue(host.calls.any { it.method == HermesMethod.GroupsList })
        assertEquals(listOf(dispatchedId), reconciled.map { it.id })
    }

    @Test
    fun suspendAfterDispatchReportsAnUnknownOutcome() = runTest {
        val gate = CompletableDeferred<BotRoomHostReply>()
        val host = ScriptedRoomHost()
        host.answers["groups.capabilities"] = { BotRoomHostReply.Answered(capsJson()) }
        host.answers["groups.create"] = { gate.await() }
        val creator = creatorFor(host, "a", "b")

        val job = launch { creator.create() }
        advanceUntilIdle()
        assertNotNull(creator.state.value.attempt)

        creator.suspend()

        assertEquals(BotRoomCreator.OUTCOME_UNKNOWN, creator.state.value.message)
        assertFalse(creator.state.value.busy)

        gate.complete(BotRoomHostReply.Unsent)
        job.join()
        assertNull(creator.state.value.created)
    }

    @Test
    fun renameAndDisbandFollowTheHostsCapabilitiesAndBusyState() {
        val room = BotGroupRoom(id = "r1", name = "Room", members = emptyList(), authority = "gw-1")
        val base = BotRoomReader.State(room = room)
        assertFalse(base.showsRename)
        assertFalse(base.showsDisband)

        val caps = BotRoomCapabilities(
            enabled = true,
            authority = "gw-1",
            methods = setOf("groups.rename", "groups.disband"),
        )
        val live = base.copy(capabilities = caps, link = BotRoomReader.Link.Live)
        assertTrue(live.showsRename)
        assertTrue(live.showsDisband)
        assertTrue(live.mayRename)
        assertTrue(live.mayDisband)

        assertFalse(live.copy(foreignAuthority = true).showsRename)
        assertFalse(live.copy(foreignAuthority = true).showsDisband)
        assertFalse(live.copy(busy = true).mayRename)
        assertFalse(live.copy(awaitingStop = true).mayDisband)
        assertFalse(live.copy(capabilities = caps.copy(methods = setOf("groups.rename"))).showsDisband)
    }

    private fun creatorFor(host: ScriptedRoomHost, vararg ids: String): BotRoomCreator =
        BotRoomCreator(
            roster = ids.map { bot(it) },
            hostFactory = { host },
        ).also { creator -> ids.forEach { creator.select(bot(it)) } }
}

private fun bot(id: String, hidden: Boolean = false) = BotSummary(
    id = id,
    name = id,
    description = null,
    model = null,
    isActive = false,
    isDefault = false,
    hidden = hidden,
)

/** Reads a string only from a literal JSON string, as the room wire's `text` does. */
private fun JsonObject.str(key: String): String =
    (get(key) as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content ?: ""

private fun capsJson(seatable: List<String>? = null): JsonObject = buildJsonObject {
    put("driver", true)
    put("authority_gateway_id", "gw-1")
    put(
        "methods",
        buildJsonArray {
            listOf(
                "groups.list", "groups.state", "groups.log",
                "groups.create", "groups.rename", "groups.disband",
            ).forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) }
        },
    )
    if (seatable != null) {
        put(
            "seatable_profiles",
            buildJsonArray { seatable.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } },
        )
    }
}

private fun roomJson(
    id: String,
    name: String = "Group Chat",
    authority: String = "gw-1",
    members: List<String> = listOf("a", "b"),
): JsonObject = buildJsonObject {
    put("room_id", id)
    put("name", name)
    put("authority_gateway_id", authority)
    put(
        "members",
        buildJsonArray {
            members.forEach { member ->
                add(
                    buildJsonObject {
                        put("member_id", member)
                        put("profile", member)
                        put("handle", member)
                        put("display_name", member)
                    },
                )
            }
        },
    )
}

private class ScriptedRoomHost : BotRoomHost {
    val answers: MutableMap<String, suspend (JsonObject) -> BotRoomHostReply> = mutableMapOf()
    val calls: MutableList<HermesHostRequest> = mutableListOf()

    override suspend fun open() = Unit

    override suspend fun call(request: HermesHostRequest): BotRoomHostReply {
        calls += request
        val answer = answers[request.method] ?: return BotRoomHostReply.Unsent
        return answer(request.params)
    }

    override fun close() = Unit
}
