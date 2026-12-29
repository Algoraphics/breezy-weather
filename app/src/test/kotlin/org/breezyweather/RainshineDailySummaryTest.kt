package org.breezyweather

import breezyweather.domain.weather.model.Daily
import breezyweather.domain.weather.model.HalfDay
import breezyweather.domain.weather.model.Hourly
import breezyweather.domain.weather.model.Precipitation
import breezyweather.domain.weather.model.Wind
import io.kotest.matchers.shouldBe
import org.breezyweather.domain.weather.model.averageWind
import org.breezyweather.domain.weather.model.fullDayPrecipitation
import org.breezyweather.domain.weather.model.fullDayWind
import org.breezyweather.domain.weather.model.hasCompletePrecipitation
import org.breezyweather.unit.precipitation.Precipitation.Companion.millimeters
import org.breezyweather.unit.speed.Speed.Companion.metersPerSecond
import org.junit.jupiter.api.Test
import java.util.Date
import java.util.TimeZone

class RainshineDailySummaryTest {
    @Test
    fun averageWindUsesDestinationDayAndExcludesMissingHours() {
        val day = Daily(Date(0))
        val samples = listOf(
            Hourly(Date(0), wind = Wind(degree = 350.0, speed = 4.metersPerSecond)),
            Hourly(Date(3_600_000), wind = Wind(degree = 10.0, speed = 8.metersPerSecond)),
            Hourly(Date(7_200_000), wind = null),
            Hourly(Date(86_400_000), wind = Wind(degree = 180.0, speed = 50.metersPerSecond))
        )
        val result = day.averageWind(samples, TimeZone.getTimeZone("UTC"))!!
        result.wind.speed shouldBe 6.metersPerSecond
        result.samples shouldBe 2
        result.isPartial shouldBe true
        (result.wind.degree!! < 20.0 || result.wind.degree!! > 340.0) shouldBe true
    }

    @Test
    fun precipitationIncludesDayAndNight() {
        val day = HalfDay(precipitation = Precipitation(total = 3.millimeters))
        val night = HalfDay(precipitation = Precipitation(total = 7.millimeters))
        val daily = Daily(Date(0), day = day, night = night)
        daily.fullDayPrecipitation shouldBe 10.millimeters
        daily.hasCompletePrecipitation shouldBe true
        daily.copy(night = null).fullDayPrecipitation shouldBe 3.millimeters
        daily.copy(night = null).hasCompletePrecipitation shouldBe false
        Daily(Date(0)).fullDayPrecipitation shouldBe null
    }

    @Test
    fun strongestSustainedAndGustCanComeFromDifferentPeriods() {
        val day = HalfDay(wind = Wind(degree = 180.0, speed = 5.metersPerSecond, gusts = 14.metersPerSecond))
        val night = HalfDay(wind = Wind(degree = 90.0, speed = 8.metersPerSecond, gusts = 11.metersPerSecond))
        val daily = Daily(Date(0), day = day, night = night)
        daily.fullDayWind?.speed shouldBe 8.metersPerSecond
        daily.fullDayWind?.degree shouldBe 90.0
        daily.fullDayWind?.gusts shouldBe 14.metersPerSecond
        daily.copy(day = null).fullDayWind?.speed shouldBe 8.metersPerSecond
        Daily(Date(0)).fullDayWind shouldBe null
    }
}
