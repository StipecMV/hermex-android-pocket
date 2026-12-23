package com.uzairansar.hermex.ui.settings

import com.uzairansar.hermex.core.model.ServerKind
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Bot Mode's Main Page row (#555) follows iOS `MainPageSettingsSection(includesWebuiEntries:)`:
 * shown for a hermes-webui server, hidden for a Hermes dashboard server or no server.
 */
class SettingsBotModeRowTest {
    @Test
    fun aWebuiServerShowsTheBotModeToggle() {
        assertTrue(showsMainPageBotModeToggle(ServerKind.Webui))
    }

    @Test
    fun aHermesDashboardServerHidesTheBotModeToggle() {
        assertFalse(showsMainPageBotModeToggle(ServerKind.Dashboard))
    }

    @Test
    fun noActiveServerHidesTheBotModeToggle() {
        assertFalse(showsMainPageBotModeToggle(null))
    }
}
