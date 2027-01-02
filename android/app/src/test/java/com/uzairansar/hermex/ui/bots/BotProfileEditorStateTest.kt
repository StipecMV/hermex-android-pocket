package com.uzairansar.hermex.ui.bots

import com.uzairansar.hermex.transport.HermesHostRequest
import com.uzairansar.hermex.transport.HermesMethod
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The bot persona editor's load → edit → save rules (iOS `BotProfileEditor`, the cases
 * `BotProfileEditorTests` pins: a load seeds the draft, only dirty sections are written, and a
 * section's baseline advances only when the host reports it under `applied`).
 */
class BotProfileEditorStateTest {
    private val json = Json

    /** Records every request and answers from a queue, so the wire shapes can be asserted. */
    private class FakeWire(vararg replies: BotProfileReply) : BotProfileWire {
        val requests = mutableListOf<HermesHostRequest>()
        private val queued = ArrayDeque(replies.toList())

        override suspend fun call(request: HermesHostRequest): BotProfileReply {
            requests += request
            return queued.removeFirstOrNull() ?: BotProfileReply.Refused("no reply queued")
        }

        val last: HermesHostRequest get() = requests.last()
    }

    private fun answered(body: String): BotProfileReply =
        BotProfileReply.Answered(json.parseToJsonElement(body))

    private fun seed(
        title: String = "Reviewer",
        uiMeta: String? = """{"hermes-bots":{"title":"Reviewer","shape":"brain","custom":true}}""",
        lookRevision: Int? = 3,
        photoDataUrl: String? = null,
    ) = BotProfileSeed(
        name = "review",
        title = title,
        uiMeta = uiMeta?.let { json.parseToJsonElement(it) },
        lookRevision = lookRevision,
        photoDataUrl = photoDataUrl,
    )

    private fun photoUrl() = "data:image/png;base64," + java.util.Base64.getEncoder().encodeToString("photo".toByteArray())

    private fun state(wire: BotProfileWire, seed: BotProfileSeed = seed()) =
        BotProfileEditorState(seed = seed, wire = wire)

    private val describeBody = """{"name":"review","description":"reads diffs","soul":"be terse"}"""

    /**
     * `profiles.describe` with the Capabilities section's three lists: skills default to on,
     * toolsets default to on, one MCP server carries its transport as its detail.
     */
    private val capabilitiesBody = """{"name":"review","description":"reads diffs","soul":"be terse",
        "skills":[{"name":"review","label":"Review Code"},{"name":"tdd","label":"TDD","enabled":false}],
        "toolsets":[{"name":"shell","label":"Shell"},{"name":"web","label":"Web"}],
        "mcp_servers":[{"name":"fs","transport":"stdio"}]}"""

    @Test
    fun loadSeedsTheDraftFromDescribe() = runBlocking {
        val wire = FakeWire(answered(describeBody))
        val editor = state(wire)

        editor.load()

        assertEquals(BotProfileEditorState.Status.Loaded, editor.ui.value.status)
        assertEquals("Reviewer", editor.ui.value.title)
        assertEquals("reads diffs", editor.ui.value.description)
        assertEquals("be terse", editor.ui.value.instructions)
        assertFalse(editor.ui.value.isDirty)
        assertFalse(editor.canSave())
        assertEquals(HermesMethod.ProfilesDescribe, wire.last.method)
        assertEquals("""{"name":"review"}""", wire.last.params.toString())
    }

    @Test
    fun aLoadIsOnlyEverTheNameAndTheLookTitleWinsOverTheRoster() = runBlocking {
        val editor = state(
            FakeWire(answered("""{"name":"review","description":"","soul":""}""")),
            seed = seed(title = "Stale roster title"),
        )

        editor.load()

        // Desktop's look title is what the bot is called; the roster row is only a fallback.
        assertEquals("Reviewer", editor.ui.value.title)
        assertEquals("", editor.ui.value.description)
        assertEquals("", editor.ui.value.instructions)
    }

