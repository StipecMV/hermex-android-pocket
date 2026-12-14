package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.data.preferences.AppThemeMode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * `theme.apply` value handling (iOS `HermesThemeRequest.apply`, #1727 / #1759): every value is
 * checked before anything is applied, so a refusal changes nothing.
 */
class HermesThemeRequestApplyTest {

    private fun params(vararg pairs: Pair<String, String?>) = buildJsonObject {
        for ((key, value) in pairs) {
            if (value == null) put(key, JsonNull) else put(key, JsonPrimitive(value))
        }
    }

    @Test
    fun `each accent id lands on the app's swatch for that colour`() {
        val expected = mapOf(
            "green" to "#4CC96B",
            "cyan" to "#30B8C4",
            "violet" to "#7D7AFF",
            "pink" to "#FF6FAE",
            "red" to "#FF5C5C",
            "orange" to "#FF9F3C",
        )
        for ((id, hex) in expected) {
            val change = HermesThemeRequest.apply(params("accent" to id))
            assertEquals("$id stores $hex", HermesThemeRequest.Change.Accent.Hex(hex), change.accent)
            assertNull("$id leaves the mode", change.themeMode)
            assertEquals(id, Json.parseToJsonElement(change.answer).jsonObject["applied"]!!.jsonObject["accent"]!!.jsonPrimitive.content)
        }
    }

    @Test
    fun `the theme's own accent clears the pick and reports null`() {
        for (id in listOf("nous", "theme")) {
            val change = HermesThemeRequest.apply(params("accent" to id))
            assertEquals(id, HermesThemeRequest.Change.Accent.ThemeOwn, change.accent)
            assertEquals(
                JsonNull,
                Json.parseToJsonElement(change.answer).jsonObject["applied"]!!.jsonObject["accent"],
            )
        }
    }

    @Test
    fun `a hex accent is stored upper-cased and reported as custom`() {
        val change = HermesThemeRequest.apply(params("accent" to "#12abEF"))
        assertEquals(HermesThemeRequest.Change.Accent.Hex("#12ABEF"), change.accent)
        assertEquals(
            "custom:#12ABEF",
            Json.parseToJsonElement(change.answer).jsonObject["applied"]!!.jsonObject["accent"]!!.jsonPrimitive.content,
        )
    }

    @Test
    fun `mono is refused and lists what the app takes`() {
        val change = HermesThemeRequest.apply(params("accent" to "mono"))
        assertNull(change.accent)
        assertNull(change.themeMode)
        val answer = Json.parseToJsonElement(change.answer).jsonObject
        assertEquals(false, answer["success"]!!.jsonPrimitive.booleanOrNull)
        assertEquals("Hermex has no mono accent.", answer["error"]!!.jsonPrimitive.content)
        val available = answer["available"]!!.jsonArray.map { it.jsonPrimitive.content }
        assertEquals(
            listOf("green", "cyan", "nous", "violet", "pink", "red", "orange", "theme"),
            available,
        )
    }

    @Test
    fun `an unknown accent and a malformed hex are refused`() {
        for (accent in listOf("purple", "#12345", "#GGGGGG", "12abEF")) {
            val change = HermesThemeRequest.apply(params("accent" to accent))
            assertNull(accent, change.accent)
            val answer = Json.parseToJsonElement(change.answer).jsonObject
            assertEquals(accent, false, answer["success"]!!.jsonPrimitive.booleanOrNull)
        }
    }

    @Test
    fun `a mode maps to the app theme and is reported`() {
        val change = HermesThemeRequest.apply(params("mode" to "dark", "accent" to "green"))
        assertEquals(AppThemeMode.Dark, change.themeMode)
        assertEquals(HermesThemeRequest.Change.Accent.Hex("#4CC96B"), change.accent)
        val applied = Json.parseToJsonElement(change.answer).jsonObject["applied"]!!.jsonObject
        assertEquals("dark", applied["mode"]!!.jsonPrimitive.content)
        assertEquals("green", applied["accent"]!!.jsonPrimitive.content)
    }

    @Test
    fun `system and light modes are accepted`() {
        assertEquals(
            AppThemeMode.System,
            HermesThemeRequest.apply(params("mode" to "system")).themeMode,
        )
        assertEquals(
            AppThemeMode.Light,
            HermesThemeRequest.apply(params("mode" to "light")).themeMode,
        )
    }

    @Test
    fun `an unknown mode refuses the whole request`() {
        val change = HermesThemeRequest.apply(params("mode" to "sepia", "accent" to "green"))
        assertNull(change.themeMode)
        assertNull(change.accent)
        val answer = Json.parseToJsonElement(change.answer).jsonObject
        assertEquals(false, answer["success"]!!.jsonPrimitive.booleanOrNull)
        assertEquals(
            listOf("system", "light", "dark"),
            answer["available"]!!.jsonArray.map { it.jsonPrimitive.content },
        )
    }

    @Test
    fun `any layout refuses the whole request and changes nothing`() {
        val change = HermesThemeRequest.apply(
            params("mode" to "dark", "accent" to "green", "layout" to "focus"),
        )
        assertNull(change.themeMode)
        assertNull(change.accent)
        val answer = Json.parseToJsonElement(change.answer).jsonObject
        assertEquals(false, answer["success"]!!.jsonPrimitive.booleanOrNull)
        assertEquals("Hermex on Android has no layouts.", answer["error"]!!.jsonPrimitive.content)
        assertEquals(emptyList<String>(), answer["available"]!!.jsonArray.map { it.jsonPrimitive.content })
    }

    @Test
    fun `an empty request applies nothing and still succeeds`() {
        val change = HermesThemeRequest.apply(params())
        assertNull(change.themeMode)
        assertNull(change.accent)
        val answer = Json.parseToJsonElement(change.answer).jsonObject
        assertEquals(true, answer["success"]!!.jsonPrimitive.booleanOrNull)
        assertEquals(JsonObject::class, answer["applied"]!!::class)
    }

    @Test
    fun `non-string mode or accent values are ignored like absent ones`() {
        val change = HermesThemeRequest.apply(
            buildJsonObject {
                put("mode", JsonPrimitive(3))
                put("accent", JsonPrimitive(true))
            },
        )
        assertNull(change.themeMode)
        assertNull(change.accent)
        assertEquals(true, Json.parseToJsonElement(change.answer).jsonObject["success"]!!.jsonPrimitive.booleanOrNull)
    }
}

/** `theme.pick` answers (iOS `HermesThemeRequest.said`, #1727): never a cancel. */
class HermesThemeRequestSaidTest {

    @Test
    fun `an accent picker tells the agent to ask in the chat`() {
        val said = HermesThemeRequest.said(
            buildJsonObject { put("picker", JsonPrimitive("accent")) },
        )
        assertEquals(
            "Hermex, the Android app, has no picker card. Ask the user in the chat which accent they want " +
                "(green, cyan, violet, pink, red, orange or a hex colour), then call set_theme with it.",
            said,
        )
    }

    @Test
    fun `anything else has no layouts to pick`() {
        for (picker in listOf("layout", null)) {
            val params = if (picker == null) {
                JsonObject(emptyMap())
            } else {
                buildJsonObject { put("picker", JsonPrimitive(picker)) }
            }
            assertEquals("Hermex, the Android app, has no layouts to pick.", HermesThemeRequest.said(params))
        }
    }
}
