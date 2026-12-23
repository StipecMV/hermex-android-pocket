package com.uzairansar.hermex.ui.bots

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Duplicate through the host's `profiles.create` (#566, S4): the sheet promises the source's
 * instructions, settings and skills, so the create must name the source (`clone_from`) and the
 * copy's look must carry the source's appearance under the new title — iOS `BotCreator`.
 */
class BotDuplicateCreateTest {
    private fun bot(look: JsonObject = JsonObject(emptyMap()), description: String? = "Runs the house") = BotSummary(
        id = "chief",
        name = "Chief of Staff",
        description = description,
        model = null,
        isActive = false,
        isDefault = false,
        look = look,
    )

    @Test
    fun aDuplicateCreateOnlyCountsAsLandedOnAnOkTrueAnswer() {
        fun outcome(body: String) = BotRosterActions.createOutcome(
            BotProfileReply.Answered(Json.parseToJsonElement(body)),
        )

        assertEquals(BotCreateOutcome.Created, outcome("""{"ok":true}"""))
        assertEquals(BotCreateOutcome.Failed, outcome("""{"ok":false}"""))
        assertEquals(BotCreateOutcome.Failed, outcome("""{}"""))
        assertEquals(
            BotCreateOutcome.Failed,
            BotRosterActions.createOutcome(BotProfileReply.Refused("gateway down")),
        )
    }

    @Test
    fun thePrefillCarriesTheSourcesIdRoleAndAppearance() {
        val source = bot(
            look = Json.parseToJsonElement(
                """{"title":"Chief of Staff","custom":true,"shape":"circle","color":"#38bdf8",
                   "imageKind":"shape","expression":"happy","hermexAvatar":{"prompt":"owl"},
                   "pinned":true,"hidden":true,"sectionId":"s1","sectionName":"Team"}""",
            ).jsonObject,
        )

        val prefill = BotDuplicate.prefill(source)

        assertEquals("Chief of Staff copy", prefill.title)
        assertEquals("Runs the house", prefill.role)
        assertEquals("chief", prefill.cloneFrom)
        val look = prefill.appearance
        assertEquals("happy", look["expression"]?.jsonPrimitive?.contentOrNull)
        assertEquals("true", look["custom"]?.jsonPrimitive?.booleanOrNull?.toString())
        assertEquals("circle", look["shape"]?.jsonPrimitive?.contentOrNull)
        assertEquals("#38bdf8", look["color"]?.jsonPrimitive?.contentOrNull)
        assertEquals("shape", look["imageKind"]?.jsonPrimitive?.contentOrNull)
        assertEquals("""{"prompt":"owl"}""", look["hermexAvatar"]?.toString())
        // The copy is its own bot: Desktop's roster marks and name do not ride along.
        assertNull(look["pinned"])
        assertNull(look["hidden"])
        assertNull(look["sectionId"])
        assertNull(look["sectionName"])
        assertNull(look["title"])
    }

    @Test
    fun aDrawnFaceIsInferredWhenTheHostNeverStoredCustom() {
        val look = BotDuplicate.appearanceLook(
            Json.parseToJsonElement("""{"color":"#f472b6","sectionId":"s1"}""").jsonObject,
        )

        assertEquals("true", look["custom"]?.jsonPrimitive?.booleanOrNull?.toString())
        assertEquals("#f472b6", look["color"]?.jsonPrimitive?.contentOrNull)
        assertNull(look["shape"])
    }

    @Test
    fun aPlainBotCopiesNoFaceKeysAtAll() {
        val look = BotDuplicate.appearanceLook(
            Json.parseToJsonElement("""{"pinned":true,"title":"Chief"}""").jsonObject,
        )

        assertTrue(look.isEmpty())
    }

    @Test
    fun theDuplicateLookCarriesTheNewTitleAheadOfTheAppearance() {
        val source = Json.parseToJsonElement("""{"expression":"happy","shape":"circle"}""").jsonObject

        val look = BotDuplicate.lookFields(source, "  Night Chief  ")

        assertEquals("Night Chief", look["title"]?.jsonPrimitive?.contentOrNull)
        assertEquals("happy", look["expression"]?.jsonPrimitive?.contentOrNull)
        assertEquals("circle", look["shape"]?.jsonPrimitive?.contentOrNull)

        val blank = BotDuplicate.lookFields(JsonObject(mapOf("title" to JsonPrimitive("x"))), "   ")
        assertNull(blank["title"])
    }
}