    @Test
    fun aHostThatAnswersAnotherProfileFailsTheLoad() = runBlocking {
        val editor = state(FakeWire(answered("""{"name":"someone-else","description":"x","soul":"y"}""")))

        editor.load()

        assertTrue(editor.ui.value.status is BotProfileEditorState.Status.Failed)
        assertFalse(editor.canSave())

        // A draft that failed to load must never be writable.
        editor.setDescription("typed over a stale draft")
        assertFalse(editor.canSave())
    }

    @Test
    fun aRefusedLoadKeepsTheReasonAndLeavesNothingDirty() = runBlocking {
        val editor = state(FakeWire(BotProfileReply.Refused("Not connected")))

        editor.load()

        assertEquals(
            BotProfileEditorState.Status.Failed("Not connected"),
            editor.ui.value.status,
        )
        assertFalse(editor.ui.value.isDirty)
    }

    @Test
    fun onlyTheEditedSectionIsWritten() = runBlocking {
        val wire = FakeWire(answered(describeBody), answered("""{"applied":{"soul":true}}"""))
        val editor = state(wire)
        editor.load()

        editor.setInstructions("be extremely terse")
        assertTrue(editor.canSave())

        editor.save()

        assertEquals(HermesMethod.ProfilesConfigure, wire.last.method)
        val params = wire.last.params
        assertEquals("review", params["name"]?.jsonPrimitive?.content)
        assertEquals("be extremely terse", params["soul"]?.jsonPrimitive?.content)
        // The description was not touched, so writing it would blank a value this build did not read.
        assertFalse(params.containsKey("description"))
        assertFalse(params.containsKey("ui_meta"))
        assertFalse(params.containsKey("model"))
    }

    @Test
    fun aSaveThatLandsClearsTheDraftAndAdvancesTheBaseline() = runBlocking {
        val wire = FakeWire(
            answered(describeBody),
            answered("""{"applied":{"description":true,"soul":true,"ui_meta":true,"ui_meta_revisions":{"hermes-bots":4}}}"""),
        )
        val editor = state(wire)
        editor.load()

        editor.setTitle("Auditor")
        editor.setDescription("reads diffs, strictly")
        editor.setInstructions("be terse, never late")
        editor.save()

        val params = wire.last.params
        assertEquals("Auditor", params["ui_meta"]?.jsonObject?.get("hermes-bots")?.jsonObject?.get("title")?.jsonPrimitive?.content)
        assertEquals(
            3,
            params["ui_meta_expected_revisions"]?.jsonObject?.get("hermes-bots")?.jsonPrimitive?.content?.toInt(),
        )
        assertEquals("reads diffs, strictly", params["description"]?.jsonPrimitive?.content)
        assertEquals("be terse, never late", params["soul"]?.jsonPrimitive?.content)

        assertFalse(editor.ui.value.isDirty)
        assertFalse(editor.canSave())
        assertTrue(editor.savedSomething())
        assertEquals(
            mapOf(
                BotProfileEditorState.Field.Title to BotProfileEditorState.Outcome.Saved,
                BotProfileEditorState.Field.Description to BotProfileEditorState.Outcome.Saved,
                BotProfileEditorState.Field.Instructions to BotProfileEditorState.Outcome.Saved,
            ),
            editor.ui.value.outcomes,
        )
    }

    @Test
    fun aSectionTheHostRefusedStaysDirtyWhileTheOthersClear() = runBlocking {
        val wire = FakeWire(
            answered(describeBody),
            answered("""{"applied":{"description":true,"soul":false}}"""),
            answered("""{"applied":{"soul":true}}"""),
        )
        val editor = state(wire)
        editor.load()

        editor.setDescription("reads diffs, strictly")
        editor.setInstructions("be terse, never late")
        editor.save()

        assertTrue(editor.ui.value.isDirty)
        assertEquals(setOf(BotProfileEditorState.Field.Instructions), editor.dirtyFields())
        assertTrue(
            editor.ui.value.outcomes[BotProfileEditorState.Field.Instructions] is BotProfileEditorState.Outcome.Failed,
        )
        assertEquals(
            BotProfileEditorState.Outcome.Saved,
            editor.ui.value.outcomes[BotProfileEditorState.Field.Description],
        )

        // A retry writes only what the host did not take the first time.
        editor.save()

        val retry = wire.last.params
        assertEquals("be terse, never late", retry["soul"]?.jsonPrimitive?.content)
        assertFalse(retry.containsKey("description"))
        assertFalse(editor.ui.value.isDirty)
    }

