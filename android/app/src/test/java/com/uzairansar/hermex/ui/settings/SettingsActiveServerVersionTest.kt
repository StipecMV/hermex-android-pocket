package com.uzairansar.hermex.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Settings' Active Server Version row (#546): the host release saved on the server record is
 * what a Hermes dashboard shows — its `/api/settings` carries no `webui_version` — and the webui
 * release stays as the fallback for a hermes-webui record saved before the pin.
 */
class SettingsActiveServerVersionTest {
    @Test
    fun aDashboardHostShowsItsSavedReleaseWithoutAnyWebuiSettings() {
        assertEquals("1.0.6", activeServerRelease(serverVersion = "1.0.6", webuiVersion = null))
    }

    @Test
    fun theSavedHostReleaseWinsOverTheWebuiRelease() {
        assertEquals("1.0.6", activeServerRelease(serverVersion = "1.0.6", webuiVersion = "0.9.1"))
    }

    @Test
    fun aRecordSavedBeforeThePinFallsBackToTheWebuiRelease() {
        assertEquals("0.9.1", activeServerRelease(serverVersion = null, webuiVersion = "0.9.1"))
    }

    @Test
    fun blankAndMissingReleasesLeaveTheRowToSayUnknown() {
        assertNull(activeServerRelease(serverVersion = null, webuiVersion = null))
        assertNull(activeServerRelease(serverVersion = " ", webuiVersion = ""))
        assertEquals("1.0.6", activeServerRelease(serverVersion = "  1.0.6  ", webuiVersion = null))
    }
}
