package com.uzairansar.hermex.transport

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `profiles.describe` / `profiles.configure` wire shapes (iOS `HermesCall.ProfileChanges`,
 * `BotProfileDetails` in Hermex 2.2.0).
 *
 * These tests pin the keys, not the generators: a name the host does not know is a silent no-op
 * on the server, so an invented key would look like success here and write nothing there.
 */
class HermesProfileCallsTest {
    private fun params(json: JsonObject) = json.toString()

    @Test
    fun describeSendsOnlyTheProfileName() {
        val request = HermesProfileCalls.describeRequest("review")

        assertEquals("profiles.describe", request.method)
        assertEquals("""{"name":"review"}""", params(request.params))
    }

    @Test
    fun describeReadsTheSoulAsInstructions() {
        val details = HermesProfileCalls.decodeDetails(
            Json.parseToJsonElement(
                """{"name":"review","description":"reads diffs","soul":"be terse",
                   "model":{"default":"gpt-x","provider":"openai"}}""",
            ),
            expectedName = "review",
        )

        assertEquals("review", details?.name)
        assertEquals("reads diffs", details?.description)
        assertEquals("be terse", details?.instructions)
        assertEquals("gpt-x", details?.modelId)
        assertEquals("openai", details?.modelProvider)
    }

    @Test
    fun describeReadsTheThreeCapabilityLists() {
        val details = HermesProfileCalls.decodeDetails(
            Json.parseToJsonElement(
                """{"name":"review",
                   "skills":[{"name":"review","label":"Review Code","enabled":true},
                             {"name":"tdd","label":"TDD","enabled":false}],
                   "toolsets":[{"name":"shell","label":"Shell","description":"runs commands","tool_count":3},
                               {"name":"web","label":"Web","enabled":false}],
                   "mcp_servers":[{"name":"fs","transport":"stdio","enabled":true}]}""",
            ),
            expectedName = "review",
        )

        assertEquals(listOf("review", "tdd"), details?.skills?.map { it.id })
        // iOS labels a skill with its own `name`, not a separate display field.
        assertEquals(listOf("review", "tdd"), details?.skills?.map { it.name })
        assertEquals(listOf(true, false), details?.skills?.map { it.enabled })

        assertEquals(listOf("shell", "web"), details?.toolsets?.map { it.id })
        assertEquals(listOf("Shell", "Web"), details?.toolsets?.map { it.name })
        // iOS joins the description and the tool count with " · ", keeping whichever it has.
        assertEquals("runs commands · 3", details?.toolsets?.first()?.detail)
        assertNull(details?.toolsets?.get(1)?.detail)

        assertEquals(listOf("fs"), details?.mcpServers?.map { it.id })
        assertEquals("stdio", details?.mcpServers?.single()?.detail)
        assertTrue(details?.mcpServers?.single()?.enabled == true)
    }

    @Test
    fun aCapabilityRowIsNamedByItsLabelAndEnabledUnlessTheHostSaysOtherwise() {
        val details = HermesProfileCalls.decodeDetails(
            Json.parseToJsonElement(
                """{"name":"review",
                   "skills":[{"name":"unlabelled"},{"name":"off","enabled":"false"},
                             {"name":"","label":"Nameless"},{"name":"unlabelled","label":"Duplicate"}],
                   "toolsets":"nonsense"}""",
            ),
            expectedName = "review",
        )

        // A missing label falls back to the id; an absent `enabled` is a grant, as iOS reads it.
        assertEquals(listOf("unlabelled", "off"), details?.skills?.map { it.id })
        assertEquals(listOf("unlabelled", "off"), details?.skills?.map { it.name })
        assertEquals(listOf(true, false), details?.skills?.map { it.enabled })
        assertTrue(details?.toolsets?.isEmpty() == true)
        assertTrue(details?.mcpServers?.isEmpty() == true)
    }

    @Test
    fun configureWritesTheCapabilityGrantsUnderTheHostsKeys() {
        val params = HermesProfileCalls.configureRequest(
            HermesProfileChanges(
                name = "review",
                disabledSkills = listOf("tdd"),
                enabledToolsets = emptyList(),
                enabledMcpServers = listOf("fs"),
            ),
        ).params

        assertEquals("""["tdd"]""", params["disabled_skills"].toString())
        // An empty toolset list is the host's "no restriction", not a missing field.
        assertEquals("""[]""", params["enabled_toolsets"].toString())
        assertEquals("""["fs"]""", params["enabled_mcp_servers"].toString())
    }

