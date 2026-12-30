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
import breezyweather.domain.weather.model.Daily
import breezyweather.domain.weather.model.Hourly
import breezyweather.domain.weather.model.Wind
import org.breezyweather.unit.precipitation.Precipitation.Companion.micrometers
import org.breezyweather.R
import org.breezyweather.common.extensions.capitalize
import org.breezyweather.common.extensions.currentLocale
import org.breezyweather.common.extensions.formatMeasure
import org.breezyweather.common.extensions.getFormattedDate
import org.breezyweather.common.extensions.getLongWeekdayDayMonth
import org.breezyweather.common.extensions.getWeek
import org.breezyweather.unit.temperature.TemperatureUnit
import java.util.Calendar
import java.util.TimeZone
import org.breezyweather.unit.speed.Speed
import org.breezyweather.unit.speed.Speed.Companion.centimetersPerSecond
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.time.Duration.Companion.days

/**
 * Shows one of the following valid label:
 * - Yesterday
 * - Today
 * - Tomorrow
 * - Monday, Tuesday, etc
 * - Monday DD MMMM, Tuesday DD MMMM, etc
 */
fun Daily.getFullLabel(location: Location, context: Context): String {
    val current = Calendar.getInstance(location.timeZone)

    // In more than a week? Show full weekday + day + month
    if ((date.time > current.time.time.plus(6.days.inWholeMilliseconds))) {
        return date.getFormattedDate(getLongWeekdayDayMonth(context), location, context)
            .capitalize(context.currentLocale)
    }

    val thisDay = Calendar.getInstance(location.timeZone)
    thisDay.time = date

    return if (current[Calendar.YEAR] == thisDay[Calendar.YEAR] &&
        current[Calendar.DAY_OF_YEAR] == thisDay[Calendar.DAY_OF_YEAR]
    ) {
        context.getString(R.string.daily_today)
    } else if (
        (
            current[Calendar.YEAR] == thisDay[Calendar.YEAR] &&
                current[Calendar.DAY_OF_YEAR] - 1 == thisDay[Calendar.DAY_OF_YEAR]
            ) ||
        ( // Special new year case
            (current[Calendar.YEAR] - 1 == thisDay[Calendar.YEAR]) &&
                current[Calendar.DAY_OF_YEAR] == 1 &&
                thisDay[Calendar.DAY_OF_YEAR] in 365..366
            )
    ) {
        context.getString(R.string.daily_yesterday)
    } else if (
        (
            current[Calendar.YEAR] == thisDay[Calendar.YEAR] &&
                current[Calendar.DAY_OF_YEAR] + 1 == thisDay[Calendar.DAY_OF_YEAR]
            ) ||
        ( // Special new year case
            (current[Calendar.YEAR] + 1 == thisDay[Calendar.YEAR]) &&
                thisDay[Calendar.DAY_OF_YEAR] == 1 &&
                current[Calendar.DAY_OF_YEAR] in 365..366
            )
    ) {
        context.getString(R.string.daily_tomorrow)
    } else if (date < current.time) { // In the past? Show full date
        date.getFormattedDate(getLongWeekdayDayMonth(context), location, context)
    } else {
        date.getWeek(location, context, full = true)
    }.capitalize(context.currentLocale)
}

fun Daily.getWeek(location: Location, context: Context?, full: Boolean = false): String {
    return date.getWeek(location, context, full)
}

fun Daily.isToday(location: Location): Boolean {
    val current = Calendar.getInstance(location.timeZone)
    val thisDay = Calendar.getInstance(location.timeZone)
    thisDay.time = date
    return current[Calendar.YEAR] == thisDay[Calendar.YEAR] &&
        current[Calendar.DAY_OF_YEAR] == thisDay[Calendar.DAY_OF_YEAR]
}

fun Daily.getTrendTemperature(context: Context, temperatureUnit: TemperatureUnit): String? {
    if (day?.temperature?.temperature == null || night?.temperature?.temperature == null) {
        return null
    }
    return day!!.temperature!!.temperature!!.formatMeasure(
        context,
        temperatureUnit,
        valueWidth = org.breezyweather.unit.formatting.UnitWidth.NARROW,
        unitWidth = org.breezyweather.unit.formatting.UnitWidth.NARROW
    ) +
        "/" +
        night!!.temperature!!.temperature!!.formatMeasure(
            context,
            temperatureUnit,
            valueWidth = org.breezyweather.unit.formatting.UnitWidth.NARROW,
            unitWidth = org.breezyweather.unit.formatting.UnitWidth.NARROW
        )
}

