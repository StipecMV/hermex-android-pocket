package com.uzairansar.hermex.data.screen

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The per-server Bot Screen keys match iOS's `BotScreenSettings` (`ScreenSession.swift:8-13`).
 */
class BotScreenSettingsTest {
    @Test
    fun theEnabledKeyMatchesIosPerServerKey() {
        assertEquals("botScreen.enabled|https://a.test/", BotScreenSettings.key("https://a.test/"))
    }

    @Test
    fun theTrackpadKeyMatchesIosPerServerKey() {
        assertEquals("botScreen.usesTrackpad|https://a.test/", BotScreenSettings.trackpadKey("https://a.test/"))
    }
}
