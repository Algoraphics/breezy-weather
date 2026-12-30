/*
 * Rainshine map layers and time slider. Part of the LGPL-3.0 Breezy Weather fork.
 */
package org.breezyweather.ui.map

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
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
    private val onWeatherCreditChanged: (WeatherMapFrame?) -> Unit,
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
    // At most two overlay sources: current frame and one loading successor.
    private data class RasterBuffer(val frame: WeatherMapFrame, val id: Long) {
        val sourceId = "rainshine-weather-source-$id"
        val layerId = "rainshine-weather-layer-$id"
        val startedAt = SystemClock.uptimeMillis()
        var tileDataSeen = false
        var renderingStarted = false
        var tileError = false
    }
    private var serial = 0L
    private var displayed: RasterBuffer? = null
    private var pending: RasterBuffer? = null
    private var promoteQueued = false
    private var pendingTimeout: Runnable? = null
    private var selected = WeatherOverlay.NONE
    private var frames = emptyList<WeatherMapFrame>()
    private var frameIndex = 0
    private var followNow = true
    private var loadedAt = 0L
    private var loading = false
    private var unavailable = false
    private var failureDetail: String? = null
    private var inCoverage = true
    private var dragging = false
    private var scrubQueued = false
    private var lastScrubRender = 0L
    private var updatingSlider = false

    // A live translucent surface, not a delayed screenshot of the map.
    // Same tint and corner treatment for both panels so tiles stay in sync.
    private val menu = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        background = panelBackground()
        elevation = dp(6).toFloat()
        visibility = View.GONE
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
        background = panelBackground()
        elevation = dp(6).toFloat()
        setPadding(dp(10), dp(5), dp(10), dp(5))
        visibility = View.GONE
        isClickable = true
    }
    private val status = TextView(activity).apply {
        textSize = 16f
        setTextColor(0xff142637.toInt())
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
    }
    private val diagnostic = TextView(activity).apply {
        textSize = 11f
        setTextColor(0xff384958.toInt())
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
        visibility = View.GONE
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
        timeline.addView(diagnostic)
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
        root.addView(menu, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM or Gravity.END))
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
        if (menu.visibility == View.VISIBLE) dismissMenu()
        else {
            updateChips()
            menu.visibility = View.VISIBLE
        }
    }

    fun dismissMenu(): Boolean {
        if (menu.visibility != View.VISIBLE) return false
        menu.visibility = View.GONE
        return true
    }

    fun isControlAt(rawX: Float, rawY: Float): Boolean =
        listOf(menu, timeline).any { view ->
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
        val menuParams = menu.layoutParams as FrameLayout.LayoutParams
        val menuBottom = bottom + dp(186)
        if (menuParams.width != panelWidth || menuParams.bottomMargin != menuBottom || menuParams.marginEnd != dp(12)) {
            menuParams.width = panelWidth
            menuParams.bottomMargin = menuBottom
            menuParams.marginEnd = dp(12)
            menuParams.marginStart = dp(12)
            menu.layoutParams = menuParams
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
        // Style replacement owns disposal of the old native layers.
        cancelPendingTimeout()
        pending = null
        displayed = null
        promoteQueued = false
        style = null
        onWeatherCreditChanged(null)
    }

    fun styleReady(ready: Style) {
        style = ready
        renderFrame()
    }

    // A real tile received by the pending source prevents a stale fully-rendered
    // basemap callback from promoting an overlay that hasn't loaded yet.
    fun onTileData(sourceId: String) {
        pending?.takeIf { it.sourceId == sourceId }?.tileDataSeen = true
    }

    fun onTileError(sourceId: String) {
        pending?.takeIf { it.sourceId == sourceId }?.tileError = true
    }

    fun onFrameStarted() {
        pending?.renderingStarted = true
    }

    fun onFrameRendered(fully: Boolean) {
        val buffer = pending ?: return
        if (fully && buffer.tileDataSeen) queuePromotion(buffer)
    }

    fun onMapIdle() {
        val buffer = pending ?: return
        // Idle means the map completed all tile requests and settled. This
        // covers raster/cache paths that do not emit a per-tile parse event.
        // Reject immediately queued idle callbacks from the preceding image.
        if (buffer.renderingStarted && (buffer.tileDataSeen ||
                SystemClock.uptimeMillis() - buffer.startedAt >= 40L)) queuePromotion(buffer)
    }

    private fun queuePromotion(buffer: RasterBuffer) {
        if (!active() || buffer.tileError || promoteQueued) return
        val ready = style ?: return
        promoteQueued = true
        // Avoid modifying style in the renderer's native callback stack.
        handler.post {
            promoteQueued = false
            if (active() && style === ready && pending === buffer) promote(ready, buffer)
        }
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

    private fun cancelPendingTimeout() {
        pendingTimeout?.let { handler.removeCallbacks(it) }
        pendingTimeout = null
    }

    private fun removeBuffer(ready: Style, buffer: RasterBuffer?) {
        if (buffer == null) return
        runCatching { if (ready.getLayer(buffer.layerId) != null) ready.removeLayer(buffer.layerId) }
        runCatching { if (ready.getSource(buffer.sourceId) != null) ready.removeSource(buffer.sourceId) }
    }

    private fun discardPending(ready: Style) {
        cancelPendingTimeout()
        removeBuffer(ready, pending)
        pending = null
    }

    private fun clearRendered() {
        cancelPendingTimeout()
        style?.let { ready ->
            removeBuffer(ready, pending)
            removeBuffer(ready, displayed)
        }
        displayed = null
        pending = null
        promoteQueued = false
        onWeatherCreditChanged(null)
    }

    private fun promote(ready: Style, buffer: RasterBuffer) {
        val layer = ready.getLayer(buffer.layerId) as? RasterLayer ?: return
        // Bring the fully-loaded candidate up to its final opacity before
        // dropping the previous source; both changes occur on the UI thread.
        layer.setProperties(rasterOpacity(buffer.frame.opacity))
        removeBuffer(ready, displayed)
        displayed = buffer
        pending = null
        cancelPendingTimeout()
        unavailable = false
        failureDetail = null
        onWeatherCreditChanged(buffer.frame)
        updateStatus()
        // During scrubbing, don't starve downloads by continually canceling them.
        // Load only the most recent still-requested frame next.
        renderFrame()
    }

    private fun renderFrame() {
        if (!active()) return
        val ready = style ?: return
        val frame = frames.getOrNull(frameIndex)
        if (frame == null || selected == WeatherOverlay.NONE) {
            clearRendered()
            return
        }
        if (displayed?.frame?.tileUrl == frame.tileUrl) {
            discardPending(ready)
            updateStatus()
            return
        }
        if (pending != null) return
        val buffer = RasterBuffer(frame, ++serial)
        pending = buffer
        runCatching {
            val tiles = TileSet("2.2.0", frame.tileUrl).apply {
                attribution = frame.source
                setBounds(WeatherLayerCatalog.WEST, WeatherLayerCatalog.SOUTH, WeatherLayerCatalog.EAST, WeatherLayerCatalog.NORTH)
                setMinZoom(0f)
                setMaxZoom(frame.maxZoom)
            }
            ready.addSource(RasterSource(buffer.sourceId, tiles, 256))
            // A tiny nonzero opacity keeps tile loading active. The candidate
            // sits behind the current overlay, so there is no blank transition.
            val layer = RasterLayer(buffer.layerId, buffer.sourceId)
                .withProperties(rasterOpacity(if (displayed == null) frame.opacity else 0.005f), rasterFadeDuration(0f))
            val labelLayer = ready.layers.firstOrNull { it is SymbolLayer }?.id
            val below = displayed?.layerId ?: labelLayer
            if (below != null) ready.addLayerBelow(layer, below) else ready.addLayer(layer)
            unavailable = false
            failureDetail = null
            updateStatus()
            pendingTimeout = Runnable {
                if (style === ready && pending === buffer) {
                    // Keep the last good frame on timeout or tile error. If
                    // the user moved on, try that latest request next instead.
                    discardPending(ready)
                    if (frames.getOrNull(frameIndex)?.tileUrl != frame.tileUrl) renderFrame()
                    else {
                        unavailable = true
                        failureDetail = "Weather tiles did not finish loading"
                        updateSlider()
                    }
                }
            }.also { handler.postDelayed(it, 10_000L) }
        }.onFailure {
            discardPending(ready)
            unavailable = true
            failureDetail = "Weather tile source could not be added"
            updateSlider()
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
            if (unavailable) R.string.rainshine_layer_retry else R.string.rainshine_layer_now
        )
        nowButton.isEnabled = !loading
        styleChip(nowButton, followNow)
        updateStatus()
    }

    private fun updateStatus() {
        // The timestamp describes the visible weather image, not a newer
        // slider target whose tiles are still being fetched.
        val frame = displayed?.frame ?: frames.getOrNull(frameIndex)
        val name = choices[selected]?.text?.toString().orEmpty()
        val time = frame?.timelineMillis?.let {
            DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(it))
        } ?: if (frame != null) activity.getString(R.string.rainshine_layer_time_unknown) else ""
        status.text = if (time.isBlank()) name else "$name · $time"
        val details = when {
            selected == WeatherOverlay.NONE -> ""
            unavailable -> activity.getString(R.string.rainshine_layer_unavailable) +
                (failureDetail?.let { ": $it" } ?: "")
            !inCoverage -> activity.getString(R.string.rainshine_layer_coverage)
            frame == null && loading -> activity.getString(R.string.rainshine_layer_loading)
            else -> ""
        }
        diagnostic.text = details
        diagnostic.visibility = if (details.isBlank()) View.GONE else View.VISIBLE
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

    private fun panelBackground() = rounded(0xb3ffffff.toInt(), 16)

    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }

    private fun dp(value: Int) = (value * activity.resources.displayMetrics.density).roundToInt()

}
