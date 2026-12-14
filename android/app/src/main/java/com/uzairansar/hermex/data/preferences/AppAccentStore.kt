package com.uzairansar.hermex.data.preferences

import kotlinx.coroutines.flow.Flow

/**
 * Where a `set_theme` accent pick is kept (iOS `AppAppearanceSettings.accentHexKey`, #1727):
 * the app-wide accent the chat's theme requests write, and the theme reads.
 */
interface AppAccentStore {
    /** The stored accent hex (`#RRGGBB`), or null while the theme's own accent applies. */
    val accentHex: Flow<String?>

    /** Stores [hex], or removes the pick when null (the theme's own accent, as Settings does). */
    suspend fun setAccentHex(hex: String?)
}

/** Where `theme.apply` writes mode and accent (iOS Settings > Appearance, #1727). */
interface AppAppearanceStore : AppAccentStore {
    suspend fun setThemeMode(mode: AppThemeMode)
}
