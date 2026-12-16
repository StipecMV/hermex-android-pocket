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
import com.uzairansar.hermex.providerlimits.ProviderLimitTint
import com.uzairansar.hermex.providerlimits.providerLimitPercentLeftText
import com.uzairansar.hermex.providerlimits.providerLimitTint
import com.uzairansar.hermex.ui.localization.localizedString
import java.time.Instant
import kotlin.math.roundToInt

/**
 * The provider limits widget (#1409/#433): iOS `ProviderLimitsWidget` on Android. It draws the
 * snapshot the app last published (`ProviderLimitsSnapshot`), the tightest window on a small
 * widget and up to two providers side by side on a wider one. Nothing here reads the network or
 * the Keystore: opening Usage is the only refresh.
 *
 * RemoteViews rather than Glance, following `deviations.md` row 17 / decisions.md F8, and the
 * same size mapping as the Bot widget (#405). Each window shows its percentage while it is still
 * valid (an hour after its measurement or its reset, whichever is earlier); once expired, it
 * asks to open Hermex instead.
 */
class ProviderLimitsWidgetProvider : AppWidgetProvider() {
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

    companion object {
        private val COL_IDS = intArrayOf(
            R.id.provider_limits_medium_col_0,
            R.id.provider_limits_medium_col_1,
        )
        private val TITLE_IDS = intArrayOf(
            R.id.provider_limits_medium_title_0,
            R.id.provider_limits_medium_title_1,
        )
        private val STALE_IDS = intArrayOf(
            R.id.provider_limits_medium_stale_0,
            R.id.provider_limits_medium_stale_1,
        )
        private val ROW_CONTAINER_IDS = intArrayOf(
            R.id.provider_limits_medium_0_1_row,
            R.id.provider_limits_medium_0_2_row,
            R.id.provider_limits_medium_1_1_row,
            R.id.provider_limits_medium_1_2_row,
        )
        private val ROW_LABEL_IDS = intArrayOf(
            R.id.provider_limits_medium_0_1_label,
            R.id.provider_limits_medium_0_2_label,
            R.id.provider_limits_medium_1_1_label,
            R.id.provider_limits_medium_1_2_label,
        )
        private val ROW_PERCENT_IDS = intArrayOf(
            R.id.provider_limits_medium_0_1_percent,
            R.id.provider_limits_medium_0_2_percent,
            R.id.provider_limits_medium_1_1_percent,
            R.id.provider_limits_medium_1_2_percent,
        )
        private val ROW_FOOTNOTE_IDS = intArrayOf(
            R.id.provider_limits_medium_0_1_footnote,
            R.id.provider_limits_medium_0_2_footnote,
            R.id.provider_limits_medium_1_1_footnote,
            R.id.provider_limits_medium_1_2_footnote,
        )
        private val ROW_NORMAL_BAR_IDS = intArrayOf(
            R.id.provider_limits_medium_0_1_bar_normal,
            R.id.provider_limits_medium_0_2_bar_normal,
            R.id.provider_limits_medium_1_1_bar_normal,
            R.id.provider_limits_medium_1_2_bar_normal,
        )
        private val ROW_WARNING_BAR_IDS = intArrayOf(
            R.id.provider_limits_medium_0_1_bar_warning,
            R.id.provider_limits_medium_0_2_bar_warning,
            R.id.provider_limits_medium_1_1_bar_warning,
            R.id.provider_limits_medium_1_2_bar_warning,
        )
        private val ROW_CRITICAL_BAR_IDS = intArrayOf(
            R.id.provider_limits_medium_0_1_bar_critical,
            R.id.provider_limits_medium_0_2_bar_critical,
            R.id.provider_limits_medium_1_1_bar_critical,
            R.id.provider_limits_medium_1_2_bar_critical,
        )

        private const val NORMAL_COLOR = 0xFF0A84FF.toInt()
        private const val WARNING_COLOR = 0xFFFF9500.toInt()
        private const val CRITICAL_COLOR = 0xFFFF3B30.toInt()
        private const val PRIMARY_TEXT = 0xFFF8FBF8.toInt()

        /** Rebuilds every placed Limits widget after a snapshot write. */
        fun requestUpdate(context: Context) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            val ids = manager.getAppWidgetIds(ComponentName(context, ProviderLimitsWidgetProvider::class.java))
            if (ids.isEmpty()) return
            val refresh = Intent(context, ProviderLimitsWidgetProvider::class.java).apply {
                action = AppWidgetManager.ACTION_APPWIDGET_UPDATE
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)
            }
            context.sendBroadcast(refresh)
        }

        fun update(context: Context, manager: AppWidgetManager, appWidgetId: Int) {
            val options = manager.getAppWidgetOptions(appWidgetId)
            val size = ProviderLimitsWidgetLayout.size(
                widthDp = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH),
                heightDp = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT),
            )
            val snapshot = ProviderLimitsSnapshotFile(context.filesDir).read()
            val views = when (size) {
                ProviderLimitsWidgetSize.Medium -> mediumViews(context, appWidgetId, snapshot)
                ProviderLimitsWidgetSize.Small -> smallViews(context, appWidgetId, snapshot)
            }
            manager.updateAppWidget(appWidgetId, views)
        }

        private fun smallViews(
            context: Context,
            appWidgetId: Int,
            snapshot: ProviderLimitsSnapshot?,
        ): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.hermex_provider_limits_widget_small)
            val now = Instant.now()
            val translate: (String) -> String = { key -> context.localizedString(key) }
            val reading = snapshot?.takeIf { it.providers.isNotEmpty() }?.tightestReading(now)
            if (snapshot == null || reading == null) {
                views.setViewVisibility(R.id.provider_limits_small_content, View.GONE)
                views.setViewVisibility(R.id.provider_limits_small_empty, View.VISIBLE)
                snapshot?.let { setTap(context, views, R.id.provider_limits_small_root, it, appWidgetId) }
                return views
            }

            views.setViewVisibility(R.id.provider_limits_small_content, View.VISIBLE)
            views.setViewVisibility(R.id.provider_limits_small_empty, View.GONE)
            val provider = reading.provider
            views.setTextViewText(R.id.provider_limits_small_title, provider.title)
            views.setTextViewText(R.id.provider_limits_small_window, reading.window.label)
            views.setViewVisibility(R.id.provider_limits_small_stale, if (provider.isStale) View.VISIBLE else View.GONE)

            val percent = reading.percent
            if (percent != null) {
                views.setTextViewText(
                    R.id.provider_limits_small_percent,
                    providerLimitPercentLeftText(percent, translate),
                )
                views.setTextColor(R.id.provider_limits_small_percent, tintColor(providerLimitTint(percent)))
                views.setViewVisibility(R.id.provider_limits_small_bar, View.VISIBLE)
                applyTierBar(
                    views,
                    normalId = R.id.provider_limits_small_bar_normal,
                    warningId = R.id.provider_limits_small_bar_warning,
                    criticalId = R.id.provider_limits_small_bar_critical,
                    percent = percent,
                )
            } else {
                views.setTextViewText(R.id.provider_limits_small_percent, translate("Open Hermex to refresh"))
                views.setTextColor(R.id.provider_limits_small_percent, PRIMARY_TEXT)
                views.setViewVisibility(R.id.provider_limits_small_bar, View.GONE)
            }

            val footnote = providerLimitWidgetFootnote(reading, now, translate = translate)
            views.setViewVisibility(
                R.id.provider_limits_small_footnote,
                if (footnote == null) View.GONE else View.VISIBLE,
            )
            if (footnote != null) views.setTextViewText(R.id.provider_limits_small_footnote, footnote)

            val profile = snapshot.profile.trim()
            views.setViewVisibility(
                R.id.provider_limits_small_profile,
                if (profile.isEmpty()) View.GONE else View.VISIBLE,
            )
            if (profile.isNotEmpty()) views.setTextViewText(R.id.provider_limits_small_profile, profile)

            setTap(context, views, R.id.provider_limits_small_root, snapshot, appWidgetId)
            return views
        }

        private fun mediumViews(
            context: Context,
            appWidgetId: Int,
            snapshot: ProviderLimitsSnapshot?,
        ): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.hermex_provider_limits_widget_medium)
            val now = Instant.now()
            val translate: (String) -> String = { key -> context.localizedString(key) }
            val providers = snapshot?.providers?.take(2).orEmpty()
            if (snapshot == null || providers.isEmpty()) {
                views.setViewVisibility(R.id.provider_limits_medium_content, View.GONE)
                views.setViewVisibility(R.id.provider_limits_medium_empty, View.VISIBLE)
                snapshot?.let { setTap(context, views, R.id.provider_limits_medium_root, it, appWidgetId) }
                return views
            }

            views.setViewVisibility(R.id.provider_limits_medium_content, View.VISIBLE)
            views.setViewVisibility(R.id.provider_limits_medium_empty, View.GONE)

            val profile = snapshot.profile.trim()
            views.setViewVisibility(
                R.id.provider_limits_medium_profile,
                if (profile.isEmpty()) View.GONE else View.VISIBLE,
            )
            if (profile.isNotEmpty()) views.setTextViewText(R.id.provider_limits_medium_profile, profile)

            val updated = providerLimitWidgetUpdatedHeader(providers, now, translate = translate)
            views.setViewVisibility(
                R.id.provider_limits_medium_updated,
                if (updated == null) View.GONE else View.VISIBLE,
            )
            if (updated != null) views.setTextViewText(R.id.provider_limits_medium_updated, updated)

            for (index in 0..1) {
                val provider = providers.getOrNull(index)
                if (provider == null) {
                    views.setViewVisibility(COL_IDS[index], View.GONE)
                    continue
                }
                views.setViewVisibility(COL_IDS[index], View.VISIBLE)
                views.setTextViewText(TITLE_IDS[index], provider.title)
                views.setViewVisibility(STALE_IDS[index], if (provider.isStale) View.VISIBLE else View.GONE)

                for (row in 0..1) {
                    val slot = index * 2 + row
                    val window = provider.windows.getOrNull(row)
                    if (window == null) {
                        views.setViewVisibility(ROW_CONTAINER_IDS[slot], View.GONE)
                        continue
                    }
                    views.setViewVisibility(ROW_CONTAINER_IDS[slot], View.VISIBLE)
                    views.setTextViewText(ROW_LABEL_IDS[slot], window.label)
                    val reading = ProviderLimitReading(
                        provider = provider,
                        window = window,
                        percent = provider.remainingPercent(of = window, at = now),
                    )
                    val percent = reading.percent
                    if (percent != null) {
                        views.setTextViewText(
                            ROW_PERCENT_IDS[slot],
                            providerLimitPercentLeftText(percent, translate),
                        )
                        views.setTextColor(ROW_PERCENT_IDS[slot], tintColor(providerLimitTint(percent)))
                        applyTierBar(
                            views,
                            normalId = ROW_NORMAL_BAR_IDS[slot],
                            warningId = ROW_WARNING_BAR_IDS[slot],
                            criticalId = ROW_CRITICAL_BAR_IDS[slot],
                            percent = percent,
                        )
                    } else {
                        views.setTextViewText(ROW_PERCENT_IDS[slot], translate("Open Hermex to refresh"))
                        views.setTextColor(ROW_PERCENT_IDS[slot], PRIMARY_TEXT)
                        setAllBarsGone(
                            views,
                            ROW_NORMAL_BAR_IDS[slot],
                            ROW_WARNING_BAR_IDS[slot],
                            ROW_CRITICAL_BAR_IDS[slot],
                        )
                    }
                    val footnote = providerLimitWidgetFootnote(reading, now, translate = translate)
                    views.setViewVisibility(
                        ROW_FOOTNOTE_IDS[slot],
                        if (footnote == null) View.GONE else View.VISIBLE,
                    )
                    if (footnote != null) views.setTextViewText(ROW_FOOTNOTE_IDS[slot], footnote)
                }
            }

            setTap(context, views, R.id.provider_limits_medium_root, snapshot, appWidgetId)
            return views
        }

        private fun applyTierBar(
            views: RemoteViews,
            normalId: Int,
            warningId: Int,
            criticalId: Int,
            percent: Double,
        ) {
            val tint = providerLimitTint(percent)
            val chosen = when (tint) {
                ProviderLimitTint.Normal -> normalId
                ProviderLimitTint.Warning -> warningId
                ProviderLimitTint.Critical -> criticalId
            }
            views.setViewVisibility(normalId, if (chosen == normalId) View.VISIBLE else View.GONE)
            views.setViewVisibility(warningId, if (chosen == warningId) View.VISIBLE else View.GONE)
            views.setViewVisibility(criticalId, if (chosen == criticalId) View.VISIBLE else View.GONE)
            views.setProgressBar(chosen, 100, clampedPercent(percent).roundToInt(), false)
        }

        private fun setAllBarsGone(views: RemoteViews, normalId: Int, warningId: Int, criticalId: Int) {
            views.setViewVisibility(normalId, View.GONE)
            views.setViewVisibility(warningId, View.GONE)
            views.setViewVisibility(criticalId, View.GONE)
        }

        private fun tintColor(tint: ProviderLimitTint): Int = when (tint) {
            ProviderLimitTint.Normal -> NORMAL_COLOR
            ProviderLimitTint.Warning -> WARNING_COLOR
            ProviderLimitTint.Critical -> CRITICAL_COLOR
        }

        private fun setTap(
            context: Context,
            views: RemoteViews,
            viewId: Int,
            snapshot: ProviderLimitsSnapshot,
            appWidgetId: Int,
        ) {
            val destination = snapshot.destination()
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(destination.url()), context, MainActivity::class.java)
            val pending = PendingIntent.getActivity(
                context,
                appWidgetId * 10,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            views.setOnClickPendingIntent(viewId, pending)
        }
    }
}
