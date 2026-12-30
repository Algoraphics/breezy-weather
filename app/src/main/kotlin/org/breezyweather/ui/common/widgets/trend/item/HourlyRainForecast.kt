package org.breezyweather.ui.common.widgets.trend.item

import breezyweather.domain.weather.model.Hourly
import breezyweather.domain.weather.model.Minutely
import breezyweather.domain.weather.model.Precipitation

internal data class HourlyRainBars(val rates: List<Double>, val scale: Double) {
    val amount: Double?
        get() = rates.takeIf { it.isNotEmpty() }?.average()

    companion object {
        val Missing = HourlyRainBars(emptyList(), Precipitation.PRECIPITATION_HOURLY_HEAVY)
    }
}

/** Rates are in mm/h, so hour-wide and quarter-hour bars share the same scale. */
internal class HourlyRainForecast(hours: List<Hourly>, nowcast: List<Minutely>) {
    private val intervals = nowcast.filter {
        it.minuteInterval in 1..15 && it.precipitationIntensity?.inMillimeters?.isValidRate() == true
    }.sortedBy { it.date }

    private val rates = hours.map { hour ->
        val hourlyRate = hour.precipitation?.total?.inMillimeters?.takeIf { it.isValidRate() }
        val quarters = (0 until 4).map { quarter ->
            quarterRate(hour.date.time + quarter * QUARTER_MILLIS)
        }
        val available = quarters.filterNotNull()
        if (available.isEmpty()) {
            listOfNotNull(hourlyRate)
        } else {
            val average = hourlyRate ?: available.average()
            quarters.map { it ?: average }
        }
    }

    private val scale = maxOf(
        Precipitation.PRECIPITATION_HOURLY_HEAVY,
        rates.maxOfOrNull { it.maxOrNull() ?: 0.0 } ?: 0.0
    )

    operator fun get(index: Int): HourlyRainBars =
        rates.getOrNull(index)?.let { HourlyRainBars(it, scale) } ?: HourlyRainBars.Missing

    private fun quarterRate(start: Long): Double? {
        val end = start + QUARTER_MILLIS
        var cursor = start
        var weightedRate = 0.0
        for (interval in intervals) {
            val coveredUntil = minOf(end, interval.endingDate.time)
            if (coveredUntil <= cursor) continue
            if (interval.date.time > cursor) return null
            val rate = interval.precipitationIntensity?.inMillimeters ?: return null
            weightedRate += rate * (coveredUntil - cursor)
            cursor = coveredUntil
            if (cursor == end) return weightedRate / QUARTER_MILLIS
        }
        return null
    }

    private fun Double.isValidRate(): Boolean = isFinite() && this >= 0

    private companion object {
        const val QUARTER_MILLIS = 15 * 60_000L
    }
}
