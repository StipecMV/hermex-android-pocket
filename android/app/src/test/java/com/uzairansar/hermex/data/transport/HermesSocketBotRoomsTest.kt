package com.uzairansar.hermex.data.transport

import com.uzairansar.hermex.data.repository.BotRoomsRead
import com.uzairansar.hermex.transport.HermesMethod
import com.uzairansar.hermex.transport.HermesServerFrame
import com.uzairansar.hermex.ui.bots.BotGroupRoom
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The roster's room read (#225 S1): `groups.capabilities`, then `groups.list` paged while the
 * host offers `next_offset` (iOS `BotInbox.refreshRooms`, `BotInbox.swift:900-930`).
 *
 * The distinction that matters: a host that answers "rooms are off" is an empty roster, while a
 * socket that never became ready or refused a call is null — the roster keeps what it had rather
 * than claiming the host has no rooms.
 */
class HermesSocketBotRoomsTest {

    private fun JsonObject.at(key: String): String? =
        (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull

    private suspend fun readRooms(
        transport: FakeChatHostTransport,
        timeoutMillis: Long = 2_000,
    ): BotRoomsRead? {
        val rooms = HermesSocketBotRooms({ transport }, timeoutMillis)
        return coroutineScope {
            val job = async { rooms.read() }
            // `read` dials the socket and waits for `gateway.ready`; the fake answers now.
            yield()
            transport.ready()
            job.await()
        }
    }

    @Test
    fun `a disabled gate ends the read before any room is listed`() = runBlocking {
        val transport = FakeChatHostTransport()
        transport.answer = { method, id ->
            when (method) {
                HermesMethod.GroupsCapabilities -> respond(
                    id,
                    """{"driver":false,"methods":["groups.list","groups.state","groups.log"]}""",
                )

                else -> null
            }
        }

        val read = readRooms(transport)

        assertEquals(emptyList<BotGroupRoom>(), read?.rooms)
        assertFalse(read?.capabilities?.enabled == true)
        assertEquals(listOf(HermesMethod.GroupsCapabilities), transport.methods())
        assertEquals("the read closes its own socket", 1, transport.closed)
    }

    @Test
    fun `an enabled gate lists every page and drops disbanded and repeated rooms`() = runBlocking {
        val transport = FakeChatHostTransport()
        transport.answer = { method, id ->
            when (method) {
                HermesMethod.GroupsCapabilities -> respond(
                    id,
                    """{"driver":true,"methods":["groups.list","groups.state","groups.log"],
                        "authority_gateway_id":"gw-1","max_log_limit":80}""",
                )

                HermesMethod.GroupsList -> if ((transport.sentOf(method)?.params?.at("offset")) == "0") {
                    respond(
                        id,
                        """{"rooms":[
                             {"room_id":"sales","name":"Sales","latest_seq":4},
                             {"room_id":"old","name":"Old","disbanded_at":1733500000},
                             {"room_id":"sales","name":"Sales again"}],"next_offset":500}""",
                    )
                } else {
                    respond(
                        id,
                        """{"rooms":[{"room_id":"ops","name":"Ops","members":[
                             {"member_id":"scout","profile":"scout"}]}]}""",
                    )
                }

                else -> null
            }
        }

        val read = readRooms(transport)

        assertEquals(listOf("sales", "ops"), read?.rooms?.map { it.id })
        assertEquals("Sales", read?.rooms?.first()?.name)
        assertEquals(4, read?.rooms?.first()?.latestSeq)
        assertEquals("gw-1", read?.capabilities?.authority)
        assertEquals(80, read?.capabilities?.pageLimit)
        assertEquals(
            listOf(HermesMethod.GroupsCapabilities, HermesMethod.GroupsList, HermesMethod.GroupsList),
            transport.methods(),
        )
        assertEquals(listOf("0", "500"), transport.sent.filter { it.method == HermesMethod.GroupsList }.map { it.params.at("offset") })
        assertEquals("500", transport.sentOf(HermesMethod.GroupsList)?.params?.at("limit"))
        assertTrue(transport.closed == 1)
    }

    @Test
    fun `a refused list is not an empty roster`() = runBlocking {
        val transport = FakeChatHostTransport()
        transport.answer = { method, id ->
            when (method) {
                HermesMethod.GroupsCapabilities -> respond(
                    id,
                    """{"driver":true,"methods":["groups.list","groups.state","groups.log"]}""",
                )

                HermesMethod.GroupsList -> HermesServerFrame.Failure(id, JsonObject(emptyMap()))

                else -> null
            }
        }

        assertNull(readRooms(transport))
        assertEquals(1, transport.closed)
    }

    @Test
    fun `a capability answer that is not an object is not a read`() = runBlocking {
        val transport = FakeChatHostTransport()
        transport.answer = { _, _ -> null }

        assertNull(readRooms(transport, timeoutMillis = 200))
        assertEquals(1, transport.closed)
    }

    @Test
    fun `a host that never says ready yields nothing rather than an empty list`() = runBlocking {
        val transport = FakeChatHostTransport()
        val rooms = HermesSocketBotRooms({ transport }, timeoutMillis = 200)

        assertNull("the socket never becomes ready, so there is nothing to report", rooms.read())
        assertTrue("nothing was even asked", transport.sent.isEmpty())
        assertEquals(1, transport.closed)
    }

    @Test
    fun `a socket that fails its handshake yields nothing`() = runBlocking {
        val transport = FakeChatHostTransport()
        val rooms = HermesSocketBotRooms({ transport }, 2_000)
        val read = coroutineScope {
            val job = async { rooms.read() }
            yield()
            transport.listeners.lastOrNull()?.onFailure("socket failure")
            job.await()
        }

        assertNull(read)
        assertTrue(transport.sent.isEmpty())
        assertEquals(1, transport.closed)
    }

    @Test
    fun `a page without rooms is a refusal not an empty roster`() = runBlocking {
        val transport = FakeChatHostTransport()
        transport.answer = { method, id ->
            when (method) {
                HermesMethod.GroupsCapabilities -> respond(
                    id,
                    """{"driver":true,"methods":["groups.list","groups.state","groups.log"]}""",
                )

                else -> respond(id, """{"next_offset":500}""")
            }
        }

        assertNull(readRooms(transport))
    }

    @Test
    fun `a cursor that does not move forward stops the read`() = runBlocking {
        val transport = FakeChatHostTransport()
        transport.answer = { method, id ->
            when (method) {
                HermesMethod.GroupsCapabilities -> respond(
                    id,
                    """{"driver":true,"methods":["groups.list","groups.state","groups.log"]}""",
                )

                else -> respond(id, """{"rooms":[],"next_offset":0}""")
            }
        }

        assertNull(readRooms(transport))
    }

    private fun respond(id: Long, body: String): HermesServerFrame =
        HermesServerFrame.Response(id, Json.parseToJsonElement(body))
}
