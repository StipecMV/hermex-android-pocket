package com.uzairansar.hermex.data.preferences

/**
 * iOS `ThinkingAndToolCards` (#1254): Settings → Chat "Thinking & Tools" decides whether
 * thinking and tool cards show, and whether they start open. Stored under the iOS key
 * `chatTranscript.thinkingAndToolCards` as `hidden`, `collapsed` or `expanded`.
 */
enum class ThinkingAndToolCards(val storageValue: String, val title: String) {
    Hidden("hidden", "Hidden"),
    Collapsed("collapsed", "Collapsed"),
    Expanded("expanded", "Expanded"),
    ;

    val showsCards: Boolean
        get() = this != Hidden

    val startsExpanded: Boolean
        get() = this == Expanded

    companion object {
        fun fromStorageValue(value: String?): ThinkingAndToolCards =
            entries.firstOrNull { it.storageValue == value } ?: Collapsed
    }
}

/**
 * What the one-time migration of the three legacy Thinking & Tools toggles does
 * (iOS `ChatTranscriptDisplaySettings.migrateThinkingAndToolCards`).
 */
data class ThinkingAndToolCardsMigration(
    /** The mode to store under the new key, or null when the new key wins. */
    val mode: ThinkingAndToolCards? = null,
    /** Whether the legacy keys existed and must be removed. */
    val clearsLegacyKeys: Boolean = false,
)

/**
 * Carries the three old toggles into the picker once: cards off is Hidden, either expand
 * toggle on is Expanded, otherwise Collapsed. Afterwards it finds no old keys and does
 * nothing. A present new key always wins; old keys are still cleared.
 */
fun migrateThinkingAndToolCards(
    storedValue: String?,
    legacyShowsCards: Boolean?,
    legacyThinkingExpanded: Boolean?,
    legacyToolsExpanded: Boolean?,
): ThinkingAndToolCardsMigration {
    val hasLegacyKeys = legacyShowsCards != null || legacyThinkingExpanded != null || legacyToolsExpanded != null
    if (!hasLegacyKeys) return ThinkingAndToolCardsMigration()
    if (storedValue != null) return ThinkingAndToolCardsMigration(clearsLegacyKeys = true)
    val mode = when {
        legacyShowsCards == false -> ThinkingAndToolCards.Hidden
        legacyThinkingExpanded == true || legacyToolsExpanded == true -> ThinkingAndToolCards.Expanded
        else -> ThinkingAndToolCards.Collapsed
    }
    return ThinkingAndToolCardsMigration(mode = mode, clearsLegacyKeys = true)
}
