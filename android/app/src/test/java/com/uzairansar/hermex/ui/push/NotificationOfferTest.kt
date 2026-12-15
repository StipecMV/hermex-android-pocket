package com.uzairansar.hermex.ui.push

import com.uzairansar.hermex.ui.notifications.AndroidNotificationPermissionPolicy.AuthorizationStatus
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** #863: the one-time notification offer after the first run started from the phone. */
class NotificationOfferTest {
    private fun decide(
        hasOffered: Boolean = false,
        localAlertsEnabled: Boolean = false,
        authorization: AuthorizationStatus = AuthorizationStatus.NotDetermined,
        isPaired: Boolean = false,
        canPair: Boolean = false,
    ): NotificationOffer.Offer? = NotificationOffer.decide(
        hasOffered = hasOffered,
        localAlertsEnabled = localAlertsEnabled,
        authorization = authorization,
        isPaired = isPaired,
        canPair = canPair,
    )

    @Test
    fun offersLocalAlertsWhenTheServerCannotPair() {
        for (status in listOf(AuthorizationStatus.NotDetermined, AuthorizationStatus.Authorized)) {
            assertEquals(
                NotificationOffer.Offer.LocalAlerts,
                decide(authorization = status, canPair = false),
            )
        }
    }

    @Test
    fun offersPushWhenTheServerCanPair() {
        assertEquals(NotificationOffer.Offer.Push, decide(canPair = true))
    }

    @Test
    fun offersNothingWhenAlreadyOfferedAlertsOnDeniedOrPaired() {
        assertNull(decide(hasOffered = true, canPair = true))
        assertNull(decide(localAlertsEnabled = true, canPair = true))
        assertNull(decide(authorization = AuthorizationStatus.Denied, canPair = true))
        assertNull(decide(isPaired = true, canPair = true))
    }

    // Once per install: the flag is set before the offer is shown, so a second run
    // (another chat, another server, a relaunch) never asks again.
    @Test
    fun claimMarksTheOfferMadeSoItIsAskedOnce() = runTest {
        var hasOffered = false
        var authorizationChecks = 0
        val decisions = mutableListOf<Boolean>()

        suspend fun offer() = NotificationOffer.claim(
            hasOffered = { hasOffered },
            localAlertsEnabled = { false },
            authorizationStatus = {
                authorizationChecks += 1
                AuthorizationStatus.NotDetermined
            },
            isPaired = { false },
            canPair = { true },
            markOffered = {
                hasOffered = true
                decisions += hasOffered
            },
        )

        assertEquals(NotificationOffer.Offer.Push, offer())
        assertTrue(hasOffered)
        assertEquals(listOf(true), decisions)
        assertNull(offer())
        assertEquals(1, authorizationChecks)
    }

    // A run that offers nothing leaves the offer for a later run.
    @Test
    fun claimLeavesTheFlagUnsetWhenThereIsNothingToOffer() = runTest {
        var hasOffered = false
        val offer = NotificationOffer.claim(
            hasOffered = { hasOffered },
            localAlertsEnabled = { false },
            authorizationStatus = { AuthorizationStatus.Denied },
            isPaired = { false },
            canPair = { true },
            markOffered = { hasOffered = true },
        )

        assertNull(offer)
        assertFalse(hasOffered)
    }

    // The chat closed while the permission check ran: nothing is shown, so the offer
    // must not be used up.
    @Test
    fun claimLeavesTheFlagUnsetWhenTheChatIsGone() = runTest {
        var isCurrent = true
        var hasOffered = false
        val offer = NotificationOffer.claim(
            hasOffered = { hasOffered },
            localAlertsEnabled = { false },
            authorizationStatus = {
                isCurrent = false
                AuthorizationStatus.Authorized
            },
            isCurrent = { isCurrent },
            isPaired = { false },
            canPair = { false },
            markOffered = { hasOffered = true },
        )

        assertNull(offer)
        assertFalse(hasOffered)
    }

    // Denied and paired installs never get the offer, so every send on them skips the
    // reads that could not change the answer.
    @Test
    fun claimSkipsReadsThatCannotChangeTheAnswer() = runTest {
        val reads = mutableListOf<String>()

        suspend fun claimCountingReads(
            status: AuthorizationStatus,
            isPaired: Boolean,
        ): NotificationOffer.Offer? = NotificationOffer.claim(
            hasOffered = { false },
            localAlertsEnabled = { false },
            authorizationStatus = { status },
            isPaired = {
                reads += "pairing"
                isPaired
            },
            canPair = {
                reads += "connection"
                true
            },
            markOffered = {},
        )

        assertNull(claimCountingReads(status = AuthorizationStatus.Denied, isPaired = false))
        assertEquals(emptyList<String>(), reads)

        assertNull(claimCountingReads(status = AuthorizationStatus.Authorized, isPaired = true))
        assertEquals(listOf("pairing"), reads)
    }

    @Test
    fun claimSkipsThePermissionCheckWhenLocalAlertsAreOn() = runTest {
        var authorizationChecks = 0
        val offer = NotificationOffer.claim(
            hasOffered = { false },
            localAlertsEnabled = { true },
            authorizationStatus = {
                authorizationChecks += 1
                AuthorizationStatus.Authorized
            },
            isPaired = { false },
            canPair = { false },
            markOffered = {},
        )

        assertNull(offer)
        assertEquals(0, authorizationChecks)
    }
}