    @Test
    fun aStaleLookIsAConflictNotASave() = runBlocking {
        val wire = FakeWire(
            answered(describeBody),
            answered("""{"applied":{"ui_meta":false,"ui_meta_conflicts":{"hermes-bots":"stale"}}}"""),
        )
        val editor = state(wire)
        editor.load()
        editor.setTitle("Auditor")

        editor.save()

        val outcome = editor.ui.value.outcomes[BotProfileEditorState.Field.Title]
        assertTrue(outcome is BotProfileEditorState.Outcome.Failed)
        // Still dirty: the user's name is unsaved, and a silent rollback would hide that.
        assertTrue(editor.ui.value.isDirty)
        assertEquals("Auditor", editor.ui.value.title)
    }

    @Test
    fun aRefusedWriteFailsEveryDirtySectionAndKeepsTheDraft() = runBlocking {
        val wire = FakeWire(answered(describeBody), BotProfileReply.Refused("Not connected"))
        val editor = state(wire)
        editor.load()

        editor.setDescription("typed offline")
        editor.save()

        assertEquals("typed offline", editor.ui.value.description)
        assertEquals("Not connected", (editor.ui.value.outcomes[BotProfileEditorState.Field.Description] as BotProfileEditorState.Outcome.Failed).message)
        assertFalse(editor.ui.value.isSaving)
        assertTrue(editor.ui.value.isDirty)
        // Nothing was written, so the roster must not be re-read as if something had been.
        assertFalse(editor.savedSomething())
    }

    @Test
    fun theLookRevisionAdvancesSoTheNextTitleSaveDoesNotCollide() = runBlocking {
        val wire = FakeWire(
            answered(describeBody),
            answered("""{"applied":{"ui_meta":true,"ui_meta_revisions":{"hermes-bots":4}}}"""),
            answered("""{"applied":{"ui_meta":true,"ui_meta_revisions":{"hermes-bots":5}}}"""),
        )
        val editor = state(wire)
        editor.load()

        editor.setTitle("Auditor")
        editor.save()
        editor.setTitle("Auditorium")
        editor.save()

        assertEquals(
            4,
            wire.last.params["ui_meta_expected_revisions"]?.jsonObject?.get("hermes-bots")?.jsonPrimitive?.content?.toInt(),
        )
        // Desktop's other look keys ride along on every write: the block is never truncated.
        val look = wire.last.params["ui_meta"]?.jsonObject?.get("hermes-bots")?.jsonObject
        assertEquals("brain", look?.get("shape")?.jsonPrimitive?.content)
        assertEquals("Auditorium", look?.get("title")?.jsonPrimitive?.content)
    }

    @Test
    fun aSavedTitleIsTrimmedAsIOSTrimsIt() = runBlocking {
        val wire = FakeWire(
            answered(describeBody),
            answered("""{"applied":{"ui_meta":true}}"""),
        )
        val editor = state(wire)
        editor.load()

        editor.setTitle("  Auditor  ")
        editor.save()

        assertEquals(
            "Auditor",
            wire.last.params["ui_meta"]?.jsonObject?.get("hermes-bots")?.jsonObject?.get("title")?.jsonPrimitive?.content,
        )
        assertEquals("Auditor", editor.ui.value.title)
        assertFalse(editor.ui.value.isDirty)
    }

    @Test
    fun closingMidSaveMarksTheOutcomeUncertainInsteadOfRetrying() = runTest {
        val gate = CompletableDeferred<BotProfileReply>()
        val wire = object : BotProfileWire {
            var calls = 0
            override suspend fun call(request: HermesHostRequest): BotProfileReply {
                calls += 1
                return if (calls == 1) answered(describeBody) else gate.await()
            }
        }
        val editor = BotProfileEditorState(seed = seed(), wire = wire)
        editor.load()
        editor.setDescription("unsaved")

        val saving = launch { editor.save() }
        advanceUntilIdle()
        assertTrue(editor.ui.value.isSaving)

        // The editor goes away before the host answers: nothing is retried, the doubt is shown.
        editor.close()
        assertFalse(editor.ui.value.isSaving)
        assertEquals(
            BotProfileEditorState.Outcome.Failed("Outcome Uncertain"),
            editor.ui.value.outcomes[BotProfileEditorState.Field.Description],
        )

        saving.cancel()
    }

