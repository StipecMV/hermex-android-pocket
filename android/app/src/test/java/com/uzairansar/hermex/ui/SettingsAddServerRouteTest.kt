package com.uzairansar.hermex.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsAddServerRouteTest {
    @Test
    fun settingsRouteOpensOnThePlainSettingsDestinationByDefault() {
        assertEquals("settings", settingsRoute())
    }

    @Test
    fun homeSwitcherAddServerRouteAsksSettingsToOpenAddServer() {
        assertEquals("settings?addServer=true", settingsRoute(openAddServer = true))
    }

    @Test
    fun notificationOfferRouteAsksSettingsToOpenNotifications() {
        assertEquals("settings?openNotifications=true", settingsRoute(openNotifications = true))
    }
}
