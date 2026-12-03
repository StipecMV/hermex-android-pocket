package com.uzairansar.hermex.data.repository

import com.uzairansar.hermex.transport.HermesHostRequest
import com.uzairansar.hermex.transport.HermesMethod
import com.uzairansar.hermex.transport.HermesProfileApplied
import com.uzairansar.hermex.transport.HermesProfileCalls
import com.uzairansar.hermex.transport.HermesProfileChanges
import com.uzairansar.hermex.transport.HermesProfileModel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The bot model sheet's data layer: `profiles.describe` read, `profiles.configure` write, and
 * the three-way mapping every answer takes — loaded/applied, refused, or unsent
 * (`BotProfileEditor.load` `:142-186`, `save` `:336-371`).
 *
 * A socket that was never opened is `Unavailable`, never a thrown failure: the sheet has to say
 * it could not reach the host instead of inventing a refusal. A write this app must never send
 * (no field at all, a model without its provider) is refused locally and never reaches the wire
 * (`ProfileChanges.isAdmissible`).
 */
class BotModelRepositoryTest {

    @Test
    fun `describe asks for the Profile by name and nothing else`() = runBlocking {
        val host = ScriptedHost(replies = listOf(BotModelHostReply.Answered(details("scout"))))

        val read = BotModelRepository(host).describe("scout")

        val request = host.requests.single()
        assertEquals(HermesMethod.ProfilesDescribe, request.method)
        assertEquals(setOf("name"), request.params.keys)
        assertEquals("scout", request.params.text("name"))
        assertTrue(read is BotProfileRead.Loaded)
    }

    @Test
    fun `describe decodes the model pair from the answer`() = runBlocking {
        val host = ScriptedHost(
            replies = listOf(
                BotModelHostReply.Answered(
                    payload("""{"name":"scout","description":"","soul":"","model":{"default":"gpt-5","provider":"openai"}}"""),
                ),
            ),
        )

        val read = BotModelRepository(host).describe("scout")

        val details = (read as BotProfileRead.Loaded).details
        assertEquals("gpt-5", details.modelId)
        assertEquals("openai", details.modelProvider)
    }

    @Test
    fun `describe reads an answer that names another Profile as a refusal`() = runBlocking {
        val host = ScriptedHost(
            replies = listOf(BotModelHostReply.Answered(payload("""{"name":"other","model":{"default":"gpt-5","provider":"openai"}}"""))),
        )

        assertEquals(BotProfileRead.Refused(null), BotModelRepository(host).describe("scout"))
    }

    @Test
    fun `describe refuses a blank Profile name without asking the host`() = runBlocking {
        val host = ScriptedHost(replies = listOf(BotModelHostReply.Answered(details("scout"))))
        val repository = BotModelRepository(host)

        assertEquals(BotProfileRead.Refused(null), repository.describe(""))
        assertEquals(BotProfileRead.Refused(null), repository.describe("   "))
        assertTrue(host.requests.isEmpty())
    }

    @Test
    fun `describe prefers the host error's detail over its message`() = runBlocking {
        val host = ScriptedHost(
            replies = listOf(
                BotModelHostReply.Failed(
                    code = 4017,
                    message = "Unknown Profile.",
                    detail = "There is no Profile called scout.",
                ),
            ),
        )

        val read = BotModelRepository(host).describe("scout")

        assertEquals(BotProfileRead.Refused("There is no Profile called scout."), read)
    }

    @Test
    fun `describe falls back to the message and then to no words`() = runBlocking {
        val host = ScriptedHost(
            replies = listOf(
                BotModelHostReply.Failed(code = 4001, message = "Busy."),
                BotModelHostReply.Failed(code = null, message = "  ", detail = ""),
            ),
        )
        val repository = BotModelRepository(host)

        assertEquals(BotProfileRead.Refused("Busy."), repository.describe("scout"))
        assertEquals(BotProfileRead.Refused(null), repository.describe("scout"))
    }

    @Test
    fun `describe with no socket is unavailable, not a refusal`() = runBlocking {
        assertEquals(BotProfileRead.Unavailable, BotModelRepository(null).describe("scout"))
        assertEquals(BotProfileRead.Unavailable, BotModelRepository(ScriptedHost()).describe("scout"))
    }

