/*
 * Rainshine weather overlays. Part of the LGPL-3.0 Breezy Weather fork.
 * NWS open GIS services and the Iowa Environmental Mesonet public HRRR tiles.
 */
package org.breezyweather.ui.map

import android.graphics.BitmapFactory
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
    val regionalTemperature: RegionalTemperatureImage? = null,
) {
    val renderKey: String
        get() = regionalTemperature?.let { "rrfs-bay:${it.version}:$timeMillis" } ?: tileUrl
}

internal data class WeatherServiceLayer(
    val name: String,
    val title: String,
    val timeDimension: String?,
    val dates: List<String>,
    val legendUrl: String?,
    val referenceTime: String? = null,
)

internal object WeatherLayerCatalog {
    private const val NDFD_REGIONAL = "https://digital.weather.gov/ndfd.conus/wms"
    private const val GEOMET_WMS = "https://geo.weather.gc.ca/geomet"
    private const val GEOMET_TEMPERATURE = "GDPS_15km_AirTemp_2m"
    private const val GEOMET_CREDIT = "https://eccc-msc.github.io/open-data/en/msc-geomet/"
    private const val RADAR_ENDPOINT = "https://opengeo.ncep.noaa.gov/geoserver/conus/conus_bref_qcd/ows"
    private const val HRRR_METADATA = "https://mesonet.agron.iastate.edu/data/gis/images/4326/hrrr/refd_1080.json"
    private const val HOUR = 3_600_000L
    private const val MINUTE = 60_000L
    const val WEST = -130f
    const val SOUTH = 20f
    const val EAST = -60f
    const val NORTH = 55f

    private val windDisplayLayers = listOf("ndfd.conus.windspd.gridbarbs", "ndfd.conus.windspd.points.metric")

    @Volatile private var ndfdRegionalCache: Pair<Long, String>? = null
    private val client = OkHttpClient.Builder()
        .callTimeout(15, TimeUnit.SECONDS)
        .build()
    private val forecastCache = java.util.concurrent.ConcurrentHashMap<WeatherOverlay, Pair<Long, List<WeatherMapFrame>>>()

