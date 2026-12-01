package com.uzairansar.hermex.transport

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** iOS `NetworkPathSnapshot.publishesChange`: what counts as a network change (#1372). */
class HermesNetworkPathTest {
    private fun path(satisfied: Boolean, vararg interfaces: String) =
        HermesNetworkPath(satisfied, interfaces.toList())

    @Test
    fun theFirstOnlinePathIsNotNews() {
        assertFalse(path(true, "wifi").publishesChangeFrom(null))
    }

    @Test
    fun anOfflineFirstPathIsNews() {
        assertTrue(path(false).publishesChangeFrom(null))
    }

    @Test
    fun reachabilityFlippingIsNews() {
        assertTrue(path(false).publishesChangeFrom(path(true, "wifi")))
        assertTrue(path(true, "wifi").publishesChangeFrom(path(false)))
    }

    @Test
    fun aWiFiToCellularHandoverIsNewsEvenWhileSatisfied() {
        assertTrue(path(true, "cellular").publishesChangeFrom(path(true, "wifi")))
    }

    @Test
    fun anIdenticalUpdateIsNotNews() {
        assertFalse(path(true, "wifi").publishesChangeFrom(path(true, "wifi")))
        assertFalse(path(false).publishesChangeFrom(path(false)))
    }

    @Test
    fun anInterfaceChangeWhileOfflineIsNotNews() {
        assertFalse(path(false, "cellular").publishesChangeFrom(path(false, "wifi")))
    }
}
