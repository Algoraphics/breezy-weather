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

package org.breezyweather.ui.main.adapters.trend.hourly

import android.content.Context
import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.annotation.Size
import androidx.appcompat.content.res.AppCompatResources
import breezyweather.domain.location.model.Location
import breezyweather.domain.weather.model.Hourly
import org.breezyweather.R
import org.breezyweather.common.activities.BreezyActivity
import org.breezyweather.common.extensions.formatMeasure
import org.breezyweather.common.extensions.formatPercent
import org.breezyweather.common.extensions.formatValue
import org.breezyweather.common.extensions.getCalendarMonth
import org.breezyweather.common.extensions.getThemeColor
import org.breezyweather.common.options.appearance.DetailScreen
import org.breezyweather.domain.weather.model.drawableArrow
import org.breezyweather.domain.weather.model.getColor
import org.breezyweather.domain.weather.model.getGustsColor
import org.breezyweather.ui.common.widgets.trend.TrendRecyclerView
import org.breezyweather.ui.common.widgets.trend.chart.PolylineAndHistogramView
import org.breezyweather.ui.common.widgets.trend.item.HourlyRainBars
import org.breezyweather.ui.common.widgets.trend.item.HourlyRainForecast
import org.breezyweather.ui.main.adapters.trend.forecastTemperatureGrid
import org.breezyweather.ui.theme.ThemeManager
import org.breezyweather.ui.theme.resource.ResourceHelper
import org.breezyweather.ui.theme.resource.providers.ResourceProvider
import org.breezyweather.ui.theme.weatherView.WeatherViewController
import org.breezyweather.unit.formatting.UnitWidth
import org.breezyweather.unit.precipitation.Precipitation.Companion.millimeters
import org.breezyweather.unit.temperature.TemperatureUnit
import java.util.Date
import kotlin.math.max

/**
 * Hourly temperature adapter.
 */
