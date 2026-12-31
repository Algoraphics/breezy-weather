package org.breezyweather.background.receiver.widget

import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.Log
import android.view.View
import android.widget.RemoteViews
import breezyweather.data.location.LocationRepository
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.breezyweather.R
import org.breezyweather.background.weather.WeatherUpdateJob
import java.util.Collections
import javax.inject.Inject

@AndroidEntryPoint
class CombinedWidgetRefreshReceiver : BroadcastReceiver() {

    @Inject
    lateinit var locationRepository: LocationRepository

    override fun onReceive(context: Context, intent: Intent) {
        val widgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        val manager = AppWidgetManager.getInstance(context)
        val provider = ComponentName(context, WidgetTrendCombinedProvider::class.java)
        if (manager.getAppWidgetInfo(widgetId)?.provider != provider || !animatingWidgets.add(widgetId)) return

        val appContext = context.applicationContext
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                manager.partiallyUpdateAppWidget(widgetId, refreshIcon(appContext, spinning = true))
                delay(appContext.resources.getInteger(android.R.integer.config_mediumAnimTime) + 120L)
                manager.partiallyUpdateAppWidget(widgetId, refreshIcon(appContext, spinning = false))
                locationRepository.getFirstLocation(withParameters = false)?.let { location ->
                    WeatherUpdateJob.startNow(appContext, location)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.e("CombinedWidgetRefresh", "Could not refresh widget $widgetId", error)
            } finally {
                animatingWidgets.remove(widgetId)
                pending.finish()
            }
        }
    }

    private fun refreshIcon(context: Context, spinning: Boolean): RemoteViews =
        RemoteViews(context.packageName, R.layout.widget_trend_combined_remote).apply {
            setViewVisibility(R.id.widget_combined_refresh_icon, if (spinning) View.GONE else View.VISIBLE)
            setViewVisibility(R.id.widget_combined_refresh_spin, if (spinning) View.VISIBLE else View.GONE)
            // Selecting the child starts the flipper's one-shot entrance animation.
            if (spinning) setDisplayedChild(R.id.widget_combined_refresh_spin, 0)
        }

    companion object {
        private val animatingWidgets = Collections.synchronizedSet(mutableSetOf<Int>())
    }
}