    private fun getText(url: String, transport: OkHttpClient = client, limit: Long = 15_000_000L): String {
        val request = Request.Builder().url(url)
            .header("User-Agent", "Rainshine Weather (personal Android forecast map)")
            .build()
        return transport.newCall(request).execute().use { response ->
            check(response.isSuccessful) { "metadata HTTP ${response.code}" }
            val body = response.body ?: error("missing metadata response")
            // Bound even chunked / compressed responses before converting to text.
            check(body.contentLength() <= limit || body.contentLength() < 0) { "metadata exceeds size limit" }
            check(!body.source().request(limit + 1)) { "metadata exceeds size limit" }
            body.string().also { check(it.length.toLong() <= limit) { "metadata exceeds size limit" } }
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
        forecastCache[overlay]?.takeIf { now - it.first in 0L..(5 * MINUTE) }?.let { return it.second }

        val frames = if (overlay == WeatherOverlay.TEMP) {
            val catalog = try {
                getText("${capabilitiesUrl(GEOMET_WMS)}&layer=$GEOMET_TEMPERATURE", limit = 512_000L)
            } catch (e: java.io.IOException) {
                throw IllegalStateException("GeoMet temperature catalog could not be reached", e)
            }
            val candidates = try {
                geometTemperatureFrames(catalog, now)
            } catch (e: Exception) {
                throw IllegalStateException("GeoMet returned invalid temperature metadata", e)
            }
            check(candidates.isNotEmpty()) { "GeoMet has no current temperature forecast times" }
            val visible = try {
                verifyFrames(candidates, now, requireVisible = true)
            } catch (e: java.io.IOException) {
                throw IllegalStateException("GeoMet temperature tiles could not be reached", e)
            }
            check(visible.isNotEmpty()) { "GeoMet returned no visible temperature tile" }
            visible
        } else {
            val catalog = ndfdRegionalCache?.takeIf { now - it.first in 0L..(5 * MINUTE) }?.second
                ?: getText("$NDFD_REGIONAL?REQUEST=GetCapabilities").also { ndfdRegionalCache = now to it }
            val series = forecastFrameSeries(catalog, overlay, now)
            check(series.isNotEmpty()) { "NOAA regional WMS has no matching forecast times" }
            series.firstNotNullOfOrNull { candidate ->
                try {
                    verifyFrames(candidate, now, requireVisible = overlay == WeatherOverlay.WIND)
                        .takeIf { it.isNotEmpty() }
                } catch (_: java.io.IOException) {
                    null
                }
            } ?: error("NOAA regional WMS returned no usable tile")
        }

        forecastCache[overlay] = now to frames
        return frames
    }

    private fun ndfdElement(overlay: WeatherOverlay): String? = when (overlay) {
        WeatherOverlay.CLOUDS -> "sky"
        WeatherOverlay.TEMP -> "temp"
        WeatherOverlay.WIND -> "wspd"
        else -> null
    }

    private fun formatNdfdTime(millis: Long) = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm")
        .withZone(ZoneOffset.UTC).format(Instant.ofEpochMilli(millis))

    internal fun geometTemperatureFrames(xml: String, now: Long): List<WeatherMapFrame> {
        val layer = parseCapabilities(xml).firstOrNull {
            it.name == GEOMET_TEMPERATURE && it.timeDimension == "time"
        } ?: return emptyList()

        val reference = layer.referenceTime?.let(::parseTime)?.takeIf { it <= now }
        val modelRun = reference?.let { "&DIM_REFERENCE_TIME=${encode(Instant.ofEpochMilli(it).toString())}" }
            .orEmpty()
        return layer.dates.mapNotNull { date ->
            val time = parseTime(date)?.takeIf { it in (now - 3 * HOUR)..(now + 7 * 24 * HOUR) }
                ?: return@mapNotNull null
            val url = wmsUrl(GEOMET_WMS, layer, Instant.ofEpochMilli(time).toString()) +
                modelRun + "&INTERPOLATION=TRUE"
            WeatherMapFrame(time, url, WeatherFrameKind.FORECAST, "Environment and Climate Change Canada",
                null, GEOMET_CREDIT, 0.66f, 7f)
        }.distinctBy { it.timeMillis }.sortedBy { it.timeMillis }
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
    private fun verifyFrames(
        frames: List<WeatherMapFrame>,
        now: Long,
        requireVisible: Boolean = false,
    ): List<WeatherMapFrame> {
        val frame = frames.getOrNull(nowFrameIndex(frames, now)) ?: return emptyList()
        val extent = 20037508.342789244
        // Probe at a closer zoom for layers that can render sparse labels or barbs.
        val zoom = if (requireVisible) 7 else 5
        val x = if (requireVisible) 30 else 7
        val y = if (requireVisible) 49 else 12
        val step = 2 * extent / (1 shl zoom)
        val west = -extent + x * step
        val east = west + step
        val north = extent - y * step
        val south = north - step
        val probe = frame.tileUrl
            .replace("{bbox-epsg-3857}", "$west,$south,$east,$north")
            .replace("{z}", zoom.toString()).replace("{x}", x.toString()).replace("{y}", y.toString())
        val request = Request.Builder().url(probe)
            .header("User-Agent", "Rainshine Weather (personal Android forecast map)").build()
        val good = client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return@use false
            val source = response.body?.source() ?: return@use false
            if (!source.request(8)) return@use false
            val signature = source.peek().readByteArray(8)
            val png = signature.contentEquals(byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a))
            png && (!requireVisible || hasVisibleTilePixels(source))
        }
        return if (good) frames else emptyList()
    }

