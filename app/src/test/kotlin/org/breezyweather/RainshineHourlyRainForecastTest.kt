package org.breezyweather

import breezyweather.domain.weather.model.Hourly
import breezyweather.domain.weather.model.Minutely
import breezyweather.domain.weather.model.Precipitation
import io.kotest.matchers.shouldBe
import org.breezyweather.ui.common.widgets.trend.item.HourlyRainForecast
import org.breezyweather.unit.precipitation.Precipitation.Companion.millimeters
import org.junit.jupiter.api.Test
import java.util.Date

class RainshineHourlyRainForecastTest {
    @Test
    fun splitsHoursWithNowcastAndUsesOneSharedScale() {
        val hours = listOf(hour(0, 8.0), hour(60, 20.0), hour(120, 10.0))
        val nowcast = listOf(
            interval(0, 15, 0.0),
            interval(15, 15, 4.0),
            interval(30, 15, 8.0),
            interval(45, 15, 12.0),
            interval(60, 15, 0.0)
        )

        val forecast = HourlyRainForecast(hours, nowcast)

        forecast[0].rates shouldBe listOf(0.0, 4.0, 8.0, 12.0)
        forecast[0].amount shouldBe 6.0
        forecast[1].rates shouldBe listOf(0.0, 20.0, 20.0, 20.0)
        forecast[2].rates shouldBe listOf(10.0)
        forecast[0].scale shouldBe forecast[1].scale
        forecast[1].scale shouldBe 20.0
    }

    @Test
    fun integratesShortSamplesAndFallsBackAcrossGaps() {
        val hourly = listOf(hour(0, 4.0))
        val samples = (0 until 60 step 5).map { minute ->
            interval(minute, 5, if (minute % 15 == 0) 6.0 else 0.0)
        }

        HourlyRainForecast(hourly, samples)[0].rates shouldBe listOf(2.0, 2.0, 2.0, 2.0)
        val partial = samples.filterNot { it.date == Date(10 * 60_000L) }
        HourlyRainForecast(hourly, partial)[0].rates shouldBe listOf(4.0, 2.0, 2.0, 2.0)
    }

    @Test
    fun averagesKnownQuartersWhenTheHourlyForecastHasNoAmount() {
        val intervals = listOf(interval(15, 15, 2.0), interval(45, 15, 6.0))
        val forecast = HourlyRainForecast(listOf(hour(0, null)), intervals)

        forecast[0].rates shouldBe listOf(4.0, 2.0, 4.0, 6.0)
    }

    @Test
    fun distinguishesDryHoursFromMissingData() {
        val forecast = HourlyRainForecast(listOf(hour(0, 0.0), hour(60, null)), emptyList())
        forecast[0].rates shouldBe listOf(0.0)
        forecast[1].rates shouldBe emptyList<Double>()
        forecast[1].amount shouldBe null
    }

    private fun hour(minute: Int, amount: Double?) = Hourly(
        date = Date(minute * 60_000L),
        precipitation = Precipitation(total = amount?.millimeters)
    )

    private fun interval(minute: Int, duration: Int, rate: Double) = Minutely(
        date = Date(minute * 60_000L),
        minuteInterval = duration,
        precipitationIntensity = rate.millimeters
    )
}
