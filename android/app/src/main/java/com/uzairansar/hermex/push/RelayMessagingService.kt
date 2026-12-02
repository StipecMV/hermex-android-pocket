package com.uzairansar.hermex.push

import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.uzairansar.hermex.HermexApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * The Android transport for relay pushes (iOS `HermesNotificationService` has no Android
 * equivalent; decryption here is a function call in the app process, not an extension).
 *
 * The service owns nothing: [RelayMessagingIntake] decides whether a payload becomes a
 * notification, and the shared registrar reports a rotated token to every paired server.
 * Both are built once by the application container, so a token refresh and a user-initiated
 * enable are serialized by the same lock (ADR-18).
 *
 * A build without `google-services.json` never receives a callback — Firebase is not
 * initialised — so every path here has to survive a missing container entry.
 */
class RelayMessagingService : FirebaseMessagingService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onMessageReceived(message: RemoteMessage) {
        val intake = intake() ?: return
        intake.onMessageReceived(message.data)
    }

    override fun onNewToken(token: String) {
        val intake = intake() ?: return
        scope.launch { intake.onNewToken(token) }
    }

    private fun intake(): RelayMessagingIntake? =
        (application as? HermexApplication)?.relayMessagingIntake()
}
