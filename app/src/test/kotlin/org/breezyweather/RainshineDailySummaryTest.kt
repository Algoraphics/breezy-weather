package org.breezyweather

import org.breezyweather.sources.openmeteo.GeocodingLookup
import org.breezyweather.sources.openmeteo.qualifiedLookup
import org.breezyweather.sources.openmeteo.fallbackLookups
import org.breezyweather.sources.openmeteo.rankLocationResults
import org.breezyweather.sources.openmeteo.json.OpenMeteoLocationResult
import breezyweather.domain.location.model.Location
import org.breezyweather.domain.location.model.forecastTitleWithRegion
import breezyweather.domain.weather.model.Daily
import breezyweather.domain.weather.model.HalfDay
import breezyweather.domain.weather.model.Hourly
import breezyweather.domain.weather.model.Minutely
import breezyweather.domain.weather.model.Precipitation
import breezyweather.domain.weather.model.Wind
import io.kotest.matchers.shouldBe
import org.breezyweather.domain.weather.model.averageWind
import org.breezyweather.domain.weather.model.fullDayPrecipitation
import org.breezyweather.domain.weather.model.fullDayWind
import org.breezyweather.domain.weather.model.peakReportedGust
import org.breezyweather.domain.weather.model.hasCompletePrecipitation
import org.breezyweather.domain.weather.model.nextRainTiming
import org.breezyweather.domain.weather.model.RainTiming
import org.breezyweather.sources.openmeteo.json.OpenMeteoWeatherMinutely
import org.breezyweather.sources.openmeteo.json.toForecastIntervals
import org.breezyweather.unit.precipitation.Precipitation.Companion.millimeters
import org.breezyweather.unit.speed.Speed.Companion.metersPerSecond
import org.breezyweather.ui.main.adapters.trend.forecastTemperatureGrid
import org.breezyweather.ui.main.adapters.main.holder.nearestForecastDateIndex
import org.breezyweather.ui.main.adapters.main.holder.resolveRefreshCardAnchor
import org.breezyweather.unit.temperature.TemperatureUnit
import org.junit.jupiter.api.Test
import org.breezyweather.ui.main.PreviewForecastStore
import org.breezyweather.ui.map.WeatherLayerCatalog
import org.breezyweather.ui.map.WeatherOverlay
import org.breezyweather.ui.map.WeatherFrameKind
import java.util.Date
import java.util.TimeZone

class RainshineDailySummaryTest {
    @Test
    fun locationSearchMatchesTermsAcrossCityRegionAndCountry() {
        val rome = OpenMeteoLocationResult(1, "Rome", 41.9, 12.5, "Europe/Rome", "IT",
            "Italy", "Lazio", null, null, null, 2_800_000L)
        val georgia = OpenMeteoLocationResult(2, "Rome", 34.2, -85.2, "America/New_York", "US",
            "United States", "Georgia", null, null, null, 37_000L)
        val portland = OpenMeteoLocationResult(3, "Portland", 45.5, -122.7, "America/Los_Angeles", "US",
            "United States", "Oregon", null, null, null, 650_000L)
        val candidates = listOf(georgia, rome, portland)
        rankLocationResults("Rome", candidates).first().id shouldBe rome.id
        rankLocationResults("Rome Italy", candidates).map { it.id } shouldBe listOf(rome.id)
        rankLocationResults("Italy Rome", candidates).map { it.id } shouldBe listOf(rome.id)
        rankLocationResults("Rome Ita", candidates).map { it.id } shouldBe listOf(rome.id)
        rankLocationResults("rome, GA", candidates).map { it.id } shouldBe listOf(georgia.id)
        rankLocationResults("Portland Oregon", candidates).map { it.id } shouldBe listOf(portland.id)
        qualifiedLookup("Rome Italy") shouldBe GeocodingLookup("rome", "IT")
        qualifiedLookup("Italy Rome") shouldBe GeocodingLookup("rome", "IT")
        qualifiedLookup("Portland OR") shouldBe GeocodingLookup("portland, OREGON", "US")
        qualifiedLookup("New York") shouldBe null
        fallbackLookups("San Francisco Calif").first() shouldBe GeocodingLookup("san francisco")
    }