    @Test
    fun describeToleratesAMissingDescriptionSoulOrModel() {
        val details = HermesProfileCalls.decodeDetails(
            Json.parseToJsonElement("""{"name":"review"}"""),
            expectedName = "review",
        )

        assertEquals("", details?.description)
        assertEquals("", details?.instructions)
        assertNull(details?.modelId)
        assertNull(details?.modelProvider)
    }

    @Test
    fun describeForAnotherProfileIsRefusedRatherThanWritten() {
        assertNull(
            HermesProfileCalls.decodeDetails(
                Json.parseToJsonElement("""{"name":"other","description":"x","soul":"y"}"""),
                expectedName = "review",
            ),
        )
        assertNull(HermesProfileCalls.decodeDetails(null, expectedName = "review"))
    }

    @Test
    fun configureWritesOnlyTheFieldsItWasGiven() {
        val params = HermesProfileCalls.configureRequest(
            HermesProfileChanges(name = "review", soul = "be terse"),
        ).params

        assertEquals("profiles.configure", HermesProfileCalls.configureRequest(
            HermesProfileChanges(name = "review", soul = "be terse"),
        ).method)
        assertEquals("review", params["name"]?.jsonPrimitive?.content)
        assertEquals("be terse", params["soul"]?.jsonPrimitive?.content)
        // A field this write did not name must never be sent: it would blank the host's value.
        assertFalse(params.containsKey("description"))
        assertFalse(params.containsKey("ui_meta"))
        assertFalse(params.containsKey("model"))
    }

    @Test
    fun configureSendsTheLookWholeUnderItsReadRevision() {
        val look = HermesProfileLook(
            fields = Json.parseToJsonElement(
                """{"title":"Reviewer","shape":"brain","custom":true,"future":"kept"}""",
            ).jsonObject,
            revision = 4,
        )

        val params = HermesProfileCalls.configureRequest(
            HermesProfileChanges(name = "review", description = "reads diffs", soul = "", look = look.withTitle("  Auditor  ")),
        ).params

        val uiMeta = params["ui_meta"]!!.jsonObject["hermes-bots"]!!.jsonObject
        assertEquals("Auditor", uiMeta["title"]?.jsonPrimitive?.content)
        // Desktop's own keys ride along untouched: the look is written whole.
        assertEquals("brain", uiMeta["shape"]?.jsonPrimitive?.content)
        assertEquals("kept", uiMeta["future"]?.jsonPrimitive?.content)
        assertTrue(uiMeta["custom"]?.jsonPrimitive?.content == "true")
        assertEquals(
            4,
            params["ui_meta_expected_revisions"]!!.jsonObject["hermes-bots"]!!.jsonPrimitive.content.toInt(),
        )
    }

    @Test
    fun aBlankTitleRemovesTheKeyInsteadOfStoringAnEmptyOne() {
        val look = HermesProfileLook(Json.parseToJsonElement("""{"title":"Reviewer","shape":"brain"}""").jsonObject, 1)

        val merged = look.withTitle("   ")

        assertFalse(merged.fields.containsKey("title"))
        assertEquals("brain", merged.fields["shape"]?.jsonPrimitive?.content)
    }

    @Test
    fun theLookAndItsRevisionAreReadFromARosterRow() {
        val uiMeta = Json.parseToJsonElement("""{"hermes-bots":{"title":"Reviewer"},"hermes-chat":{"x":1}}""")
        val look = HermesProfileLook.from(uiMeta)

        assertEquals("Reviewer", look?.fields?.get("title")?.jsonPrimitive?.content)
        assertEquals(
            7,
            HermesProfileLook.revisionOf(
                Json.parseToJsonElement("""{"hermes-bots":7}"""),
            ),
        )
        assertNull(HermesProfileLook.from(Json.parseToJsonElement("""{"hermes-chat":{}}""")))
        assertNull(HermesProfileLook.revisionOf(null))
    }