    @Test
    fun anUnchangedDraftNeverWritesAnything() = runBlocking {
        val wire = FakeWire(answered(describeBody))
        val editor = state(wire)
        editor.load()

        editor.setDescription("reads diffs")
        editor.setInstructions("be terse")
        assertFalse(editor.canSave())

        editor.save()

        assertEquals(1, wire.requests.size)
    }

    @Test
    fun aRosterRowWithoutALookStartsAtRevisionZero() = runBlocking {
        val wire = FakeWire(answered(describeBody), answered("""{"applied":{"ui_meta":true}}"""))
        val editor = state(wire, seed = seed(uiMeta = null, lookRevision = null))
        editor.load()

        editor.setTitle("Fresh name")
        editor.save()

        val params: JsonObject = wire.last.params
        assertEquals(
            0,
            params["ui_meta_expected_revisions"]?.jsonObject?.get("hermes-bots")?.jsonPrimitive?.content?.toInt(),
        )
        assertEquals(
            "Fresh name",
            params["ui_meta"]?.jsonObject?.get("hermes-bots")?.jsonObject?.get("title")?.jsonPrimitive?.content,
        )
    }

    @Test
    fun loadSeedsTheThreeCapabilityLists() = runBlocking {
        val editor = state(FakeWire(answered(capabilitiesBody)))

        editor.load()

        val ui = editor.ui.value
        assertEquals(listOf("review", "tdd"), ui.skills.map { it.id })
        // iOS labels a skill with its own `name`.
        assertEquals(listOf("review", "tdd"), ui.skills.map { it.name })
        assertEquals(listOf(true, false), ui.skills.map { it.enabled })
        assertEquals(listOf("shell", "web"), ui.toolsets.map { it.id })
        assertEquals(listOf("fs"), ui.mcpServers.map { it.id })
        assertEquals("stdio", ui.mcpServers.single().detail)
        assertFalse(ui.isDirty)
        assertFalse(editor.canSave())
    }

    @Test
    fun togglingASkillWritesDisabledSkillsAndNothingElse() = runBlocking {
        val wire = FakeWire(answered(capabilitiesBody), answered("""{"applied":{"skills":true}}"""))
        val editor = state(wire)
        editor.load()

        // "review" was enabled; switching it off is a disabled_skills entry, alongside the one
        // the host already had off ("tdd"), in the list's own order.
        editor.setEnabled(BotProfileEditorState.Field.Skills, "review", false)
        assertTrue(editor.canSave())
        assertEquals(setOf(BotProfileEditorState.Field.Skills), editor.dirtyFields())

        editor.save()

        val params = wire.last.params
        assertEquals("""["review","tdd"]""", params["disabled_skills"].toString())
        assertFalse(params.containsKey("enabled_toolsets"))
        assertFalse(params.containsKey("enabled_mcp_servers"))
        assertFalse(params.containsKey("description"))
        assertFalse(params.containsKey("soul"))
        assertFalse(params.containsKey("ui_meta"))
        assertEquals(BotProfileEditorState.Outcome.Saved, editor.ui.value.outcomes[BotProfileEditorState.Field.Skills])
        assertFalse(editor.ui.value.isDirty)
    }

    @Test
    fun aToolsetTurnedOffIsWrittenAsTheRemainingEnabledIds() = runBlocking {
        val wire = FakeWire(answered(capabilitiesBody), answered("""{"applied":{"toolsets":true}}"""))
        val editor = state(wire)
        editor.load()

        editor.setEnabled(BotProfileEditorState.Field.Toolsets, "web", false)
        editor.save()

        assertEquals("""["shell"]""", wire.last.params["enabled_toolsets"].toString())
        // The host took it: the baseline moved and the section is no longer dirty.
        assertFalse(editor.ui.value.isDirty)
        assertFalse(editor.ui.value.toolsets.first { it.id == "web" }.enabled)
    }

