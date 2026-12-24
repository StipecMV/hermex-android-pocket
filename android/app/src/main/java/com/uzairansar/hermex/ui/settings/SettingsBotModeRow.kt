package com.uzairansar.hermex.ui.settings

import com.uzairansar.hermex.core.model.ServerKind

/**
 * Whether Settings' Main Page card shows the Bot Mode toggle (#555, #566 S8 / #614).
 *
 * iOS `MainPageSettingsSection(includesWebuiEntries:)` (`SettingsRows.swift`) draws the row
 * only on the Webui page; since Bot Mode shipped in #566 S8, Android shows it for the Hermes
 * dashboard host too, so every configured server can switch Bot Mode off. The app-wide
 * [com.uzairansar.hermex.ui.bots.BotModeGate] is default-on behind the toggle; a missing
 * active server shows no row.
 */
internal fun showsMainPageBotModeToggle(serverKind: ServerKind?): Boolean =
    serverKind == ServerKind.Webui || serverKind == ServerKind.Dashboard