class HourlyTemperatureAdapter(
    activity: BreezyActivity,
    location: Location,
    provider: ResourceProvider,
    private val temperatureUnit: TemperatureUnit,
    private val showPrecipitationProbability: Boolean = true,
    private val combinedOverview: Boolean = false,
    private val overviewHours: List<Hourly>? = null,
) : AbsHourlyTrendAdapter(activity, location) {
    private val mResourceProvider: ResourceProvider = provider
    private val hours = overviewHours ?: location.weather!!.nextHourlyForecast
    private val rainForecast = if (combinedOverview) {
        HourlyRainForecast(hours, location.weather?.minutelyForecast.orEmpty())
    } else {
        null
    }
    private val mTemperatures: Array<Float?>
    private var mHighestTemperature: Float? = null
    private var mLowestTemperature: Float? = null

    inner class ViewHolder(itemView: View) : AbsHourlyTrendAdapter.ViewHolder(itemView) {
        private val mPolylineAndHistogramView = PolylineAndHistogramView(
            itemView.context,
            hasTopPolylineLabel = combinedOverview,
            tightOverviewSpacing = combinedOverview
        )

        init {
            hourlyItem.chartItemView = mPolylineAndHistogramView
        }

        fun onBindView(activity: BreezyActivity, location: Location, position: Int) {
            val talkBackBuilder = StringBuilder(activity.getString(R.string.tag_temperature))
            val hourly = hours[position]
            val historical = combinedOverview && hourly.date.time < System.currentTimeMillis() - 3600000L
            super.onBindView(activity, location, talkBackBuilder, position, hourly, position == 0)
            if (combinedOverview) {
                hourlyItem.setTextColor(
                    activity.getThemeColor(if (historical) R.attr.colorBodyText else R.attr.colorTitleText)
                )
            }
            hourly.temperature?.temperature?.let {
                talkBackBuilder.append(activity.getString(org.breezyweather.unit.R.string.locale_separator))
                    .append(it.formatMeasure(activity, temperatureUnit, unitWidth = UnitWidth.LONG))
            }
            if (!hourly.weatherText.isNullOrEmpty()) {
                talkBackBuilder.append(activity.getString(org.breezyweather.unit.R.string.locale_separator))
                    .append(hourly.weatherText)
            }
            hourlyItem.setIconDrawable(
                hourly.weatherCode?.let {
                    ResourceHelper.getWeatherIcon(mResourceProvider, it, hourly.isDaylight)
                },
                missingIconVisibility = View.INVISIBLE
            )
            val p = hourly.precipitationProbability?.total
            if (!combinedOverview && showPrecipitationProbability && p != null) {
                talkBackBuilder.append(activity.getString(org.breezyweather.unit.R.string.locale_separator))
                    .append(activity.getString(R.string.precipitation_probability))
                    .append(activity.getString(R.string.colon_separator))
                    .append(p.formatPercent(activity, UnitWidth.NARROW))
            }
            mPolylineAndHistogramView.setData(
                buildTemperatureArrayForItem(mTemperatures, position),
                null,
                hourly.temperature?.temperature?.formatMeasure(
                    activity,
                    temperatureUnit,
                    valueWidth = UnitWidth.NARROW,
                    unitWidth = UnitWidth.NARROW
                ),
                null,
                mHighestTemperature,
                mLowestTemperature,
                p?.takeIf { it.value > 0 && showPrecipitationProbability && !combinedOverview }?.inPercent?.toFloat(),
                p?.takeIf { it.value > 0 && showPrecipitationProbability && !combinedOverview }?.formatPercent(activity, UnitWidth.NARROW),
                100f,
                0f
            )
            val themeColors = ThemeManager
                .getInstance(itemView.context)
                .weatherThemeDelegate
                .getThemeColors(
                    itemView.context,
                    WeatherViewController.getWeatherKind(location),
                    WeatherViewController.isDaylight(location)
                )
            val lightTheme = ThemeManager.isLightTheme(itemView.context, location)
            mPolylineAndHistogramView.setLineColors(
                themeColors[if (lightTheme) 1 else 2],
                themeColors[2],
                activity.getThemeColor(com.google.android.material.R.attr.colorOutline)
            )
            mPolylineAndHistogramView.setShadowColors(
                themeColors[if (lightTheme) 1 else 2],
                themeColors[2],
                lightTheme
            )
            mPolylineAndHistogramView.setTextColors(
                activity.getThemeColor(R.attr.colorTitleText),
                activity.getThemeColor(R.attr.colorBodyText),
                activity.getThemeColor(R.attr.colorPrecipitationProbability)
            )
            mPolylineAndHistogramView.setHistogramAlpha(if (lightTheme) 0.2f else 0.5f)
            if (combinedOverview) {
                val bars = rainForecast?.get(position) ?: HourlyRainBars.Missing
                val amount = bars.amount?.millimeters?.formatMeasure(
                    activity, valueWidth = UnitWidth.NARROW, unitWidth = UnitWidth.LONG
                ) ?: "—"
                val speed = hourly.wind?.speed?.formatMeasure(
                    activity, valueWidth = UnitWidth.NARROW, unitWidth = UnitWidth.NARROW
                ) ?: "—"
                val arrow = hourly.wind?.drawableArrow?.let {
                    AppCompatResources.getDrawable(activity, it)?.mutate()?.apply {
                        setTint(hourly.wind?.takeIf { it.speed != null }?.getColor(activity)
                            ?: activity.getThemeColor(R.attr.colorTitleText))
                    }
                }
                val wind = hourly.wind
                val sustained = wind?.speed
                val gust = wind?.gusts?.takeIf { sustained != null && it > sustained }
                hourlyItem.setHourlyRain(
                    bars, speed, arrow, gust?.formatValue(activity), wind?.getGustsColor(activity) ?: Color.TRANSPARENT
                )
                if (historical) talkBackBuilder.append(". ").append(activity.getString(R.string.rainshine_past))
                talkBackBuilder.append(". Precipitation: $amount. Wind: $speed.")
                gust?.let { talkBackBuilder.append(" Gust: ${it.formatMeasure(activity, unitWidth = UnitWidth.LONG)}.") }
                hourlyItem.contentDescription = talkBackBuilder.toString()
                hourlyItem.setOnClickListener(null)
                hourlyItem.isClickable = false
            } else {
                hourlyItem.contentDescription = talkBackBuilder.toString()
                hourlyItem.setOnClickListener {
                    onItemClicked(activity, location, bindingAdapterPosition, DetailScreen.TAG_CONDITIONS)
                }
            }
        }

        @Size(3)
        private fun buildTemperatureArrayForItem(temps: Array<Float?>, adapterPosition: Int): Array<Float?> {
            val a = arrayOfNulls<Float>(3)
            a[1] = temps[2 * adapterPosition]
            if (2 * adapterPosition - 1 < 0) {
                a[0] = null
            } else {
                a[0] = temps[2 * adapterPosition - 1]
            }
            if (2 * adapterPosition + 1 >= temps.size) {
                a[2] = null
            } else {
                a[2] = temps[2 * adapterPosition + 1]
            }
            return a
        }
    }

    init {
        val weather = location.weather!!
        mTemperatures = arrayOfNulls(max(0, hours.size * 2 - 1))
        run {
            var i = 0
            while (i < mTemperatures.size) {
                mTemperatures[i] =
                    hours.getOrNull(i / 2)?.temperature?.temperature?.value?.toFloat()
                i += 2
            }
        }
        run {
            var i = 1
            while (i < mTemperatures.size) {
                if (mTemperatures[i - 1] != null && mTemperatures[i + 1] != null) {
                    mTemperatures[i] = (mTemperatures[i - 1]!! + mTemperatures[i + 1]!!) * 0.5f
                } else {
                    mTemperatures[i] = null
                }
                i += 2
            }
        }
        if (!combinedOverview) {
            weather.normals.getOrElse(Date().getCalendarMonth(location)) { null }?.let { normals ->
                mHighestTemperature = normals.daytimeTemperature?.value?.toFloat()
                mLowestTemperature = normals.nighttimeTemperature?.value?.toFloat()
            }
        }
        hours
            .forEach { hourly ->
                hourly.temperature?.temperature?.value?.let {
                    if (mHighestTemperature == null || it > mHighestTemperature!!) {
                        mHighestTemperature = it.toFloat()
                    }
                    if (mLowestTemperature == null || it < mLowestTemperature!!) {
                        mLowestTemperature = it.toFloat()
                    }
                }
            }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_trend_hourly, parent, false)
        if (combinedOverview) {
            view.layoutParams.height = ViewGroup.LayoutParams.MATCH_PARENT
        }
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: AbsHourlyTrendAdapter.ViewHolder, position: Int) {
        (holder as ViewHolder).onBindView(activity, location, position)
    }

    override fun getItemCount() = hours.size

    // FIXME
    override fun isValid(location: Location) = true

    override fun getDisplayName(context: Context) = context.getString(R.string.tag_temperature)

    override fun bindBackgroundForHost(host: TrendRecyclerView) {
        if (combinedOverview) {
            val highest = mHighestTemperature
            val lowest = mLowestTemperature
            val grid = forecastTemperatureGrid(lowest, highest, temperatureUnit).map {
                TrendRecyclerView.KeyLine(it, null, null, TrendRecyclerView.KeyLine.ContentPosition.ABOVE_LINE, gridOnly = true)
            }
            host.setData(grid, highest ?: 0f, lowest ?: 0f)
            return
        }
        val normals = location.weather?.normals?.getOrElse(Date().getCalendarMonth(location)) { null }
        if (normals?.daytimeTemperature == null || normals.nighttimeTemperature == null) {
            host.setData(null, 0f, 0f)
        } else {
            val keyLineList = mutableListOf<TrendRecyclerView.KeyLine>()
            keyLineList.add(
                TrendRecyclerView.KeyLine(
                    normals.daytimeTemperature!!.value.toFloat(),
                    normals.daytimeTemperature!!.formatMeasure(
                        activity,
                        temperatureUnit,
                        valueWidth = UnitWidth.NARROW,
                        unitWidth = UnitWidth.NARROW
                    ),
                    activity.getString(R.string.temperature_normal_short),
                    TrendRecyclerView.KeyLine.ContentPosition.ABOVE_LINE
                )
            )
            keyLineList.add(
                TrendRecyclerView.KeyLine(
                    normals.nighttimeTemperature!!.value.toFloat(),
                    normals.nighttimeTemperature!!.formatMeasure(
                        activity,
                        temperatureUnit,
                        valueWidth = UnitWidth.NARROW,
                        unitWidth = UnitWidth.NARROW
                    ),
                    activity.getString(R.string.temperature_normal_short),
                    TrendRecyclerView.KeyLine.ContentPosition.BELOW_LINE
                )
            )
            host.setData(keyLineList, mHighestTemperature!!, mLowestTemperature!!)
        }
    }
}
