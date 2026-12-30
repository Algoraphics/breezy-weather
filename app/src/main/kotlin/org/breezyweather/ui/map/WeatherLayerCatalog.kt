/*
 * Rainshine weather overlays. Part of the LGPL-3.0 Breezy Weather fork.
 * NWS open GIS services and the Iowa Environmental Mesonet public HRRR tiles.
 */
package org.breezyweather.ui.map

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import org.w3c.dom.Element
import java.io.StringReader
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit
import javax.xml.parsers.DocumentBuilderFactory
import org.xml.sax.InputSource
import kotlin.math.abs

internal enum class WeatherOverlay { NONE, RADAR, CLOUDS, TEMP, WIND }

internal enum class WeatherFrameKind { OBSERVED, FORECAST }

internal data class WeatherMapFrame(
    val timeMillis: Long?,
    val tileUrl: String,
    val kind: WeatherFrameKind,
    val source: String,
    val legendUrl: String?,
    val infoUrl: String,
    val opacity: Float = 0.7f,
    val maxZoom: Float = 8f,
    val timelineMillis: Long? = timeMillis,
)

internal data class WeatherServiceLayer(
    val name: String,
    val title: String,
    val timeDimension: String?,
    val dates: List<String>,
    val legendUrl: String?,
)

internal object WeatherLayerCatalog {
    private const val NDFD_ENDPOINT = "https://digital.weather.gov/ndfd/wms"
    private const val NDFD_REGIONAL = "https://digital.weather.gov/ndfd.conus/wms"
    private const val RADAR_ENDPOINT = "https://opengeo.ncep.noaa.gov/geoserver/conus/conus_bref_qcd/ows"
    private const val HRRR_METADATA = "https://mesonet.agron.iastate.edu/data/gis/images/4326/hrrr/refd_1080.json"
    private const val HOUR = 3_600_000L
    private const val MINUTE = 60_000L
    const val WEST = -130f
    const val SOUTH = 20f
    const val EAST = -60f
    const val NORTH = 55f

    @Volatile private var ndfdCache: Pair<Long, String>? = null
    @Volatile private var ndfdRegionalCache: Pair<Long, String>? = null
    private val client = OkHttpClient.Builder()
        .callTimeout(15, TimeUnit.SECONDS)
        .build()

    private fun getText(url: String): String {
        val request = Request.Builder().url(url)
            .header("User-Agent", "Rainshine Weather (personal Android forecast map)")
            .build()
        return client.newCall(request).execute().use { response ->
            check(response.isSuccessful) { "Weather layer metadata HTTP ${response.code}" }
            val body = response.body ?: error("Missing weather layer metadata")
            check(body.contentLength() <= 15_000_000L || body.contentLength() < 0)
            body.string().also { check(it.length <= 15_000_000) }
        }
    }

    suspend fun frames(overlay: WeatherOverlay, now: Long): List<WeatherMapFrame> = coroutineScope {
        when (overlay) {
            WeatherOverlay.NONE -> emptyList()
            WeatherOverlay.RADAR -> {
                // Either service can be temporarily unavailable. Never label forecast data as observed.
                val observed = async(Dispatchers.IO) {
                    runCatching { verifyFrames(radarFrames(getText(capabilitiesUrl(RADAR_ENDPOINT)), now), now) }.getOrDefault(emptyList())
                }
                val future = async(Dispatchers.IO) {
                    runCatching {
                        val json = JSONObject(getText(HRRR_METADATA))
                        verifyFrames(hrrrFrames(json.getString("model_init_utc"), now), now)
                    }.getOrDefault(emptyList())
                }
                quarterHourFrames(observed.await() + future.await())
            }
            else -> withContext(Dispatchers.IO) {
                loadForecastFrames(overlay, now)
            }
        }
    }

