package org.breezyweather

import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import io.kotest.matchers.shouldBe
import org.breezyweather.domain.weather.model.fullDayPrecipitation
import org.breezyweather.domain.weather.model.hasCompletePrecipitation
import org.breezyweather.sources.openmeteo.RainshineArchiveHour
import org.breezyweather.sources.openmeteo.RainshineNormalDay
import org.breezyweather.sources.openmeteo.aggregateClimateNormals
import org.breezyweather.sources.openmeteo.aggregateNormalMonths
import org.breezyweather.sources.openmeteo.archiveIntervals
import org.breezyweather.sources.openmeteo.historyDaily
import org.breezyweather.sources.openmeteo.toHourly
import org.breezyweather.unit.precipitation.Precipitation.Companion.millimeters
import org.junit.jupiter.api.Test
import kotlin.math.abs

class RainshineHistoryTest {
    private val zone = ZoneId.of("America/Los_Angeles")

    @Test
    fun springAndAutumnDstHaveDistinctHoursAndCorrectTotals() {
        for ((date, expected) in listOf(LocalDate.of(2026, 3, 8) to 23, LocalDate.of(2026, 11, 1) to 25)) {
            val start = date.atStartOfDay(zone).toInstant()
            val end = date.plusDays(1).atStartOfDay(zone).toInstant()
            val rows = (start.epochSecond..end.epochSecond step 3600).map {
                RainshineArchiveHour(it, temperature = 12.0, precipitation = 1.0, windSpeed = 2.0)
            }
            val intervals = archiveIntervals(rows, start, end)
            intervals.size shouldBe expected
            intervals.map { it.epochSeconds }.distinct().size shouldBe expected
            intervals.map { Instant.ofEpochSecond(it.epochSeconds).atZone(zone).hour }.count { it == 1 } shouldBe
                (if (expected == 25) 2 else 1)
            val daily = historyDaily(date, zone, intervals)!!
            daily.hasCompletePrecipitation shouldBe true
            daily.fullDayPrecipitation shouldBe expected.toDouble().millimeters
            intervals.all { it.toHourly(zone).precipitationProbability == null } shouldBe true
        }
    }

    @Test
    fun midnightPrecipitationBelongsToPrecedingHourAndMissingIsNotZero() {
        val date = LocalDate.of(2026, 12, 12)
        val start = date.atStartOfDay(zone).toInstant()
        val end = date.plusDays(1).atStartOfDay(zone).toInstant()
        val rows = (start.epochSecond..end.epochSecond step 3600).map {
            RainshineArchiveHour(it, temperature = 6.0, precipitation = if (it == end.epochSecond) 5.0 else 0.0)
        }
        val intervals = archiveIntervals(rows, start, end)
        intervals.last().precipitation shouldBe 5.0
        intervals.first().precipitation shouldBe 0.0
        historyDaily(date, zone, intervals)!!.fullDayPrecipitation shouldBe 5.0.millimeters

        val missingEnd = archiveIntervals(rows.dropLast(1), start, end)
        missingEnd.last().precipitation shouldBe null
        val partial = historyDaily(date, zone, missingEnd)!!
        partial.day?.precipitation?.total shouldBe 0.0.millimeters
        partial.night?.precipitation?.total shouldBe null
        partial.hasCompletePrecipitation shouldBe false
    }

    @Test
    fun overlappingSourcesMergeByInstantAndDoNotBridgeMissingSamples() {
        val start = Instant.parse("2026-12-12T08:00:00Z")
        val s = start.epochSecond
        val intervals = archiveIntervals(
            listOf(
                RainshineArchiveHour(s, temperature = 12.0, precipitation = 0.0),
                RainshineArchiveHour(s, temperature = 99.0, windSpeed = 4.0),
                RainshineArchiveHour(s + 3600, temperature = 13.0),
                RainshineArchiveHour(s + 3600, precipitation = 2.0),
                RainshineArchiveHour(s + 10800, temperature = 15.0, precipitation = 9.0),
            ),
            start, start.plusSeconds(10800)
        )
        intervals.size shouldBe 2
        intervals.first().temperature shouldBe 12.0
        intervals.first().windSpeed shouldBe 4.0
        intervals.first().precipitation shouldBe 2.0
        intervals.last().precipitation shouldBe null
    }

    @Test
    fun monthlyNormalIsAverageMonthlySumNotAverageDailyRainAndRequiresCoverage() {
        val days = (1991..2020).flatMap { year ->
            val month = YearMonth.of(year, 2)
            (1..month.lengthOfMonth()).map { day ->
                RainshineNormalDay(month.atDay(day), high = 10.0, low = 0.0, precipitation = 2.0, wind = 4.0)
            }
        }
        val normals = aggregateClimateNormals(aggregateNormalMonths(days))
        normals.size shouldBe 12
        val feb = normals[1]
        feb.month shouldBe 2
        feb.highCelsius shouldBe 10.0
        feb.lowCelsius shouldBe 0.0
        feb.windMetersPerSecond shouldBe 4.0
        (abs(feb.precipitationMillimeters!! - days.size * 2.0 / 30.0) < 0.00001) shouldBe true
        normals[0].highCelsius shouldBe null
        val incomplete = aggregateClimateNormals(aggregateNormalMonths(days.dropLast(1)))[1]
        incomplete.precipitationMillimeters shouldBe null
        val missingWind = aggregateClimateNormals(aggregateNormalMonths(days.map { it.copy(wind = null) }))[1]
        missingWind.windMetersPerSecond shouldBe null
        missingWind.highCelsius shouldBe 10.0
    }
}
