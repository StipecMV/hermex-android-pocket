package com.uzairansar.hermex.ui.bots

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Bot Mode switch (iOS `BotModeGate`, commit `2edc8166`; shipped default-on in #566 S8 /
 * #614): on unless the user turned it off in Settings, and the Bots screen stays reachable only
 * while the switch and the Sessions/Bots pick agree.
 */
class BotModeGateTest {
    @Test
    fun gateDefaultsOnWhenNothingIsStored() {
        // Nothing stored: a fresh install or an upgrade from before the toggle existed.
        assertEquals(true, BotModeGate.isEnabled(null))
        // Stored `true` stays on across launches; stored `false` is the Settings opt-out.
        assertEquals(true, BotModeGate.isEnabled(true))
        assertEquals(false, BotModeGate.isEnabled(false))
    }

    @Test
    fun storageKeyMatchesIosSoTheMeaningSurvivesAnImport() {
        assertEquals("botMode.isEnabled", BotModeGate.StorageKey)
    }

    @Test
    fun botsScreenAndSwitchWorkOnADefaultInstall() {
        // Unset storage reads on, so Bots opens without enabling anything; a stored `false`
        // still closes it.
        assertTrue(BotModeGate.showsBotsInbox(isEnabled = BotModeGate.isEnabled(null), userPickedBots = true))
        assertTrue(BotModeGate.showsBotsInbox(isEnabled = BotModeGate.isEnabled(true), userPickedBots = true))
        assertFalse(BotModeGate.showsBotsInbox(isEnabled = BotModeGate.isEnabled(false), userPickedBots = true))
        // Gate on: Sessions until the user picks Bots.
        assertFalse(BotModeGate.showsBotsInbox(isEnabled = BotModeGate.isEnabled(null), userPickedBots = false))
    }
}
