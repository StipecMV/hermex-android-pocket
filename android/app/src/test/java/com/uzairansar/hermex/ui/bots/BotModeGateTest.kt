package com.uzairansar.hermex.ui.bots

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Bot Mode preview gate (iOS `BotModeGateTests`, commit `2edc8166`): off until the user
 * turns it on, and the Bots screen stays unreachable until both the gate and the pick agree.
 */
class BotModeGateTest {
    @Test
    fun gateDefaultsOffAndReadsPersistedTrueAsOn() {
        // Nothing stored: the toggle has never been turned on (fresh install, upgrade).
        assertEquals(false, BotModeGate.isEnabled(null))
        // The stored value survives relaunches; `false` is an explicit user opt-out.
        assertEquals(true, BotModeGate.isEnabled(true))
        assertEquals(false, BotModeGate.isEnabled(false))
        assertFalse(BotModeGate.isEnabled(null))
        assertTrue(BotModeGate.isEnabled(true))
    }

    @Test
    fun storageKeyMatchesIosSoTheMeaningSurvivesAnImport() {
        assertEquals("botMode.isEnabled", BotModeGate.StorageKey)
    }

    @Test
    fun botsScreenNeedsBothTheGateAndTheUsersPick() {
        // Gate off: a stale pick (turned off while Bots was open) resolves to Sessions.
        assertFalse(BotModeGate.showsBotsInbox(isEnabled = false, userPickedBots = true))
        assertFalse(BotModeGate.showsBotsInbox(isEnabled = false, userPickedBots = false))
        // Gate on: Sessions until the user picks Bots.
        assertFalse(BotModeGate.showsBotsInbox(isEnabled = true, userPickedBots = false))
        assertTrue(BotModeGate.showsBotsInbox(isEnabled = true, userPickedBots = true))
    }
}
