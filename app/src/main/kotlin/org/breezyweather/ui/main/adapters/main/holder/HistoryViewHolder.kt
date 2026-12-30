/* Rainshine monthly overview card. LGPL-3.0. */
package org.breezyweather.ui.main.adapters.main.holder

import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import breezyweather.domain.location.model.Location
import com.google.android.material.card.MaterialCardView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.breezyweather.R
import org.breezyweather.common.activities.BreezyActivity
import org.breezyweather.common.extensions.getThemeColor
import org.breezyweather.sources.openmeteo.RainshineHistoryRepository
import org.breezyweather.ui.history.ClimateChart
import org.breezyweather.ui.history.ClimateMetric
import org.breezyweather.ui.history.RainshineHistoryActivity
import org.breezyweather.ui.theme.resource.providers.ResourceProvider

class HistoryViewHolder(parent: ViewGroup) : AbstractMainCardViewHolder(
    MaterialCardView(parent.context).apply {
        layoutParams = ViewGroup.MarginLayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        radius = 14f * resources.displayMetrics.density
        strokeWidth = 0
    }
) {
    private val density = itemView.resources.displayMetrics.density
    private fun dp(value: Int) = (density * value).toInt()
    private val content = LinearLayout(itemView.context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(8), dp(16), dp(8))
    }
    private val title = TextView(itemView.context).apply {
        text = "Monthly averages"
        textSize = 16f
        setTextColor(context.getThemeColor(R.attr.colorTitleText))
    }
    private val subtitle = TextView(itemView.context).apply {
        textSize = 12f
        setTextColor(context.getThemeColor(R.attr.colorBodyText))
    }
    private val chartHost = LinearLayout(itemView.context).apply { orientation = LinearLayout.VERTICAL }
    private var loadJob: Job? = null
    private var boundKey: String? = null
    private var owner: BreezyActivity? = null
    private var observer: DefaultLifecycleObserver? = null
    private var chartLoaded = false
    init {
        (itemView as MaterialCardView).addView(content)
        content.addView(title)
        content.addView(subtitle)
        content.addView(chartHost, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(160)))
    }
    override fun onBindView(activity: BreezyActivity, location: Location, provider: ResourceProvider,
        listAnimationEnabled: Boolean, itemAnimationEnabled: Boolean) {
        super.onBindView(activity, location, provider, listAnimationEnabled, itemAnimationEnabled)
        loadJob?.cancel()
        val point = historyPointKey(location)
        val open = { RainshineHistoryActivity.open(activity, location) }
        itemView.setOnClickListener { open() }
        title.setOnClickListener { open() }
        subtitle.setOnClickListener { open() }
        if (boundKey != point || chartHost.childCount == 0) {
            chartLoaded = false
            chartHost.removeAllViews()
            subtitle.text = "1991–2020 · checking cached averages"
        }
        boundKey = point
        observer?.let { owner?.lifecycle?.removeObserver(it) }
        owner = activity
        observer = object : DefaultLifecycleObserver {
            override fun onResume(owner: LifecycleOwner) {
                if (!chartLoaded && boundKey == point) loadCached(activity, location, point, open)
            }
        }.also { activity.lifecycle.addObserver(it) }
        if (!chartLoaded && loadJob?.isActive != true) loadCached(activity, location, point, open)
    }

    private fun loadCached(activity: BreezyActivity, location: Location, point: String, open: () -> Unit) {
        loadJob?.cancel()
        loadJob = activity.lifecycleScope.launch {
            try {
                val normals = RainshineHistoryRepository.cachedNormals(activity.applicationContext, location)
                if (boundKey != point) return@launch
                if (normals.isNullOrEmpty()) {
                    subtitle.text = "1991–2020 · tap to load climate history"
                    chartHost.removeAllViews()
                    chartHost.addView(TextView(activity).apply {
                        text = "Average daily highs and lows"
                        textSize = 14f
                        gravity = android.view.Gravity.CENTER
                        setTextColor(context.getThemeColor(R.attr.colorBodyText))
                        setOnClickListener { open() }
                    }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                } else {
                    chartLoaded = true
                    subtitle.text = "1991–2020 · average highs and lows"
                    chartHost.removeAllViews()
                    chartHost.addView(ClimateChart(activity, normals, historyToday(location).monthValue, ClimateMetric.TEMPERATURE, open),
                        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                if (boundKey == point) subtitle.text = "Climate averages unavailable · tap to retry"
            }
        }
    }
    override fun onRecycleView() {
        loadJob?.cancel()
        observer?.let { owner?.lifecycle?.removeObserver(it) }
        observer = null
        owner = null
        boundKey = null
        chartLoaded = false
        chartHost.removeAllViews()
        super.onRecycleView()
    }
}
