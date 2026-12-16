package com.uzairansar.hermex.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import com.uzairansar.hermex.MainActivity
import com.uzairansar.hermex.R
import com.uzairansar.hermex.ui.localization.localizedString

/**
 * The Bot widget (#1643/#405): iOS `BotWidget` on Android — a face and title per bot, each tap
 * opening that bot's chat on its own server. A small widget holds one bot; a wider one holds four
 * in a row and a large one two rows of four, in the order the user chose in the configuration
 * activity. Each instance is configured from the app's snapshot (`BotWidgetSnapshotFile`); nothing
 * here reads the network or the Keystore.
 *
 * RemoteViews rather than Glance, following the home-screen widget rule in `deviations.md` row 17:
 * no new dependency for one provider and two layouts. A bot's face is its initial on the letter
 * tile until the app renders an avatar file (the snapshot's `avatar` name is reserved for that).
 */
class BotWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        appWidgetIds.forEach { appWidgetId -> update(context, appWidgetManager, appWidgetId) }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle,
    ) {
        update(context, appWidgetManager, appWidgetId)
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        val config = BotWidgetConfigStore(context)
        appWidgetIds.forEach(config::delete)
    }

    companion object {
        private val GridCells = intArrayOf(
            R.id.bot_widget_cell_0, R.id.bot_widget_cell_1, R.id.bot_widget_cell_2, R.id.bot_widget_cell_3,
            R.id.bot_widget_cell_4, R.id.bot_widget_cell_5, R.id.bot_widget_cell_6, R.id.bot_widget_cell_7,
        )
        private val GridAvatars = intArrayOf(
            R.id.bot_widget_avatar_0, R.id.bot_widget_avatar_1, R.id.bot_widget_avatar_2, R.id.bot_widget_avatar_3,
            R.id.bot_widget_avatar_4, R.id.bot_widget_avatar_5, R.id.bot_widget_avatar_6, R.id.bot_widget_avatar_7,
        )
        private val GridTitles = intArrayOf(
            R.id.bot_widget_title_0, R.id.bot_widget_title_1, R.id.bot_widget_title_2, R.id.bot_widget_title_3,
            R.id.bot_widget_title_4, R.id.bot_widget_title_5, R.id.bot_widget_title_6, R.id.bot_widget_title_7,
        )

        /** Rebuilds every placed Bot widget after a snapshot write (iOS `WidgetCenter.reloadTimelines`). */
        fun requestUpdate(context: Context) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            val ids = manager.getAppWidgetIds(ComponentName(context, BotWidgetProvider::class.java))
            if (ids.isEmpty()) return
            val refresh = Intent(context, BotWidgetProvider::class.java).apply {
                action = AppWidgetManager.ACTION_APPWIDGET_UPDATE
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)
            }
            context.sendBroadcast(refresh)
        }

        fun update(context: Context, manager: AppWidgetManager, appWidgetId: Int) {
            val options = manager.getAppWidgetOptions(appWidgetId)
            val count = BotWidgetSlots.count(
                widthDp = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH),
                heightDp = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT),
            )
            val snapshot = BotWidgetSnapshotFile(context.filesDir).read()
            val slots = BotWidgetSlots.resolve(snapshot, BotWidgetConfigStore(context).slots(appWidgetId), count)
            val views = if (count == BotWidgetSlots.Small) {
                singleViews(context, appWidgetId, slots.firstOrNull() ?: BotWidgetSlot.Empty)
            } else {
                gridViews(context, appWidgetId, slots)
            }
            manager.updateAppWidget(appWidgetId, views)
        }

        private fun singleViews(context: Context, appWidgetId: Int, slot: BotWidgetSlot): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.hermex_bot_widget_single)
            views.setTextViewText(R.id.bot_widget_single_avatar, initial(slot))
            views.setTextViewText(R.id.bot_widget_single_title, title(context, slot, single = true))
            val subtitle = subtitle(context, slot)
            views.setViewVisibility(
                R.id.bot_widget_single_subtitle,
                if (subtitle == null) View.GONE else View.VISIBLE,
            )
            if (subtitle != null) views.setTextViewText(R.id.bot_widget_single_subtitle, subtitle)
            if (slot is BotWidgetSlot.Bot) {
                views.setOnClickPendingIntent(
                    R.id.bot_widget_root,
                    launchIntent(context, slot.destination, requestCode = appWidgetId * 10),
                )
            }
            views.setContentDescription(R.id.bot_widget_root, accessibilityLabel(context, slot, single = true))
            return views
        }

        private fun gridViews(context: Context, appWidgetId: Int, slots: List<BotWidgetSlot>): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.hermex_bot_widget_grid)
            views.setViewVisibility(R.id.bot_widget_row_1, if (slots.size > 4) View.VISIBLE else View.GONE)
            for (index in GridCells.indices) {
                val shown = index < slots.size
                views.setViewVisibility(GridCells[index], if (shown) View.VISIBLE else View.GONE)
                if (!shown) continue
                val slot = slots[index]
                views.setTextViewText(GridAvatars[index], initial(slot))
                views.setTextViewText(GridTitles[index], title(context, slot, single = false))
                views.setContentDescription(GridCells[index], accessibilityLabel(context, slot, single = false))
                if (slot is BotWidgetSlot.Bot) {
                    views.setOnClickPendingIntent(
                        GridCells[index],
                        launchIntent(context, slot.destination, requestCode = appWidgetId * 10 + index),
                    )
                }
            }
            return views
        }

        private fun launchIntent(context: Context, destination: BotWidgetDestination, requestCode: Int): PendingIntent {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(destination.url()), context, MainActivity::class.java)
            return PendingIntent.getActivity(
                context,
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }

        private fun initial(slot: BotWidgetSlot): String = when (slot) {
            is BotWidgetSlot.Bot -> slot.title.trim().take(1).uppercase()
            else -> ""
        }

        private fun title(context: Context, slot: BotWidgetSlot, single: Boolean): String = when (slot) {
            is BotWidgetSlot.Bot -> slot.title
            BotWidgetSlot.Unavailable -> if (single) context.localizedString("Bot unavailable") else context.localizedString("Unavailable")
            BotWidgetSlot.Empty -> if (single) context.localizedString("Choose a bot") else context.localizedString("Add a bot")
        }

        private fun subtitle(context: Context, slot: BotWidgetSlot): String? = when (slot) {
            is BotWidgetSlot.Bot -> null
            BotWidgetSlot.Unavailable -> context.localizedString("Opens Hermex")
            BotWidgetSlot.Empty -> context.localizedString("Touch and hold to edit")
        }

        private fun accessibilityLabel(context: Context, slot: BotWidgetSlot, single: Boolean): String = when (slot) {
            is BotWidgetSlot.Bot -> context.localizedString("%@, opens chat").replace("%@", slot.title)
            else -> listOfNotNull(title(context, slot, single), subtitle(context, slot)).joinToString(", ")
        }
    }
}