    @Test
    fun temporaryForecastStoreOnlyReturnsMatchingLocation() {
        val first = Location(latitude = 37.6, longitude = -122.4)
        val second = Location(latitude = 25.7, longitude = -80.2)
        try {
            PreviewForecastStore.current = first
            PreviewForecastStore.forId(first.formattedId) shouldBe first
            PreviewForecastStore.forId(second.formattedId) shouldBe null
            PreviewForecastStore.forId(null) shouldBe null
            PreviewForecastStore.current = second
            PreviewForecastStore.forId(first.formattedId) shouldBe null
            PreviewForecastStore.forId(second.formattedId) shouldBe second
        } finally {
            PreviewForecastStore.current = null
        }
    }

    @Test
    fun forecastTitleAddsKnownRegionWithoutRepeatingIt() {
        Location(countryCode = "US", admin1 = "California").forecastTitleWithRegion("Millbrae") shouldBe "Millbrae, CA"
        Location(countryCode = "US", admin1Code = "US-FL").forecastTitleWithRegion("Miami") shouldBe "Miami, FL"
        Location(countryCode = "US", admin1 = "New York").forecastTitleWithRegion("New York") shouldBe "New York, NY"
        Location(countryCode = "US", admin1 = "California").forecastTitleWithRegion("Millbrae, CA") shouldBe "Millbrae, CA"
        Location(countryCode = "CA", admin1 = "Ontario").forecastTitleWithRegion("Toronto") shouldBe "Toronto, Ontario"
        Location(countryCode = "US").forecastTitleWithRegion("Mountain") shouldBe "Mountain"
    }

    @Test
    fun overlayCatalogUsesAdvertisedNdfdTimesAndCorrectWeatherFields() {
        val xml = """
            <WMS_Capabilities><Capability><Layer>
            <Layer><Name>ndfd.conus.temp.points</Name><Title>Temperature points</Title>
                <Dimension name="vtit">2026-12-30T03:00</Dimension></Layer>
            <Layer><Name>ndfd.conus.temp</Name><Title>Temperature</Title>
                <Dimension name="vtit">2026-12-30T03:00,2026-12-30T04:00,2027-01-05T12:00</Dimension>
            </Layer><Layer><Name>ndfd.conus.sky</Name><Title>Sky cover</Title>
                <Dimension name="vtit">2026-12-30T03:00</Dimension></Layer>
            <Layer><Name>ndfd.conus.wspd</Name><Title>Wind speed</Title>
                <Dimension name="vtit">2026-12-30T03:00</Dimension></Layer>
            </Layer></Capability></WMS_Capabilities>
        """.trimIndent()
        val now = java.time.Instant.parse("2026-12-30T03:30:00Z").toEpochMilli()
        val temp = WeatherLayerCatalog.forecastFrameSeries(xml, WeatherOverlay.TEMP, now).single()
        temp.size shouldBe 3
        temp.first().tileUrl.contains("ndfd.conus.temp&") shouldBe true
        temp.first().tileUrl.contains("VTIT=2026-12-30T03%3A00") shouldBe true
        temp.first().tileUrl.contains("{bbox-epsg-3857}") shouldBe true
        temp.first().kind shouldBe WeatherFrameKind.FORECAST
        WeatherLayerCatalog.forecastFrameSeries(xml, WeatherOverlay.CLOUDS, now).single().size shouldBe 1
        WeatherLayerCatalog.forecastFrameSeries(xml, WeatherOverlay.WIND, now).single().size shouldBe 1
        WeatherLayerCatalog.nowFrameIndex(temp, now) shouldBe 0
    }

    @Test
    fun radarTimelineBucketsAtQuarterHoursWithoutChangingProviderTimes() {
        val xml = """
            <WMS_Capabilities><Capability><Layer><Layer><Name>conus:conus_bref_qcd</Name>
                <Dimension name="time">2026-12-30T02:00:00Z/2026-12-30T03:15:00Z/PT5M</Dimension>
            </Layer></Layer></Capability></WMS_Capabilities>
        """.trimIndent()
        val now = java.time.Instant.parse("2026-12-30T03:12:00Z").toEpochMilli()
        val raw = WeatherLayerCatalog.radarFrames(xml, now)
        val grouped = WeatherLayerCatalog.quarterHourFrames(raw)
        grouped.size shouldBe 5
        grouped.last().timelineMillis shouldBe java.time.Instant.parse("2026-12-30T03:00:00Z").toEpochMilli()
        grouped.last().timeMillis shouldBe java.time.Instant.parse("2026-12-30T03:10:00Z").toEpochMilli()
        grouped.last().tileUrl.contains("TIME=2026-12-30T03%3A10%3A00Z") shouldBe true
        grouped.zipWithNext().all { (a, b) -> b.timelineMillis!! - a.timelineMillis!! == 15 * 60_000L } shouldBe true
    }

