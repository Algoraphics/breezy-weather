/*
 * Rainshine map layers and time slider. Part of the LGPL-3.0 Breezy Weather fork.
 */
package org.breezyweather.ui.map

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.breezyweather.R
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.PropertyFactory.rasterFadeDuration
import org.maplibre.android.style.layers.PropertyFactory.rasterOpacity
import org.maplibre.android.style.layers.RasterLayer
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.RasterSource
import org.maplibre.android.style.sources.TileSet
import java.text.DateFormat
import java.util.Date
import kotlin.math.roundToInt

internal class WeatherLayerPanel(
    private val activity: Activity,
    private val root: FrameLayout,
    private val isTopo: () -> Boolean,
    private val selectTopo: (Boolean) -> Unit,
    private val onTimelineLayoutChanged: () -> Unit,
    initiallyShown: Boolean,
    private val captureMap: ((Bitmap, View) -> Unit) -> Unit,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val handler = Handler(Looper.getMainLooper())
    private var loadJob: Job? = null
    private var loadGeneration = 0
    private var disposed = false
    private var shown = initiallyShown
    private var resumed = false
    private var topInset = 0
    private var bottomInset = 0
    private var style: Style? = null
    private var renderedUrl: String? = null
    private var selected = WeatherOverlay.NONE
    private var frames = emptyList<WeatherMapFrame>()
    private var frameIndex = 0
    private var followNow = true
    private var loadedAt = 0L
    private var loading = false
    private var unavailable = false
    private var failureDetail: String? = null
    private var blurGeneration = 0
    private var inCoverage = true
    private var dragging = false
    private var scrubQueued = false
    private var lastScrubRender = 0L
    private var updatingSlider = false

    private val menuShell = FrameLayout(activity).apply {
        background = rounded(0x01ffffff, 18)
        clipToOutline = true
        elevation = dp(8).toFloat()
        visibility = View.GONE
        isClickable = true
    }
    private val blurredMap = ImageView(activity).apply {
        scaleType = ImageView.ScaleType.FIT_XY
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            setRenderEffect(RenderEffect.createBlurEffect(dp(16).toFloat(), dp(16).toFloat(), Shader.TileMode.CLAMP))
        }
    }
    private val menu = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        background = rounded(0x80ffffff.toInt(), 18)
        setPadding(dp(12), dp(10), dp(12), dp(12))
        isClickable = true
    }
    private val street = chip(activity.getString(R.string.rainshine_map_street))
    private val topo = chip(activity.getString(R.string.rainshine_map_topo))
    private val choices = linkedMapOf(
        WeatherOverlay.NONE to chip(activity.getString(R.string.rainshine_layer_none)),
        WeatherOverlay.RADAR to chip(activity.getString(R.string.rainshine_layer_radar)),
        WeatherOverlay.CLOUDS to chip(activity.getString(R.string.rainshine_layer_clouds)),
        WeatherOverlay.TEMP to chip(activity.getString(R.string.rainshine_layer_temperature)),
        WeatherOverlay.WIND to chip(activity.getString(R.string.rainshine_layer_wind))
    )

    private val timeline = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        background = rounded(0xeeffffff.toInt(), 16)
        elevation = dp(5).toFloat()
        setPadding(dp(10), dp(5), dp(10), dp(5))
        visibility = View.GONE
        isClickable = true
    }
    private val status = TextView(activity).apply {
        textSize = 12f
        setTextColor(0xff142637.toInt())
        maxLines = 3
        ellipsize = TextUtils.TruncateAt.END
    }
    private val nowButton = chip(activity.getString(R.string.rainshine_layer_now))
    private val previousButton = chip("‹").apply {
        contentDescription = activity.getString(R.string.rainshine_layer_previous_time)
        textSize = 20f
    }
    private val nextButton = chip("›").apply {
        contentDescription = activity.getString(R.string.rainshine_layer_next_time)
        textSize = 20f
    }
    private val seek = SeekBar(activity).apply {
        max = 0
        contentDescription = activity.getString(R.string.rainshine_layer_time_slider)
    }
    private val refresh = Runnable {
        if (active() && followNow && selected != WeatherOverlay.NONE) loadFrames(keepExisting = true)
    }
    private val settle = Runnable { selectFrame(seek.progress, byUser = true) }
    private val scrub = Runnable {
        scrubQueued = false
        if (dragging && active()) {
            lastScrubRender = SystemClock.uptimeMillis()
            renderFrame()
        }
    }

    private fun cancelScrub() {
        handler.removeCallbacks(scrub)
        scrubQueued = false
    }

    val timelineHeight: Int
        get() = if (timeline.visibility == View.VISIBLE) timeline.height else 0

    init {
        menu.addView(label(R.string.rainshine_layer_basemap))
        val bases = row()
        bases.addView(street, weight())
        bases.addView(topo, weight())
        menu.addView(bases)
        menu.addView(label(R.string.rainshine_layer_weather))
        val overlays = row()
        choices.values.forEach { overlays.addView(it, weight()) }
        menu.addView(overlays)
        street.setOnClickListener { selectTopo(false); updateChips() }
        topo.setOnClickListener { selectTopo(true); updateChips() }
        choices.forEach { (kind, button) ->
            button.setOnClickListener {
                selectOverlay(kind)
                dismissMenu()
            }
        }

        val topRow = row().apply { gravity = Gravity.CENTER_VERTICAL }
        topRow.addView(status, LinearLayout.LayoutParams(0, -2, 1f))
        topRow.addView(nowButton, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(4) })
        timeline.addView(topRow)
        val sliderRow = row().apply { gravity = Gravity.CENTER_VERTICAL }
        sliderRow.addView(previousButton, LinearLayout.LayoutParams(dp(36), dp(38)))
        sliderRow.addView(seek, LinearLayout.LayoutParams(0, dp(38), 1f))
        sliderRow.addView(nextButton, LinearLayout.LayoutParams(dp(36), dp(38)))
        timeline.addView(sliderRow)
        previousButton.setOnClickListener { selectFrame(frameIndex - 1, byUser = true) }
        nextButton.setOnClickListener { selectFrame(frameIndex + 1, byUser = true) }
        nowButton.setOnClickListener {
            followNow = true
            if (unavailable || frames.isEmpty() || System.currentTimeMillis() - loadedAt > 60_000L) {
                loadFrames(keepExisting = true)
            } else {
                selectFrame(WeatherLayerCatalog.nowFrameIndex(frames, System.currentTimeMillis()), byUser = false)
            }
        }
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onStartTrackingTouch(bar: SeekBar) {
                dragging = true
                cancelScrub()
                lastScrubRender = 0L
                handler.removeCallbacks(settle)
                handler.removeCallbacks(refresh)
            }
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                if (!fromUser || updatingSlider) return
                frameIndex = progress.coerceIn(0, (frames.size - 1).coerceAtLeast(0))
                followNow = false
                updateStatus()
                // Coalesce rapid drag positions to the latest requested frame, rather
                // than queueing intermediate tile loads that are already obsolete.
                if (dragging) {
                    if (!scrubQueued) {
                        scrubQueued = true
                        val wait = (150L - (SystemClock.uptimeMillis() - lastScrubRender)).coerceAtLeast(0L)
                        handler.postDelayed(scrub, wait)
                    }
                } else {
                    handler.removeCallbacks(settle)
                    handler.postDelayed(settle, 180)
                }
            }
            override fun onStopTrackingTouch(bar: SeekBar) {
                dragging = false
                cancelScrub()
                selectFrame(bar.progress, byUser = true)
            }
        })
        root.addView(timeline, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM or Gravity.START))
        menuShell.addView(blurredMap, FrameLayout.LayoutParams(-1, -1))
        menuShell.addView(menu, FrameLayout.LayoutParams(-1, -2))
        root.addView(menuShell, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM or Gravity.END))
        menuShell.addOnLayoutChangeListener { _, l, t, r, b, oldLeft, oldTop, oldRight, oldBottom ->
            if (l != oldLeft || t != oldTop || r != oldRight || b != oldBottom) refreshMenuBlur()
        }
        timeline.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (bottom - top != oldBottom - oldTop) onTimelineLayoutChanged()
        }
        root.addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
            if (right - left != oldRight - oldLeft) updateInsets(topInset, bottomInset)
        }
        updateChips()
        updateInsets(0, 0)
    }

    fun toggleMenu() {
        if (menuShell.visibility == View.VISIBLE) dismissMenu()
        else {
            updateChips()
            menuShell.visibility = View.VISIBLE
            menuShell.post { refreshMenuBlur() }
        }
    }

    fun refreshMenuBlur() {
        if (!active() || menuShell.visibility != View.VISIBLE || menuShell.width == 0 || menuShell.height == 0) return
        val generation = ++blurGeneration
        captureMap { bitmap, mapView ->
            if (disposed || generation != blurGeneration || menuShell.visibility != View.VISIBLE) return@captureMap
            if (mapView.width <= 0 || mapView.height <= 0) return@captureMap
            val xScale = bitmap.width.toFloat() / mapView.width
            val yScale = bitmap.height.toFloat() / mapView.height
            val x = ((menuShell.left - mapView.left) * xScale).roundToInt().coerceIn(0, bitmap.width - 1)
            val y = ((menuShell.top - mapView.top) * yScale).roundToInt().coerceIn(0, bitmap.height - 1)
            val width = (menuShell.width * xScale).roundToInt().coerceIn(1, bitmap.width - x)
            val height = (menuShell.height * yScale).roundToInt().coerceIn(1, bitmap.height - y)
            val cropped = Bitmap.createBitmap(bitmap, x, y, width, height)
            // Downsampling also provides a soft background on older Android versions.
            val factor = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) 2 else 12
            blurredMap.setImageBitmap(Bitmap.createScaledBitmap(cropped, (width / factor).coerceAtLeast(1),
                (height / factor).coerceAtLeast(1), true))
        }
    }

    fun dismissMenu(): Boolean {
        if (menuShell.visibility != View.VISIBLE) return false
        menuShell.visibility = View.GONE
        ++blurGeneration
        blurredMap.setImageDrawable(null)
        return true
    }

    fun isControlAt(rawX: Float, rawY: Float): Boolean =
        listOf(menuShell, timeline).any { view ->
            if (view.visibility != View.VISIBLE || !view.isShown) false
            else {
                val location = IntArray(2)
                view.getLocationOnScreen(location)
                rawX >= location[0] && rawX < location[0] + view.width &&
                    rawY >= location[1] && rawY < location[1] + view.height
            }
        }

    fun updateInsets(top: Int, bottom: Int) {
        topInset = top
        bottomInset = bottom
        val available = (root.width - root.paddingLeft - root.paddingRight - dp(24)).coerceAtLeast(dp(200))
        val panelWidth = minOf(dp(390), available)
        val menuParams = menuShell.layoutParams as FrameLayout.LayoutParams
        val menuBottom = bottom + dp(186)
        if (menuParams.width != panelWidth || menuParams.bottomMargin != menuBottom || menuParams.marginEnd != dp(12)) {
            menuParams.width = panelWidth
            menuParams.bottomMargin = menuBottom
            menuParams.marginEnd = dp(12)
            menuParams.marginStart = dp(12)
            menuShell.layoutParams = menuParams
        }
        val params = timeline.layoutParams as FrameLayout.LayoutParams
        val timelineBottom = bottom + dp(12)
        if (params.bottomMargin != timelineBottom || params.marginEnd != dp(68)) {
            params.bottomMargin = timelineBottom
            params.marginStart = dp(12)
            params.marginEnd = dp(68)
            timeline.layoutParams = params
        }
    }

    fun updateCoverage(point: LatLng) {
        val covered = point.latitude in WeatherLayerCatalog.SOUTH.toDouble()..WeatherLayerCatalog.NORTH.toDouble() &&
            point.longitude in WeatherLayerCatalog.WEST.toDouble()..WeatherLayerCatalog.EAST.toDouble()
        if (covered != inCoverage) {
            inCoverage = covered
            updateStatus()
        }
    }

    fun styleLoading() {
        style = null
        renderedUrl = null
    }

    fun styleReady(ready: Style) {
        style = ready
        renderedUrl = null
        renderFrame()
        refreshMenuBlur()
    }

    fun setShown(value: Boolean) {
        if (shown == value) return
        shown = value
        if (!value) {
            dismissMenu()
            suspendOverlay()
        } else resumeOverlay()
    }

    fun onResume() {
        resumed = true
        resumeOverlay()
    }

    fun onPause() {
        resumed = false
        suspendOverlay()
    }

    fun onDestroy() {
        disposed = true
        loadJob?.cancel()
        handler.removeCallbacksAndMessages(null)
        scope.cancel()
        clearRendered()
    }

    private fun active() = !disposed && shown && resumed

    private fun suspendOverlay() {
        ++loadGeneration
        loadJob?.cancel()
        loadJob = null
        loading = false
        dragging = false
        cancelScrub()
        handler.removeCallbacks(refresh)
        handler.removeCallbacks(settle)
        clearRendered()
    }

    private fun resumeOverlay() {
        if (!active() || selected == WeatherOverlay.NONE || loading) return
        if (frames.isEmpty() || (followNow && System.currentTimeMillis() - loadedAt > refreshInterval())) {
            loadFrames(keepExisting = true)
        } else {
            renderFrame()
            scheduleRefresh()
        }
    }

    private fun selectOverlay(overlay: WeatherOverlay) {
        if (selected == overlay) return
        ++loadGeneration
        loadJob?.cancel()
        dragging = false
        cancelScrub()
        handler.removeCallbacks(refresh)
        handler.removeCallbacks(settle)
        clearRendered()
        selected = overlay
        frames = emptyList()
        frameIndex = 0
        followNow = true
        loading = false
        unavailable = false
        failureDetail = null
        loadedAt = 0L
        timeline.visibility = if (overlay == WeatherOverlay.NONE) View.GONE else View.VISIBLE
        updateChips()
        updateSlider()
        onTimelineLayoutChanged()
        if (overlay != WeatherOverlay.NONE) loadFrames(keepExisting = false)
    }

    private fun loadFrames(keepExisting: Boolean) {
        if (selected == WeatherOverlay.NONE || !active()) return
        val generation = ++loadGeneration
        loadJob?.cancel()
        handler.removeCallbacks(refresh)
        val requested = selected
        val previousTime = frames.getOrNull(frameIndex)?.timeMillis
        if (!keepExisting) frames = emptyList()
        loading = true
        unavailable = false
        failureDetail = null
        updateSlider()
        loadJob = scope.launch {
            var errorDetail: String? = null
            val result = try {
                WeatherLayerCatalog.frames(requested, System.currentTimeMillis())
            } catch (_: CancellationException) {
                return@launch
            } catch (e: Exception) {
                // The catalog emits concise, non-sensitive diagnostics for the forecast providers.
                errorDetail = if (e is IllegalStateException) e.message?.take(140) else "network or metadata error"
                emptyList()
            }
            if (generation != loadGeneration || !active() || selected != requested) return@launch
            loading = false
            if (result.isEmpty()) {
                unavailable = true
                failureDetail = errorDetail
            } else {
                frames = result
                loadedAt = System.currentTimeMillis()
                frameIndex = if (followNow || previousTime == null) WeatherLayerCatalog.nowFrameIndex(frames, loadedAt)
                else frames.indices.minByOrNull {
                    kotlin.math.abs((frames[it].timeMillis ?: previousTime) - previousTime)
                } ?: 0
                unavailable = false
            }
            updateSlider()
            renderFrame()
            scheduleRefresh()
        }
    }

    private fun selectFrame(index: Int, byUser: Boolean) {
        if (frames.isEmpty()) return
        frameIndex = index.coerceIn(frames.indices)
        followNow = if (byUser) frameIndex == WeatherLayerCatalog.nowFrameIndex(frames, System.currentTimeMillis()) else true
        updateSlider()
        renderFrame()
        scheduleRefresh()
    }

    private fun clearRendered() {
        val ready = style
        if (ready != null) runCatching {
            if (ready.getLayer(LAYER_ID) != null) ready.removeLayer(LAYER_ID)
            if (ready.getSource(SOURCE_ID) != null) ready.removeSource(SOURCE_ID)
        }
        renderedUrl = null
    }

    private fun renderFrame() {
        if (!active()) return
        val ready = style ?: return
        val frame = frames.getOrNull(frameIndex)
        if (frame == null || selected == WeatherOverlay.NONE) {
            clearRendered()
            return
        }
        if (renderedUrl == frame.tileUrl) return
        clearRendered()
        runCatching {
            val tiles = TileSet("2.2.0", frame.tileUrl).apply {
                attribution = frame.source
                setBounds(WeatherLayerCatalog.WEST, WeatherLayerCatalog.SOUTH, WeatherLayerCatalog.EAST, WeatherLayerCatalog.NORTH)
                setMinZoom(0f)
                setMaxZoom(frame.maxZoom)
            }
            ready.addSource(RasterSource(SOURCE_ID, tiles, 256))
            val layer = RasterLayer(LAYER_ID, SOURCE_ID)
                .withProperties(rasterOpacity(frame.opacity), rasterFadeDuration(0f))
            // Keep town/street labels above the weather image wherever the basemap provides them.
            val labelLayer = ready.layers.firstOrNull { it is SymbolLayer }?.id
            if (labelLayer != null) ready.addLayerBelow(layer, labelLayer) else ready.addLayer(layer)
            renderedUrl = frame.tileUrl
        }.onFailure {
            clearRendered()
            unavailable = true
            updateStatus()
        }
    }

    private fun refreshInterval(): Long = if (selected == WeatherOverlay.RADAR) 5 * 60_000L else 30 * 60_000L

    private fun scheduleRefresh() {
        handler.removeCallbacks(refresh)
        if (active() && followNow && selected != WeatherOverlay.NONE) {
            handler.postDelayed(refresh, refreshInterval())
        }
    }

    private fun updateSlider() {
        updatingSlider = true
        seek.max = (frames.size - 1).coerceAtLeast(0)
        seek.progress = frameIndex.coerceIn(0, seek.max)
        seek.isEnabled = frames.size > 1 && !loading
        previousButton.isEnabled = seek.isEnabled && frameIndex > 0
        nextButton.isEnabled = seek.isEnabled && frameIndex < frames.lastIndex
        previousButton.alpha = if (previousButton.isEnabled) 1f else 0.4f
        nextButton.alpha = if (nextButton.isEnabled) 1f else 0.4f
        updatingSlider = false
        nowButton.text = activity.getString(
            if (unavailable && frames.isEmpty()) R.string.rainshine_layer_retry else R.string.rainshine_layer_now
        )
        nowButton.isEnabled = !loading
        styleChip(nowButton, followNow)
        updateStatus()
    }

    private fun updateStatus() {
        val frame = frames.getOrNull(frameIndex)
        status.text = when {
            selected == WeatherOverlay.NONE -> ""
            frame == null && loading -> activity.getString(R.string.rainshine_layer_loading)
            frame == null -> activity.getString(R.string.rainshine_layer_unavailable) +
                (failureDetail?.let { "\n$it" } ?: "")
            else -> {
                val time = frame.timelineMillis?.let {
                    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(it)) + " " +
                        java.util.TimeZone.getDefault().getDisplayName(java.util.TimeZone.getDefault().inDaylightTime(Date(it)), java.util.TimeZone.SHORT)
                } ?: activity.getString(R.string.rainshine_layer_time_unknown)
                val actual = if (frame.timelineMillis != frame.timeMillis && frame.timeMillis != null)
                    " · observed " + DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(frame.timeMillis))
                else ""
                val freshness = if (loading) " · " + activity.getString(R.string.rainshine_layer_loading)
                    else if (unavailable) " · " + activity.getString(R.string.rainshine_layer_unavailable)
                    else ""
                val coverage = if (!inCoverage) "\n" + activity.getString(R.string.rainshine_layer_coverage) else ""
                "${frame.source} · $time$actual$freshness$coverage"
            }
        }
    }

    private fun updateChips() {
        styleChip(street, !isTopo())
        styleChip(topo, isTopo())
        choices.forEach { (kind, button) -> styleChip(button, kind == selected) }
    }

    private fun styleChip(button: TextView, selected: Boolean) {
        button.background = rounded(if (selected) 0xff1767a6.toInt() else 0xffe7edf2.toInt(), 12)
        button.setTextColor(if (selected) Color.WHITE else 0xff152b40.toInt())
        button.isSelected = selected
    }

    private fun row() = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
    }

    private fun weight() = LinearLayout.LayoutParams(0, dp(40), 1f).apply {
        marginStart = dp(2)
        marginEnd = dp(2)
    }

    private fun label(id: Int) = TextView(activity).apply {
        setText(id)
        setTextColor(0xff455565.toInt())
        textSize = 12f
        setPadding(dp(2), dp(5), dp(2), dp(5))
    }

    private fun chip(text: String) = TextView(activity).apply {
        this.text = text
        textSize = 12f
        gravity = Gravity.CENTER
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        minHeight = dp(36)
        setPadding(dp(6), dp(4), dp(6), dp(4))
        isClickable = true
        isFocusable = true
        styleChip(this, false)
    }

    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }

    private fun dp(value: Int) = (value * activity.resources.displayMetrics.density).roundToInt()

    companion object {
        private const val SOURCE_ID = "rainshine-weather-overlay-source"
        private const val LAYER_ID = "rainshine-weather-overlay-layer"
    }
}
