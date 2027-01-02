package org.breezyweather.remoteviews.presenters

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Looper
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.RemoteViews
import androidx.annotation.WorkerThread
import androidx.core.graphics.ColorUtils
import breezyweather.domain.location.model.Location
import org.breezyweather.R
import org.breezyweather.background.receiver.widget.CombinedWidgetRefreshReceiver
import org.breezyweather.background.receiver.widget.WidgetTrendCombinedProvider
import org.breezyweather.common.extensions.getFormattedShortDayAndMonth
import org.breezyweather.common.extensions.getFormattedTime
import org.breezyweather.common.extensions.getIsoFormattedDate
import org.breezyweather.common.extensions.getTabletListAdaptiveWidth
import org.breezyweather.common.extensions.is12Hour
import org.breezyweather.common.utils.helpers.AsyncHelper
import org.breezyweather.domain.location.model.getPlace
import org.breezyweather.domain.location.model.isDaylight
import org.breezyweather.remoteviews.Widgets
import org.breezyweather.ui.main.MainActivity
import java.util.Date

object CombinedTrendWidgetIMP : AbstractRemoteViewsPresenter() {

    fun updateWidgetView(context: Context, location: Location?) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            updateOnWorker(context, location)
        } else {
            AsyncHelper.runOnIO { updateOnWorker(context, location) }
        }
    }

    @WorkerThread
    private fun updateOnWorker(context: Context, location: Location?) {
        val manager = AppWidgetManager.getInstance(context)
        val widgetIds = manager.getAppWidgetIds(ComponentName(context, WidgetTrendCombinedProvider::class.java))
        if (widgetIds.isEmpty()) return
        val config = getWidgetConfig(context, context.getString(R.string.sp_widget_combined_trend_setting))
        val width = context.getTabletListAdaptiveWidth(context.resources.displayMetrics.widthPixels)
        val views = getRemoteViews(context, location, width, config.cardStyle, config.cardAlpha)
        for (widgetId in widgetIds) {
            if (location != null) {
                views.setOnClickPendingIntent(R.id.widget_combined_refresh, refreshPendingIntent(context, widgetId, location))
            }
            manager.updateAppWidget(widgetId, views)
        }
    }

    private fun refreshPendingIntent(context: Context, widgetId: Int, location: Location): PendingIntent {
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        if (location.isCurrentPosition) {
            val intent = Intent(context, MainActivity::class.java)
                .setAction(MainActivity.ACTION_REFRESH_CURRENT_LOCATION)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            return PendingIntent.getActivity(context, widgetId, intent, flags)
        }
        val intent = Intent(context, CombinedWidgetRefreshReceiver::class.java)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
            .putExtra(CombinedWidgetRefreshReceiver.EXTRA_LOCATION_ID, location.formattedId)
        return PendingIntent.getBroadcast(context, widgetId, intent, flags)
    }

    @WorkerThread
    fun getRemoteViews(
        context: Context,
        location: Location?,
        width: Int,
        cardStyle: String?,
        cardAlpha: Int,
    ): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_trend_combined_remote)
        if (location == null) return views
        val style = cardStyle?.takeUnless { it == "none" } ?: "auto"
        val color = WidgetColor(context, style, "auto", location.isDaylight)
        views.setViewVisibility(R.id.widget_combined_header, View.VISIBLE)
        views.setTextViewText(R.id.widget_combined_location, location.getPlace(context))
        views.setTextColor(R.id.widget_combined_location, color.textColor)
        location.weather?.base?.refreshTime?.let { updated ->
            val time = updated.getFormattedTime(location, context, context.is12Hour)
            val timestamp = if (updated.getIsoFormattedDate(location) == Date().getIsoFormattedDate(location)) {
                time
            } else {
                "${updated.getFormattedShortDayAndMonth(location, context)} · $time"
            }
            views.setTextViewText(
                R.id.widget_combined_updated,
                context.getString(R.string.rainshine_widget_updated_at, timestamp)
            )
            views.setTextColor(R.id.widget_combined_updated, color.textColor)
            views.setViewVisibility(R.id.widget_combined_updated, View.VISIBLE)
        }
        views.setInt(R.id.widget_combined_refresh_icon, "setColorFilter", color.textColor)
        views.setInt(R.id.widget_combined_spinning_icon, "setColorFilter", color.textColor)
        if (location.weather == null) return views
        val hourly = HourlyTrendWidgetIMP.createForecastRow(context, location, color, width) ?: return views
        val daily = DailyTrendWidgetIMP.createForecastRow(context, location, color, width) ?: return views
        val dividerHeightPx = 2
        val sectionGap = context.resources.getDimensionPixelSize(R.dimen.widget_combined_trend_section_gap)
        val dividerSpacing = (sectionGap - dividerHeightPx).coerceAtLeast(0)
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(daily, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(
                View(context).apply {
                    setBackgroundColor(ColorUtils.setAlphaComponent(color.textColor, 102))
                },
                LinearLayout.LayoutParams(MATCH_PARENT, dividerHeightPx).apply {
                    topMargin = dividerSpacing / 2
                    bottomMargin = dividerSpacing - topMargin
                }
            )
            addView(hourly, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        renderTrendWidget(views, content, width, color, cardAlpha)
        views.setOnClickPendingIntent(
            R.id.widget_remote_drawable,
            getWeatherPendingIntent(context, location, Widgets.TREND_COMBINED_PENDING_INTENT_CODE_WEATHER)
        )
        return views
    }

    fun isInUse(context: Context): Boolean = AppWidgetManager.getInstance(context)
        .getAppWidgetIds(ComponentName(context, WidgetTrendCombinedProvider::class.java))
        ?.isNotEmpty() == true
}
