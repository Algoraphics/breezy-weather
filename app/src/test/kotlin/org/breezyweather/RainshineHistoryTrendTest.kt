package org.breezyweather

import breezyweather.domain.location.model.Location
import breezyweather.domain.weather.model.Daily
import breezyweather.domain.weather.model.Hourly
import breezyweather.domain.weather.model.Weather
import io.kotest.matchers.shouldBe
import org.breezyweather.sources.openmeteo.RainshineHistoryRange
import org.breezyweather.ui.main.adapters.main.holder.historyDate
import org.breezyweather.ui.main.adapters.main.holder.mergeHistoryDaily
import org.breezyweather.ui.main.adapters.main.holder.mergeHistoryHours
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.Instant
import java.util.Date
import java.util.TimeZone

class RainshineHistoryTrendTest {
    private val zone = TimeZone.getTimeZone("America/Los_Angeles")
    private val today = LocalDate.of(2026, 11, 1)
    private fun day(date: LocalDate) = Daily(Date.from(date.atStartOfDay(zone.toZoneId()).toInstant()))
    @Test fun historyAndForecastDoNotOverlapAtLocalDaySeam() {
        val past = day(today.minusDays(1))
        val now = day(today)
        val tomorrow = day(today.plusDays(1))
        val place = Location(timeZone = zone, weather = Weather(dailyForecast = listOf(past, now, tomorrow)))
        val range = RainshineHistoryRange(daily = listOf(past, now), hourly = emptyList(), attribution = "test", hasGaps = false)
        val merged = mergeHistoryDaily(place, range, today.minusDays(1), today.plusDays(1), today)
        merged.map { historyDate(place, it.date) } shouldBe listOf(today.minusDays(1), today, today.plusDays(1))
    }
    @Test fun repeatedDstHourRemainsTwoDifferentInstants() {
        val a = Hourly(Date.from(Instant.parse("2026-11-01T08:00:00Z")))
        val b = Hourly(Date.from(Instant.parse("2026-11-01T09:00:00Z")))
        val place = Location(timeZone = zone, weather = Weather())
        val range = RainshineHistoryRange(daily = emptyList(), hourly = listOf(a, b), attribution = "test", hasGaps = false)
        mergeHistoryHours(place, range, true).map { it.date } shouldBe listOf(a.date, b.date)
    }
}