    private fun hasVisibleTilePixels(source: okio.BufferedSource): Boolean {
        if (source.request(1_000_001L)) return false
        val bytes = source.readByteArray()
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth != 256 || bounds.outHeight != 256) return false
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return false
        return try {
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            pixels.any { it ushr 24 != 0 }
        } finally {
            bitmap.recycle()
        }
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
            var referenceTime: String? = null
            while (ancestor != null && (dimension == null || referenceTime == null)) {
                val candidates = ancestor.elements().filter {
                    (it.localName ?: it.nodeName.substringAfter(':')) in listOf("Dimension", "Extent")
                }
                val time = candidates.firstOrNull {
                    val id = it.getAttribute("name").lowercase()
                    (id == "vtit" || id == "time") && it.textContent.isNotBlank()
                }
                if (time != null && dimension == null) {
                    dimension = time.getAttribute("name").lowercase()
                    values = expandTimes(time.textContent)
                }
                if (referenceTime == null) {
                    referenceTime = candidates.firstNotNullOfOrNull { candidate ->
                        candidate.getAttribute("default").takeIf {
                            candidate.getAttribute("name").equals("reference_time", ignoreCase = true) &&
                                parseTime(it) != null
                        }
                    }
                }
                ancestor = ancestor.parentNode as? Element
            }
            val legend = node.child("Style")?.child("LegendURL")?.child("OnlineResource")
                ?.let {
                    it.getAttributeNS("http://www.w3.org/1999/xlink", "href")
                        .ifBlank { it.getAttribute("href") }
                }?.takeIf { safeLegendLink(it) }
            WeatherServiceLayer(name, title, dimension, values, legend, referenceTime)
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
        val season = if (endpoint == NDFD_REGIONAL) "&SEASON=0" else ""
        return "$endpoint?SERVICE=WMS&VERSION=1.3.0&REQUEST=GetMap&LAYERS=${encode(layer.name)}" +
            "&STYLES=&CRS=EPSG:3857&WIDTH=256&HEIGHT=256&FORMAT=image/png&TRANSPARENT=TRUE" +
            "&BBOX={bbox-epsg-3857}$season$time"
    }

    /**
     * The NDFD WMS has emitted legacy/invalid XML in practice. Recover just
     * the documented leaf layer and its VTIT text if DOM parsing fails due to
     * unrelated markup. This path never resolves XML entities or dereferences
     * links, and never accepts unadvertised forecast times.
     */
    internal fun ndfdLayerFromText(xml: String, overlay: WeatherOverlay): WeatherServiceLayer? {
        val element = ndfdElement(overlay) ?: return null
        return ndfdLayerFromText(xml, "ndfd.conus.$element")
    }

    private fun ndfdLayerFromText(xml: String, name: String): WeatherServiceLayer? {
        val prefix = "(?:[\\w.-]+:)?"
        val nameTag = Regex("<${prefix}Name\\b[^>]*>\\s*${Regex.escape(name)}\\s*</${prefix}Name\\s*>",
            RegexOption.IGNORE_CASE)
        val dimensionTag = Regex("<${prefix}(Dimension|Extent)\\b([^>]*)>([^<]*)</${prefix}(?:Dimension|Extent)\\s*>",
            RegexOption.IGNORE_CASE)
        val vtit = Regex("\\bname\\s*=\\s*['\"]vtit['\"]", RegexOption.IGNORE_CASE)
        val layerBoundary = Regex("</?${prefix}Layer(?:\\s|>)", RegexOption.IGNORE_CASE)
        for (match in nameTag.findAll(xml)) {
            val from = match.range.last + 1
            val to = minOf(layerBoundary.find(xml, from)?.range?.first ?: xml.length, from + 500_000)
            val body = xml.substring(from, to)
            val dates = dimensionTag.findAll(body)
                .filter { vtit.containsMatchIn(it.groupValues[2]) }
                .flatMap { expandTimes(it.groupValues[3]).asSequence() }
                .distinctBy { parseTime(it) }.sortedBy { parseTime(it) }.toList()
            if (dates.isNotEmpty()) return WeatherServiceLayer(name, "", "vtit", dates, null)
        }
        return null
    }

    internal fun forecastFrameSeries(xml: String, overlay: WeatherOverlay, now: Long): List<List<WeatherMapFrame>> {
        val exact = ndfdLayerFromText(xml, overlay)
        val alternates = if (overlay == WeatherOverlay.WIND) windDisplayLayers else emptyList()
        val exactAlternates = alternates.mapNotNull { ndfdLayerFromText(xml, it) }
        val parsed = if (exact == null || (alternates.isNotEmpty() && exactAlternates.size < alternates.size)) {
            try {
                parseCapabilities(xml)
            } catch (e: Exception) {
                if (exact == null && exactAlternates.isEmpty()) {
                    error(if (xml.contains("<html", ignoreCase = true)) "WMS returned a web page"
                        else "WMS XML: ${e.javaClass.simpleName}")
                }
                emptyList()
            }
        } else emptyList()

        val primary = exact ?: forecastLayer(parsed, overlay)
        val alternatives = alternates.mapNotNull { name ->
            exactAlternates.firstOrNull { it.name == name } ?: parsed.firstOrNull { layer ->
                layer.name.equals(name, ignoreCase = true) && layer.timeDimension != null && layer.dates.isNotEmpty()
            }
        }
        return (listOfNotNull(primary) + alternatives).mapNotNull { layer ->
            layer.dates.mapNotNull frames@{ date ->
                val millis = parseTime(date) ?: return@frames null
                if (millis < now - 3 * HOUR || millis > now + 7 * 24 * HOUR) return@frames null
                // NDFD's VTIT requires UTC minutes without the trailing Z.
                val valid = if (layer.timeDimension == "vtit") formatNdfdTime(millis) else date
                // Cloud grids are already coarse at street-map zooms. Overscale
                // the regional tiles so the map can interpolate between samples.
                val tileZoom = if (overlay == WeatherOverlay.CLOUDS) 6f else 8f
                WeatherMapFrame(millis, wmsUrl(NDFD_REGIONAL, layer, valid), WeatherFrameKind.FORECAST,
                    "NWS forecast", layer.legendUrl, "https://digital.weather.gov/", 0.66f, tileZoom)
            }.distinctBy { it.timeMillis }.sortedBy { it.timeMillis }.takeIf { it.isNotEmpty() }
        }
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