fun Daily.getTrendFeelsLikeTemperature(context: Context, temperatureUnit: TemperatureUnit): String? {
    if (day?.temperature?.feelsLikeTemperature == null || night?.temperature?.feelsLikeTemperature == null) {
        return null
    }
    return day!!.temperature!!.feelsLikeTemperature!!.formatMeasure(
        context,
        temperatureUnit,
        valueWidth = org.breezyweather.unit.formatting.UnitWidth.NARROW,
        unitWidth = org.breezyweather.unit.formatting.UnitWidth.NARROW
    ) +
        "/" +
        night!!.temperature!!.feelsLikeTemperature!!.formatMeasure(
            context,
            temperatureUnit,
            valueWidth = org.breezyweather.unit.formatting.UnitWidth.NARROW,
            unitWidth = org.breezyweather.unit.formatting.UnitWidth.NARROW
        )
}

/** Sum the two reported forecast periods; absence is not equivalent to zero. */
val Daily.fullDayPrecipitation: org.breezyweather.unit.precipitation.Precipitation?
    get() {
        val amounts = listOfNotNull(day?.precipitation?.total, night?.precipitation?.total)
        return if (amounts.isEmpty()) null else amounts.sumOf { it.value }.micrometers
    }

val Daily.hasCompletePrecipitation: Boolean
    get() = day?.precipitation?.total != null && night?.precipitation?.total != null

/** Highest reported sustained wind and gust across day and night. Direction is from peak sustained wind. */
val Daily.fullDayWind: Wind?
    get() {
        val winds = listOfNotNull(day?.wind, night?.wind)
        val peak = winds.filter { it.speed != null }.maxByOrNull { it.speed!!.value }
        val gust = winds.mapNotNull { it.gusts }.maxOrNull()
        return if (peak == null && gust == null) null else Wind(
            degree = peak?.degree,
            speed = peak?.speed,
            gusts = gust
        )
    }

/** Average the available hourly sustained wind samples on the destination's local date. */
data class DailyWindAverage(val wind: Wind, val samples: Int, val expectedHours: Int) {
    val isPartial: Boolean get() = samples < expectedHours
}

fun Daily.averageWind(hourly: List<Hourly>, timeZone: TimeZone): DailyWindAverage? {
    val nextDay = Calendar.getInstance(timeZone).apply {
        time = date
        add(Calendar.DAY_OF_YEAR, 1)
    }.timeInMillis
    val winds = hourly.asSequence()
        .filter { it.date.time >= date.time && it.date.time < nextDay }
        .distinctBy { it.date.time }
        .mapNotNull { it.wind?.takeIf { wind -> wind.speed != null } }
        .toList()
    if (winds.isEmpty()) return null
    val speed = winds.map { it.speed!!.value }.average().centimetersPerSecond
    val withDirection = winds.filter { it.degree != null && it.degree!! in 0.0..360.0 && it.speed!!.value > 0 }
    val direction = if (withDirection.isEmpty()) null else {
        val x = withDirection.sumOf { it.speed!!.value.toDouble() * sin(it.degree!! * Math.PI / 180.0) }
        val y = withDirection.sumOf { it.speed!!.value.toDouble() * cos(it.degree!! * Math.PI / 180.0) }
        val weight = withDirection.sumOf { it.speed!!.value.toDouble() }
        if (hypot(x, y) < weight * 0.05) -1.0 else (atan2(x, y) * 180.0 / Math.PI + 360.0) % 360.0
    }
    val expectedHours = ((nextDay - date.time) / 3_600_000L).toInt().coerceAtLeast(1)
    return DailyWindAverage(Wind(degree = direction, speed = speed), winds.size, expectedHours)
}

/** Largest reported gust on the local date, from daily periods or available hours. */
fun Daily.peakReportedGust(hourly: List<Hourly>, timeZone: TimeZone): Speed? {
    val nextDay = Calendar.getInstance(timeZone).apply {
        time = date
        add(Calendar.DAY_OF_YEAR, 1)
    }.timeInMillis
    val hourlyPeak = hourly.asSequence()
        .filter { it.date.time >= date.time && it.date.time < nextDay }
        .mapNotNull { it.wind?.gusts }
        .maxOrNull()
    return listOfNotNull(fullDayWind?.gusts, hourlyPeak).maxOrNull()
}
