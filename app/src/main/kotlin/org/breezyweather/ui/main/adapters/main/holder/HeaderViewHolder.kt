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

import android.animation.Animator
import android.animation.ObjectAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.RelativeLayout
import android.widget.TextView
import androidx.interpolator.view.animation.FastOutSlowInInterpolator
import breezyweather.domain.location.model.Location
import org.breezyweather.BreezyWeather
import org.breezyweather.R
import org.breezyweather.common.extensions.currentLocale
import org.breezyweather.common.extensions.formatMeasure
import org.breezyweather.common.extensions.getFormattedTime
import org.breezyweather.common.extensions.is12Hour
import org.breezyweather.common.options.appearance.CardDisplay
import org.breezyweather.domain.weather.model.nextRainTiming
import org.breezyweather.domain.settings.SettingsManager
import org.breezyweather.ui.common.widgets.NumberAnimTextView
import org.breezyweather.ui.main.widgets.TextRelativeClock
import org.breezyweather.ui.theme.resource.providers.ResourceProvider
import org.breezyweather.unit.formatting.UnitWidth
import org.breezyweather.unit.formatting.format
import java.util.Date
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds

class HeaderViewHolder(parent: ViewGroup) : AbstractMainViewHolder(
    LayoutInflater.from(parent.context).inflate(R.layout.container_main_header, parent, false)
) {
    private val timezoneText: TextView = itemView.findViewById(R.id.container_main_header_timezone)
    private val refreshTimeText: TextRelativeClock = itemView.findViewById(R.id.refreshTimeText)
    private val mTemperatureContainer: RelativeLayout = itemView.findViewById(R.id.container_main_header_temperature)
    private val mTemperature: NumberAnimTextView = itemView.findViewById(R.id.container_main_header_temperature_value)
    private val mTemperatureUnitView: TextView = itemView.findViewById(R.id.container_main_header_temperature_unit)
    private val mWeatherText: TextView = itemView.findViewById(R.id.container_main_header_weather_condition_description)
    private val mRainTiming: TextView = itemView.findViewById(R.id.container_main_header_rain_timing)
    private var timingLocation: Location? = null
    private val refreshRainTiming = Runnable { updateRainTiming() }
    private val mFeelsLike: TextView = itemView.findViewById(R.id.container_main_header_feels_like)
    private var mTemperatureFrom = 0
    private var mTemperatureTo = 0

    init {
        itemView.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) = updateRainTiming()
            override fun onViewDetachedFromWindow(view: View) {
                mRainTiming.removeCallbacks(refreshRainTiming)
            }
        })
    }

    private fun updateRainTiming() {
        mRainTiming.removeCallbacks(refreshRainTiming)
        val location = timingLocation
        val now = Date()
        val timing = location?.weather?.minutelyForecast?.nextRainTiming(now)
        if (location == null || timing == null ||
            CardDisplay.CARD_NOWCAST !in SettingsManager.getInstance(itemView.context).cardDisplayList
        ) {
            mRainTiming.visibility = View.GONE
            return
        }
        val context = itemView.context
        mRainTiming.text = context.getString(
            if (timing.starting) R.string.rainshine_precipitation_starting_at else R.string.rainshine_precipitation_stopping_at,
            timing.time.getFormattedTime(location, context, context.is12Hour)
        )
        mRainTiming.visibility = View.VISIBLE
        if (itemView.isAttachedToWindow) {
            // Don't leave an expired start/stop time on-screen if the forecast stays open.
            mRainTiming.postDelayed(refreshRainTiming, (timing.time.time - now.time).coerceAtLeast(0L) + 50L)
        }
    }

    override fun onRecycleView() {
        mRainTiming.removeCallbacks(refreshRainTiming)
        timingLocation = null
        super.onRecycleView()
    }

    @SuppressLint("SetTextI18n")
    override fun onBindView(
        context: Context,
        location: Location,
        provider: ResourceProvider,
        listAnimationEnabled: Boolean,
        itemAnimationEnabled: Boolean,
    ) {
        super.onBindView(context, location, provider, listAnimationEnabled, itemAnimationEnabled)
        timingLocation = location
        updateRainTiming()

        if (BreezyWeather.instance.debugMode) {
            timezoneText.visibility = View.VISIBLE
            timezoneText.text = arrayOf(location.countryCode, location.timeZone.id).joinToString(
                context.getString(R.string.dot_separator)
            )
        }

        location.weather?.base?.refreshTime?.let {
            refreshTimeText.visibility = View.VISIBLE
            refreshTimeText.setDate(it)
        } ?: run {
            refreshTimeText.visibility = View.GONE
        }

        val temperatureUnit = SettingsManager.getInstance(context).getTemperatureUnit(context)
        location.weather?.current?.let { current ->
            if (!current.weatherText.isNullOrEmpty()) {
                mWeatherText.visibility = View.VISIBLE
                mWeatherText.text = current.weatherText
            } else {
                mWeatherText.visibility = View.GONE
            }
            current.temperature?.temperature?.let {
                mTemperatureContainer.visibility = View.VISIBLE
                mTemperatureContainer.contentDescription = it.formatMeasure(
                    context,
                    temperatureUnit,
                    unitWidth = UnitWidth.LONG
                )
                mTemperatureFrom = mTemperatureTo
                mTemperatureTo = it.toDouble(temperatureUnit).roundToInt()
                mTemperature.isAnimEnabled = itemAnimationEnabled
                mTemperature.duration = (abs(mTemperatureTo - mTemperatureFrom) * 20.0)
                    .coerceAtLeast(1000.0) // at least 1 second
                    .coerceAtMost(2000.0) // no longer than 2 seconds
                    .milliseconds
                mTemperatureUnitView.text = temperatureUnit.getNominativeUnit(context)
            } ?: run {
                mTemperatureContainer.visibility = View.GONE
            }
            current.temperature?.feelsLikeTemperature?.let { feelsLike ->
                mFeelsLike.visibility = View.VISIBLE
                mFeelsLike.text = context.getString(
                    R.string.temperature_feels_like_with_unit,
                    feelsLike.formatMeasure(
                        context,
                        temperatureUnit,
                        valueWidth = UnitWidth.NARROW,
                        unitWidth = UnitWidth.NARROW
                    )
                )
                mFeelsLike.contentDescription = context.getString(R.string.temperature_feels_like) +
                    context.getString(R.string.colon_separator) +
                    feelsLike.formatMeasure(
                        context,
                        temperatureUnit,
                        unitWidth = UnitWidth.LONG
                    )
            } ?: run {
                mFeelsLike.visibility = View.GONE
            }
        } ?: run {
            mFeelsLike.visibility = View.GONE
        }
    }

    override fun getEnterAnimator(pendingAnimatorList: List<Animator>): Animator {
        val a: Animator = ObjectAnimator.ofFloat(itemView, "alpha", 0f, 1f)
        a.duration = 300
        a.startDelay = 100
        a.interpolator = FastOutSlowInInterpolator()
        return a
    }

    @SuppressLint("DefaultLocale")
    override fun onEnterScreen() {
        super.onEnterScreen()
        mTemperature.setNumberString(
            mTemperatureFrom.format(decimals = 0, locale = context.currentLocale),
            mTemperatureTo.format(decimals = 0, locale = context.currentLocale)
        )
    }
}
