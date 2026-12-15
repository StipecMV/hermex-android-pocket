package com.uzairansar.hermex.data.screen

import android.content.Context
import android.content.SharedPreferences

/**
 * The per-server Bot Screen settings (#1567, #376): set only from a Hermes server's page, so a
 * webui server never has them.
 *
 * Port of iOS `BotScreenSettings` (`Features/Screen/ScreenSession.swift:8-18`). Android keeps
 * them in the `hermex_screen` store under the same per-server keys iOS's `UserDefaults` uses;
 * the server key is `ServerRegistry.normalizedId(baseUrl)`.
 */
object BotScreenSettings {
    const val PREFERENCES_NAME = "hermex_screen"

    /** "Bot Screen (beta)": off by default. */
    fun key(serverKey: String): String = "botScreen.enabled|$serverKey"

    /** Whether taking control starts on the trackpad rather than direct touch. */
    fun trackpadKey(serverKey: String): String = "botScreen.usesTrackpad|$serverKey"

    fun preferences(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    fun isEnabled(preferences: SharedPreferences, serverKey: String): Boolean =
        preferences.getBoolean(key(serverKey), false)

    fun setEnabled(preferences: SharedPreferences, serverKey: String, enabled: Boolean) {
        preferences.edit().putBoolean(key(serverKey), enabled).apply()
    }

    /** Removes both per-server settings, as iOS's `BotScreenSettings.remove` does (`:14-17`). */
    fun remove(preferences: SharedPreferences, serverKey: String) {
        preferences.edit()
            .remove(key(serverKey))
            .remove(trackpadKey(serverKey))
            .apply()
    }
}