    private fun loadForecastFrames(overlay: WeatherOverlay, now: Long): List<WeatherMapFrame> {
        val errors = mutableListOf<String>()
        // NOAA documents both a regional catalog and the general WMS. Its example
        // uses bare REQUEST=GetCapabilities and the general endpoint for GetMap.
        for (catalogEndpoint in listOf(NDFD_REGIONAL, NDFD_ENDPOINT)) {
            val frames = try {
                val cache = if (catalogEndpoint == NDFD_REGIONAL) ndfdRegionalCache else ndfdCache
                val xml = cache?.takeIf { now - it.first in 0L..(5 * MINUTE) }?.second
                    ?: getText("$catalogEndpoint?REQUEST=GetCapabilities").also {
                        if (catalogEndpoint == NDFD_REGIONAL) ndfdRegionalCache = now to it else ndfdCache = now to it
                    }
                forecastFrames(xml, overlay, now)
            } catch (e: java.io.IOException) {
                errors.add("metadata network error")
                continue
            } catch (e: Exception) {
                errors.add(if (e.message?.startsWith("Weather layer metadata HTTP") == true)
                    e.message.orEmpty() else "metadata could not be read")
                continue
            }
            if (frames.isEmpty()) {
                errors.add("no forecast times in catalog")
                continue
            }
            for (mapEndpoint in listOf(NDFD_ENDPOINT, NDFD_REGIONAL)) {
                val candidate = frames.map { it.copy(tileUrl = it.tileUrl.replace(NDFD_ENDPOINT, mapEndpoint)) }
                try {
                    val verified = verifyFrames(candidate, now)
                    if (verified.isNotEmpty()) return verified
                    errors.add("map response was not a PNG")
                } catch (e: Exception) {
                    errors.add("map request failed")
                }
            }
        }
        error(errors.distinct().joinToString("; ").take(140).ifBlank { "no forecast data" })
    }

    /** Collapse observations into 15-minute timeline buckets, retaining their real
     * acquisition time in timeMillis and using that exact time in the tile request.
     * Forecast providers supply their own time steps: never invent extra frames. */
    internal fun quarterHourFrames(frames: List<WeatherMapFrame>): List<WeatherMapFrame> {
        val step = 15 * MINUTE
        return frames.groupBy { frame ->
            frame.kind to frame.timeMillis?.let { Math.floorDiv(it, step) * step }
        }.map { (key, bucket) ->
            val chosen = bucket.maxByOrNull { it.timeMillis ?: Long.MIN_VALUE }!!
            chosen.copy(timelineMillis = key.second)
        }.sortedBy { it.timelineMillis ?: Long.MIN_VALUE }
    }