    @Test
    fun aConfigureThatWritesNothingIsNeverSent() {
        assertFalse(HermesProfileChanges(name = "review").isAdmissible)
        assertFalse(HermesProfileChanges(name = "", soul = "x").isAdmissible)
        // A model pair is both keys or neither, and its confirmation only travels with it.
        assertFalse(HermesProfileChanges(name = "r", model = HermesProfileModel("", "openai")).isAdmissible)
        assertFalse(HermesProfileChanges(name = "r", confirmExpensiveModel = true).isAdmissible)
        assertFalse(HermesProfileChanges(name = "r", disabledSkills = listOf("")).isAdmissible)
        assertTrue(HermesProfileChanges(name = "r", description = "").isAdmissible)
    }

    @Test
    fun appliedReportsEachFieldTheHostWrote() {
        val applied = HermesProfileCalls.decodeApplied(
            Json.parseToJsonElement(
                """{"applied":{"description":true,"soul":true,"ui_meta":true,
                   "ui_meta_revisions":{"hermes-bots":5}}}""",
            ),
        )

        assertTrue(applied.applied("description"))
        assertTrue(applied.applied("soul"))
        assertTrue(applied.applied("ui_meta"))
        assertFalse(applied.applied("model"))
        assertEquals(5, applied.lookRevision)
        assertFalse(applied.lookConflict)
        assertFalse(applied.confirmRequired)
    }

    @Test
    fun aStaleLookIsReportedAsAConflictNotASave() {
        val applied = HermesProfileCalls.decodeApplied(
            Json.parseToJsonElement(
                """{"applied":{"description":true,"ui_meta":false,"ui_meta_conflicts":{"hermes-bots":"stale"}}}""",
            ),
        )

        assertTrue(applied.applied("description"))
        assertFalse(applied.applied("ui_meta"))
        assertTrue(applied.lookConflict)
    }

    @Test
    fun anEmptyOrOddAnswerWritesNothing() {
        val empty = HermesProfileCalls.decodeApplied(Json.parseToJsonElement("{}"))
        assertTrue(empty.fields.isEmpty())
        assertNull(empty.lookRevision)

        val odd = HermesProfileCalls.decodeApplied(Json.parseToJsonElement("""{"applied":"nonsense"}"""))
        assertTrue(odd.fields.isEmpty())
    }

    @Test
    fun setAssetReplaceCarriesTheAvatarDataUrl() {
        val request = HermesProfileCalls.setAvatarRequest("review", "data:image/png;base64,AAAA")

        assertEquals("profiles.set_asset", request.method)
        assertEquals(
            """{"name":"review","asset":"avatar","data":"data:image/png;base64,AAAA"}""",
            params(request.params),
        )
    }

    @Test
    fun setAssetClearCarriesTheClearFlag() {
        val request = HermesProfileCalls.clearAvatarRequest("review")

        assertEquals("profiles.set_asset", request.method)
        assertEquals("""{"name":"review","asset":"avatar","clear":true}""", params(request.params))
    }

    @Test
    fun getAvatarAsksOnlyForTheAvatarAsset() {
        val request = HermesProfileCalls.getAvatarRequest("review")

        assertEquals("profiles.get_asset", request.method)
        assertEquals("profiles.get_asset", HermesMethod.ProfilesGetAsset)
        assertEquals("""{"name":"review","asset":"avatar"}""", params(request.params))
    }

    @Test
    fun aFoundImageDataUrlIsTheAvatar() {
        val dataUrl = "data:image/png;base64,AAAA"

        assertEquals(
            dataUrl,
            HermesProfileCalls.decodeAvatarAsset(Json.parseToJsonElement("""{"found":true,"data":"$dataUrl"}""")),
        )
    }

    @Test
    fun aNotFoundAnswerHasNoAvatar() {
        assertNull(HermesProfileCalls.decodeAvatarAsset(Json.parseToJsonElement("""{"found":false,"data":"data:image/png;base64,AAAA"}""")))
        assertNull(HermesProfileCalls.decodeAvatarAsset(Json.parseToJsonElement("""{"data":"data:image/png;base64,AAAA"}""")))
        assertNull(HermesProfileCalls.decodeAvatarAsset(null))
    }

    @Test
    fun anOversizedPayloadHasNoAvatar() {
        val oversized = "data:image/png;base64," + "A".repeat(HermesProfileCalls.MAX_AVATAR_DATA_BYTES)

        assertNull(
            HermesProfileCalls.decodeAvatarAsset(
                Json.parseToJsonElement("""{"found":true,"data":"$oversized"}"""),
            ),
        )
    }

