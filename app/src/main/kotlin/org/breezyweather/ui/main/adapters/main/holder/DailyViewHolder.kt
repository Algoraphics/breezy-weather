/*
 * This file is part of Breezy Weather.
 *
 * Breezy Weather is free software: you can redistribute it and/or modify it
 * under the terms of the GNU Lesser General Public License as published by the
 * Free Software Foundation, version 3 of the License.
 *
 * Breezy Weather is distributed in the hope that it will be useful, but
 * WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY
 * or FITNESS FOR A PARTICULAR PURPOSE. See the GNU Lesser General Public
 * License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with Breezy Weather. If not, see <https://www.gnu.org/licenses/>.
 */

package org.breezyweather.ui.main.adapters.main.holder

import android.annotation.SuppressLint
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.breezyweather.sources.openmeteo.RainshineHistoryRepository
import org.breezyweather.sources.openmeteo.RainshineHistoryRange
import java.util.Date
import androidx.core.content.ContextCompat
import breezyweather.domain.location.model.Location
import org.breezyweather.R
import org.breezyweather.common.activities.BreezyActivity
import org.breezyweather.common.extensions.getThemeColor
import org.breezyweather.domain.settings.SettingsManager
import org.breezyweather.ui.common.widgets.trend.TrendLayoutManager
import org.breezyweather.ui.common.widgets.trend.TrendRecyclerView
import org.breezyweather.ui.common.widgets.trend.item.ForecastOverviewRows
import org.breezyweather.ui.main.adapters.trend.DailyTrendAdapter
import org.breezyweather.ui.theme.ThemeManager
import org.breezyweather.ui.theme.resource.providers.ResourceProvider

class DailyViewHolder(parent: ViewGroup) : AbstractMainCardViewHolder(
    LayoutInflater.from(parent.context).inflate(R.layout.container_main_daily_trend_card, parent, false)
) {
    private val nowButton: View = itemView.findViewById(R.id.daily_block_now)
    private val subtitle: TextView = itemView.findViewById(R.id.daily_block_subtitle)
    private val trendRecyclerView: TrendRecyclerView = itemView.findViewById(R.id.daily_block_trendRecyclerView)

    private var historyJob: Job? = null
    private var historyKey: String? = null
    private var historyRange: RainshineHistoryRange? = null
    private var displayDates: List<Date> = emptyList()

    override fun onRecycleView() {
        historyJob?.cancel()
        historyJob = null
        historyKey = null
        historyRange = null
        displayDates = emptyList()
        mLocation = null
        super.onRecycleView()
    }

    init {
        trendRecyclerView.layoutParams = trendRecyclerView.layoutParams.apply {
            height = ForecastOverviewRows.expandedHeight(itemView.context, R.dimen.daily_trend_item_height)
        }
        trendRecyclerView.setHasFixedSize(true)
        trendRecyclerView.layoutManager = TrendLayoutManager(itemView.context)
        trendRecyclerView.itemAnimator = null
    }

    @SuppressLint("NotifyDataSetChanged")
    override fun onBindView(
        activity: BreezyActivity,
        location: Location,
        provider: ResourceProvider,
        listAnimationEnabled: Boolean,
        itemAnimationEnabled: Boolean,
        selectedTab: String?,
        setSelectedTab: (String?) -> Unit,
    ) {
        val point = historyPointKey(location)
        val samePoint = mLocation?.let(::historyPointKey) == point
        val anchor = if (samePoint) captureForecastTrendAnchor(trendRecyclerView, displayDates) else null
        historyJob?.cancel()
        if (historyKey != point) historyRange = null
        historyKey = point
        super.onBindView(activity, location, provider, listAnimationEnabled, itemAnimationEnabled)
        nowButton.isEnabled = false
        nowButton.setOnClickListener(null)
        val weather = location.weather ?: return
        val today = historyToday(location)
        val summary = weather.current?.dailyForecast.orEmpty()
        subtitle.text = summary
        subtitle.visibility = if (summary.isEmpty()) View.GONE else View.VISIBLE

        fun nowPosition(): Int {
            val today = historyToday(location)
            return displayDates.indexOfFirst { historyDate(location, it) >= today }.coerceAtLeast(0)
        }

        nowButton.setOnClickListener {
            smoothScrollToForecastNow(trendRecyclerView, displayDates, nowPosition())
        }

        fun render(history: RainshineHistoryRange?, previous: ForecastTrendAnchor?) {
            val returningToNow = trendRecyclerView.layoutManager?.isSmoothScrolling == true
            val shown = if (history == null) weather.copy(
                dailyForecast = weather.dailyForecast.filter { historyDate(location, it.date) >= today }
            ) else weather.copy(
                dailyForecast = mergeHistoryDaily(location, history, today.minusDays(14)),
                hourlyForecast = mergeHistoryHours(location, history, nextOnly = false)
            )
            val display = location.copy(weather = shown)
            displayDates = shown.dailyForecast.map { it.date }
            trendRecyclerView.adapter = DailyTrendAdapter(
                activity, trendRecyclerView, combinedOverview = true, dimPast = true
            ).apply {
                bindData(display)
            }
            nowButton.isEnabled = displayDates.isNotEmpty()
            restoreForecastTrendAnchor(trendRecyclerView, previous.takeUnless { returningToNow }, displayDates, nowPosition())
        }
        trendRecyclerView.setLineColor(context.getThemeColor(com.google.android.material.R.attr.colorOutline))
        trendRecyclerView.setTextColor(ContextCompat.getColor(context,
            if (ThemeManager.isLightTheme(context, location)) R.color.colorTextGrey else R.color.colorTextGrey2nd))
        trendRecyclerView.setKeyLineVisibility(SettingsManager.getInstance(context).isTrendHorizontalLinesEnabled)
        render(historyRange, anchor)
        historyJob = activity.lifecycleScope.launch {
            try {
                val range = RainshineHistoryRepository.loadRange(activity.applicationContext, location, today.minusDays(14), today)
                if (historyKey != point) return@launch
                val currentAnchor = captureForecastTrendAnchor(trendRecyclerView, displayDates)
                historyRange = range
                render(range, currentAnchor ?: anchor)
                if (range.hasGaps) {
                    subtitle.text = listOf(summary, "Some past weather unavailable").filter { it.isNotBlank() }.joinToString("\n")
                    subtitle.visibility = View.VISIBLE
                } else {
                    subtitle.text = summary
                    subtitle.visibility = if (summary.isEmpty()) View.GONE else View.VISIBLE
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                if (historyKey == point && historyRange == null) {
                    subtitle.text = listOf(summary, "Past weather unavailable").filter { it.isNotBlank() }.joinToString("\n")
                    subtitle.visibility = View.VISIBLE
                }
            }
        }
    }
}
