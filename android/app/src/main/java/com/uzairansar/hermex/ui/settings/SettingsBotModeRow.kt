package com.uzairansar.hermex.ui.settings

import com.uzairansar.hermex.core.model.ServerKind

/**
 * Whether Settings' Main Page card shows the Bot Mode (beta) toggle (#555).
 *
 * Mirrors iOS `MainPageSettingsSection(includesWebuiEntries:)` (`SettingsRows.swift`):
 * `WebuiServerSettings` passes `true` for a hermes-webui server and `SettingsServerPage`
 * passes `false` for a Hermes dashboard server, so the switch belongs to the Webui page
 * only. The app-wide [com.uzairansar.hermex.ui.bots.BotModeGate] stays the default-off gate
 * behind the toggle; a missing active server shows no row.
 */
internal fun showsMainPageBotModeToggle(serverKind: ServerKind?): Boolean =
    serverKind == ServerKind.Webui