    @Test
    fun `configure sends the pair under the wire keys iOS writes`() = runBlocking {
        val host = ScriptedHost(replies = listOf(BotModelHostReply.Answered(payload("""{"applied":{"model":true}}"""))))

        val write = BotModelRepository(host).configure(changes())

        val request = host.requests.single()
        assertEquals(HermesMethod.ProfilesConfigure, request.method)
        assertEquals(setOf("name", "model", "provider"), request.params.keys)
        assertEquals("scout", request.params.text("name"))
        assertEquals("gpt-5", request.params.text("model"))
        assertEquals("openai", request.params.text("provider"))
        assertEquals(BotModelWrite.Applied(HermesProfileApplied(fields = setOf("model"))), write)
    }

    @Test
    fun `configure adds the confirmation flag only on a resent write`() = runBlocking {
        val host = ScriptedHost(
            replies = listOf(
                BotModelHostReply.Answered(payload("""{"applied":{"model":true}}""")),
                BotModelHostReply.Answered(payload("""{"applied":{"model":true}}""")),
            ),
        )
        val repository = BotModelRepository(host)

        repository.configure(changes())
        repository.configure(changes(confirmed = true))

        assertFalse("confirm_expensive_model" in host.requests[0].params)
        assertEquals(true, host.requests[1].params["confirm_expensive_model"]?.jsonPrimitive?.boolean)
    }

    @Test
    fun `configure decodes the confirmation the host asked for`() = runBlocking {
        val host = ScriptedHost(
            replies = listOf(
                BotModelHostReply.Answered(
                    payload(
                        """{"applied":{},"confirm_required":true,"confirm_message":"This model costs a lot. Continue?"}""",
                    ),
                ),
            ),
        )

        val write = BotModelRepository(host).configure(changes()) as BotModelWrite.Applied

        assertTrue(write.applied.confirmRequired)
        assertEquals("This model costs a lot. Continue?", write.applied.confirmMessage)
        assertTrue(write.applied.fields.isEmpty())
    }

    @Test
    fun `configure reads an answer without applied flags as nothing written`() = runBlocking {
        val host = ScriptedHost(replies = listOf(BotModelHostReply.Answered(payload("{}"))))

        val write = BotModelRepository(host).configure(changes())

        assertEquals(BotModelWrite.Applied(HermesProfileApplied()), write)
    }

    @Test
    fun `configure refuses a write this app must never send`() = runBlocking {
        val host = ScriptedHost(
            replies = listOf(BotModelHostReply.Answered(payload("""{"applied":{"model":true}}"""))),
        )
        val repository = BotModelRepository(host)

        assertEquals(
            BotModelWrite.Refused(null),
            repository.configure(HermesProfileChanges(name = "scout")),
        )
        assertEquals(
            BotModelWrite.Refused(null),
            repository.configure(changes().copy(model = HermesProfileModel(id = "gpt-5", provider = ""))),
        )
        assertTrue(host.requests.isEmpty())
    }

    @Test
    fun `configure maps a host error to a refusal with its words`() = runBlocking {
        val host = ScriptedHost(
            replies = listOf(
                BotModelHostReply.Failed(
                    code = 4022,
                    message = "Model rejected.",
                    detail = "That provider is not configured.",
                ),
            ),
        )

        assertEquals(
            BotModelWrite.Refused("That provider is not configured."),
            BotModelRepository(host).configure(changes()),
        )
    }

    @Test
    fun `configure with no socket is unavailable`() = runBlocking {
        assertEquals(BotModelWrite.Unavailable, BotModelRepository(null).configure(changes()))
    }

    @Test
    fun `close releases the host the sheet opened`() {
        val host = ScriptedHost()

        BotModelRepository(host).close()

        assertEquals(1, host.closed)
    }

    @Test
    fun `close without a host is harmless`() {
        BotModelRepository(null).close()
    }

    private fun changes(confirmed: Boolean = false) = HermesProfileChanges(
        name = "scout",
        model = HermesProfileModel(id = "gpt-5", provider = "openai"),
        confirmExpensiveModel = confirmed,
    )

    private fun details(name: String): JsonObject = payload("""{"name":"$name","description":"","soul":""}""")

    private fun payload(json: String): JsonObject = Json.parseToJsonElement(json).jsonObject

    private fun JsonObject.text(key: String): String? = this[key]?.jsonPrimitive?.content

    private class ScriptedHost(
        replies: List<BotModelHostReply> = emptyList(),
    ) : BotModelHost {
        private val script = replies.toMutableList()
        val requests = CopyOnWriteArrayList<HermesHostRequest>()
        var closed = 0
            private set

        override suspend fun call(request: HermesHostRequest): BotModelHostReply {
            requests += request
            return script.removeFirstOrNull() ?: BotModelHostReply.Unsent
        }

        override fun close() {
            closed += 1
        }
    }
}
