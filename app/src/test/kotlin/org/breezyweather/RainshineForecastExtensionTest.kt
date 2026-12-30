package org.breezyweather

import breezyweather.domain.weather.wrappers.DailyWrapper
import breezyweather.domain.weather.wrappers.HalfDayWrapper
import breezyweather.domain.weather.wrappers.HourlyWrapper
import breezyweather.domain.weather.wrappers.TemperatureWrapper
import breezyweather.domain.weather.wrappers.WeatherWrapper
import io.kotest.matchers.shouldBe
import org.breezyweather.sources.extendForecast
import org.breezyweather.sources.extensionNeeded
import org.breezyweather.unit.temperature.Temperature.Companion.celsius
import org.junit.jupiter.api.Test
import java.util.Calendar
import java.util.Date
import java.util.TimeZone

class RainshineForecastExtensionTest {
    private val zone = TimeZone.getTimeZone("America/Los_Angeles")
    // Includes the daylight-saving change on March 14, 2027.
    private val today = Calendar.getInstance(zone).apply {
        clear()
        set(2027, Calendar.MARCH, 8, 0, 0, 0)
    }.time

    private fun day(index: Int): Date = Calendar.getInstance(zone).apply {
        time = today
        add(Calendar.DAY_OF_MONTH, index)
    }.time

    private fun forecast(days: IntRange, temperature: Int): WeatherWrapper {
        val daily = days.map { index ->
            DailyWrapper(day(index), day = HalfDayWrapper(temperature = TemperatureWrapper(temperature.celsius)))
        }
        val hourly = days.flatMap { index ->
            generateSequence(day(index).time) { it + 3_600_000L }
                .takeWhile { it < day(index + 1).time }
                .map { HourlyWrapper(Date(it), temperature = TemperatureWrapper(temperature.celsius)) }
                .toList()
        }
        return WeatherWrapper(dailyForecast = daily, hourlyForecast = hourly)
    }

    @Test
    fun preservesPrimaryAndExtendsToFifteenLocalDays() {
        val nws = forecast(0..6, 20)
        val openMeteo = forecast(0..15, 10)
        val result = extendForecast(nws, openMeteo, zone, today)
        result.start shouldBe day(7)
        result.weather.dailyForecast!!.size shouldBe 15
        result.weather.dailyForecast!!.last().date shouldBe day(14)
        result.weather.dailyForecast!!.take(7) shouldBe nws.dailyForecast
        result.weather.hourlyForecast!!.filter { it.date < day(7) } shouldBe nws.hourlyForecast
        result.weather.hourlyForecast!!.filter { it.date >= day(7) }
            .all { it.temperature?.temperature == 10.celsius } shouldBe true
        result.weather.hourlyForecast!!.map { it.date }.distinct().size shouldBe result.weather.hourlyForecast!!.size
    }

    @Test
    fun doesNotInventDaysOrOverwriteExistingForecast() {
        val nws = forecast(0..6, 20)
        val empty = extendForecast(nws, WeatherWrapper(), zone, today)
        empty.start shouldBe null
        empty.weather shouldBe nws
        extensionNeeded(forecast(0..14, 20), zone, today) shouldBe false
        val sparse = forecast(8..14, 10)
        extendForecast(nws, sparse, zone, today).weather shouldBe nws
    }

    @Test
    fun supportsDstWhenFirstExtendedDayHasTwentyThreeHours() {
        val nws = forecast(0..5, 20)
        val result = extendForecast(nws, forecast(0..15, 10), zone, today)
        result.start shouldBe day(6)
        result.weather.hourlyForecast!!.count { it.date >= day(6) && it.date < day(7) } shouldBe 23
        result.weather.dailyForecast!!.size shouldBe 15
    }
}
