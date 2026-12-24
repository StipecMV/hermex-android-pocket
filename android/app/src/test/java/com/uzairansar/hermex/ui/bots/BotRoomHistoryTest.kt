package com.uzairansar.hermex.ui.bots

import com.uzairansar.hermex.data.repository.BotRoomHost
import com.uzairansar.hermex.data.repository.BotRoomHostReply
import com.uzairansar.hermex.transport.HermesHostRequest
import com.uzairansar.hermex.transport.HermesMethod
import java.io.File
import java.nio.file.Files
import java.util.UUID
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The room reader saves what it reads into the phone-local history (#566 S2 residual,
 * iOS `BotRoomReader.readPages`'s `cache.appendRoom`, `BotRoomReader.swift:444-456`):
 * opening a room leaves its messages searchable in the Bots search.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BotRoomHistoryTest {
    private val directory: File = Files.createTempDirectory("bot-room-history-test").toFile().also {
        it.deleteOnExit()
    }

    private val room = BotGroupRoom(
        id = "r1",
        name = "Room",
        members = listOf(BotGroupRoom.Member(id = "m1", profile = "ops", displayName = "Ops", handle = "ops")),
        authority = "gw-1",
        latestSeq = 3,
    )

    private class Host : BotRoomHost {
        override suspend fun open() = Unit

        override fun close() = Unit

        override suspend fun call(request: HermesHostRequest): BotRoomHostReply = when (request.method) {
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
                            put("latest_seq", 3)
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
                    put("cursor", 3)
                    put("has_more", false)
                    put(
                        "events",
                        JsonArray(
                            listOf(
                                buildJsonObject {
                                    put("seq", 1)
                                    put("kind", "message.member")
                                    put("actor", buildJsonObject { put("id", "m1") })
                                    put(
                                        "payload",
                                        buildJsonObject {
                                            put("text", "Deploy is green")
                                            put("member_id", "m1")
                                        },
                                    )
                                    put("created_at", 1.0)
                                },
                                buildJsonObject {
                                    put("seq", 2)
                                    put("kind", "message.user")
                                    put("actor", buildJsonObject { put("display_name", "Me") })
                                    put("payload", buildJsonObject { put("text", "Ship it") })
                                    put("created_at", 2.0)
                                },
                                buildJsonObject {
                                    put("seq", 3)
                                    put("kind", "turn.failed")
                                    put("payload", buildJsonObject { put("text", "deploy turned noisy") })
                                    put("created_at", 3.0)
                                },
                            ),
                        ),
                    )
                },
            )

            else -> BotRoomHostReply.Unsent
        }
    }

    @Test
    fun openingARoomSavesItsMessagesWhereTheSearchFindsThem() = runTest {
        val cache = BotHistoryCache(directory = directory, now = { 5_000_000L })
        val reader = BotRoomReader(
            hostFactory = { Host() },
            scope = backgroundScope,
            history = cache.recorder("server-a"),
        )

        reader.open(room, UUID.randomUUID())

        val saved = cache.roomHistory("server-a", room.id)
        assertNotNull("the room read is saved on the phone", saved)
        assertEquals(listOf("Deploy is green", "Ship it"), saved!!.messages.map { it.text })
        assertEquals(listOf("Ops", "You"), saved.messages.map { it.sender })
        assertEquals(3, saved.cursor)

        val hits = cache.search("server-a", "GREEN")
        assertEquals(1, hits.size)
        assertEquals("Deploy is green", hits.single().message.text)
        assertEquals(BotRoomEvent.KIND_MESSAGE_MEMBER, hits.single().message.role)
        assertEquals("Room", hits.single().snapshot.roomName)
    }

    @Test
    fun aRoomReadWithoutAHistorySeamStillOpens() = runTest {
        val reader = BotRoomReader(hostFactory = { Host() }, scope = backgroundScope)
        reader.open(room, UUID.randomUUID())
        assertEquals(BotRoomReader.Link.Live, reader.state.value!!.link)
        assertTrue(reader.state.value!!.events.any { it.isMessage })
    }
}
