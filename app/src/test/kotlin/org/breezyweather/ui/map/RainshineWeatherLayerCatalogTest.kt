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
        val temp = WeatherLayerCatalog.forecastFrames(xml, WeatherOverlay.TEMP, now)
        temp.map { it.timeMillis } shouldBe listOf(now, now + 3_600_000L)
        temp.all { it.tileUrl.contains("LAYERS=ndfd.conus.temp&") && it.tileUrl.contains("VTIT=2026-12-30T") } shouldBe true
        WeatherLayerCatalog.forecastFrames(xml, WeatherOverlay.CLOUDS, now).single().tileUrl.contains("ndfd.conus.sky") shouldBe true
        WeatherLayerCatalog.forecastFrames(xml, WeatherOverlay.WIND, now).single().tileUrl.contains("ndfd.conus.wspd") shouldBe true
    }

    @Test
    fun supportsNamespacedExtentAndNativeForecastIntervals() {
        val xml = """
            <wms:Layer>
              <wms:Name>ndfd.conus.sky</wms:Name>
              <wms:Extent name='vtit'>2026-12-30T12:00/2026-12-30T18:00/PT3H</wms:Extent>
            </wms:Layer>
        """.trimIndent()
        val frames = WeatherLayerCatalog.forecastFrames(xml, WeatherOverlay.CLOUDS, now)
        frames.map { it.timeMillis } shouldBe listOf(now, now + 3 * 3_600_000L, now + 6 * 3_600_000L)
        frames.all { it.kind == WeatherFrameKind.FORECAST && it.timelineMillis == it.timeMillis } shouldBe true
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
}
