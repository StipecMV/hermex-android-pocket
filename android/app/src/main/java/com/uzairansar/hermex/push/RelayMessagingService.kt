package com.uzairansar.hermex.push

import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.uzairansar.hermex.HermexApplication
import kotlinx.coroutines.runBlocking

/**
 * The Android push transport, issue #110: the FCM callbacks the relay's messages arrive on.
 *
 * This class is deliberately only the vendor adapter. Both callbacks delegate to
 * [RelayMessagingCallbacks], which owns the "is Firebase even initialised here?" guard and the
 * delegation to [RelayMessagingIntake]; every decision (which payload becomes a notification,
 * which token is forwarded where) is made below this class and unit-tested on the JVM.
 *
 * **A config-less build is safe.** `firebase-messaging` is a compile dependency in every
 * clone, but Firebase itself only initialises when `google-services.json` is present (the
 * `google-services` plugin stays conditional on that per-machine file). Without it
 * `FirebaseApp.getApps` is empty, [RelayMessagingCallbacks] answers
 * [RelayMessagingCallbackOutcome.TransportUnavailable], and neither callback touches the
 * container, the secure store or the network. Such a build simply never receives a push.
 *
 * The service is registered in `AndroidManifest.xml` with the
 * `com.google.firebase.MESSAGING_EVENT` intent filter and `android:exported="false"`; only the
 * Firebase SDK inside this app can bind it.
 */
class RelayMessagingService : FirebaseMessagingService() {
    /**
     * Built once per service instance, lazily, because a callback may be the first code to run
     * after the process was started for a push.
     */
    private val callbacks: RelayMessagingCallbacks by lazy {
        RelayMessagingCallbacks(
            ready = { FirebaseApp.getApps(applicationContext).isNotEmpty() },
            endpoint = {
                (application as? HermexApplication)?.container?.relayMessagingIntake()
            },
        )
    }

    /**
     * A data message arrived. The relay's `data` map goes to the intake unchanged; a message
     * posted with a `notification` block instead of `data` has nothing to route here and is
     * dropped, which is why the relay sends data-only payloads.
     */
    override fun onMessageReceived(remoteMessage: RemoteMessage) {
        callbacks.onMessageReceived(remoteMessage.data)
    }

    /**
     * FCM minted (or rotated) this install's token. The registration is run to completion
     * before the callback returns: FCM invokes this on a background thread while the service
     * holds a wakelock, and leaving a fire-and-forget coroutine behind would lose the token if
     * the process were killed first. The registrar's own OkHttp timeouts bound each relay
     * call, and a failed refresh changes nothing (it is retried on the next token event).
     */
    override fun onNewToken(token: String) {
        runBlocking { callbacks.onNewToken(token) }
    }
}
