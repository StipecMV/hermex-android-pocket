package com.uzairansar.hermex.push

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.uzairansar.hermex.MainActivity
import com.uzairansar.hermex.R
import com.uzairansar.hermex.ui.localization.localizedString
import com.uzairansar.hermex.ui.notifications.AndroidNotificationPermissionPolicy

/**
 * Posts a relay push as an in-app notification, decrypted before it is drawn (iOS
 * `HermesNotificationService` / `PushPreview.rewrite`, commit `23e00ad5`).
 *
 * Android has no Notification Service Extension, so there is no second process to rewrite
 * the banner: the intake that receives the relay's `data` map calls [post] on the main
 * thread, the preview is opened in memory by [RelayPushContent], and only the resulting text
 * reaches [NotificationCompat]. Nothing is written to disk, nothing is logged, and no
 * plaintext travels in the intent extras — the tap carries a `hermes-agent://chat` URI, so a
 * cold start goes through `MainActivity.onCreate` and a warm one through `onNewIntent`, both
 * of which `HermexApp` already routes (activating the target server when it differs).
 *
 * A payload whose preview cannot be opened still posts: it keeps the localized "New activity"
 * body and, when the payload names a session, still deep-links to it.
 *
 * @param pairings the stored pairings, read from [PushPairingStore]; only read, never written.
 * @param activeServerKey the server the app is showing, if any; the tap prefers it.
 */
class AndroidRelayPushNotificationSink(
    private val context: Context,
    private val pairings: () -> Map<String, PushPairing>,
    private val activeServerKey: () -> String? = { null },
) {
    private val notificationManager = NotificationManagerCompat.from(context)

    /** Decrypt, then post. Safe to call from a messaging service callback on the main thread. */
    @SuppressLint("MissingPermission")
    fun post(data: Map<String, String>) {
        if (!canPost()) return
        val content = contentOf(data)
        ensureChannel()
        runCatching { notificationManager.notify(content.notificationId, build(content)) }
    }

    /** The banner this payload would draw; exposed so the intake does not decrypt twice. */
    internal fun contentOf(data: Map<String, String>): RelayPushContent = RelayPushContent.of(
        data = data,
        pairings = pairings(),
        activeServerKey = activeServerKey(),
        contentFreeBody = context.localizedString(RelayPushContent.CONTENT_FREE_BODY),
    )

    /** Whether Android would let this app draw a reply right now. */
    fun canPost(): Boolean {
        val permissionGranted = AndroidNotificationPermissionPolicy.canPostNotifications(
            sdkInt = Build.VERSION.SDK_INT,
            permissionGranted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED,
        )
        if (!permissionGranted || !notificationManager.areNotificationsEnabled()) return false
        val channel = context.getSystemService(NotificationManager::class.java)
            .getNotificationChannel(CHANNEL_ID)
        return channel == null || channel.importance != NotificationManager.IMPORTANCE_NONE
    }

    internal fun build(content: RelayPushContent): Notification {
        ensureChannel()
        return NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_hermex_launcher_monochrome)
            .setContentTitle(content.title ?: context.localizedString("Hermex"))
            .setContentText(content.body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(content.body))
            .setSubText(content.subtitle)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(contentIntent(content))
            .build()
    }

    /**
     * The tap. Only the destination URI travels: no preview text, no sealed blob, no install
     * key, so nothing sensitive is written into the system's PendingIntent record.
     */
    private fun contentIntent(content: RelayPushContent): PendingIntent {
        val uri = content.destination
            ?.let { destination -> RelayPushTap.parse(destination.uri) }
            ?.uri
            ?: OPEN_APP_URI
        val intent = Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            data = android.net.Uri.parse(uri)
            // SINGLE_TOP + CLEAR_TOP keeps a warm app from stacking a second MainActivity and
            // delivers the tap through onNewIntent; a cold start reads the same intent in
            // onCreate.
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            context,
            content.notificationId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun ensureChannel() {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                context.localizedString("Notifications"),
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = context.localizedString("Replies from your Hermes bots.")
            },
        )
    }

    internal companion object {
        const val CHANNEL_ID = "relay_push"
        const val OPEN_APP_URI = "hermes-agent://sessions"
    }
}
