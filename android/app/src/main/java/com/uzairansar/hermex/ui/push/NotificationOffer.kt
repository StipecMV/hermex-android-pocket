package com.uzairansar.hermex.ui.push

import com.uzairansar.hermex.ui.notifications.AndroidNotificationPermissionPolicy.AuthorizationStatus

/**
 * The one-time question after the first run started from the phone (#863), 1:1 with iOS
 * `Config/NotificationOffer.swift` (v2.2.0): "Want a notification when it's done?" Asked once
 * per install, never per server. Settings' own offer after the first Hermes connection checks
 * and sets the same flag, so whichever surface asks first silences the other.
 */
object NotificationOffer {
    enum class Offer {
        /** Turns on Response Complete Alerts, asking Android for permission if Hermex never has. */
        LocalAlerts,

        /** Opens Settings, where push setup runs behind its own confirmation. */
        Push,
    }

    /** Per install (standard preferences): a bool is not credential-like. */
    const val HasOfferedKey = "notificationOffer.hasOffered"

    /**
     * What to offer, or null when there is nothing worth asking: already asked, local alerts
     * already on, notifications refused, or the active server already paired. `canPair` means
     * this build can push and the active server has a saved Hermes connection to set it up
     * with. Both are evaluated only when they can still change the answer: never on a denied
     * install, and `canPair` never on a paired server.
     */
    fun decide(
        hasOffered: Boolean,
        localAlertsEnabled: Boolean,
        authorization: AuthorizationStatus,
        isPaired: Boolean,
        canPair: Boolean,
    ): Offer? {
        if (hasOffered || localAlertsEnabled || authorization == AuthorizationStatus.Denied || isPaired) {
            return null
        }
        return if (canPair) Offer.Push else Offer.LocalAlerts
    }

    /**
     * The offer for a run that just started on `server`, marked as made before it is returned,
     * so a crash or kill can never show it twice. Null leaves the flag unset, so a later run
     * can still ask. `isCurrent` is read after the permission check: a chat that closed
     * meanwhile shows nothing, so it must not use the offer up.
     */
    suspend fun claim(
        hasOffered: suspend () -> Boolean,
        localAlertsEnabled: suspend () -> Boolean,
        authorizationStatus: suspend () -> AuthorizationStatus,
        isCurrent: suspend () -> Boolean = { true },
        isPaired: suspend () -> Boolean,
        canPair: suspend () -> Boolean,
        markOffered: suspend () -> Unit,
    ): Offer? {
        // Every send after the offer, or with alerts on, ends here before any permission
        // read. Denied and paired installs still check permission each send.
        if (hasOffered() || localAlertsEnabled()) return null
        val authorization = authorizationStatus()
        if (!isCurrent()) return null
        // Evaluate isPaired before canPair, and skip both when a condition above already
        // answered: denied and paired installs must not read the connection that cannot
        // change the answer (iOS `decide`'s autoclosure).
        if (hasOffered() || localAlertsEnabled() || authorization == AuthorizationStatus.Denied) {
            return null
        }
        if (isPaired()) return null
        val offer = if (canPair()) Offer.Push else Offer.LocalAlerts
        markOffered()
        return offer
    }
}
