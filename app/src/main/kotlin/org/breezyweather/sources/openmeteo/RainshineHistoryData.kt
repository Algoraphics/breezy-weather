package org.breezyweather.sources.openmeteo

import breezyweather.domain.weather.model.Daily
import breezyweather.domain.weather.model.HalfDay
import breezyweather.domain.weather.model.Hourly
import breezyweather.domain.weather.model.Precipitation
import breezyweather.domain.weather.model.Temperature
import breezyweather.domain.weather.model.Wind
import breezyweather.domain.weather.reference.WeatherCode
import org.breezyweather.unit.precipitation.Precipitation.Companion.centimeters
import org.breezyweather.unit.precipitation.Precipitation.Companion.millimeters
import org.breezyweather.unit.speed.Speed.Companion.metersPerSecond
import org.breezyweather.unit.temperature.Temperature.Companion.celsius
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.util.Date
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** Past weather estimates, never station observations or forecast precipitation probability. */
data class RainshineHistoryRange(
    val daily: List<Daily>,
    val hourly: List<Hourly>,
    val attribution: String,
    val hasGaps: Boolean = false,
)

data class RainshineMonthlyNormal(
    val month: Int,
    val highCelsius: Double?,
    val lowCelsius: Double?,
    val precipitationMillimeters: Double?,
    val windMetersPerSecond: Double?,
)

/**
 * Open-Meteo hourly data uses instantaneous values at [epochSeconds], but precipitation
 * is the sum over the PRECEDING hour. Convert to start-of-interval before charting.
 */
internal data class RainshineArchiveHour(
    val epochSeconds: Long,
    val temperature: Double? = null,
    val apparent: Double? = null,
    val precipitation: Double? = null,
    val rain: Double? = null,
    val snow: Double? = null,
    val code: Int? = null,
    val isDay: Boolean? = null,
    val windSpeed: Double? = null,
    val windDirection: Double? = null,
    val gusts: Double? = null,
) {
    fun fillMissing(other: RainshineArchiveHour) = copy(
        temperature = temperature ?: other.temperature,
        apparent = apparent ?: other.apparent,
        precipitation = precipitation ?: other.precipitation,
        rain = rain ?: other.rain,
        snow = snow ?: other.snow,
        code = code ?: other.code,
        isDay = isDay ?: other.isDay,
        windSpeed = windSpeed ?: other.windSpeed,
        windDirection = windDirection ?: other.windDirection,
        gusts = gusts ?: other.gusts,
    )
}

internal data class RainshineHistoryHour(
    val epochSeconds: Long,
    val temperature: Double?,
    val apparent: Double?,
    val precipitation: Double?,
    val rain: Double?,
    val snow: Double?,
    val code: Int?,
    val isDay: Boolean?,
    val windSpeed: Double?,
    val windDirection: Double?,
    val gusts: Double?,
)

internal fun archiveIntervals(
    rows: List<RainshineArchiveHour>,
    start: Instant,
    endExclusive: Instant,
): List<RainshineHistoryHour> {
    val byTime = rows.groupBy { it.epochSeconds }.mapValues { (_, samples) ->
        samples.reduce { first, next -> first.fillMissing(next) }
    }
    return byTime.values.asSequence().filter { row ->
        row.epochSeconds >= start.epochSecond && row.epochSeconds + 3600 <= endExclusive.epochSecond
    }.sortedBy { it.epochSeconds }.map { row ->
        val next = byTime[row.epochSeconds + 3600]
        RainshineHistoryHour(
            row.epochSeconds,
            row.temperature,
            row.apparent,
            next?.precipitation,
            next?.rain,
            next?.snow,
            if ((next?.precipitation ?: 0.0) > 0) next?.code ?: row.code else row.code,
            row.isDay,
            row.windSpeed,
            row.windDirection,
            row.gusts,
        )
    }.toList()
}

internal fun historyWeatherCode(code: Int?): WeatherCode? = when (code) {
    0, 1 -> WeatherCode.CLEAR
    2 -> WeatherCode.PARTLY_CLOUDY
    3 -> WeatherCode.CLOUDY
    45, 48 -> WeatherCode.FOG
    51, 53, 55, 61, 63, 65, 80, 81, 82 -> WeatherCode.RAIN
    56, 57, 66, 67 -> WeatherCode.SLEET
    71, 73, 75, 77, 85, 86 -> WeatherCode.SNOW
    95 -> WeatherCode.THUNDERSTORM
    96, 99 -> WeatherCode.HAIL
    else -> null
}

internal fun RainshineHistoryHour.toHourly(zone: ZoneId): Hourly = Hourly(
    date = Date(epochSeconds * 1000),
    isDaylight = isDay ?: (Instant.ofEpochSecond(epochSeconds).atZone(zone).hour in 6..17),
    weatherCode = historyWeatherCode(code),
    temperature = Temperature(temperature?.celsius, apparent?.celsius),
    precipitation = Precipitation(
        total = precipitation?.millimeters,
        rain = rain?.millimeters,
        snow = snow?.centimeters,
    ),
    wind = Wind(Wind.validateDegree(windDirection), windSpeed?.metersPerSecond, gusts?.metersPerSecond),
)

