package org.breezyweather.sources.openmeteo

import android.content.Context
import android.util.AtomicFile
import breezyweather.domain.location.model.Location
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.ceil
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject

/**
 * On-demand history is deliberately separate from forecast refresh and weather DB.
 * Both services are public Open-Meteo endpoints, for personal non-commercial use.
 * Archive data approximates past weather, not observations from the selected point.
 */
object RainshineHistoryRepository {
    const val NORMALS_ATTRIBUTION = "Open-Meteo (CC BY 4.0) • ERA5 / ERA5-Land, 1991–2020 (provider daily boundaries)"
    val earliestDate: LocalDate = LocalDate.of(1940, 1, 1)
    private val ifsStart = LocalDate.of(2017, 1, 1)
    private val eraLandStart = LocalDate.of(1950, 1, 1)
    private const val ARCHIVE_HOST = "archive-api.open-meteo.com"
    private const val FORECAST_HOST = "api.open-meteo.com"
    private const val CACHE_VERSION = "v1"
    private const val MAX_RESPONSE_BYTES = 4 * 1024 * 1024
    private const val HOUR_SECONDS = 3600L
    private const val NORMAL_BATCH_MIN_INTERVAL = 35_000L
    private const val NORMAL_DAILY_BUDGET = 4_000
    private val rangeMutex = Mutex()
    private val cacheLock = Any()
    private val normalMutex = Mutex()
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .callTimeout(120, TimeUnit.SECONDS)
        .build()
    private const val HOURLY_FIELDS = "temperature_2m,apparent_temperature,precipitation,rain,snowfall," +
        "weather_code,is_day,wind_speed_10m,wind_direction_10m,wind_gusts_10m"
    private const val NORMAL_FIELDS = "temperature_2m_max,temperature_2m_min,precipitation_sum"
    private const val NORMAL_WIND_FIELD = "wind_speed_10m_mean"

    private data class Payload(val label: String, val data: JSONObject)
    private class HttpError(val status: Int, detail: String) : IOException("History HTTP $status: $detail")

