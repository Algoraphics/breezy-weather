/*
 * Rainshine regional temperature pilot. Part of the LGPL-3.0 Breezy Weather fork.
 */
package org.breezyweather.ui.map

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.util.AtomicFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONException
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.geometry.LatLngQuad
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

internal data class RegionalTemperatureImage(val pixels: Bitmap, val area: LatLngQuad, val version: Long)

/** A bounded central Bay Area pilot using a single free RRFS request for all available hours. */
internal object BayAreaTemperature {
    private const val SIZE = 13
    private const val COUNT = SIZE * SIZE
    private const val NORTH = 37.932
    private const val SOUTH = 37.608
    private const val WEST = -122.624
    private const val EAST = -122.216
    private const val LAT_STEP = 0.027
    private const val LON_STEP = 0.034
    private const val HOUR = 3_600_000L
    private const val MAX_BODY = 512_000L
    private const val CACHE_NAME = "rainshine-bay-temperature-v1"
    private const val LAST_REQUEST = "last-request"

    private val area = LatLngQuad(
        LatLng(NORTH + LAT_STEP / 2, WEST - LON_STEP / 2),
        LatLng(NORTH + LAT_STEP / 2, EAST + LON_STEP / 2),
        LatLng(SOUTH - LAT_STEP / 2, EAST + LON_STEP / 2),
        LatLng(SOUTH - LAT_STEP / 2, WEST - LON_STEP / 2)
    )
    private val mutex = Mutex()
    private val client = OkHttpClient.Builder().callTimeout(18, TimeUnit.SECONDS).build()
    private val url = HttpUrl.Builder().scheme("https").host("api.open-meteo.com").addPathSegments("v1/gfs")
        .addQueryParameter("latitude", (0 until COUNT).joinToString(",") {
            String.format(Locale.US, "%.3f", NORTH - it / SIZE * LAT_STEP)
        })
        .addQueryParameter("longitude", (0 until COUNT).joinToString(",") {
            String.format(Locale.US, "%.3f", WEST + it % SIZE * LON_STEP)
        })
        .addQueryParameter("models", "ncep_rrfs_conus")
        .addQueryParameter("hourly", "temperature_2m")
        .addQueryParameter("forecast_hours", "24")
        .addQueryParameter("past_hours", "3")
        .addQueryParameter("timeformat", "unixtime")
        .addQueryParameter("timezone", "GMT")
        .addQueryParameter("cell_selection", "nearest")
        .addQueryParameter("elevation", List(COUNT) { "nan" }.joinToString(","))
        .build()

    private data class SampledForecast(val fetchedAt: Long, val frames: List<WeatherMapFrame>)

    private var restored = false
    private var cached: SampledForecast? = null

    fun covers(bounds: LatLngBounds): Boolean =
        bounds.latitudeSouth >= SOUTH && bounds.latitudeNorth <= NORTH &&
            bounds.longitudeWest >= WEST && bounds.longitudeEast <= EAST

    suspend fun frames(context: Context, now: Long): List<WeatherMapFrame> = withContext(Dispatchers.IO) {
        mutex.withLock {
            val file = AtomicFile(File(context.cacheDir, "$CACHE_NAME.json"))
            if (!restored) {
                restored = true
                val modified = file.baseFile.lastModified()
                if (now - modified in 0L until 3 * HOUR && file.baseFile.length() in 1L..MAX_BODY) {
                    cached = runCatching { parse(file.readFully().decodeToString(), modified) }.getOrNull()
                }
            }

            val prefs = context.getSharedPreferences(CACHE_NAME, Context.MODE_PRIVATE)
            // At most one request for 169 locations per hour, including after a restart.
            val lastRequest = prefs.getLong(LAST_REQUEST, 0L)
            if (now - lastRequest !in 0L until HOUR && prefs.edit().putLong(LAST_REQUEST, now).commit()) {
                try {
                    val raw = fetch()
                    val forecast = parse(raw, now)
                    if (forecast.frames.isNotEmpty()) {
                        cached = forecast
                        runCatching {
                            val stream = file.startWrite()
                            try {
                                stream.write(raw.encodeToByteArray())
                                file.finishWrite(stream)
                            } catch (e: IOException) {
                                file.failWrite(stream)
                                throw e
                            }
                        }
                    }
                } catch (_: IOException) {
                    // Keep a recent grid if the provider is temporarily unavailable.
                } catch (_: JSONException) {
                    // Unexpected response formats fall back to the wider map.
                } catch (_: IllegalArgumentException) {
                    // Incomplete or misaligned forecast grids fall back to GeoMet.
                }
            }

            cached?.takeIf { now - it.fetchedAt in 0L until 3 * HOUR }
                ?.frames?.filter { frame -> frame.timeMillis?.let { it >= now - 3 * HOUR } == true }
                ?.takeIf { frames -> frames.any { frame -> frame.timeMillis?.let { it >= now } == true } }
                .orEmpty()
        }
    }