    @Test
    fun legacyNdfdCapabilitiesAllowExternalDtdWithoutFetchingIt() {
        val xml = """
          <?xml version="1.0"?>
          <!DOCTYPE WMT_MS_Capabilities SYSTEM "https://invalid.example/wms.dtd">
          <WMT_MS_Capabilities><Capability><Layer>
            <Layer><Name>ndfd.conus.temp</Name><Title>Temperature</Title>
              <Dimension name="vtit">2026-12-30T04:00,2026-12-30T05:00</Dimension>
            </Layer>
          </Layer></Capability></WMT_MS_Capabilities>
        """.trimIndent()
        val now = java.time.Instant.parse("2026-12-30T04:00:00Z").toEpochMilli()
        val frames = WeatherLayerCatalog.forecastFrameSeries(xml, WeatherOverlay.TEMP, now).single()
        frames.size shouldBe 2
        frames.first().tileUrl.startsWith("https://digital.weather.gov/ndfd.conus/wms?") shouldBe true
        frames.first().tileUrl.contains("VTIT=2026-12-30T04%3A00") shouldBe true
    }

    @Test
    fun radarUsesObservedTimesAndOnlyFutureHrrrFrames() {
        val xml = """
            <WMS_Capabilities><Capability><Layer>
              <Layer><Name>conus:conus_bref_qcd</Name>
                <Dimension name="time">2026-12-30T02:00:00Z/2026-12-30T03:30:00Z/PT30M</Dimension>
              </Layer>
            </Layer></Capability></WMS_Capabilities>
        """.trimIndent()
        val now = java.time.Instant.parse("2026-12-30T03:10:00Z").toEpochMilli()
        val observed = WeatherLayerCatalog.radarFrames(xml, now)
        observed.size shouldBe 3
        observed.last().kind shouldBe WeatherFrameKind.OBSERVED
        observed.last().tileUrl.contains("TIME=2026-12-30T03%3A00%3A00Z") shouldBe true
        val future = WeatherLayerCatalog.hrrrFrames("2026-12-30T02:00:00Z", now)
        future.first().tileUrl.contains("REFD-F0075-202612300200") shouldBe true
        future.last().timeMillis shouldBe java.time.Instant.parse("2026-12-30T20:00:00Z").toEpochMilli()
        WeatherLayerCatalog.nowFrameIndex(observed + future, now) shouldBe 2
        WeatherLayerCatalog.hrrrFrames("2026-12-29T18:00:00Z", now).size shouldBe 0
    }

    @Test
    fun openMeteoMinutelyEndTimesAreNormalizedToIntervalStarts() {
        val fixture = OpenMeteoWeatherMinutely(
            longArrayOf(14 * 3600L + 45 * 60L, 15 * 3600L, 15 * 3600L + 15 * 60L, 15 * 3600L + 30 * 60L),
            arrayOf(0.5, 0.5, 0.0, 0.0)
        )
        val now = Date((14 * 3600L + 50 * 60L) * 1000L)
        val intervals = fixture.toForecastIntervals(now)
        intervals.first().date shouldBe Date((14 * 3600L + 45 * 60L) * 1000L)
        intervals.size shouldBe 3
        intervals.nextRainTiming(now) shouldBe RainTiming(false, Date(15 * 3600_000L))
        fixture.toForecastIntervals(Date(15 * 3600_000L)).first().date shouldBe Date(15 * 3600_000L)
        fixture.toForecastIntervals(Date((15 * 3600L + 30 * 60L) * 1000L)) shouldBe emptyList<Minutely>()
        fixture.toForecastIntervals(Date(0)) shouldBe emptyList<Minutely>()
        fixture.copy(precipitation = arrayOf(0.5)).toForecastIntervals(now)
            .nextRainTiming(now) shouldBe null
    }

