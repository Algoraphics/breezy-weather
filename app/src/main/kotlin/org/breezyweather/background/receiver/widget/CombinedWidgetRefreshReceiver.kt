package org.breezyweather.background.receiver.widget

import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.Log
import android.view.View
import android.widget.RemoteViews
import android.widget.Toast
import breezyweather.data.location.LocationRepository
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
        val locationId = intent.getStringExtra(EXTRA_LOCATION_ID) ?: return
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
                val location = locationRepository.getLocation(locationId, withParameters = false)
                if (location == null) {
                    showMessage(appContext, R.string.weather_message_data_refresh_failed)
                } else if (!WeatherUpdateJob.startNow(appContext, location, confirmEnqueue = true)) {
                    showMessage(appContext, R.string.message_please_wait_refresh)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.e("CombinedWidgetRefresh", "Could not refresh widget $widgetId", error)
                showMessage(appContext, R.string.weather_message_data_refresh_failed)
            } finally {
                animatingWidgets.remove(widgetId)
                pending.finish()
            }
        }
    }

    private suspend fun showMessage(context: Context, message: Int) {
        withContext(Dispatchers.Main) {
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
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
        const val EXTRA_LOCATION_ID = "org.breezyweather.widget.COMBINED_REFRESH_LOCATION_ID"
        private val animatingWidgets = Collections.synchronizedSet(mutableSetOf<Int>())
    }
}