    private fun fetch(): String {
        val request = Request.Builder().url(url)
            .header("User-Agent", "Rainshine Weather (personal Android forecast map)").build()
        return client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("RRFS HTTP ${response.code}")
            val source = response.body?.source() ?: throw IOException("Missing RRFS body")
            if (source.request(MAX_BODY + 1)) throw IOException("Oversize RRFS response")
            source.readUtf8()
        }
    }

    private fun parse(raw: String, fetchedAt: Long): SampledForecast {
        val rows = JSONArray(raw)
        require(rows.length() == COUNT) { "RRFS grid has the wrong number of locations" }
        val firstHours = rows.getJSONObject(0).getJSONObject("hourly").getJSONArray("time")
        require(firstHours.length() in 2..48) { "Invalid RRFS forecast timeline" }
        val times = LongArray(firstHours.length()) { firstHours.getLong(it) * 1000L }
        require((1 until times.size).all { times[it] - times[it - 1] == HOUR }) { "Unexpected RRFS forecast cadence" }
        val values = (0 until COUNT).map { point ->
            val hourly = rows.getJSONObject(point).getJSONObject("hourly")
            val hours = hourly.getJSONArray("time")
            val temperatures = hourly.getJSONArray("temperature_2m")
            require(hours.length() == times.size && temperatures.length() == times.size &&
                times.indices.all { hours.optLong(it) * 1000L == times[it] }) { "Misaligned RRFS forecast grid" }
            temperatures
        }
        val frames = times.indices.mapNotNull { hour ->
            val temperatures = DoubleArray(COUNT) { point -> values[point].optDouble(hour) }
            if (temperatures.count { it in -100.0..70.0 } < COUNT * 0.9) return@mapNotNull null
            val pixels = IntArray(COUNT) { point -> temperatureColor(temperatures[point]) }
            val bitmap = Bitmap.createBitmap(pixels, SIZE, SIZE, Bitmap.Config.ARGB_8888)
            WeatherMapFrame(
                timeMillis = times[hour],
                tileUrl = "",
                kind = WeatherFrameKind.FORECAST,
                source = "NOAA RRFS 3 km · Open-Meteo",
                legendUrl = null,
                infoUrl = "https://open-meteo.com/en/docs/gfs-api",
                opacity = 0.68f,
                regionalTemperature = RegionalTemperatureImage(bitmap, area, fetchedAt)
            )
        }
        return SampledForecast(fetchedAt, frames)
    }

    private val colorStops = listOf(
        -10.0 to 0xff594b9f.toInt(),
        0.0 to 0xff486ecc.toInt(),
        8.0 to 0xff46a9bb.toInt(),
        14.0 to 0xff80bd69.toInt(),
        20.0 to 0xffe3cb56.toInt(),
        26.0 to 0xffed943f.toInt(),
        33.0 to 0xffce483c.toInt(),
        42.0 to 0xff963650.toInt()
    )

    private fun temperatureColor(temperature: Double): Int {
        if (temperature !in -100.0..70.0) return Color.TRANSPARENT
        if (temperature <= colorStops.first().first) return colorStops.first().second
        val right = colorStops.indexOfFirst { temperature <= it.first }
        if (right < 0) return colorStops.last().second
        val (low, lowColor) = colorStops[right - 1]
        val (high, highColor) = colorStops[right]
        val fraction = (temperature - low) / (high - low)
        fun mix(a: Int, b: Int) = (a + (b - a) * fraction).roundToInt()
        return Color.rgb(
            mix(Color.red(lowColor), Color.red(highColor)),
            mix(Color.green(lowColor), Color.green(highColor)),
            mix(Color.blue(lowColor), Color.blue(highColor))
        )
    }
}
