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

package org.breezyweather.sources.openmeteo.json

import kotlinx.serialization.Serializable
import breezyweather.domain.weather.model.Minutely
import org.breezyweather.unit.precipitation.Precipitation.Companion.millimeters
import java.util.Date

@Serializable
data class OpenMeteoWeatherMinutely(
    val time: LongArray,
    // @SerialName("precipitation_probability") val precipitationProbability: Array<Int?>?,
    val precipitation: Array<Double?>?,
)

/**
 * Open-Meteo timestamps 15-minute precipitation totals at the end of their
 * accumulation interval. The app's Minutely.date is instead the interval start.
 * See https://open-meteo.com/en/docs#15_minutely_parameter_definition.
 */
internal fun OpenMeteoWeatherMinutely.toForecastIntervals(now: Date): List<Minutely> {
    val intervalMillis = 15 * 60_000L
    val index = time.indexOfFirst { seconds ->
        val end = seconds * 1000L
        now.time >= end - intervalMillis && now.time < end
    }
    if (index < 0) return emptyList()
    return (index until minOf(index + 8, time.size)).map { i ->
        Minutely(
            date = Date(time[i] * 1000L - intervalMillis),
            minuteInterval = 15,
            precipitationIntensity = precipitation?.getOrNull(i)
                ?.takeIf { it.isFinite() && it >= 0.0 }
                ?.times(4)?.millimeters
        )
    }
}
