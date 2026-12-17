package com.uzairansar.hermex.ui.bots

import com.uzairansar.hermex.data.repository.BotRoomHost
import com.uzairansar.hermex.data.repository.BotRoomHostReply
import com.uzairansar.hermex.transport.HermesHostRequest
import com.uzairansar.hermex.transport.HermesMethod
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Flat room timeline + inline Reply (#1870), ported from iOS `BotRoomReader`/`BotRoomView`:
 * Reply continues a message's thread, inserts the bot's `@handle`, and a plain send starts a
 * new thread.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BotRoomReplyTest {

    private val room = BotGroupRoom(
        id = "r1",
        name = "Room",
        members = listOf(
            BotGroupRoom.Member(id = "m1", profile = "ops", displayName = "Ops", handle = "ops"),
            BotGroupRoom.Member(id = "m2", profile = "qa", displayName = "QA", handle = null),
        ),
        authority = "gw-1",
        latestSeq = 7,
    )

    private fun JsonObject.textOrNull(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull

    private inner class Host : BotRoomHost {
        val calls = mutableListOf<HermesHostRequest>()
        private var sendSeq = 100

        override suspend fun open() = Unit

        override fun close() = Unit

        override suspend fun call(request: HermesHostRequest): BotRoomHostReply {
            calls += request
            return when (request.method) {
                HermesMethod.GroupsCapabilities -> BotRoomHostReply.Answered(
                    buildJsonObject {
                        put("driver", true)
                        put("authority_gateway_id", "gw-1")
                        put("max_log_limit", 200)
                        put(
                            "methods",
                            JsonArray(
                                listOf("groups.list", "groups.state", "groups.log", "groups.send")
                                    .map { JsonPrimitive(it) },
                            ),
                        )
                    },
                )
                HermesMethod.GroupsState -> BotRoomHostReply.Answered(
                    buildJsonObject {
                        put(
                            "room",
                            buildJsonObject {
                                put("room_id", "r1")
                                put("name", "Room")
                                put("authority_gateway_id", "gw-1")
                                put("latest_seq", 7)
                                put(
                                    "members",
                                    JsonArray(
                                        listOf(
                                            buildJsonObject {
                                                put("member_id", "m1")
                                                put("profile", "ops")
                                                put("display_name", "Ops")
                                                put("handle", "ops")
                                            },
                                            buildJsonObject {
                                                put("member_id", "m2")
                                                put("profile", "qa")
                                                put("display_name", "QA")
                                            },
                                        ),
                                    ),
                                )
                            },
                        )
                        put("driver_status", buildJsonObject {})
                    },
                )
                HermesMethod.GroupsLog -> BotRoomHostReply.Answered(
                    buildJsonObject {
                        put("cursor", 7)
                        put("has_more", false)
                        put(
                            "events",
                            JsonArray(
                                listOf(
                                    memberEvent(1, "Hello there\nsecond line", threadId = "t-1", memberId = "m1"),
                                    userEvent(2, "Question", threadId = "t-2"),
                                    memberEvent(3, "No thread", memberId = "m1"),
                                    memberEvent(4, "Thread no handle", threadId = "t-4", memberId = "m2"),
                                    memberEvent(5, "No way", memberId = "m2"),
                                    userEvent(6, "Own no thread"),
                                    memberEvent(7, "   ", memberId = "m1"),
                                ),
                            ),
                        )
                    },
                )
                HermesMethod.GroupsSend -> {
                    val roomId = request.params.textOrNull("room_id")
                    val eventId = request.params.textOrNull("event_id")
                    val payload = request.params["payload"] as? JsonObject
                    val seq = sendSeq++
                    BotRoomHostReply.Answered(
                        buildJsonObject {
                            put("accepted", true)
                            put("client_event_id", eventId)
                            put(
                                "event",
                                buildJsonObject {
                                    put("seq", seq)
                                    put("event_id", "user:test-$seq")
                                    put("room_id", roomId)
                                    put("kind", "message.user")
                                    put("actor", buildJsonObject { put("display_name", "Me") })
                                    put("payload", payload ?: JsonObject(emptyMap()))
                                    put("created_at", 2.0)
                                },
                            )
                        },
                    )
                }
                else -> BotRoomHostReply.Unsent
            }
        }

        private fun memberEvent(seq: Int, text: String, threadId: String? = null, memberId: String): JsonObject =
            buildJsonObject {
                put("seq", seq)
                put("kind", "message.member")
                put("actor", buildJsonObject { put("id", memberId) })
                put(
                    "payload",
                    buildJsonObject {
                        put("text", text)
                        if (threadId != null) put("thread_id", threadId)
                        put("member_id", memberId)
                    },
                )
                put("created_at", 1.0)
            }

        private fun userEvent(seq: Int, text: String, threadId: String? = null): JsonObject =
            buildJsonObject {
                put("seq", seq)
                put("kind", "message.user")
                put("actor", buildJsonObject { put("display_name", "Me") })
                put(
                    "payload",
                    buildJsonObject {
                        put("text", text)
                        if (threadId != null) put("thread_id", threadId)
                    },
                )
                put("created_at", 1.0)
            }
    }

    private suspend fun openedReader(
        scope: CoroutineScope,
        host: Host = Host(),
    ): Pair<BotRoomReader, Host> {
        val reader = BotRoomReader(hostFactory = { host }, scope = scope)
        reader.open(room, UUID.randomUUID())
        return reader to host
    }

    @Test
    fun replyOffersOnlyForMessagesWithAThreadOrBotHandle() = runTest {
        val (reader, _) = openedReader(backgroundScope)
        val events = reader.state.value!!.events.associateBy { it.seq }

        assertTrue(reader.offersReply(events.getValue(1)))
        assertTrue(reader.offersReply(events.getValue(2)))
        assertTrue("a bot message with a handle replies without a thread", reader.offersReply(events.getValue(3)))
        assertTrue("a thread replies even when the member has no handle", reader.offersReply(events.getValue(4)))
        assertFalse("no thread and no handle cannot continue a thread", reader.offersReply(events.getValue(5)))
        assertFalse("own message with no thread cannot be replied to", reader.offersReply(events.getValue(6)))
        assertFalse("blank text has no quote", reader.offersReply(events.getValue(7)))
    }

    @Test
    fun replySetsTheChipAndInsertsTheBotHandleOnce() = runTest {
        val (reader, _) = openedReader(backgroundScope)
        val events = reader.state.value!!.events.associateBy { it.seq }

        reader.reply(events.getValue(1))

        val state = reader.state.value!!
        assertEquals(BotRoomReader.Reply(threadId = "t-1", name = "Ops", quote = "Hello there"), state.reply)
        assertEquals("@ops ", state.draft)
        assertEquals(1, state.replyRequest)

        reader.setDraft("@ops hello")
        reader.reply(events.getValue(3))
        assertEquals("@ops hello", reader.state.value!!.draft)
        assertNull(reader.state.value!!.reply?.threadId)
        assertEquals(2, reader.state.value!!.replyRequest)

        reader.cancelReply()
        assertNull(reader.state.value!!.reply)
    }

    @Test
    fun sendingAReplyUsesTheRepliedThreadAndAPlainSendStartsANewOne() = runTest {
        val (reader, host) = openedReader(backgroundScope)
        val events = reader.state.value!!.events.associateBy { it.seq }

        reader.reply(events.getValue(1))
        reader.setDraft("@ops hello")
        reader.send()

        val replyPayload = host.calls.last { it.method == HermesMethod.GroupsSend }
            .params["payload"] as JsonObject
        assertEquals("t-1", replyPayload.textOrNull("thread_id"))
        assertEquals("@ops hello", replyPayload.textOrNull("text"))
        assertEquals("", reader.state.value!!.draft)
        assertNull(reader.state.value!!.reply)

        reader.setDraft("fresh topic")
        reader.send()

        val plainPayload = host.calls.last { it.method == HermesMethod.GroupsSend }
            .params["payload"] as JsonObject
        val plainThread = plainPayload.textOrNull("thread_id")
        assertTrue(!plainThread.isNullOrBlank())
        assertNotEquals("t-1", plainThread)
        assertEquals("fresh topic", plainPayload.textOrNull("text"))
    }
}