    @Test
    fun everyToolsetEnabledIsWrittenAsTheHostsEmptyRestriction() = runBlocking {
        val wire = FakeWire(
            answered("""{"name":"review","toolsets":[{"name":"shell","label":"Shell"},{"name":"web","label":"Web","enabled":false}]}"""),
            answered("""{"applied":{"toolsets":true}}"""),
        )
        val editor = state(wire)
        editor.load()

        editor.setEnabled(BotProfileEditorState.Field.Toolsets, "web", true)
        editor.save()

        // iOS `changes(for:)`: all enabled is `[]`, not a list naming every toolset.
        assertEquals("""[]""", wire.last.params["enabled_toolsets"].toString())
    }

    @Test
    fun theLastEnabledToolsetCannotBeSwitchedOff() = runBlocking {
        val wire = FakeWire(
            answered("""{"name":"review","toolsets":[{"name":"shell","label":"Shell"},{"name":"web","label":"Web","enabled":false}]}"""),
        )
        val editor = state(wire)
        editor.load()

        editor.setEnabled(BotProfileEditorState.Field.Toolsets, "shell", false)

        // A Profile with no toolsets cannot run: iOS ignores the toggle on the same condition.
        assertTrue(editor.ui.value.toolsets.single { it.id == "shell" }.enabled)
        assertFalse(editor.ui.value.isDirty)
        assertFalse(editor.canSave())
    }

    @Test
    fun eachCapabilitySectionKeepsItsOwnOutcome() = runBlocking {
        val wire = FakeWire(
            answered(capabilitiesBody),
            answered("""{"applied":{"skills":true,"toolsets":false}}"""),
        )
        val editor = state(wire)
        editor.load()

        editor.setEnabled(BotProfileEditorState.Field.Skills, "review", false)
        editor.setEnabled(BotProfileEditorState.Field.Toolsets, "web", false)
        editor.save()

        assertEquals(BotProfileEditorState.Outcome.Saved, editor.ui.value.outcomes[BotProfileEditorState.Field.Skills])
        assertTrue(
            editor.ui.value.outcomes[BotProfileEditorState.Field.Toolsets] is BotProfileEditorState.Outcome.Failed,
        )
        // Only the refused section stays dirty; the saved one advanced its baseline.
        assertEquals(setOf(BotProfileEditorState.Field.Toolsets), editor.dirtyFields())
    }

    @Test
    fun anMcpServerIsWrittenAsItsEnabledIds() = runBlocking {
        val wire = FakeWire(answered(capabilitiesBody), answered("""{"applied":{"mcp_servers":true}}"""))
        val editor = state(wire)
        editor.load()

        editor.setEnabled(BotProfileEditorState.Field.McpServers, "fs", false)
        editor.save()

        assertEquals("""[]""", wire.last.params["enabled_mcp_servers"].toString())
        assertFalse(editor.ui.value.isDirty)
    }

    @Test
    fun aChosenPhotoWritesTheLookThenTheAssetAndClearsBothOutcomes() = runBlocking {
        val wire = FakeWire(
            answered(describeBody),
            // One `profiles.configure` for the look (title/appearance block), then the asset.
            answered("""{"applied":{"ui_meta":true,"ui_meta_revisions":{"hermes-bots":4}}}"""),
            answered("""{"ok":true,"asset":"avatar"}"""),
        )
        val editor = state(wire)
        editor.load()

        editor.selectAvatar("data:image/png;base64,AAAA")
        // The look flipped to a photo face in the same draft, so both sections are dirty.
        assertEquals(setOf(BotProfileEditorState.Field.Appearance, BotProfileEditorState.Field.Avatar), editor.dirtyFields())
        assertEquals("photo", editor.ui.value.appearance.imageKind)

        editor.save()

        // Two writes, in iOS's order: the look block first, then `profiles.set_asset`.
        assertEquals(HermesMethod.ProfilesSetAsset, wire.last.method)
        val asset = wire.last.params
        assertEquals("review", asset["name"]?.jsonPrimitive?.content)
        assertEquals("avatar", asset["asset"]?.jsonPrimitive?.content)
        assertEquals("data:image/png;base64,AAAA", asset["data"]?.jsonPrimitive?.content)
        // The configure call carried no photo bytes; it is the look alone.
        val configure = wire.requests[wire.requests.size - 2]
        assertEquals(HermesMethod.ProfilesConfigure, configure.method)
        assertFalse(configure.params.containsKey("data"))

        assertEquals(BotProfileEditorState.Outcome.Saved, editor.ui.value.outcomes[BotProfileEditorState.Field.Avatar])
        assertEquals(BotProfileEditorState.Outcome.Saved, editor.ui.value.outcomes[BotProfileEditorState.Field.Appearance])
        assertFalse(editor.ui.value.isDirty)
        assertTrue(editor.savedSomething())
    }