    // Check one representative USA tile before advertising a layer as available. This
    // catches HTTP errors or an XML exception returned by a WMS before an empty map
    // might be mistaken for clear skies. Request only one frame, not the timeline.
    private fun verifyFrames(frames: List<WeatherMapFrame>, now: Long): List<WeatherMapFrame> {
        val frame = frames.getOrNull(nowFrameIndex(frames, now)) ?: return emptyList()
        val extent = 20037508.342789244
        val step = 2 * extent / 32.0
        val west = -extent + 7 * step
        val east = west + step
        val north = extent - 12 * step
        val south = north - step
        val probe = frame.tileUrl
            .replace("{bbox-epsg-3857}", "$west,$south,$east,$north")
            .replace("{z}", "5").replace("{x}", "7").replace("{y}", "12")
        val request = Request.Builder().url(probe)
            .header("User-Agent", "Rainshine Weather (personal Android forecast map)").build()
        val good = client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return@use false
            val source = response.body?.source() ?: return@use false
            if (!source.request(8)) return@use false
            val signature = source.readByteArray(8)
            signature.contentEquals(byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a))
        }
        return if (good) frames else emptyList()
    }

    private fun capabilitiesUrl(endpoint: String) =
        "$endpoint?SERVICE=WMS&VERSION=1.3.0&REQUEST=GetCapabilities"

    // XML input is bounded, and external XML resources are never requested.
    internal fun parseCapabilities(xml: String): List<WeatherServiceLayer> {
        // Some WMS services emit a legacy external DOCTYPE. Strip a simple
        // external-only declaration; reject internal subsets/entities outright.
        require(!xml.contains("<!ENTITY", ignoreCase = true))
        val document = xml.replace(Regex("<!DOCTYPE[^>\\[]*>", RegexOption.IGNORE_CASE), "")
        require(!document.contains("<!DOCTYPE", ignoreCase = true))
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            runCatching { isExpandEntityReferences = false }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        }
        val builder = factory.newDocumentBuilder()
        builder.setEntityResolver { _, _ -> InputSource(StringReader("")) }
        val doc = builder.parse(InputSource(StringReader(document)))
        val namespaced = doc.getElementsByTagNameNS("*", "Layer")
        val nodes = if (namespaced.length > 0) namespaced else doc.getElementsByTagName("Layer")
        return (0 until nodes.length).mapNotNull { index ->
            val node = nodes.item(index) as? Element ?: return@mapNotNull null
            val name = node.child("Name")?.textContent?.trim()?.takeIf { it.isNotBlank() }
                ?: return@mapNotNull null
            val title = node.child("Title")?.textContent?.trim().orEmpty()
            var ancestor: Element? = node
            var dimension: String? = null
            var values = emptyList<String>()
            while (ancestor != null && dimension == null) {
                val candidates = ancestor.elements().filter {
                    (it.localName ?: it.nodeName.substringAfter(':')) in listOf("Dimension", "Extent")
                }
                val time = candidates.firstOrNull {
                    val id = it.getAttribute("name").lowercase()
                    (id == "vtit" || id == "time") && it.textContent.isNotBlank()
                }
                if (time != null) {
                    dimension = time.getAttribute("name").lowercase()
                    values = expandTimes(time.textContent)
                }
                ancestor = ancestor.parentNode as? Element
            }
            val legend = node.child("Style")?.child("LegendURL")?.child("OnlineResource")
                ?.let {
                    it.getAttributeNS("http://www.w3.org/1999/xlink", "href")
                        .ifBlank { it.getAttribute("href") }
                }?.takeIf { safeLegendLink(it) }
            WeatherServiceLayer(name, title, dimension, values, legend)
        }
    }

    private fun Element.elements(): List<Element> =
        (0 until childNodes.length).mapNotNull { childNodes.item(it) as? Element }

    private fun Element.child(name: String): Element? =
        elements().firstOrNull { (it.localName ?: it.nodeName.substringAfter(':')) == name }

    private fun safeLegendLink(url: String): Boolean {
        // Capabilities may advertise a non-HTTPS or unrelated host. Only trust known public providers.
        val uri = runCatching { java.net.URI(url) }.getOrNull() ?: return false
        val host = uri.host?.lowercase() ?: return false
        return uri.scheme == "https" && (host == "weather.gov" || host.endsWith(".weather.gov") ||
            host == "noaa.gov" || host.endsWith(".noaa.gov") || host == "mesonet.agron.iastate.edu")
    }

    internal fun parseTime(input: String): Long? {
        val value = input.trim().replace(' ', 'T')
        return runCatching { Instant.parse(value).toEpochMilli() }.getOrNull()
            ?: runCatching { java.time.OffsetDateTime.parse(value).toInstant().toEpochMilli() }.getOrNull()
            ?: runCatching { LocalDateTime.parse(value).toInstant(ZoneOffset.UTC).toEpochMilli() }.getOrNull()
            ?: runCatching { LocalDate.parse(value).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli() }.getOrNull()
    }

    internal fun expandTimes(raw: String): List<String> {
        val results = mutableListOf<String>()
        for (part in raw.trim().split(',')) {
            val value = part.trim()
            if (value.isEmpty() || results.size >= 1200) continue
            val range = value.split('/')
            if (range.size == 3) {
                val first = parseTime(range[0]) ?: continue
                val last = parseTime(range[1]) ?: continue
                val interval = runCatching { Duration.parse(range[2]).toMillis() }.getOrNull() ?: continue
                if (interval <= 0 || first > last) continue
                var next = first
                while (next <= last && results.size < 1200) {
                    results.add(Instant.ofEpochMilli(next).toString())
                    if (last - next < interval) break
                    next += interval
                }
            } else if (parseTime(value) != null) {
                results.add(value)
            }
        }
        return results.distinctBy { parseTime(it) }.sortedBy { parseTime(it) }
    }

    internal fun forecastLayer(layers: List<WeatherServiceLayer>, overlay: WeatherOverlay): WeatherServiceLayer? {
        val names = when (overlay) {
            WeatherOverlay.CLOUDS -> listOf("sky", "skycover", "cloud", "cloudcover")
            WeatherOverlay.TEMP -> listOf("temp", "temperature")
            WeatherOverlay.WIND -> listOf("wspd", "windspd", "windspeed", "wind")
            else -> return null
        }
        val candidates = layers.filter { it.timeDimension != null && it.dates.isNotEmpty() }
            .filter { it.name.lowercase().contains("conus") }
            .filterNot { layer ->
                val low = layer.name.lowercase()
                listOf("points", "barb", "gust", "direction", "maxt", "mint", "appt", "dew").any { low.contains(it) }
            }
        // Prefer the exact colored field, not point labels or a derived daily extreme.
        return names.firstNotNullOfOrNull { key ->
            candidates.firstOrNull { it.name.lowercase().substringAfterLast('.') == key }
        }
            ?: candidates.firstOrNull { layer ->
                layer.name.lowercase().split('.', ':', '_', '-').any { it in names }
            }
            ?: candidates.firstOrNull {
                val title = it.title.lowercase()
                when (overlay) {
                    WeatherOverlay.CLOUDS -> title.contains("sky cover") || title.contains("cloud cover")
                    WeatherOverlay.TEMP -> title.contains("temperature") && !title.contains("maximum") && !title.contains("minimum") &&
                        !title.contains("apparent") && !title.contains("dew")
                    WeatherOverlay.WIND -> title.contains("wind speed") && !title.contains("direction")
                    else -> false
                }
            }
    }

    private fun encode(s: String) = java.net.URLEncoder.encode(s, "UTF-8")

    private fun wmsUrl(endpoint: String, layer: WeatherServiceLayer, validTime: String?): String {
        // The MapLibre native raster source replaces the bounding-box token per tile.
        val time = if (validTime != null && layer.timeDimension != null)
            "&${layer.timeDimension.uppercase()}=${encode(validTime)}" else ""
        val season = if (endpoint == NDFD_ENDPOINT || endpoint == NDFD_REGIONAL) "&SEASON=0" else ""
        return "$endpoint?SERVICE=WMS&VERSION=1.3.0&REQUEST=GetMap&LAYERS=${encode(layer.name)}" +
            "&STYLES=&CRS=EPSG:3857&WIDTH=256&HEIGHT=256&FORMAT=image/png&TRANSPARENT=TRUE" +
            "&BBOX={bbox-epsg-3857}$season$time"
    }

    internal fun forecastFrames(xml: String, overlay: WeatherOverlay, now: Long): List<WeatherMapFrame> {
        val layer = forecastLayer(parseCapabilities(xml), overlay) ?: return emptyList()
        return layer.dates.mapNotNull { date ->
            val millis = parseTime(date) ?: return@mapNotNull null
            if (millis < now - 3 * HOUR || millis > now + 7 * 24 * HOUR) return@mapNotNull null
            // NDFD's vtit requires UTC minutes without Z, even if a time interval was expanded.
            val valid = if (layer.timeDimension == "vtit")
                DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm").withZone(ZoneOffset.UTC)
                    .format(Instant.ofEpochMilli(millis))
            else date
            WeatherMapFrame(millis, wmsUrl(NDFD_ENDPOINT, layer, valid), WeatherFrameKind.FORECAST,
                "NWS forecast", layer.legendUrl, "https://digital.weather.gov/", 0.66f, 8f)
        }.distinctBy { it.timeMillis }.sortedBy { it.timeMillis }
    }

    internal fun radarFrames(xml: String, now: Long): List<WeatherMapFrame> {
        val layers = parseCapabilities(xml)
        val layer = layers.firstOrNull {
            it.name.lowercase().contains("bref") && it.timeDimension != null && it.dates.isNotEmpty()
        } ?: layers.firstOrNull { it.name.lowercase().contains("bref") } ?: return emptyList()
        val frames = layer.dates.mapNotNull { date ->
            val time = parseTime(date) ?: return@mapNotNull null
            if (time > now || time < now - 2 * HOUR) return@mapNotNull null
            WeatherMapFrame(time, wmsUrl(RADAR_ENDPOINT, layer, date), WeatherFrameKind.OBSERVED,
                "NOAA MRMS radar", layer.legendUrl, "https://radar.weather.gov/", 0.78f, 9f)
        }
        // Never pretend a timestamp provider did not supply. Fallback can still show live radar.
        return frames.ifEmpty {
            listOf(WeatherMapFrame(null, wmsUrl(RADAR_ENDPOINT, layer, null), WeatherFrameKind.OBSERVED,
                "NOAA MRMS latest radar", layer.legendUrl, "https://radar.weather.gov/", 0.78f, 9f))
        }
    }

    internal fun hrrrFrames(initialization: String, now: Long): List<WeatherMapFrame> {
        val init = parseTime(initialization) ?: return emptyList()
        if (init > now || init < now - 4 * HOUR) return emptyList()
        val run = DateTimeFormatter.ofPattern("uuuuMMddHHmm").withZone(ZoneOffset.UTC)
            .format(Instant.ofEpochMilli(init))
        return (0..1080 step 15).mapNotNull { minute ->
            val time = init + minute * MINUTE
            if (time <= now) return@mapNotNull null
            val forecastMinute = minute.toString().padStart(4, '0')
            val tile = "https://mesonet.agron.iastate.edu/cache/tile.py/1.0.0/hrrr::REFD-F$forecastMinute-$run/{z}/{x}/{y}.png"
            WeatherMapFrame(time, tile, WeatherFrameKind.FORECAST, "HRRR forecast radar · IEM",
                null, "https://mesonet.agron.iastate.edu/GIS/model.phtml", 0.78f, 9f)
        }
    }

    internal fun nowFrameIndex(frames: List<WeatherMapFrame>, now: Long): Int {
        val latestRadar = frames.indices.lastOrNull {
            frames[it].kind == WeatherFrameKind.OBSERVED && (frames[it].timeMillis ?: now) <= now
        }
        return latestRadar ?: frames.indices.minByOrNull {
            abs((frames[it].timeMillis ?: now) - now)
        } ?: 0
    }
}
