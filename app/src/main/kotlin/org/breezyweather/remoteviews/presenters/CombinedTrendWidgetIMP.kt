package org.breezyweather.remoteviews.presenters

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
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
import org.breezyweather.background.receiver.widget.WidgetTrendCombinedProvider
import org.breezyweather.common.extensions.getTabletListAdaptiveWidth
import org.breezyweather.common.utils.helpers.AsyncHelper
import org.breezyweather.domain.location.model.isDaylight
import org.breezyweather.remoteviews.Widgets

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
        val config = getWidgetConfig(context, context.getString(R.string.sp_widget_combined_trend_setting))
        val width = context.getTabletListAdaptiveWidth(context.resources.displayMetrics.widthPixels)
        AppWidgetManager.getInstance(context).updateAppWidget(
            ComponentName(context, WidgetTrendCombinedProvider::class.java),
            getRemoteViews(context, location, width, config.cardStyle, config.cardAlpha)
        )
    }

    @WorkerThread
    fun getRemoteViews(
        context: Context,
        location: Location?,
        width: Int,
        cardStyle: String?,
        cardAlpha: Int,
    ): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_remote)
        if (location?.weather == null) return views
        val style = cardStyle?.takeUnless { it == "none" } ?: "auto"
        val color = WidgetColor(context, style, "auto", location.isDaylight)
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
