package org.breezyweather.ui.map

import io.kotest.matchers.shouldBe
import java.time.Instant
import org.junit.jupiter.api.Test

class RainshineWeatherLayerCatalogTest {
    private val now = Instant.parse("2026-12-30T12:00:00Z").toEpochMilli()

    @Test
    fun readsExactNdfdLeafDespiteMalformedUnrelatedMarkup() {
        // Deliberately invalid bare ampersand in another layer, and a
        // similarly named points layer that must not be used for temperature.
        val xml = """
            <WMS_Capabilities>
              <Layer><Name>ndfd.conus.temp.points</Name>
                <Title>A & B</Title>
                <Dimension name="vtit">2026-12-30T19:00</Dimension></Layer>
              <Layer><Name>ndfd.conus.temp</Name>
                <Dimension name="season">0</Dimension>
                <Dimension name="vtit">2026-12-30T13:00,2026-12-30T12:00</Dimension></Layer>
              <Layer><Name>ndfd.conus.sky</Name>
                <Dimension name="vtit">2026-12-30T12:00</Dimension></Layer>
              <Layer><Name>ndfd.conus.wspd</Name>
                <Dimension name="vtit">2026-12-30T12:00</Dimension></Layer>
            </WMS_Capabilities>
        """.trimIndent()
        val temp = WeatherLayerCatalog.forecastFrameSeries(xml, WeatherOverlay.TEMP, now).single()
        temp.map { it.timeMillis } shouldBe listOf(now, now + 3_600_000L)
        temp.all { it.tileUrl.contains("LAYERS=ndfd.conus.temp&") && it.tileUrl.contains("VTIT=2026-12-30T") } shouldBe true
        WeatherLayerCatalog.forecastFrameSeries(xml, WeatherOverlay.CLOUDS, now).single().single().tileUrl.contains("ndfd.conus.sky") shouldBe true
        WeatherLayerCatalog.forecastFrameSeries(xml, WeatherOverlay.WIND, now).single().single().tileUrl.contains("ndfd.conus.wspd") shouldBe true
    }

    @Test
    fun supportsNamespacedExtentAndNativeForecastIntervals() {
        val xml = """
            <wms:Layer>
              <wms:Name>ndfd.conus.sky</wms:Name>
              <wms:Extent name='vtit'>2026-12-30T12:00/2026-12-30T18:00/PT3H</wms:Extent>
            </wms:Layer>
        """.trimIndent()
        val frames = WeatherLayerCatalog.forecastFrameSeries(xml, WeatherOverlay.CLOUDS, now).single()
        frames.map { it.timeMillis } shouldBe listOf(now, now + 3 * 3_600_000L, now + 6 * 3_600_000L)
        frames.all { it.kind == WeatherFrameKind.FORECAST && it.timelineMillis == it.timeMillis } shouldBe true
    }

    @Test
    fun triesWindBarbsAndMetricPointsAtTheirOwnAdvertisedTimes() {
        val xml = """
            <WMS_Capabilities>
              <Layer>
                <Layer><Name>ndfd.conus.wspd</Name>
                  <Dimension name="vtit">2026-12-30T12:00</Dimension></Layer>
                <Layer><Name>ndfd.conus.windspd.gridbarbs</Name>
                  <Dimension name="vtit">2026-12-30T13:00</Dimension></Layer>
                <Layer><Dimension name="vtit">2026-12-30T15:00</Dimension>
                  <Layer><Name>ndfd.conus.windspd.points.metric</Name></Layer>
                </Layer>
                <Layer><Name>ndfd.conus.wgust</Name>
                  <Dimension name="vtit">2026-12-30T16:00</Dimension></Layer>
              </Layer>
            </WMS_Capabilities>
        """.trimIndent()
        val series = WeatherLayerCatalog.forecastFrameSeries(xml, WeatherOverlay.WIND, now)
        val names = listOf("wspd", "windspd.gridbarbs", "windspd.points.metric")
        series.map { it.single().timeMillis } shouldBe listOf(now, now + 3_600_000L, now + 3 * 3_600_000L)
        series.zip(names).all { (frames, name) ->
            frames.single().tileUrl.contains("LAYERS=ndfd.conus.$name&")
        } shouldBe true
    }

    @Test
    fun neverBorrowsValidTimesFromAdjacentOrIncorrectFields() {
        val xml = """
            <Layer><Name>ndfd.conus.temp</Name>
                <Dimension name='season'>0</Dimension></Layer>
            <Layer><Name>ndfd.conus.temp.points</Name>
                <Dimension name='vtit'>2026-12-30T12:00</Dimension></Layer>
        """.trimIndent()
        WeatherLayerCatalog.ndfdLayerFromText(xml, WeatherOverlay.TEMP) shouldBe null
    }

    @Test
    fun geoMetTemperatureRequestsPublishedTimesWithInterpolation() {
        val xml = """
            <WMS_Capabilities><Capability><Layer>
              <Dimension name="reference_time" default="2026-12-30T00:00:00Z">2026-12-30T00:00:00Z</Dimension>
              <Layer><Name>GDPS_15km_AirTemp_2m</Name>
                <Dimension name="time">2026-12-30T06:00:00Z/2026-12-30T18:00:00Z/PT3H</Dimension>
              </Layer>
            </Layer></Capability></WMS_Capabilities>
        """.trimIndent()
        val frames = WeatherLayerCatalog.geometTemperatureFrames(xml, now)
        frames.map { it.timeMillis } shouldBe listOf(now - 10_800_000L, now, now + 10_800_000L, now + 21_600_000L)
        frames.all {
            it.tileUrl.startsWith("https://geo.weather.gc.ca/geomet?") &&
                it.tileUrl.contains("LAYERS=GDPS_15km_AirTemp_2m") &&
                it.tileUrl.contains("DIM_REFERENCE_TIME=2026-12-30T00%3A00%3A00Z") &&
                it.tileUrl.contains("INTERPOLATION=TRUE") && !it.tileUrl.contains("SEASON") &&
                it.source.contains("Canada")
        } shouldBe true
        frames[1].tileUrl.contains("&TIME=2026-12-30T12%3A00%3A00Z") shouldBe true
    }

}
