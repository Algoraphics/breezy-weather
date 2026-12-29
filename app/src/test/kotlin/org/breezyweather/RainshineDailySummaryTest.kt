package org.breezyweather

import breezyweather.domain.weather.model.Daily
import breezyweather.domain.weather.model.HalfDay
import breezyweather.domain.weather.model.Precipitation
import breezyweather.domain.weather.model.Wind
import io.kotest.matchers.shouldBe
import org.breezyweather.domain.weather.model.fullDayPrecipitation
import org.breezyweather.domain.weather.model.fullDayWind
import org.breezyweather.domain.weather.model.hasCompletePrecipitation
import org.breezyweather.unit.precipitation.Precipitation.Companion.millimeters
import org.breezyweather.unit.speed.Speed.Companion.metersPerSecond
import org.junit.jupiter.api.Test
import java.util.Date

class RainshineDailySummaryTest {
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
