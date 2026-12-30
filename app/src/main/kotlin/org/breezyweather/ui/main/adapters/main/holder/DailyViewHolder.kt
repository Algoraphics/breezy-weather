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
import android.text.SpannableString
import android.text.method.LinkMovementMethod
import android.text.style.URLSpan
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.content.ContextCompat
import breezyweather.domain.location.model.Location
import org.breezyweather.R
import org.breezyweather.common.activities.BreezyActivity
import org.breezyweather.common.extensions.getThemeColor
import org.breezyweather.common.extensions.getFormattedMediumDayAndMonth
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
    private val subtitle: TextView = itemView.findViewById(R.id.daily_block_subtitle)
    private val trendRecyclerView: TrendRecyclerView = itemView.findViewById(R.id.daily_block_trendRecyclerView)

    init {
        trendRecyclerView.layoutParams = trendRecyclerView.layoutParams.apply {
            height = ForecastOverviewRows.expandedHeight(itemView.context, R.dimen.daily_trend_item_height)
        }
        trendRecyclerView.setHasFixedSize(true)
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
        super.onBindView(activity, location, provider, listAnimationEnabled, itemAnimationEnabled)

        val weather = location.weather ?: return

        val summary = weather.current?.dailyForecast.orEmpty()
        val extension = weather.base.forecastExtensionStart
            ?.takeIf { weather.dailyForecast.any { day -> day.date >= it } }
        val credit = extension?.let {
            context.getString(R.string.rainshine_extended_forecast_from, it.getFormattedMediumDayAndMonth(location, context))
        }
        if (summary.isEmpty() && credit == null) {
            subtitle.visibility = View.GONE
            subtitle.movementMethod = null
        } else {
            subtitle.visibility = View.VISIBLE
            val text = listOfNotNull(summary.takeIf { it.isNotEmpty() }, credit).joinToString("\n")
            subtitle.text = if (credit != null) {
                SpannableString(text).apply {
                    setSpan(URLSpan("https://open-meteo.com/en/license"), text.length - credit.length, text.length, 0)
                }
            } else {
                text
            }
            subtitle.movementMethod = if (credit != null) LinkMovementMethod.getInstance() else null
        }

        val trendAdapter = DailyTrendAdapter(activity, trendRecyclerView, combinedOverview = true).apply {
            bindData(location)
        }
        trendRecyclerView.layoutManager = TrendLayoutManager(context)
        trendRecyclerView.setLineColor(
            context.getThemeColor(com.google.android.material.R.attr.colorOutline)
        )
        trendRecyclerView.setTextColor(
            ContextCompat.getColor(
                context,
                if (ThemeManager.isLightTheme(context, location)) {
                    R.color.colorTextGrey
                } else {
                    R.color.colorTextGrey2nd
                }
            )
        )
        trendRecyclerView.adapter = trendAdapter
        trendRecyclerView.setKeyLineVisibility(
            SettingsManager.getInstance(context).isTrendHorizontalLinesEnabled
        )
        weather.todayIndex?.let { todayIndex ->
            trendRecyclerView.scrollToPosition(todayIndex)
        }
    }
}
