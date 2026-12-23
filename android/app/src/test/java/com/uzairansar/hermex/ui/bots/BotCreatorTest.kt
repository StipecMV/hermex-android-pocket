package com.uzairansar.hermex.ui.bots

import com.uzairansar.hermex.transport.HermesHostRequest
import com.uzairansar.hermex.transport.HermesMethod
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The New Bot / Duplicate Bot creator (#566 S4, iOS `BotCreator` / `BotCreateView`): from
 * scratch through `profiles.create` + `profiles.configure` look + `session.create` for the
 * canonical chat, and duplicated from a source through `profiles.create {clone_from}`.
 */
class BotCreatorTest {
    private val json = Json

    private class FakeWire(vararg replies: BotProfileReply) : BotProfileWire {
        val requests = mutableListOf<HermesHostRequest>()
        private val queued = ArrayDeque(replies.toList())

        override suspend fun call(request: HermesHostRequest): BotProfileReply {
            requests += request
            return queued.removeFirstOrNull() ?: BotProfileReply.Refused("no reply queued")
        }
    }

    private fun answered(body: String): BotProfileReply =
        BotProfileReply.Answered(json.parseToJsonElement(body))

    private fun bot(
        id: String = "chief",
        name: String = "Chief of Staff",
        description: String? = "Runs the house",
        look: JsonObject = JsonObject(emptyMap()),
    ) = BotSummary(
        id = id,
        name = name,
        description = description,
        model = null,
        isActive = false,
        isDefault = false,
        look = look,
    )

    @Test
    fun aNewBotStartsWithAPreviewFaceAndValidatesItsSlug() {
        val creator = BotCreator(roster = listOf(bot("chief")), wire = FakeWire())

        assertEquals("", creator.name)
        assertNull(creator.nameProblem)
        assertFalse(creator.canCreate)

        creator.setTitle("Night Watch")
        assertEquals("night-watch", creator.name)
        assertEquals("circle", creator.ui.value.appearance.shape)
        assertEquals("#38bdf8", creator.ui.value.appearance.color)
        assertTrue(creator.ui.value.appearance.custom)
        assertTrue(creator.canCreate)
        assertTrue(creator.ui.value.appearance.expression == null)

        creator.setTitle("Chief")
        assertTrue(creator.nameProblem!!.contains("already exists"))
        assertFalse(creator.canCreate)

        creator.setTitle("Hermes")
        assertTrue(creator.nameProblem!!.contains("not allowed"))
        assertFalse(creator.canCreate)
    }

    @Test
    fun aDuplicateStartsWithTheSourcesTitleRoleAndLook() {
        val source = bot(
            look = json.parseToJsonElement(
                """{"title":"Chief of Staff","shape":"blob","color":"#f97316","custom":true,
                    "expression":"happy","hermexAvatar":{"prompt":"owl"}}""",
            ).jsonObject,
        )
        val creator = BotCreator(roster = listOf(source), source = source, wire = FakeWire())

        assertEquals("Chief of Staff copy", creator.ui.value.title)
        assertEquals("Runs the house", creator.ui.value.role)
        assertEquals("chief-of-staff-copy", creator.name)
        assertTrue(creator.isDuplicate)
        assertEquals("happy", creator.ui.value.appearance.expression)
        assertEquals("blob", creator.ui.value.appearance.shape)
        assertEquals("#f97316", creator.ui.value.appearance.color)
        // The copy's face is drawn, as iOS forces `imageKind = shape`.
        assertEquals("shape", creator.ui.value.appearance.imageKind)
        assertTrue(creator.canCreate)
    }

    @Test
    fun creatingFromScratchCreatesTheProfileLookAndCanonicalChat() = runTest {
        val wire = FakeWire(
            answered("""{"ok":true,"model_set":true}"""),
            answered("""{"applied":{"ui_meta":true}}"""),
            answered("""{"sessions":[]}"""),
            answered("""{"session_id":"rt-1","stored_session_id":"key-1"}"""),
        )
        var createdName: String? = null
        val creator = BotCreator(
            roster = listOf(bot("chief")),
            wire = wire,
            onCreated = { createdName = it },
        )
        creator.setTitle("Night Watch")
        creator.setRole("Watches the house")
        creator.setInstructions("Be calm and precise.")
        creator.setSkipsBundledSkills(true)
        creator.setSharesCredentials(false)
        creator.setShape(BotAvatarShape.Blob)
        creator.setColor("#f97316")
        creator.setExpression(BotAvatarExpression.Happy)
        creator.setModel("gpt-4o", "openai")

        creator.create()

        assertEquals(BotCreatePhase.Created, creator.ui.value.phase)
        assertEquals("night-watch", createdName)
        assertEquals(listOf("profiles.create", "profiles.configure", "session.list", "session.create"), wire.requests.map { it.method })

        val create = wire.requests[0].params
        assertEquals("night-watch", create["name"]?.jsonPrimitive?.contentOrNull)
        assertEquals("Watches the house", create["description"]?.jsonPrimitive?.contentOrNull)
        assertEquals("Be calm and precise.", create["soul"]?.jsonPrimitive?.contentOrNull)
        assertEquals(true, create["no_skills"]?.jsonPrimitive?.booleanOrNull)
        assertEquals(false, create["mirror_credentials"]?.jsonPrimitive?.booleanOrNull)
        assertEquals("gpt-4o", create["model"]?.jsonPrimitive?.contentOrNull)
        assertEquals("openai", create["provider"]?.jsonPrimitive?.contentOrNull)
        assertNull(create["clone_from"])

        val look = wire.requests[1].params["ui_meta"]?.jsonObject?.get("hermes-bots")?.jsonObject
        assertEquals("Night Watch", look?.get("title")?.jsonPrimitive?.contentOrNull)
        assertEquals("blob", look?.get("shape")?.jsonPrimitive?.contentOrNull)
        assertEquals("#f97316", look?.get("color")?.jsonPrimitive?.contentOrNull)
        assertEquals("happy", look?.get("expression")?.jsonPrimitive?.contentOrNull)
        assertEquals("shape", look?.get("imageKind")?.jsonPrimitive?.contentOrNull)

        assertEquals("night-watch", wire.requests[2].params["profile"]?.jsonPrimitive?.contentOrNull)
        assertEquals("night-watch", wire.requests[3].params["profile"]?.jsonPrimitive?.contentOrNull)
        assertEquals(BotCreatorOutcome.Done, creator.ui.value.outcomes[BotCreateStep.Profile])
        assertEquals(BotCreatorOutcome.Done, creator.ui.value.outcomes[BotCreateStep.Look])
        assertEquals(BotCreatorOutcome.Done, creator.ui.value.outcomes[BotCreateStep.Chat])
    }

    @Test
    fun creatingDoesNotCreateASecondChatWhenTheHostAlreadyHasOne() = runTest {
        val wire = FakeWire(
            answered("""{"ok":true,"model_set":true}"""),
            answered("""{"applied":{"ui_meta":true}}"""),
            answered("""{"sessions":[{"id":"root-1","resolved_id":"tip-1"}]}"""),
        )
        val creator = BotCreator(roster = emptyList(), wire = wire)
        creator.setTitle("Night Watch")

        creator.create()

        assertEquals(BotCreatePhase.Created, creator.ui.value.phase)
        assertFalse(wire.requests.any { it.method == HermesMethod.SessionCreate })
    }

    @Test
    fun duplicatingClonesTheSourceAndKeepsItsGeneratedFace() = runTest {
        val source = bot(
            look = json.parseToJsonElement(
                """{"title":"Chief of Staff","shape":"blob","color":"#f97316","custom":true,
                    "expression":"happy","hermexAvatar":{"prompt":"owl"}}""",
            ).jsonObject,
        )
        val wire = FakeWire(
            answered("""{"ok":true}"""),
            answered("""{"applied":{"ui_meta":true}}"""),
            answered("""{"sessions":[]}"""),
            answered("""{"session_id":"rt-1"}"""),
        )
        val creator = BotCreator(roster = listOf(source), source = source, wire = wire)

        creator.create()

        assertEquals(BotCreatePhase.Created, creator.ui.value.phase)
        val create = wire.requests[0].params
        assertEquals("chief-of-staff-copy", create["name"]?.jsonPrimitive?.contentOrNull)
        assertEquals("chief", create["clone_from"]?.jsonPrimitive?.contentOrNull)
        assertEquals("Runs the house", create["description"]?.jsonPrimitive?.contentOrNull)
        assertNull(create["soul"])
        assertNull(create["no_skills"])
        val look = wire.requests[1].params["ui_meta"]?.jsonObject?.get("hermes-bots")?.jsonObject
        assertEquals("Chief of Staff copy", look?.get("title")?.jsonPrimitive?.contentOrNull)
        assertEquals("happy", look?.get("expression")?.jsonPrimitive?.contentOrNull)
        assertEquals("""{"prompt":"owl"}""", look?.get("hermexAvatar").toString())
        assertTrue(wire.requests.any { it.method == HermesMethod.SessionCreate })
    }

    @Test
    fun aRefusedCreateNamesTheProblemAndStopsBeforeTheLookAndChat() = runTest {
        val wire = FakeWire(answered("""{"ok":false}"""))
        val creator = BotCreator(roster = emptyList(), wire = wire)
        creator.setTitle("Night Watch")

        creator.create()

        assertEquals(BotCreatePhase.Editing, creator.ui.value.phase)
        assertTrue(creator.ui.value.outcomes[BotCreateStep.Profile] is BotCreatorOutcome.Failed)
        assertEquals(listOf("profiles.create"), wire.requests.map { it.method })
    }

    @Test
    fun aCreateWithoutAModelLeavesIosNote() = runTest {
        val wire = FakeWire(
            answered("""{"ok":true}"""),
            answered("""{"applied":{"ui_meta":true}}"""),
            answered("""{"sessions":[]}"""),
            answered("""{"session_id":"rt-1"}"""),
        )
        val creator = BotCreator(roster = emptyList(), wire = wire)
        creator.setTitle("Night Watch")

        creator.create()

        assertEquals(
            "No model is set for this bot yet. Pick one in Edit or in Hermes Desktop before chatting.",
            creator.ui.value.note,
        )
        assertTrue(creator.needsAttention)
    }
}