package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.data.preferences.AppThemeMode
import com.uzairansar.hermex.ui.bots.text
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * `set_theme`'s requests to the window showing the session (iOS `HermesThemeRequest`, #1727).
 * A Hermex chat gets them on a gateway Webapp, whose session policy gives the `gui` source
 * the `desktop_ui` toolset; `theme.apply` sets the app's light or dark mode and accent, as
 * Settings > Appearance does, and answers with what it applied; `theme.pick` asks for a
 * picker card the phone doesn't have, so its answer tells the agent to ask in the chat
 * instead. Both are answered at once, without a tap. The answers are read by the agent, so
 * their text is English and stays out of the String Catalog.
 */
object HermesThemeRequest {

    val methods: Set<String> = setOf("theme.apply", "theme.pick")

    /** What one `theme.apply` changes, and its answer: the JSON text `set_theme` hands the model. */
    data class Change(
        /** Nil leaves the mode as it is. */
        val themeMode: AppThemeMode? = null,
        /** Nil leaves the accent as it is. */
        val accent: Accent? = null,
        val answer: String,
    ) {
        sealed interface Accent {
            /** The theme's own accent: no pick. */
            data object ThemeOwn : Accent

            data class Hex(val hex: String) : Accent
        }
    }

    /**
     * Desktop's swatch ids, each on Hermex's swatch of that colour (iOS Settings'
     * `AccentPicker`). `nous` is the default theme's own accent on Desktop, as `theme` is.
     */
    private val swatches: Map<String, String> = mapOf(
        "green" to "#4CC96B",
        "cyan" to "#30B8C4",
        "violet" to "#7D7AFF",
        "pink" to "#FF6FAE",
        "red" to "#FF5C5C",
        "orange" to "#FF9F3C",
    )
    private val themeAccents: Set<String> = setOf("nous", "theme")

    /** The accent ids Hermex takes, for a refusal's `available`. */
    private val accentIDs: List<String> = listOf(
        "green", "cyan", "nous", "violet", "pink", "red", "orange", "theme",
    )

    /**
     * `theme.apply {accent?, mode?, layout?}`. Like Desktop, it checks every value before
     * applying any, so a refusal changes nothing and the agent can retry without the value.
     * A present-but-non-string value reads as absent (iOS `params["mode"].text` is nil then).
     */
    fun apply(params: JsonObject): Change {
        // `JsonObject.text` reads any primitive's raw content ("3", "true"), so a non-string
        // must be filtered like iOS's `params["mode"].text` is nil for a non-string.
        val mode = (params["mode"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.takeIf { it.isNotEmpty() }
        val accent = (params["accent"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.takeIf { it.isNotEmpty() }
        var themeMode: AppThemeMode? = null
        if (mode != null) {
            themeMode = AppThemeMode.fromStorageValue(mode).takeIf { mode == it.storageValue }
                ?: return refusal("Unknown mode \"$mode\".", AppThemeMode.entries.map { it.storageValue })
        }
        var pick: Change.Accent? = null
        var accentApplied: kotlinx.serialization.json.JsonElement? = null
        if (accent != null) {
            when {
                accent == "mono" -> return refusal("Hermex has no mono accent.", accentIDs)
                accent in themeAccents -> {
                    pick = Change.Accent.ThemeOwn
                    accentApplied = JsonNull
                }
                accent in swatches -> {
                    pick = Change.Accent.Hex(swatches.getValue(accent))
                    accentApplied = JsonPrimitive(accent)
                }
                accent.startsWith("#") -> {
                    val hex = normalizedHex(accent)
                        ?: return refusal("Unknown accent \"$accent\".", accentIDs)
                    pick = Change.Accent.Hex(hex)
                    accentApplied = JsonPrimitive("custom:$hex")
                }
                else -> return refusal("Unknown accent \"$accent\".", accentIDs)
            }
        }
        if (params["layout"] != null && params["layout"] != JsonNull) {
            return refusal("Hermex on Android has no layouts.", emptyList())
        }
        val appliedFields = buildJsonObject {
            if (themeMode != null) put("mode", JsonPrimitive(themeMode.storageValue))
            accentApplied?.let { put("accent", it) }
        }
        return Change(
            themeMode = themeMode,
            accent = pick,
            answer = json(
                buildJsonObject {
                    put("success", JsonPrimitive(true))
                    put("applied", appliedFields)
                },
            ),
        )
    }

    /**
     * `theme.pick {picker}`'s answer: `said` reaches the agent as what the user said. A cancel
     * would read as the user dismissing the card.
     */
    fun said(params: JsonObject): String =
        if (params.text("picker") == "accent") {
            "Hermex, the Android app, has no picker card. Ask the user in the chat which accent they want " +
                "(green, cyan, violet, pink, red, orange or a hex colour), then call set_theme with it."
        } else {
            "Hermex, the Android app, has no layouts to pick."
        }

    private fun refusal(error: String, available: List<String>): Change = Change(
        answer = json(
            buildJsonObject {
                put("success", JsonPrimitive(false))
                put("error", JsonPrimitive(error))
                put("available", JsonArray(available.map { JsonPrimitive(it) }))
            },
        ),
    )

    /** Sorted keys, like iOS's encoder: the agent reads a stable text. */
    private fun json(fields: JsonObject): String =
        JsonObject(
            buildJsonObject {
                for ((key, value) in fields.toSortedMap()) put(key, value)
            },
        ).toString()

    /** `#rrggbb` in uppercase, or null (iOS `HeaderLogoColor.normalizedHex`). */
    private fun normalizedHex(rawValue: String): String? {
        var hex = rawValue.trim()
        if (hex.startsWith("#")) hex = hex.drop(1)
        if (hex.length != 6 || !hex.all { it.isDigit() || it in 'a'..'f' || it in 'A'..'F' }) return null
        return "#${hex.uppercase()}"
    }
}
