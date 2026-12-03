package com.uzairansar.hermex.ui.bots

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A `manage_connections` operation as the host writes it (iOS `BotConnectionOperation`,
 * `BotPendingRequest.swift:349-543`): the snapshot, the rows it carries, what each row may
 * be answered with, and the `result` `connection.respond` sends back.
 */
class BotConnectionOperationTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private fun operation(text: String) = BotConnectionOperation.fromJson(json(text))

    private fun target(text: String) = BotConnectionOperation.Target.from(json(text))

    private val twoTargets = """
        {"op_id":"op-1","seq":3,"deadline_at":1700000000.5,"settled":false,
         "targets":[
           {"name":"GitHub","kind":"connector","action":"connect","state":"pending",
            "connect_url":"https://example.com/oauth"},
           {"name":"files","kind":"mcp","action":"install","state":"failed",
            "detail":"Needs a token",
            "required_env":[{"name":"TOKEN","required":true,"secret":true},
                            {"name":"ROOT","required":false,"secret":false,"default":"/tmp"}]}
         ]}
    """

    @Test
    fun readsTheWholeSnapshot() {
        val operation = operation(twoTargets)

        assertEquals("op-1", operation?.opId)
        assertEquals(3, operation?.seq)
        assertEquals(1_700_000_000_500L, operation!!.deadlineMillis)
        assertFalse(operation.isSettled)
        assertEquals(listOf("GitHub", "files"), operation.targets.map { it.name })

        val github = operation.targets.first()
        assertEquals(BotConnectionOperation.Target.Kind.Connector, github.kind)
        assertEquals(BotConnectionOperation.Target.Action.Connect, github.action)
        assertEquals(BotConnectionOperation.Target.State.Pending, github.state)
        assertEquals("https://example.com/oauth", github.connectUrl)

        val files = operation.targets.last()
        assertEquals("Needs a token", files.detail)
        assertEquals(listOf("TOKEN", "ROOT"), files.requiredEnv.map { it.name })
        assertTrue(files.requiredEnv.first().isRequired)
        assertTrue(files.requiredEnv.first().isSecret)
        // A secret's default is never read, so a value cannot leak back out of the model.
        assertEquals("/tmp", files.requiredEnv.last().defaultValue)
    }

    /** An absent required/secret flag means the host's own defaults: required and masked. */
    @Test
    fun envFieldDefaultsAreRequiredAndSecret() {
        val field = BotConnectionOperation.EnvField.from(json("""{"name":" TOKEN "}"""))

        assertEquals("TOKEN", field?.name)
        assertTrue(field!!.isRequired)
        assertTrue(field.isSecret)
        assertNull(field.defaultValue)
        assertEquals("", field.valueIn(emptyMap()))
        assertEquals("typed", field.valueIn(mapOf("TOKEN" to "typed")))

        val plain = BotConnectionOperation.EnvField.from(json("""{"name":"ROOT","secret":false,"required":false}"""))
        assertFalse(plain!!.isSecret)
        assertFalse(plain.isRequired)
    }

    /** A value the build does not know keeps its row readable but offers nothing. */
    @Test
    fun anUnknownVocabularyKeepsTheRowWithoutActions() {
        val unknown = target("""{"name":"mystery","kind":"gadget","action":"teleport","state":"somewhere"}""")

        assertEquals("mystery", unknown?.name)
        assertNull(unknown?.kind)
        assertNull(unknown?.action)
        assertNull(unknown?.state)
        assertFalse(unknown!!.canSkip)
        assertFalse(unknown.canConnect)
        assertFalse(unknown.finishesOnTheMac)
        assertNull(unknown.linkToOpen)
    }

    /** Only an id, a counter, a deadline and a readable row make an operation. */
    @Test
    fun anIncompleteSnapshotIsNotAnOperation() {
        assertNull(operation("""{"seq":1,"deadline_at":1,"targets":[{"name":"a"}]}"""))
        assertNull(operation("""{"op_id":"op","deadline_at":1,"targets":[{"name":"a"}]}"""))
        assertNull(operation("""{"op_id":"op","seq":1,"targets":[{"name":"a"}]}"""))
        assertNull(operation("""{"op_id":"op","seq":1,"deadline_at":0,"targets":[{"name":"a"}]}"""))
        assertNull(operation("""{"op_id":"op","seq":1,"deadline_at":-5,"targets":[{"name":"a"}]}"""))
        assertNull(operation("""{"op_id":"op","seq":1,"deadline_at":5,"targets":[]}"""))
        assertNull(operation("""{"op_id":"op","seq":1,"deadline_at":5,"targets":[{"kind":"mcp"}]}"""))
        assertNull(BotConnectionOperation.fromJson(null))
    }

    /** Server order, one row per name: a repeated name is the same row. */
    @Test
    fun aRepeatedRowKeepsItsFirstPosition() {
        val operation = operation(
            """{"op_id":"op","seq":1,"deadline_at":5,"targets":[
                 {"name":"files","kind":"mcp","action":"enable","state":"pending","detail":"first"},
                 {"name":"files","kind":"mcp","action":"enable","state":"pending","detail":"second"}
               ]}""",
        )

        assertEquals(1, operation?.targets?.size)
        assertEquals("first", operation?.targets?.single()?.detail)
    }

    @Test
    fun onlyAnOpenRowCanBeSkipped() {
        fun listOfState(state: String) = target("""{"name":"a","kind":"connector","action":"connect","state":"$state"}""")

        listOf("pending", "initiated", "failed", "expired").forEach { state ->
            assertTrue(state, listOfState(state)!!.canSkip)
        }
        listOf("connected", "skipped", "unavailable", "not_connected").forEach { state ->
            assertFalse(state, listOfState(state)!!.canSkip)
        }
    }

    /** A connector's sign-in finishes in the browser; only an https link is offered. */
    @Test
    fun onlyALiveHttpsConnectorOpensInTheBrowser() {
        val live = target(
            """{"name":"GitHub","kind":"connector","action":"connect","state":"pending",
               "connect_url":"https://github.com/login"}""",
        )
        assertEquals("https://github.com/login", live?.linkToOpen)

        listOf(
            """{"name":"a","kind":"connector","action":"connect","state":"pending","connect_url":"http://x.test"}""",
            """{"name":"a","kind":"connector","action":"connect","state":"connected","connect_url":"https://x.test"}""",
            """{"name":"a","kind":"mcp","action":"authorize","state":"pending","connect_url":"https://x.test"}""",
            """{"name":"a","kind":"connector","action":"connect","state":"pending"}""",
        ).forEach { row -> assertNull(row, target(row)?.linkToOpen) }
    }

    /** An MCP sign-in redirects to the host's loopback, so the phone never gets the link. */
    @Test
    fun anMcpSignInFinishesOnTheMac() {
        assertTrue(
            target("""{"name":"a","kind":"mcp","action":"authorize","state":"pending"}""")!!.finishesOnTheMac,
        )
        assertTrue(
            target("""{"name":"a","kind":"mcp","action":"connect","state":"failed","connect_url":"http://127.0.0.1:1"}""")!!
                .finishesOnTheMac,
        )
        assertFalse(
            target("""{"name":"a","kind":"mcp","action":"authorize","state":"connected"}""")!!.finishesOnTheMac,
        )
        assertFalse(
            target("""{"name":"a","kind":"connector","action":"authorize","state":"pending"}""")!!.finishesOnTheMac,
        )
    }

    @Test
    fun onlyAnMcpEnableOrInstallConnectsFromThePhone() {
        fun row(text: String) = target(text)

        assertTrue(row("""{"name":"a","kind":"mcp","action":"enable","state":"pending"}""")!!.canConnect)
        assertTrue(row("""{"name":"a","kind":"mcp","action":"install","state":"failed"}""")!!.canConnect)
        // A sign-in with a link finishes on the Mac; a connector is never approved here.
        assertFalse(
            row("""{"name":"a","kind":"mcp","action":"install","state":"pending","connect_url":"http://127.0.0.1"}""")!!
                .canConnect,
        )
        assertFalse(row("""{"name":"a","kind":"connector","action":"connect","state":"pending"}""")!!.canConnect)
        assertFalse(row("""{"name":"a","kind":"mcp","action":"reconnect","state":"pending"}""")!!.canConnect)
    }

    @Test
    fun connectSendsOnlyTrimmedDeclaredValues() {
        val row = target(
            """{"name":"files","kind":"mcp","action":"install","state":"pending",
               "required_env":[{"name":"TOKEN","required":true},
                               {"name":"ROOT","required":false,"secret":false,"default":"/tmp"},
                               {"name":"EMPTY","required":false}]}""",
        )!!

        // The default fills a field the user did not touch.
        assertEquals(mapOf("TOKEN" to "abc", "ROOT" to "/tmp"), row.env(mapOf("TOKEN" to " abc ")))
        // An emptied field is left out rather than sent blank.
        assertEquals(mapOf("TOKEN" to "abc"), row.env(mapOf("TOKEN" to "abc", "ROOT" to "  ")))

        assertTrue(row.accepts(mapOf("TOKEN" to "abc")))
        // A required field is not skippable, and no undeclared field rides along.
        assertFalse(row.accepts(emptyMap()))
        assertFalse(row.accepts(mapOf("TOKEN" to "abc", "EXTRA" to "x")))
        assertFalse(row.accepts(mapOf("TOKEN" to "")))
    }

    /** Every frame is the whole snapshot, so only a newer one of the same operation applies. */
    @Test
    fun onlyANewerFrameReplacesTheOperation() {
        val current = operation(twoTargets)!!
        val newer = current.copy(seq = 4, isSettled = true)
        val older = current.copy(seq = 2)
        val other = current.copy(opId = "op-2", seq = 9)

        assertEquals(newer, current.applying(newer))
        assertEquals(current, current.applying(current))
        assertEquals(current, current.applying(older))
        assertEquals(current, current.applying(other))
    }

    @Test
    fun wholeMinutesLeftNeverFallBelowOne() {
        val now = 1_000_000_000_000L

        assertEquals(2, BotConnectionOperation.minutesLeft(now + 61_000, now))
        assertEquals(1, BotConnectionOperation.minutesLeft(now + 60_000, now))
        assertEquals(1, BotConnectionOperation.minutesLeft(now + 1, now))
        assertEquals(1, BotConnectionOperation.minutesLeft(now - 600_000, now))
    }

    @Test
    fun anAnswerIsTheRowsResultObject() {
        val operation = operation(twoTargets)!!
        val connect = BotConnectionOperation.Answer.Connect("files", mapOf("TOKEN" to "abc"))
        val skip = BotConnectionOperation.Answer.Skip("GitHub")

        assertEquals(
            """{"targets":[{"name":"files","status":"approved","env":{"TOKEN":"abc"}}]}""",
            connect.result().toString(),
        )
        assertEquals("""{"targets":[{"name":"GitHub","status":"skipped"}]}""", skip.result().toString())
        assertEquals("""{"settled_by":"continue"}""", BotConnectionOperation.Answer.ContinueWithout.result().toString())

        assertTrue(connect.isOffered(by = operation))
        assertTrue(skip.isOffered(by = operation))
        assertTrue(BotConnectionOperation.Answer.ContinueWithout.isOffered(by = operation))
        // A connected row offers no skip, and the operation never offers answers for a
        // row it does not carry.
        assertFalse(BotConnectionOperation.Answer.Skip("nope").isOffered(by = operation))
        val settled = operation.copy(
            targets = operation.targets.map { it.copy(state = BotConnectionOperation.Target.State.Connected) },
        )
        assertFalse(BotConnectionOperation.Answer.Skip("GitHub").isOffered(by = settled))
    }

    @Test
    fun thePendingRequestCaseIsKeyedByTheOperationId() {
        val operation = operation(twoTargets)!!
        val pending = BotPendingRequest.Connection(operation)

        assertEquals("op-1", pending.requestId)
        assertTrue(pending.isAnswerable)
    }
}
