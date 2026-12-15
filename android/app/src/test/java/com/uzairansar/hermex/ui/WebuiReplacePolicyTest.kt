package com.uzairansar.hermex.ui

import com.uzairansar.hermex.core.model.ServerKind
import com.uzairansar.hermex.data.secure.ServerAccount
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The offer + replace rule both Connect and Add Server use (iOS `addHermesServer`'s saved
 * check and `replaceWebuiServer`, #1027 / f56f4df8, issues #365 and #412).
 */
class WebuiReplacePolicyTest {
    private fun account(id: String, kind: ServerKind?) = ServerAccount(
        id = id,
        urlString = id,
        displayName = "Studio Mac",
        initials = "SM",
        kind = kind,
    )

    @Test
    fun aSavedWebuiServerOffersReplaceAndOnlyAConfirmedReplaceMaySwapIt() {
        val webui = account("https://hermes.example.com/", ServerKind.Webui)

        assertEquals(webui, WebuiReplacePolicy.savedServer("hermes.example.com", listOf(webui)))
        assertTrue(WebuiReplacePolicy.offersReplace(webui))
        assertTrue(WebuiReplacePolicy.canReplace(webui, replacing = true))
        assertFalse(
            "a plain Connect stops and offers Replace before any sign-in",
            WebuiReplacePolicy.canReplace(webui, replacing = false),
        )
    }

    @Test
    fun aLegacyRecordWithoutAKindIsAWebuiServer() {
        val legacy = account("https://hermes.example.com/", null)

        assertTrue(WebuiReplacePolicy.offersReplace(legacy))
        assertTrue(WebuiReplacePolicy.canReplace(legacy, replacing = true))
    }

    @Test
    fun aSavedHermesServerIsNeverOfferedOrReplaced() {
        val dashboard = account("https://hermes.example.com/", ServerKind.Dashboard)

        assertFalse(WebuiReplacePolicy.offersReplace(dashboard))
        assertFalse(WebuiReplacePolicy.canReplace(dashboard, replacing = false))
        assertFalse(WebuiReplacePolicy.canReplace(dashboard, replacing = true))
    }

    @Test
    fun noSavedServerAtTheAddressOffersNothing() {
        val other = account("https://other.example.com/", ServerKind.Webui)

        assertNull(WebuiReplacePolicy.savedServer("https://hermes.example.com", listOf(other)))
        assertFalse(WebuiReplacePolicy.offersReplace(null))
        assertFalse(WebuiReplacePolicy.canReplace(null, replacing = true))
        assertNull(WebuiReplacePolicy.savedServer("::not a url::", listOf(other)))
        assertEquals(
            "This server is already configured.",
            WebuiReplacePolicy.AlreadyConfiguredMessage,
        )
    }
}
