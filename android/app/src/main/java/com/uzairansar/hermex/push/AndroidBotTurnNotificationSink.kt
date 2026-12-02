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
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.uzairansar.hermex.MainActivity
import com.uzairansar.hermex.R
import com.uzairansar.hermex.ui.localization.localizedString
import com.uzairansar.hermex.ui.notifications.AndroidNotificationPermissionPolicy

/**
 * The ongoing notification a running bot turn lives in while the phone is locked (#47).
 *
 * Android's stand-in for the iOS Live Activity: one ongoing, low-importance notification that
 * says what the bot is doing, updated in place with `setOnlyAlertOnce(true)` so a repeat write
 * never buzzes or re-announces itself. Tapping it opens the bot chat at the running turn
 * (`hermes-agent://chat?serverId=…&sessionId=…`, the same route `Intent.hermexRoute()` resolves
 * for the stream notification).
 *
 * Nothing here wakes the device: the channel is `IMPORTANCE_LOW` (no sound, no heads-up, no
 * screen wake), the notification is silent, and no `WakeLock` or foreground service is taken
 * while a turn is idle — a locked screen simply shows the last posted state.
 */
class AndroidBotTurnNotificationSink(
    private val context: Context,
    private val preferenceEnabled: () -> Boolean = { true },
) : BotTurnNotificationSink {
    private val notificationManager = NotificationManagerCompat.from(context)

    @SuppressLint("MissingPermission")
    override fun post(snapshot: BotTurnNotificationSnapshot) {
        if (!BotTurnNotificationPolicy.canPost(preferenceEnabled(), canPost())) return
        ensureChannel()
        runCatching { notificationManager.notify(snapshot.key.notificationId, build(snapshot)) }
    }

    override fun clear(key: BotTurnNotificationKey) {
        runCatching { notificationManager.cancel(key.notificationId) }
    }

    /** Whether Android would let this app draw the bot-turn notification right now. */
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

    internal fun build(snapshot: BotTurnNotificationSnapshot): Notification {
        ensureChannel()
        val body = snapshot.body
        val chips = snapshot.chipsLine
        return NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_hermex_launcher_monochrome)
            .setContentTitle(snapshot.botName)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setSubText(chips)
            .setWhen(snapshot.startedAtEpochMillis.takeIf { it > 0L } ?: System.currentTimeMillis())
            .setShowWhen(false)
            .setOngoing(!snapshot.isFinal)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(contentIntent(snapshot.key))
            .build()
    }

    private fun contentIntent(key: BotTurnNotificationKey): PendingIntent {
        val uri = Uri.Builder()
            .scheme("hermes-agent")
            .authority("chat")
            .appendQueryParameter("serverId", key.serverId)
            .appendQueryParameter("sessionId", key.sessionId)
            .appendQueryParameter("turnId", key.turnId)
            .build()
        val intent = Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            data = uri
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            context,
            key.notificationId,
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
                context.localizedString("Bot activity"),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = context.localizedString("A bot is working on a turn.")
                setShowBadge(false)
                enableVibration(false)
                setSound(null, null)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            },
        )
    }

    internal companion object {
        const val CHANNEL_ID = "bot_turn_status"
    }
}