    /**
     * Fetch up to 31 local dates including completed hours today if requested.
     * Future dates are excluded; today's daily aggregate is not returned.
     * A single request/cache feeds both daily and hourly cards. If the model lacks
     * recent samples, try archived forecasts but never use a time beyond now.
     */
    suspend fun loadRange(
        context: Context,
        location: Location,
        start: LocalDate,
        endInclusive: LocalDate,
    ): RainshineHistoryRange = withContext(Dispatchers.IO) {
        require(!endInclusive.isBefore(start) && ChronoUnit.DAYS.between(start, endInclusive) <= 30) {
            "History windows can cover at most 31 days"
        }
        val zone = location.timeZone.toZoneId()
        val now = ZonedDateTime.now(zone)
        val today = now.toLocalDate()
        val first = maxOf(start, earliestDate)
        val last = minOf(endInclusive, today)
        if (last.isBefore(first)) {
            return@withContext RainshineHistoryRange(emptyList(), emptyList(), "Open-Meteo (CC BY 4.0)", true)
        }
        val from = first.atStartOfDay(zone).toInstant()
        val until = minOf(last.plusDays(1).atStartOfDay(zone).toInstant(), now.truncatedTo(ChronoUnit.HOURS).toInstant())
        rangeMutex.withLock {
            val locationKey = key(location)
            val file = File(context.cacheDir, "rainshine-history-$CACHE_VERSION/$locationKey-$first-$last.json")
            val cached = readPayloads(file)
            val freshnessMillis = if (last >= today.minusDays(7)) 20 * 60_000L else 7 * 24 * 60 * 60_000L
            val age = System.currentTimeMillis() - file.lastModified()
            if (cached.isNotEmpty() && age in 0L..freshnessMillis) {
                return@withLock rangeFrom(cached, first, last, today, zone, from, until)
            }

            // Padding preserves the preceding-hour bucket crossing midnight and DST.
            val paddedStart = maxOf(first.minusDays(1), earliestDate)
            val paddedEnd = minOf(last.plusDays(1), today)
            val model = when {
                paddedStart >= ifsStart -> "ecmwf_ifs"
                paddedStart >= eraLandStart -> "era5_seamless"
                else -> "era5"
            }
            val payloads = mutableListOf<Payload>()
            var lastFailure: Exception? = null

            suspend fun tryFetch(host: String, modelName: String?, a: LocalDate, b: LocalDate, label: String) {
                if (b < a) return
                try {
                    val result = getJson(
                        historyUrl(host, location, a, b, modelName, hourly = true)
                    )
                    if (readHours(result).any { it.temperature != null || it.precipitation != null || it.windSpeed != null }) {
                        payloads.add(Payload(label, result))
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    lastFailure = e
                }
            }

            val modelLabel = if (model == "ecmwf_ifs") "ECMWF IFS historical model" else
                if (model == "era5") "ERA5 reanalysis" else "ERA5 / ERA5-Land reanalysis"
            tryFetch(ARCHIVE_HOST, model, paddedStart, paddedEnd, modelLabel)

            fun incomplete(end: Instant = until): Boolean {
                if (end <= from) return false
                val rows = archiveIntervals(payloads.flatMap { readHours(it.data) }, from, end)
                val expected = Duration.between(from, end).seconds / HOUR_SECONDS
                return rows.size.toLong() < expected || rows.any {
                    it.temperature == null || it.precipitation == null || it.windSpeed == null
                }
            }

            // ERA5 generally lags five days. Use only the stable older part if the
            // newer IFS archive fails or is missing coverage.
            val stableEnd = minOf(until, today.minusDays(5).atStartOfDay(zone).toInstant())
            if (incomplete(stableEnd) && model == "ecmwf_ifs" && paddedStart < today.minusDays(5)) {
                tryFetch(
                    ARCHIVE_HOST, "era5_seamless", paddedStart,
                    minOf(paddedEnd, today.minusDays(5)), "ERA5 / ERA5-Land reanalysis"
                )
            }

            // The live API supports recent past data. Explicit dates bound the
            // fallback; response values at and beyond now are always excluded.
            if (incomplete() && paddedEnd >= today.minusDays(91)) {
                tryFetch(
                    FORECAST_HOST, null, maxOf(paddedStart, today.minusDays(91)), paddedEnd,
                    "archived model forecasts"
                )
            }

            if (payloads.isEmpty()) {
                if (cached.isNotEmpty()) {
                    return@withLock rangeFrom(cached, first, last, today, zone, from, until)
                }
                throw lastFailure ?: IOException("No history for this location and date")
            }

            // For an older partially unavailable day, retain already-known data
            // rather than replace the entire window with a sparser response.
            if (incomplete()) payloads.addAll(cached)
            writePayloads(file, payloads)
            // Old date-picker windows are cheap to refetch and must not grow the disk cache without bound.
            file.parentFile?.listFiles()?.filter { it.extension == "json" && it != file }
                ?.sortedByDescending { it.lastModified() }?.drop(31)?.forEach { it.delete() }
            rangeFrom(payloads, first, last, today, zone, from, until)
        }
    }

    private fun rangeFrom(
        payloads: List<Payload>,
        first: LocalDate,
        last: LocalDate,
        today: LocalDate,
        zone: java.time.ZoneId,
        from: Instant,
        until: Instant,
    ): RainshineHistoryRange {
        val rows = archiveIntervals(payloads.flatMap { readHours(it.data) }, from, until)
            .filter { it.temperature != null || it.precipitation != null || it.windSpeed != null || it.code != null }
        val daily = generateSequence(first) { it.plusDays(1) }
            .takeWhile { it <= last && it < today }
            .mapNotNull { historyDaily(it, zone, rows) }.toList()
        val expected = Duration.between(from, until).seconds / HOUR_SECONDS
        return RainshineHistoryRange(
            daily = daily,
            hourly = rows.map { it.toHourly(zone) },
            attribution = "Open-Meteo (CC BY 4.0) • " + payloads.map { it.label }.distinct().joinToString(" / "),
            hasGaps = rows.size.toLong() < expected || rows.any {
                it.temperature == null || it.precipitation == null || it.windSpeed == null
            },
        )
    }

    /** Read the permanent, final 12-value cache without making a provider request. */
    suspend fun cachedNormals(context: Context, location: Location): List<RainshineMonthlyNormal>? =
        withContext(Dispatchers.IO) { readNormals(normalsFile(context, location)) }

    /**
     * Explicitly invoked for a cache miss. Three resumable ten-year batches are
     * ~261 weighted calls each under Open-Meteo's duration-based accounting.
     * Start batches at least 35 seconds apart (including across restarts), cap
     * this feature's reserved call-equivalents daily, and cache the final normals.
     * Do not invoke during ordinary forecast/location refresh.
     */
    suspend fun loadNormals(
        context: Context,
        location: Location,
        onProgress: (Int, Int) -> Unit = { _, _ -> },
    ): List<RainshineMonthlyNormal> = withContext(Dispatchers.IO) {
        normalMutex.withLock {
            val finalFile = normalsFile(context, location)
            readNormals(finalFile)?.let { return@withLock it }
            val chunks = mutableListOf<RainshineNormalMonth>()
            val batches = listOf(1991, 2001, 2011)
            val offset = location.timeZone.getOffset(System.currentTimeMillis()) / 1000
            onProgress(0, batches.size)
            for ((index, year) in batches.withIndex()) {
                val chunkFile = File(finalFile.parentFile, "chunk-${key(location)}-$offset-$year.json")
                val cached = readNormalMonths(chunkFile)?.takeIf {
                    it.size == 120 && it.all { month -> month.year in year..year + 9 }
                }
                if (cached != null) {
                    chunks.addAll(cached)
                } else {
                    val from = LocalDate.of(year, 1, 1)
                    val to = LocalDate.of(year + 9, 12, 31)
                    val weight = ceil((ChronoUnit.DAYS.between(from, to) + 1) / 14.0).toInt() + 3
                    suspend fun fetch(fields: String): JSONObject {
                        reserveNormalCall(context, weight)
                        return getJson(historyUrl(
                            ARCHIVE_HOST, location, from, to, "era5_seamless", hourly = false, daily = fields
                        ))
                    }
                    val data = try {
                        fetch("$NORMAL_FIELDS,$NORMAL_WIND_FIELD")
                    } catch (error: HttpError) {
                        // Main archive schema supports daily mean wind; older server
                        // versions may reject the optional field. Preserve other metrics.
                        if (error.status == 400 && error.message.orEmpty().contains(NORMAL_WIND_FIELD, ignoreCase = true)) {
                            fetch(NORMAL_FIELDS)
                        } else throw error
                    }
                    val responseOffset = data.optInt("utc_offset_seconds", Int.MIN_VALUE)
                    if (responseOffset != offset) {
                        throw IOException("Historical daily timezone changed. Retry to use a consistent baseline.")
                    }
                    val months = aggregateNormalMonths(readNormalDays(data))
                    if (months.size != 120 || months.none { it.high != null || it.low != null || it.precipitation != null }) {
                        throw IOException("Incomplete climate archive for $year–${year + 9}; retry to resume.")
                    }
                    writeNormalMonths(chunkFile, months)
                    chunks.addAll(months)
                }
                onProgress(index + 1, batches.size)
            }
            val result = aggregateClimateNormals(chunks)
            if (result.none { it.highCelsius != null || it.lowCelsius != null || it.precipitationMillimeters != null }) {
                throw IOException("No complete monthly baseline available")
            }
            writeNormals(finalFile, result)
            // A finished baseline only needs the twelve final values, not its interim batches.
            finalFile.parentFile?.listFiles()?.filter { it.name.startsWith("chunk-${key(location)}-") }
                ?.forEach { it.delete() }
            result
        }
    }

    private fun normalsFile(context: Context, location: Location): File =
        File(context.filesDir, "rainshine-normals-$CACHE_VERSION/${key(location)}.json")

    private suspend fun reserveNormalCall(context: Context, weight: Int) {
        val settings = context.getSharedPreferences("rainshine-normal-rate-$CACHE_VERSION", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val previous = settings.getLong("last", 0)
        val elapsed = now - previous
        if (elapsed < 0) delay(NORMAL_BATCH_MIN_INTERVAL)
        else if (elapsed < NORMAL_BATCH_MIN_INTERVAL) delay(NORMAL_BATCH_MIN_INTERVAL - elapsed)
        val today = LocalDate.now(ZoneOffset.UTC).toString()
        val used = if (settings.getString("day", null) == today) settings.getInt("used", 0) else 0
        if (used + weight > NORMAL_DAILY_BUDGET) {
            throw IOException("Daily climate download budget reached. Try again tomorrow; completed batches are saved.")
        }
        // Reserve before starting; failures/cancellations may already count toward usage.
        if (!settings.edit().putString("day", today).putInt("used", used + weight)
                .putLong("last", System.currentTimeMillis()).commit()
        ) throw IOException("Could not save climate download budget")
    }

    private fun key(location: Location): String {
        val raw = String.format(Locale.US, "%.4f;%.4f;%s", location.latitude, location.longitude, location.timeZone.id)
        return MessageDigest.getInstance("SHA-256").digest(raw.toByteArray()).joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    private fun historyUrl(
        host: String,
        location: Location,
        from: LocalDate,
        to: LocalDate,
        model: String?,
        hourly: Boolean,
        daily: String = "",
    ): HttpUrl {
        val builder = HttpUrl.Builder()
            .scheme("https").host(host)
            .addPathSegment("v1").addPathSegment(if (host == ARCHIVE_HOST) "archive" else "forecast")
            .addQueryParameter("latitude", location.latitude.toString())
            .addQueryParameter("longitude", location.longitude.toString())
            .addQueryParameter("start_date", from.toString())
            .addQueryParameter("end_date", to.toString())
            .addQueryParameter("timezone", location.timeZone.id)
            .addQueryParameter("temperature_unit", "celsius")
            .addQueryParameter("precipitation_unit", "mm")
            .addQueryParameter("wind_speed_unit", "ms")
        if (model != null) builder.addQueryParameter("models", model)
        if (hourly) {
            builder.addQueryParameter("timeformat", "unixtime")
            builder.addQueryParameter("hourly", HOURLY_FIELDS)
        } else {
            builder.addQueryParameter("timeformat", "iso8601")
            builder.addQueryParameter("daily", daily)
        }
        return builder.build()
    }

    private suspend fun getJson(url: HttpUrl): JSONObject = suspendCancellableCoroutine { continuation ->
        val call = http.newCall(Request.Builder().url(url).header("Accept", "application/json").build())
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) continuation.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                try {
                    val result = response.use {
                        val body = response.body ?: throw IOException("Empty history data")
                        if (body.contentLength() > MAX_RESPONSE_BYTES) throw IOException("History response too large")
                        val source = body.source()
                        // request(n) only buffers at most n bytes plus a segment; do
                        // not accept unbounded responses even without Content-Length.
                        if (source.request(MAX_RESPONSE_BYTES.toLong() + 1)) throw IOException("History response too large")
                        val content = source.readUtf8()
                        if (!response.isSuccessful) {
                            val detail = runCatching { JSONObject(content).optString("reason") }.getOrDefault("")
                            throw HttpError(response.code, detail.take(400))
                        }
                        JSONObject(content)
                    }
                    if (continuation.isActive) continuation.resume(result)
                } catch (e: Exception) {
                    if (continuation.isActive) continuation.resumeWithException(e)
                }
            }
        })
    }

    private fun JSONObject.number(name: String, index: Int): Double? =
        optJSONArray(name)?.optDouble(index)?.takeIf { it.isFinite() }

    private fun readHours(data: JSONObject): List<RainshineArchiveHour> {
        val hourly = data.optJSONObject("hourly") ?: return emptyList()
        val times = hourly.optJSONArray("time") ?: return emptyList()
        return (0 until times.length()).mapNotNull { i ->
            val epoch = times.optLong(i, Long.MIN_VALUE)
            if (epoch == Long.MIN_VALUE) null else RainshineArchiveHour(
                epochSeconds = epoch,
                temperature = hourly.number("temperature_2m", i),
                apparent = hourly.number("apparent_temperature", i),
                precipitation = hourly.number("precipitation", i)?.takeIf { it >= 0 },
                rain = hourly.number("rain", i)?.takeIf { it >= 0 },
                snow = hourly.number("snowfall", i)?.takeIf { it >= 0 },
                code = hourly.number("weather_code", i)?.toInt(),
                isDay = hourly.number("is_day", i)?.let { it != 0.0 },
                windSpeed = hourly.number("wind_speed_10m", i)?.takeIf { it >= 0 },
                windDirection = hourly.number("wind_direction_10m", i),
                gusts = hourly.number("wind_gusts_10m", i)?.takeIf { it >= 0 },
            )
        }
    }

    private fun readNormalDays(data: JSONObject): List<RainshineNormalDay> {
        val daily = data.optJSONObject("daily") ?: return emptyList()
        val times = daily.optJSONArray("time") ?: return emptyList()
        return (0 until times.length()).mapNotNull { i ->
            val date = runCatching { LocalDate.parse(times.getString(i)) }.getOrNull() ?: return@mapNotNull null
            RainshineNormalDay(
                date,
                daily.number("temperature_2m_max", i),
                daily.number("temperature_2m_min", i),
                daily.number("precipitation_sum", i)?.takeIf { it >= 0 },
                daily.number(NORMAL_WIND_FIELD, i)?.takeIf { it >= 0 },
            )
        }
    }

    private fun readArray(file: File): JSONArray? = synchronized(cacheLock) {
        runCatching { AtomicFile(file).openRead().bufferedReader().use { JSONArray(it.readText()) } }.getOrNull()
    }

    private fun writeArray(file: File, array: JSONArray) = synchronized(cacheLock) {
        file.parentFile?.mkdirs()
        val atomic = AtomicFile(file)
        val stream = atomic.startWrite()
        try {
            stream.write(array.toString().toByteArray(Charsets.UTF_8))
            atomic.finishWrite(stream)
        } catch (error: Exception) {
            atomic.failWrite(stream)
            throw error
        }
    }

    private fun readPayloads(file: File): List<Payload> = runCatching {
        val contents = readArray(file) ?: return emptyList()
        (0 until contents.length()).map {
            val obj = contents.getJSONObject(it)
            Payload(obj.getString("label"), obj.getJSONObject("data"))
        }
    }.getOrDefault(emptyList())

    private fun writePayloads(file: File, payloads: List<Payload>) {
        // Cache failure should not hide otherwise usable historical data.
        runCatching {
            writeArray(file, JSONArray().apply {
                payloads.take(6).forEach {
                    put(JSONObject().put("label", it.label).put("data", it.data))
                }
            })
        }
    }

    private fun JSONObject.field(name: String): Double? = optDouble(name).takeIf { it.isFinite() }

    private fun monthObject(
        month: Int, high: Double?, low: Double?, precipitation: Double?, wind: Double?,
    ): JSONObject = JSONObject().put("month", month)
        .put("high", high ?: JSONObject.NULL)
        .put("low", low ?: JSONObject.NULL)
        .put("precipitation", precipitation ?: JSONObject.NULL)
        .put("wind", wind ?: JSONObject.NULL)

    private fun readNormalMonths(file: File): List<RainshineNormalMonth>? = runCatching {
        val contents = readArray(file) ?: return null
        (0 until contents.length()).map {
            val m = contents.getJSONObject(it)
            RainshineNormalMonth(m.getInt("year"), m.getInt("month"), m.field("high"), m.field("low"),
                m.field("precipitation"), m.field("wind"))
        }
    }.getOrNull()

    private fun writeNormalMonths(file: File, months: List<RainshineNormalMonth>) {
        writeArray(file, JSONArray().apply {
            months.forEach { put(monthObject(it.month, it.high, it.low, it.precipitation, it.wind).put("year", it.year)) }
        })
    }

    private fun readNormals(file: File): List<RainshineMonthlyNormal>? = runCatching {
        val contents = readArray(file) ?: return null
        (0 until contents.length()).map {
            val m = contents.getJSONObject(it)
            RainshineMonthlyNormal(m.getInt("month"), m.field("high"), m.field("low"),
                m.field("precipitation"), m.field("wind"))
        }.takeIf { list -> list.map { it.month } == (1..12).toList() }
    }.getOrNull()

    private fun writeNormals(file: File, months: List<RainshineMonthlyNormal>) {
        writeArray(file, JSONArray().apply {
            months.forEach { put(monthObject(it.month, it.highCelsius, it.lowCelsius, it.precipitationMillimeters, it.windMetersPerSecond)) }
        })
    }
}
