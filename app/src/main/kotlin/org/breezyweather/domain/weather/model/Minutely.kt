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

package org.breezyweather.domain.weather.model

import android.content.Context
import breezyweather.domain.location.model.Location
import breezyweather.domain.weather.model.Minutely
import breezyweather.domain.weather.model.Precipitation
import org.breezyweather.R
import org.breezyweather.common.extensions.getFormattedTime
import org.breezyweather.common.extensions.is12Hour
import org.breezyweather.unit.precipitation.Precipitation.Companion.millimeters
import java.util.Date

fun Minutely.getLevel(context: Context): String {
    return context.getString(
        if (precipitationIntensity == null) {
            R.string.precipitation_none
        } else {
            with(precipitationIntensity!!) {
                when {
                    this == 0.0.millimeters -> R.string.precipitation_none
                    this in 0.0.millimeters..Precipitation.PRECIPITATION_HOURLY_LIGHT.millimeters -> {
                        R.string.precipitation_intensity_light
                    }
                    this in Precipitation.PRECIPITATION_HOURLY_LIGHT.millimeters
                        .rangeTo(Precipitation.PRECIPITATION_HOURLY_MEDIUM.millimeters) -> {
                        R.string.precipitation_intensity_medium
                    }
                    this >= Precipitation.PRECIPITATION_HOURLY_MEDIUM.millimeters -> {
                        R.string.precipitation_intensity_heavy
                    }
                    else -> R.string.precipitation_none
                }
            }
        }
    )
}

fun List<Minutely>.getContentDescription(context: Context, location: Location): String {
    val contentDescription = StringBuilder()

    var startingIndex: Int? = null
    forEachIndexed { index, minutely ->
        if (minutely.precipitationIntensity != null && minutely.precipitationIntensity!!.inMicrometers > 0) {
            if (startingIndex == null) {
                startingIndex = index
            }
        } else {
            if (startingIndex != null) {
                if (contentDescription.toString().isNotEmpty()) {
                    contentDescription.append(context.getString(org.breezyweather.unit.R.string.locale_separator))
                }

                val slice = subList(startingIndex, index)
                contentDescription.append(
                    context.getString(
                        R.string.precipitation_between_time,
                        slice.first().date.getFormattedTime(location, context, context.is12Hour),
                        slice.last().endingDate.getFormattedTime(location, context, context.is12Hour)
                    )
                )
                contentDescription.append(context.getString(R.string.colon_separator))
                contentDescription.append(slice.maxBy { it.precipitationIntensity!! }.getLevel(context))
                startingIndex = null
            }
        }
    }

    if (startingIndex != null) {
        val slice = subList(startingIndex, size)
        if (contentDescription.toString().isNotEmpty()) {
            contentDescription.append(context.getString(org.breezyweather.unit.R.string.locale_separator))
        }
        contentDescription.append(
            context.getString(
                R.string.precipitation_between_time,
                slice.first().date.getFormattedTime(location, context, context.is12Hour),
                slice.last().endingDate.getFormattedTime(location, context, context.is12Hour)
            )
        )
        contentDescription.append(context.getString(R.string.colon_separator))
        contentDescription.append(slice.maxBy { it.precipitationIntensity!! }.getLevel(context))
    }

    return contentDescription.toString()
}

/** The next observed forecast interval transition, never extrapolated past available data. */
internal data class RainTiming(val starting: Boolean, val time: Date)

internal fun List<Minutely>.nextRainTiming(now: Date): RainTiming? {
    fun Minutely.isWet(): Boolean? {
        val amount = precipitationIntensity?.inMillimeters ?: return null
        if (!amount.isFinite() || amount < 0.0 || minuteInterval <= 0) return null
        // Keep the existing nowcast threshold; do not treat missing samples as dry.
        return dbz?.let { it > 0 }
    }
    val ordered = sortedBy { it.date }
    val index = ordered.indexOfFirst { it.date <= now && now < it.endingDate }
    if (index < 0) return null
    val wetNow = ordered[index].isWet() ?: return null
    var end = ordered[index].endingDate
    for (sample in ordered.drop(index + 1)) {
        if (sample.date != end) return null // No timing estimate across a data gap.
        val wet = sample.isWet() ?: return null
        if (wet != wetNow) return RainTiming(starting = wet, time = sample.date)
        end = sample.endingDate
    }
    return null // The rain never changes within this forecast; don't invent a stop time.
}
