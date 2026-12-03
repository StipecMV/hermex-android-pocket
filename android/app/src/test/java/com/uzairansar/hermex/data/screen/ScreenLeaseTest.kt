package com.uzairansar.hermex.data.screen

import com.uzairansar.hermex.core.network.HermesJson
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Who holds a screen. The host never sends the holder's id, only the first 12 hex characters of
 * its SHA-256, so the vectors here are the ones that prove both sides agree on the same bytes (iOS
 * `ScreenLease.hash`, `ScreenControl.swift:24-26`).
 */
class ScreenLeaseTest {
    @Test
    fun theViewerHashIsTheFirstTwelveHexOfItsSha256() {
        assertEquals("63a9e8a8c2d8", ScreenLease.hash("viewer-1"))
        assertEquals("c6f39753ba37", ScreenLease.hash("v_7f3a91"))
        assertEquals("ca978112ca1b", ScreenLease.hash("a"))
    }

    @Test
    fun theHashIsTwelveLowercaseHexCharacters() {
        val hash = ScreenLease.hash("viewer-1")

        assertEquals(12, hash.length)
        assertTrue(hash.all { it in '0'..'9' || it in 'a'..'f' })
    }

    @Test
    fun onlyAHumanHolderWhoseHashMatchesIsHeldByThatViewer() {
        val held = ScreenLease(ScreenLease.Holder.Human, ScreenLease.hash("viewer-1"))

        assertTrue(held.isHeldBy("viewer-1"))
        assertFalse(held.isHeldBy("viewer-2"))
        assertFalse(ScreenLease(ScreenLease.Holder.Agent, ScreenLease.hash("viewer-1")).isHeldBy("viewer-1"))
        assertFalse(ScreenLease(ScreenLease.Holder.Human, null).isHeldBy("viewer-1"))
    }

    @Test
    fun anAbsentLeaseReadsAsTheAgents() {
        val lease = ScreenLease.parse(null)

        assertEquals(ScreenLease.Holder.Agent, lease.holder)
        assertNull(lease.viewerHash)
        assertFalse(lease.isHeldBy("viewer-1"))
    }

    @Test
    fun aLeaseParsesTheHumanHolderAndItsHash() {
        val lease = ScreenLease.parse(
            json("""{"holder":"human","viewer_hash":"63a9e8a8c2d8"}"""),
        )

        assertEquals(ScreenLease.Holder.Human, lease.holder)
        assertEquals("63a9e8a8c2d8", lease.viewerHash)
        assertTrue(lease.isHeldBy("viewer-1"))
    }

    @Test
    fun anUnknownHolderOrANonStringHashReadsTolerantly() {
        assertEquals(
            ScreenLease.Holder.Agent,
            ScreenLease.parse(json("""{"holder":"someone"}""")).holder,
        )
        assertNull(ScreenLease.parse(json("""{"holder":"human","viewer_hash":7}""")).viewerHash)
        assertNull(ScreenLease.parse(json("""{"holder":"human","viewer_hash":null}""")).viewerHash)
        // A holder that isn't text reads as the agent's, but a viewer hash beside it is still read.
        val nonTextHolder = ScreenLease.parse(json("""{"holder":true,"viewer_hash":"x"}"""))
        assertEquals(ScreenLease.Holder.Agent, nonTextHolder.holder)
        assertEquals("x", nonTextHolder.viewerHash)
    }

    @Test
    fun aHoldNamesTheFirstOfItsIdsThatStillHoldsTheLease() {
        val lease = ScreenLease(ScreenLease.Holder.Human, ScreenLease.hash("new"))

        assertEquals(
            "new",
            ScreenHold(
                viewerIds = listOf("old", "new"),
                isConfirmed = true,
                lastInputEpochMillis = 0,
                source = ScreenSource.BotDesktop,
            ).holder(lease),
        )
        assertNull(
            ScreenHold(
                viewerIds = listOf("old"),
                isConfirmed = false,
                lastInputEpochMillis = 0,
                source = ScreenSource.BotDesktop,
            ).holder(lease),
        )
    }

    private fun json(raw: String): JsonObject = HermesJson.parseToJsonElement(raw) as JsonObject
}
