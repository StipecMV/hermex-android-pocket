package com.uzairansar.hermex.ui.settings

import com.uzairansar.hermex.core.model.ServerKind
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Bot Mode's Main Page row (#555, shipped for Hermes dashboard hosts in #566 S8 / #614): every
 * configured server gets the switch, the Webui server (iOS
 * `MainPageSettingsSection(includesWebuiEntries:)`) and a Hermes dashboard account alike; no
 * active server hides it.
 */
class SettingsBotModeRowTest {
    @Test
    fun aWebuiServerShowsTheBotModeToggle() {
        assertTrue(showsMainPageBotModeToggle(ServerKind.Webui))
    }

    @Test
    fun aHermesDashboardServerShowsTheBotModeToggle() {
        assertTrue(showsMainPageBotModeToggle(ServerKind.Dashboard))
    }

    @Test
    fun noActiveServerHidesTheBotModeToggle() {
        assertFalse(showsMainPageBotModeToggle(null))
    }
}
