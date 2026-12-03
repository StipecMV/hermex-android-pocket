package com.uzairansar.hermex.transport

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `HermesProfileLook.withAppearance` — the static look slice of the bot editor (#266 S1),
 * pinned to iOS `BotProfileAppearance.merging(into:)` (`BotProfileAppearance.swift:41-58`).
 */
class HermesProfileLookAppearanceTest {
    private fun look(json: String, revision: Int = 3) =
        HermesProfileLook(Json.parseToJsonElement(json).jsonObject, revision)

    @Test
    fun theLookKeysAreWrittenAndDesktopFieldsRideAlong() {
        val merged = look("""{"title":"Reviewer","pin":true,"future":"kept"}""").withAppearance(
            HermesProfileLookAppearance(
                custom = true,
                shape = "brain",
                color = "#FF8800",
                imageKind = "shape",
                expression = "happy",
            ),
        )

        assertEquals("brain", merged.fields["shape"]?.jsonPrimitive?.content)
        assertEquals("#FF8800", merged.fields["color"]?.jsonPrimitive?.content)
        assertEquals("shape", merged.fields["imageKind"]?.jsonPrimitive?.content)
        assertEquals("happy", merged.fields["expression"]?.jsonPrimitive?.content)
        assertEquals("true", merged.fields["custom"]?.jsonPrimitive?.content)
        // Desktop's own keys survive by construction, not by an allow-list.
        assertEquals("Reviewer", merged.fields["title"]?.jsonPrimitive?.content)
        assertEquals("true", merged.fields["pin"]?.jsonPrimitive?.content)
        assertEquals("kept", merged.fields["future"]?.jsonPrimitive?.content)
    }

    @Test
    fun aResetRemovesExactlyTheFourCustomKeys() {
        val merged = look(
            """{"title":"Reviewer","pin":true,"shape":"brain","color":"#FF8800","custom":true,"imageKind":"shape"}""",
        ).withAppearance(HermesProfileLookAppearance(custom = false))

        HermesProfileLook.CUSTOM_KEYS.forEach { key -> assertFalse("$key survived a reset", merged.fields.containsKey(key)) }
        assertEquals("Reviewer", merged.fields["title"]?.jsonPrimitive?.content)
        assertEquals("true", merged.fields["pin"]?.jsonPrimitive?.content)
    }

    @Test
    fun expressionIsWrittenEvenWhenCustomIsOff() {
        val merged = look("""{"title":"Reviewer"}""")
            .withAppearance(HermesProfileLookAppearance(custom = false, expression = "sleepy"))

        assertEquals("sleepy", merged.fields["expression"]?.jsonPrimitive?.content)
        assertFalse(merged.fields.containsKey(HermesProfileLook.CUSTOM_KEY))
    }

    @Test
    fun aBlankValueRemovesTheKeyInsteadOfStoringAnEmptyOne() {
        val merged = look("""{"shape":"brain","color":"#FF8800"}""")
            .withAppearance(HermesProfileLookAppearance(custom = true, shape = "  ", color = ""))

        assertFalse(merged.fields.containsKey(HermesProfileLook.SHAPE_KEY))
        assertFalse(merged.fields.containsKey(HermesProfileLook.COLOR_KEY))
        assertTrue(merged.fields.containsKey(HermesProfileLook.CUSTOM_KEY))
    }
}