    @Test
    fun removingThePhotoWritesAClearAndDropsTheBytes() = runBlocking {
        val wire = FakeWire(
            answered(describeBody),
            answered("""{"applied":{"ui_meta":true}}"""),
            answered("""{"ok":true,"asset":"avatar"}"""),
        )
        val editor = state(
            wire,
            seed = seed(uiMeta = """{"hermes-bots":{"title":"Reviewer","custom":true,"imageKind":"photo"}}"""),
        )
        editor.load()

        editor.removeAvatar()
        assertEquals("shape", editor.ui.value.appearance.imageKind)

        editor.save()

        assertEquals(HermesMethod.ProfilesSetAsset, wire.last.method)
        assertEquals(true, wire.last.params["clear"]?.jsonPrimitive?.content?.toBoolean())
        assertFalse(wire.last.params.containsKey("data"))
        assertFalse(editor.ui.value.isDirty)
    }

    @Test
    fun aRefusedAssetLeavesTheLookAndThePhotoUntouched() = runBlocking {
        val wire = FakeWire(
            answered(describeBody),
            answered("""{"applied":{"ui_meta":true}}"""),
            // `{ok: true}` without the avatar name is not a write (iOS `saveAvatar`'s guard).
            answered("""{"ok":true,"asset":"banner"}"""),
        )
        val editor = state(wire)
        editor.load()

        editor.selectAvatar("data:image/png;base64,AAAA")
        editor.save()

        assertTrue(editor.ui.value.outcomes[BotProfileEditorState.Field.Avatar] is BotProfileEditorState.Outcome.Failed)
        // The photo half stays dirty so the user's choice is not silently dropped.
        assertEquals(setOf(BotProfileEditorState.Field.Avatar), editor.dirtyFields())
        assertEquals("data:image/png;base64,AAAA", editor.ui.value.photoDataUrl)
    }

    @Test
    fun aStoredPhotoIsPreviewedAndIsNotDirtyUntilChanged() = runBlocking {
        // #718: a bot whose look is imageKind photo opens showing its stored asset, not the
        // drawn blob, and saving an unrelated field does not rewrite the asset.
        val photo = photoUrl()
        val editor = state(
            FakeWire(answered(describeBody)),
            seed = seed(
                uiMeta = """{"hermes-bots":{"title":"Reviewer","color":"#8251d6","custom":true,"imageKind":"photo"}}""",
                photoDataUrl = photo,
            ),
        )

        editor.load()

        assertEquals(photo, editor.ui.value.photoDataUrl)
        assertFalse(editor.ui.value.isDirty)
        assertFalse(editor.canSave())
    }

    @Test
    fun aDrawnFaceIgnoresALeftoverAssetPhoto() = runBlocking {
        val editor = state(
            FakeWire(answered(describeBody)),
            seed = seed(photoDataUrl = photoUrl()),
        )

        editor.load()

        assertEquals(null, editor.ui.value.photoDataUrl)
    }

    @Test
    fun theSwatchGridShowsAStoredColorOutsideThePaletteAsSelected() {
        // #718: Desktop stored #8251d6; the palette's purple is #8b5cf6, so no swatch matched.
        val colors = BotAvatarColor.paletteWithStored("#8251d6")

        assertTrue(colors.any { it.hex.equals("#8251d6", ignoreCase = true) })
        assertEquals(BotAvatarColor.palette.size + 1, colors.size)
        assertEquals(BotAvatarColor.palette.size, BotAvatarColor.paletteWithStored("#8b5cf6").size)
        assertEquals(BotAvatarColor.palette.size, BotAvatarColor.paletteWithStored(null).size)
    }

}