    @Test
    fun refreshAnchorFollowsTheSameCardWhenAlertsChange() {
        resolveRefreshCardAnchor(listOf(0, 3, 4, 13), listOf(0, 1, 3, 4, 13), 2) shouldBe 3
        resolveRefreshCardAnchor(listOf(0, 1, 3, 4), listOf(0, 3, 4), 1) shouldBe 1
        resolveRefreshCardAnchor(listOf(0, 3, 4), listOf(0, 3, 4), 2) shouldBe 2
        resolveRefreshCardAnchor(listOf(0, 3), emptyList(), 1) shouldBe null
    }

    @Test
    fun refreshChartAnchorFollowsTheSameHourWhenTheWindowAdvances() {
        val dates = listOf(Date(3_600_000), Date(7_200_000), Date(10_800_000))
        nearestForecastDateIndex(dates, 7_200_000L) shouldBe 1
        nearestForecastDateIndex(dates, 0L) shouldBe 0
        nearestForecastDateIndex(emptyList(), 0L) shouldBe null
    }

    @Test
    fun forecastGridUsesOnlyFiveDegreeIncrementsInsideBounds() {
        val fahrenheit = TemperatureUnit.FAHRENHEIT
        val low = fahrenheit.convertToReference(53.0).toFloat()
        val high = fahrenheit.convertToReference(59.0).toFloat()
        val fahrenheitGrid = forecastTemperatureGrid(low, high, fahrenheit)
        fahrenheitGrid shouldBe listOf(fahrenheit.convertToReference(55.0).toFloat())
        forecastTemperatureGrid(-60f, 60f, TemperatureUnit.CELSIUS) shouldBe listOf(-50f, 0f, 50f)
        forecastTemperatureGrid(100f, 100f, TemperatureUnit.CELSIUS) shouldBe emptyList<Float>()
        forecastTemperatureGrid(null, 100f, TemperatureUnit.CELSIUS) shouldBe emptyList<Float>()
    }

    @Test
    fun peakGustUsesReportedPeriodsAndHoursOfLocalDay() {
        val daily = Daily(Date(0), day = HalfDay(wind = Wind(gusts = 10.metersPerSecond)))
        val hourly = listOf(
            Hourly(Date(0), wind = Wind(gusts = 12.metersPerSecond)),
            Hourly(Date(86_400_000), wind = Wind(gusts = 40.metersPerSecond))
        )
        daily.peakReportedGust(hourly, TimeZone.getTimeZone("UTC")) shouldBe 12.metersPerSecond
        daily.peakReportedGust(emptyList(), TimeZone.getTimeZone("UTC")) shouldBe 10.metersPerSecond
        Daily(Date(0)).peakReportedGust(emptyList(), TimeZone.getTimeZone("UTC")) shouldBe null
    }

    private fun rainSample(minute: Int, amount: Double?, interval: Int = 15) =
        Minutely(Date(minute * 60_000L), interval, amount?.millimeters)

    @Test
    fun rainTimingUsesNextChangeAtNativeForecastResolution() {
        val samples = listOf(rainSample(0, 1.0), rainSample(15, 0.0), rainSample(30, 2.0))
        samples.nextRainTiming(Date(5 * 60_000L)) shouldBe RainTiming(false, Date(15 * 60_000L))
        samples.nextRainTiming(Date(16 * 60_000L)) shouldBe RainTiming(true, Date(30 * 60_000L))
        samples.nextRainTiming(Date(32 * 60_000L)) shouldBe null
    }

    @Test
    fun rainTimingRequiresCurrentAndContiguousKnownForecastData() {
        listOf(rainSample(0, 1.0), rainSample(30, 0.0)).nextRainTiming(Date(0)) shouldBe null
        listOf(rainSample(0, 1.0), rainSample(15, null), rainSample(30, 0.0)).nextRainTiming(Date(0)) shouldBe null
        listOf(rainSample(0, 0.0), rainSample(15, 0.0)).nextRainTiming(Date(0)) shouldBe null
        listOf(rainSample(0, 1.0), rainSample(15, 1.0)).nextRainTiming(Date(30 * 60_000L)) shouldBe null
        listOf(rainSample(15, 1.0), rainSample(30, 0.0)).nextRainTiming(Date(0)) shouldBe null
    }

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