internal fun historyDaily(date: LocalDate, zone: ZoneId, hours: List<RainshineHistoryHour>): Daily? {
    val start = date.atStartOfDay(zone).toInstant().epochSecond
    val split = date.atTime(12, 0).atZone(zone).toInstant().epochSecond
    val end = date.plusDays(1).atStartOfDay(zone).toInstant().epochSecond
    // Include distinct instants even for repeated 01:00 at the fall DST transition.
    val rows = hours.filter { it.epochSeconds in start until end }.distinctBy { it.epochSeconds }
    if (rows.isEmpty()) return null

    val temperatures = rows.mapNotNull { it.temperature }
    val apparent = rows.mapNotNull { it.apparent }
    val high = temperatures.maxOrNull()
    val low = temperatures.minOrNull()

    fun half(rowsInHalf: List<RainshineHistoryHour>, from: Long, to: Long, highHalf: Boolean): HalfDay {
        val expected = ((to - from) / 3600).toInt()
        // Do not convert missing samples to dry hours or represent a partial sum as a full one.
        val complete = (to - from) % 3600 == 0L && rowsInHalf.size == expected &&
            rowsInHalf.all { (it.epochSeconds - from) % 3600 == 0L }
        fun sum(field: (RainshineHistoryHour) -> Double?): Double? =
            if (complete && rowsInHalf.all { field(it) != null }) rowsInHalf.sumOf { field(it)!! } else null

        val speed = rowsInHalf.mapNotNull { it.windSpeed }.takeIf { it.isNotEmpty() }?.average()
        val directed = rowsInHalf.filter {
            it.windDirection != null && it.windDirection in 0.0..360.0 &&
                it.windSpeed != null && it.windSpeed > 0
        }
        val direction = if (directed.isEmpty()) null else {
            val x = directed.sumOf { it.windSpeed!! * sin(it.windDirection!! * Math.PI / 180) }
            val y = directed.sumOf { it.windSpeed!! * cos(it.windDirection!! * Math.PI / 180) }
            val weight = directed.sumOf { it.windSpeed!! }
            if (hypot(x, y) < weight * 0.05) -1.0 else (atan2(x, y) * 180 / Math.PI + 360) % 360
        }
        return HalfDay(
            // The primary icon represents the whole local day (highest reported WMO condition).
            weatherCode = historyWeatherCode(
                if (highHalf) rows.mapNotNull { it.code }.maxOrNull()
                else rowsInHalf.mapNotNull { it.code }.maxOrNull()
            ),
            temperature = Temperature(
                (if (highHalf) high else low)?.celsius,
                (if (highHalf) apparent.maxOrNull() else apparent.minOrNull())?.celsius,
            ),
            precipitation = Precipitation(
                total = sum { it.precipitation }?.millimeters,
                rain = sum { it.rain }?.millimeters,
                snow = sum { it.snow }?.centimeters,
            ),
            wind = Wind(direction, speed?.metersPerSecond, rowsInHalf.mapNotNull { it.gusts }.maxOrNull()?.metersPerSecond),
        )
    }
    return Daily(
        date = Date(start * 1000),
        day = half(rows.filter { it.epochSeconds < split }, start, split, true),
        night = half(rows.filter { it.epochSeconds >= split }, split, end, false)
    )
}

/** Per-year/month aggregate used for resumable baseline chunks. No incomplete month totals. */
internal data class RainshineNormalDay(
    val date: LocalDate,
    val high: Double?,
    val low: Double?,
    val precipitation: Double?,
    val wind: Double?,
)

internal data class RainshineNormalMonth(
    val year: Int,
    val month: Int,
    val high: Double?,
    val low: Double?,
    val precipitation: Double?,
    val wind: Double?,
)

internal fun aggregateNormalMonths(days: List<RainshineNormalDay>): List<RainshineNormalMonth> =
    days.groupBy { YearMonth.from(it.date) }.toSortedMap().map { (month, entries) ->
        val distinct = entries.distinctBy { it.date }
        fun aggregate(field: (RainshineNormalDay) -> Double?, total: Boolean = false): Double? {
            if (distinct.size != month.lengthOfMonth() || distinct.any { field(it) == null }) return null
            val sum = distinct.sumOf { field(it)!! }
            return if (total) sum else sum / distinct.size
        }
        RainshineNormalMonth(
            year = month.year,
            month = month.monthValue,
            high = aggregate({ it.high }),
            low = aggregate({ it.low }),
            precipitation = aggregate({ it.precipitation }, total = true),
            wind = aggregate({ it.wind }),
        )
    }

internal fun aggregateClimateNormals(months: List<RainshineNormalMonth>): List<RainshineMonthlyNormal> =
    (1..12).map { month ->
        val samples = months.filter { it.month == month && it.year in 1991..2020 }.distinctBy { it.year }
        fun mean(field: (RainshineNormalMonth) -> Double?): Double? {
            // A value called a 1991–2020 normal requires the full 30-year baseline.
            if (samples.size != 30 || samples.any { field(it) == null }) return null
            return samples.map { field(it)!! }.average()
        }
        RainshineMonthlyNormal(
            month = month,
            highCelsius = mean { it.high },
            lowCelsius = mean { it.low },
            precipitationMillimeters = mean { it.precipitation },
            windMetersPerSecond = mean { it.wind },
        )
    }