    @Test
    fun somethingThatIsNotADecodableImageDataUrlHasNoAvatar() {
        fun decode(data: String) =
            HermesProfileCalls.decodeAvatarAsset(Json.parseToJsonElement("""{"found":true,"data":"$data"}"""))

        // A non-image MIME, a non-base64 header, a payload that does not decode, and a bare string.
        assertNull(decode("data:application/octet-stream;base64,AAAA"))
        assertNull(decode("data:image/png,AAAA"))
        assertNull(decode("data:image/png;base64,@@@"))
        assertNull(HermesProfileCalls.decodeAvatarAsset(Json.parseToJsonElement("""{"found":true,"data":42}""")))
    }

    @Test
    fun aPayloadOverTheThreeMegabyteCapIsRefusedHereNotOnTheWire() {
        val tooBig = "data:image/png;base64," + "A".repeat(HermesProfileCalls.MAX_AVATAR_DATA_BYTES)
        assertFalse(HermesProfileCalls.isAvatarDataAdmissible(tooBig))
        assertTrue(runCatching { HermesProfileCalls.setAvatarRequest("review", tooBig) }.isFailure)
        assertTrue(runCatching { HermesProfileCalls.setAvatarRequest("", "data:image/png;base64,AA") }.isFailure)
    }

    @Test
    fun onlyAnOkAvatarAnswerCountsAsWritten() {
        fun decode(body: String) = HermesProfileCalls.decodeAssetSet(Json.parseToJsonElement(body))

        assertTrue(decode("""{"ok":true,"asset":"avatar"}""")?.isAvatar == true)
        // Another asset name, a missing flag, a bare object, or a non-object all write nothing.
        assertFalse(decode("""{"ok":true,"asset":"banner"}""")?.isAvatar == true)
        assertNull(decode("""{"asset":"avatar"}"""))
        assertNull(decode("""{}"""))
        assertNull(HermesProfileCalls.decodeAssetSet(null))
    }

    @Test
    fun createSendsTheSourceToCloneAndTheNewRole() {
        val request = HermesProfileCalls.createRequest(
            HermesNewProfile(
                name = "chief-copy",
                description = "Runs the household",
                cloneFrom = "chief",
                sharesCredentials = true,
            ),
        )

        assertEquals("profiles.create", request.method)
        assertEquals(
            """{"name":"chief-copy","description":"Runs the household","clone_from":"chief","share_auth":true}""",
            params(request.params),
        )
    }

    @Test
    fun createFromScratchSendsSoulModelAndSkillChoice() {
        val request = HermesProfileCalls.createRequest(
            HermesNewProfile(
                name = "scout",
                soul = "Be brief.",
                model = HermesProfileModel(id = "gpt-x", provider = "openai"),
                skipsBundledSkills = true,
                sharesCredentials = false,
            ),
        )

        assertEquals(
            """{"name":"scout","soul":"Be brief.","model":"gpt-x","provider":"openai","no_skills":true,"mirror_credentials":false}""",
            params(request.params),
        )
    }

    @Test
    fun anInadmissibleCreateNeverLeaves() {
        // Reserved name, empty description, empty soul, empty clone source, empty model, and a
        // clone that also asks to skip the bundled skills are all refused before the wire.
        assertTrue(runCatching { HermesProfileCalls.createRequest(HermesNewProfile(name = "default")) }.isFailure)
        assertTrue(runCatching { HermesProfileCalls.createRequest(HermesNewProfile(name = "Bad Name")) }.isFailure)
        assertTrue(
            runCatching {
                HermesProfileCalls.createRequest(HermesNewProfile(name = "ok", description = ""))
            }.isFailure,
        )
        assertTrue(
            runCatching {
                HermesProfileCalls.createRequest(HermesNewProfile(name = "ok", soul = ""))
            }.isFailure,
        )
        assertTrue(
            runCatching {
                HermesProfileCalls.createRequest(HermesNewProfile(name = "ok", cloneFrom = ""))
            }.isFailure,
        )
        assertTrue(
            runCatching {
                HermesProfileCalls.createRequest(
                    HermesNewProfile(name = "ok", model = HermesProfileModel(id = "m", provider = "")),
                )
            }.isFailure,
        )
        assertTrue(
            runCatching {
                HermesProfileCalls.createRequest(
                    HermesNewProfile(name = "ok", cloneFrom = "src", skipsBundledSkills = true),
                )
            }.isFailure,
        )
    }
}
