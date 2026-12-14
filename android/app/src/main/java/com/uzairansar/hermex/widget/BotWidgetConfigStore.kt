package com.uzairansar.hermex.widget

import android.content.Context

/**
 * Each Bot widget's chosen bots, in slot order, as `<serverKey>|<profile>` entity ids — the
 * Android twin of iOS `BotWidgetConfigurationIntent`'s per-widget configuration. Stored per
 * widget id in the app's own preferences; the widget reads no network and no Keystore.
 */
class BotWidgetConfigStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** The entity ids the widget was configured with, in slot order; empty when none were saved. */
    fun slots(appWidgetId: Int): List<String> =
        prefs.getString(key(appWidgetId), null)
            ?.split('\n')
            ?.filter { it.isNotBlank() }
            .orEmpty()

    fun save(appWidgetId: Int, entityIds: List<String>) {
        prefs.edit().putString(key(appWidgetId), entityIds.joinToString("\n")).apply()
    }

    fun delete(appWidgetId: Int) {
        prefs.edit().remove(key(appWidgetId)).apply()
    }

    private fun key(appWidgetId: Int): String = "widget_$appWidgetId"

    private companion object {
        const val PREFS = "hermex_bot_widget"
    }
}
