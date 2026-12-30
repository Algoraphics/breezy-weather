/*
 * Rainshine forecast map. Part of a modified Breezy Weather build.
 * Distributed under GNU LGPL version 3; see LICENSE.
 */
package org.breezyweather.ui.map

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.text.SpannableString
import android.text.method.LinkMovementMethod
import android.text.style.URLSpan
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.breezyweather.R
import org.json.JSONObject
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt
import kotlin.math.max

internal class ForecastMapPanel(
    private val activity: Activity,
    private var initialLatitude: Double,
    private var initialLongitude: Double,
    savedInstanceState: Bundle?,
    private val embedded: Boolean,
    private val onClose: () -> Unit,
    private val onSelect: (Double, Double) -> Unit,
    private val onFallback: (Double, Double) -> Unit,
) {
    val root = FrameLayout(activity).apply { setBackgroundColor(Color.rgb(28, 45, 61)) }
    private var disposed = false
    private var started = false
    private var resumed = false
    private var tappableNavBottom = 0
    private var ownsSystemBarStyle = false
    val safeTopInset get() = topInset
    val safeBottomInset get() = bottomInset
    private val preferences = activity.getSharedPreferences("rainshine_map_settings", Context.MODE_PRIVATE)
    private var mapView: MapView? = null
    private var map: MapLibreMap? = null
    private var weatherLayers: WeatherLayerPanel? = null
    private var styleGeneration = 0
    private lateinit var back: ImageButton
    private lateinit var recenter: ImageButton
    private lateinit var compass: ImageButton
    private lateinit var layers: ImageButton
    private lateinit var use: TextView
    private lateinit var attribution: TextView
    private lateinit var elevation: TextView
    private lateinit var error: TextView
    private lateinit var scrim: View
    private lateinit var bottomScrim: View
    private lateinit var selectedDot: View
    private lateinit var currentDot: View
    private var selected: LatLng? = null
    private var current: LatLng? = null
    private var topo = false
    private var topInset = 0
    private var bottomInset = 0
    private var creditInset = 0
    private val handler = Handler(Looper.getMainLooper())
    private val locationSignals = mutableListOf<CancellationSignal>()
    private var locationGeneration = 0
    private var locationTimeout: Runnable? = null
    private val http = OkHttpClient.Builder()
        .callTimeout(12, TimeUnit.SECONDS)
        .build()
    private var elevationCall: Call? = null
    private var elevationGeneration = 0

    init {
        initialize(savedInstanceState)
    }

    private fun initialize(savedInstanceState: Bundle?) {
        try {
            MapLibre.getInstance(activity)
            mapView = MapView(activity, MapLibreMapOptions()
                .setPrefetchZoomDelta(0)
                .textureMode(embedded))
        } catch (_: LinkageError) {
            showFallbackControl()
            return
        } catch (_: RuntimeException) {
            showFallbackControl()
            return
        }
        val view = mapView ?: return
        root.addView(view, FrameLayout.LayoutParams(-1, -1))
        scrim = View(activity).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0x66000000, 0x26000000)
            )
        }
        root.addView(scrim, FrameLayout.LayoutParams(-1, 0, Gravity.TOP))
        bottomScrim = View(activity).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0x00000000, 0x55000000)
            )
        }
        root.addView(bottomScrim, FrameLayout.LayoutParams(-1, 0, Gravity.BOTTOM))
        selectedDot = addDot(0xff0879c4.toInt(), 18)
        currentDot = addDot(0xff2988f0.toInt(), 14)
        back = iconButton(R.drawable.ic_toolbar_back, android.R.string.cancel) { onClose() }
        layers = iconButton(R.drawable.ic_rainshine_layers, R.string.rainshine_map_layer_menu) {
            weatherLayers?.toggleMenu()
        }
        root.addView(back, FrameLayout.LayoutParams(dp(48), dp(48), Gravity.TOP or Gravity.START))
        root.addView(layers, FrameLayout.LayoutParams(dp(48), dp(48), Gravity.BOTTOM or Gravity.END).apply {
            marginEnd = dp(12)
            bottomMargin = dp(128)
        })
        recenter = iconButton(R.drawable.ic_rainshine_recenter, R.string.rainshine_recenter_map) {
            requestCurrentPosition()
        }
        compass = iconButton(R.drawable.ic_rainshine_compass, R.string.rainshine_north_up) {
            map?.let {
                it.animateCamera(CameraUpdateFactory.newCameraPosition(
                    CameraPosition.Builder(it.cameraPosition).bearing(0.0).tilt(0.0).build()
                ))
            }
        }
        root.addView(recenter, FrameLayout.LayoutParams(dp(48), dp(48), Gravity.BOTTOM or Gravity.END).apply {
            marginEnd = dp(12)
            bottomMargin = dp(12)
        })
        root.addView(compass, FrameLayout.LayoutParams(dp(48), dp(48), Gravity.BOTTOM or Gravity.END).apply {
            marginEnd = dp(12)
            bottomMargin = dp(70)
        })
        attribution = TextView(activity).apply {
            textSize = 10f
            setTextColor(Color.DKGRAY)
            setLinkTextColor(Color.DKGRAY)
            includeFontPadding = false
            setPadding(dp(3), 0, dp(3), 0)
            // Transparent credits with a light text halo for busy terrain.
            setBackgroundColor(Color.TRANSPARENT)
            setShadowLayer(dp(2).toFloat(), 0f, 0f, Color.WHITE)
            movementMethod = LinkMovementMethod.getInstance()
        }
        root.addView(attribution, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START).apply {
            marginStart = dp(3)
            marginEnd = dp(68)
            bottomMargin = dp(3)
        })
        elevation = pill("").apply {
            textSize = 12f
            minHeight = 0
            minimumHeight = 0
            visibility = View.GONE
        }
        root.addView(elevation, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START).apply {
            marginStart = dp(12)
            marginEnd = dp(68)
            bottomMargin = dp(36)
        })
        use = pill(activity.getString(R.string.rainshine_map_use_point)).apply {
            setTextColor(Color.BLACK)
            background = rounded(Color.WHITE, 24)
            val iconSize = (textSize * 1.3f).roundToInt()
            val chevron = ContextCompat.getDrawable(activity, R.drawable.ic_rainshine_chevron_right)?.mutate()?.apply {
                setTint(Color.BLACK)
                setBounds(0, 0, iconSize, iconSize)
            }
            compoundDrawablePadding = dp(5)
            setCompoundDrawablesRelative(null, null, chevron, null)
            visibility = View.GONE
            setOnClickListener { selected?.let { completeSelection(it) } }
        }
        root.addView(use, FrameLayout.LayoutParams(-2, dp(44), Gravity.TOP or Gravity.START))
        error = pill(activity.getString(R.string.rainshine_map_load_failed)).apply {
            textSize = 12f
            visibility = View.GONE
            setOnClickListener { openRasterFallback() }
        }
        root.addView(error, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        weatherLayers = WeatherLayerPanel(
            activity, root, isTopo = { topo },
            selectTopo = { selected ->
                if (topo != selected) {
                    topo = selected
                    preferences.edit().putBoolean("topo", topo).apply()
                    loadMapStyle()
                }
            },
            onTimelineLayoutChanged = ::updateControlsInsets,
            initiallyShown = !embedded,
            captureMap = { callback ->
                val currentMap = map
                val currentView = mapView
                if (currentMap != null && currentView != null && !disposed) {
                    runCatching { currentMap.snapshot { bitmap -> callback(bitmap, currentView) } }
                }
            }
        )

        ViewCompat.setOnApplyWindowInsetsListener(root) { container, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            // Render the entire map under both system bars. Only controls need safe insets.
            container.setPadding(bars.left, 0, bars.right, 0)
            topInset = bars.top
            bottomInset = bars.bottom
            val tappableBottom = insets.getInsets(WindowInsetsCompat.Type.tappableElement()).bottom
            val cutoutBottom = insets.getInsets(WindowInsetsCompat.Type.displayCutout()).bottom
            tappableNavBottom = tappableBottom
            if (!embedded || ownsSystemBarStyle) applyWindowStyle()
            creditInset = cutoutBottom
            updateControlsInsets()
            insets
        }
        root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> updateAnchoredViews() }
        ViewCompat.requestApplyInsets(root)
        updateControlsInsets()

        topo = savedInstanceState?.getBoolean("topo") ?: preferences.getBoolean("topo", false)
        view.onCreate(savedInstanceState)
        view.addOnDidFailLoadingMapListener { error.visibility = View.VISIBLE }
        view.getMapAsync { ready ->
            if (disposed || activity.isFinishing || activity.isDestroyed) return@getMapAsync
            map = ready
            ready.uiSettings.apply {
                isLogoEnabled = false
                isAttributionEnabled = false // visible, linked credits are drawn above
                isCompassEnabled = false
                isRotateGesturesEnabled = true
                isTiltGesturesEnabled = false
            }
            val initial = validPoint(initialLatitude, initialLongitude)
            if (savedInstanceState == null) {
                ready.cameraPosition = CameraPosition.Builder()
                    .target(initial ?: LatLng(37.5, -96.0))
                    .zoom(if (initial != null) 12.0 else 4.0).build()
            }
            ready.addOnMapClickListener { point ->
                if (weatherLayers?.dismissMenu() == true) return@addOnMapClickListener true
                validPoint(point.latitude, point.longitude)?.let {
                    selected = it
                    updateAnchoredViews()
                    queryElevation(it)
                }
                true
            }
            ready.addOnCameraMoveListener { updateAnchoredViews() }
            ready.addOnCameraIdleListener {
                updateAnchoredViews()
                ready.cameraPosition.target?.let { weatherLayers?.updateCoverage(it) }
                weatherLayers?.refreshMenuBlur()
            }
            ready.cameraPosition.target?.let { weatherLayers?.updateCoverage(it) }
            loadMapStyle()
            savedInstanceState?.let { state ->
                selected = validPoint(state.getDouble("selectedLat", Double.NaN), state.getDouble("selectedLon", Double.NaN))
                selected?.let { queryElevation(it) }
            }
            updateAnchoredViews()
        }
    }

    private fun loadMapStyle() {
        val ready = map ?: return
        val usingTopo = topo
        error.visibility = View.GONE
        val generation = ++styleGeneration
        weatherLayers?.styleLoading()
        val credits = if (usingTopo) "USGS National Map" else "© OpenMapTiles · OpenStreetMap"
        attribution.text = SpannableString(credits).apply {
            if (usingTopo) {
                setSpan(URLSpan("https://www.usgs.gov/programs/national-geospatial-program/national-map"), 0, length, 0)
            } else {
                val separator = credits.indexOf(" · ")
                setSpan(URLSpan("https://openmaptiles.org/"), 0, separator, 0)
                setSpan(URLSpan("https://www.openstreetmap.org/copyright"), separator + 3, length, 0)
            }
        }
        val style = if (usingTopo) "asset://rainshine-topo-style.json"
            else "https://tiles.openfreemap.org/styles/liberty"
        ready.setStyle(Style.Builder().fromUri(style)) { loaded ->
            if (generation == styleGeneration && topo == usingTopo && !disposed) {
                error.visibility = View.GONE
                weatherLayers?.styleReady(loaded)
                updateAnchoredViews()
            }
        }
    }

    private fun validPoint(lat: Double, lon: Double): LatLng? {
        if (!lat.isFinite() || !lon.isFinite() || lat !in -90.0..90.0) return null
        val wrapped = ((lon + 180) % 360 + 360) % 360 - 180
        return LatLng(lat, wrapped)
    }

    private fun completeSelection(point: LatLng) {
        onSelect(point.latitude, point.longitude)
    }

    private fun openRasterFallback() {
        if (disposed || activity.isFinishing) return
        val point = map?.cameraPosition?.target
        onFallback(point?.latitude ?: initialLatitude, point?.longitude ?: initialLongitude)
    }

    private fun showFallbackControl() {
        val message = pill(activity.getString(R.string.rainshine_map_load_failed)).apply {
            setOnClickListener { openRasterFallback() }
        }
        root.addView(message, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        val close = iconButton(R.drawable.ic_toolbar_back, android.R.string.cancel) { onClose() }
        root.addView(close, FrameLayout.LayoutParams(dp(48), dp(48), Gravity.TOP or Gravity.START).apply {
            topMargin = dp(60)
            marginStart = dp(12)
        })
    }

    fun releaseWindowStyle() { ownsSystemBarStyle = false }

    fun applyWindowStyle() {
        ownsSystemBarStyle = true
        val window = activity.window
        @Suppress("DEPRECATION")
        window.statusBarColor = Color.TRANSPARENT
        @Suppress("DEPRECATION")
        window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isStatusBarContrastEnforced = false
            window.isNavigationBarContrastEnforced = tappableNavBottom > 0
        }
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
    }

    fun updateInitialLocation(latitude: Double, longitude: Double) {
        if (initialLatitude.toBits() == latitude.toBits() && initialLongitude.toBits() == longitude.toBits()) return
        initialLatitude = latitude
        initialLongitude = longitude
        selected = null
        elevationGeneration++
        elevationCall?.cancel()
        if (::elevation.isInitialized) elevation.visibility = View.GONE
        map?.let { ready ->
            val initial = validPoint(latitude, longitude)
            ready.cameraPosition = CameraPosition.Builder()
                .target(initial ?: LatLng(37.5, -96.0))
                .zoom(if (initial != null) 12.0 else 4.0).build()
        }
        updateAnchoredViews()
    }

    private fun updateControlsInsets() {
        if (!::scrim.isInitialized) return
        scrim.layoutParams = scrim.layoutParams.apply { height = topInset }
        bottomScrim.layoutParams = bottomScrim.layoutParams.apply { height = bottomInset }
        for (control in listOf(back, error)) {
            control.layoutParams = (control.layoutParams as FrameLayout.LayoutParams).apply {
                topMargin = topInset + dp(if (control === error) 68 else 12)
                if (control === back) marginStart = dp(12)
            }
        }
        for ((control, offset) in listOf(recenter to 12, compass to 70, layers to 128, elevation to 36)) {
            control.layoutParams = (control.layoutParams as FrameLayout.LayoutParams).apply {
                bottomMargin = bottomInset + dp(offset) +
                    if (control === elevation) (weatherLayers?.timelineHeight ?: 0) else 0
            }
        }
        // Anchor credits at the physical screen edge, including beneath translucent navigation.
        // The actual map controls still use bottomInset. Links are usable when system controls hide.
        attribution.layoutParams = (attribution.layoutParams as FrameLayout.LayoutParams).apply {
            bottomMargin = creditInset + dp(1)
        }
        weatherLayers?.updateInsets(topInset, bottomInset)
        updateAnchoredViews()
    }

    fun setWeatherLayerShown(shown: Boolean) { weatherLayers?.setShown(shown) }

    fun isWeatherControlAt(rawX: Float, rawY: Float): Boolean =
        weatherLayers?.isControlAt(rawX, rawY) == true

    fun dismissWeatherMenu(): Boolean = weatherLayers?.dismissMenu() == true

    private fun updateAnchoredViews() {
        val ready = map ?: return
        val view = mapView ?: return
        if (view.width == 0 || view.height == 0) return
        fun anchor(dot: View, point: LatLng?): Boolean {
            if (point == null) {
                dot.visibility = View.GONE
                return false
            }
            val p = ready.projection.toScreenLocation(point)
            val x = p.x + view.left
            val y = p.y + view.top
            val visible = x >= view.left && x <= view.right && y >= topInset && y <= view.bottom - bottomInset
            dot.visibility = if (visible) View.VISIBLE else View.GONE
            if (visible) {
                dot.x = x - dot.layoutParams.width / 2f
                dot.y = y - dot.layoutParams.height / 2f
            }
            return visible
        }
        anchor(currentDot, current)
        val visible = anchor(selectedDot, selected)
        use.visibility = if (visible) View.VISIBLE else View.GONE
        if (visible) {
            if (use.width == 0) {
                use.post { if (!disposed && !activity.isDestroyed) updateAnchoredViews() }
            } else {
                val x = selectedDot.x + selectedDot.layoutParams.width / 2f - use.width / 2f
                val left = (view.left + dp(8)).toFloat()
                val right = (view.right - use.width - dp(8)).toFloat().coerceAtLeast(left)
                use.x = x.coerceIn(left, right)
                val above = selectedDot.y - use.height - dp(7)
                val minimum = (topInset + dp(65)).toFloat()
                val below = selectedDot.y + selectedDot.layoutParams.height + dp(6)
                use.y = (if (above >= minimum) above else below)
                    .coerceIn(minimum, (view.bottom - bottomInset - use.height - dp(8)).toFloat().coerceAtLeast(minimum))
            }
        }
        compass.rotation = -ready.cameraPosition.bearing.toFloat()
    }

    private fun dp(value: Int) = (value * activity.resources.displayMetrics.density).roundToInt()
    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }
    private fun pill(label: String) = TextView(activity).apply {
        text = label
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
        textSize = 14f
        setPadding(dp(14), dp(6), dp(14), dp(6))
        background = rounded(0xff203443.toInt(), 24)
        minHeight = dp(44)
        elevation = dp(3).toFloat()
    }
    private fun iconButton(icon: Int, description: Int, click: () -> Unit) = ImageButton(activity).apply {
        setImageResource(icon)
        imageTintList = if (icon == R.drawable.ic_rainshine_compass) null else ColorStateList.valueOf(Color.WHITE)
        contentDescription = activity.getString(description)
        background = rounded(0xff203443.toInt(), 24)
        setPadding(dp(12), dp(12), dp(12), dp(12))
        scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
        elevation = dp(3).toFloat()
        setOnClickListener { click() }
    }
    private fun addDot(color: Int, size: Int) = View(activity).apply {
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color)
            setStroke(dp(2), Color.WHITE)
        }
        visibility = View.GONE
        root.addView(this, FrameLayout.LayoutParams(dp(size), dp(size), Gravity.TOP or Gravity.START))
    }

    private fun requestCurrentPosition() {
        val fine = ContextCompat.checkSelfPermission(activity, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(activity, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!fine && !coarse) {
            activity.requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), LOCATION_PERMISSION)
            return
        }
        locate(fine)
    }

    fun onRequestPermissionsResult(requestCode: Int, grantResults: IntArray) {
        if (requestCode != LOCATION_PERMISSION || disposed) return
        if (grantResults.any { it == PackageManager.PERMISSION_GRANTED }) requestCurrentPosition()
        else Toast.makeText(activity, R.string.rainshine_map_location_permission, Toast.LENGTH_SHORT).show()
    }

    @SuppressLint("MissingPermission")
    private fun locate(fine: Boolean) {
        cancelLocation()
        val manager = activity.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val providers = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(LocationManager.FUSED_PROVIDER)
            add(LocationManager.NETWORK_PROVIDER)
            if (fine) add(LocationManager.GPS_PROVIDER)
        }.filter { runCatching { manager.isProviderEnabled(it) }.getOrDefault(false) }
        if (providers.isEmpty()) {
            Toast.makeText(activity, R.string.rainshine_map_location_unavailable, Toast.LENGTH_SHORT).show()
            return
        }
        recenter.isEnabled = false
        recenter.alpha = .65f
        Toast.makeText(activity, R.string.rainshine_map_location_wait, Toast.LENGTH_SHORT).show()
        val generation = locationGeneration
        var remaining = providers.size
        fun finishFailure() {
            if (generation != locationGeneration) return
            cancelLocation()
            Toast.makeText(activity, R.string.rainshine_map_location_unavailable, Toast.LENGTH_SHORT).show()
        }
        locationTimeout = Runnable { finishFailure() }.also { handler.postDelayed(it, 15000) }
        for (provider in providers) {
            if (generation != locationGeneration) break
            val signal = CancellationSignal()
            locationSignals.add(signal)
            try {
                LocationManagerCompat.getCurrentLocation(manager, provider, signal, ContextCompat.getMainExecutor(activity)) { fix ->
                    if (generation == locationGeneration && !disposed && !activity.isFinishing && !activity.isDestroyed) {
                        val point = fix?.let { validPoint(it.latitude, it.longitude) }
                        if (point == null) {
                            remaining--
                            if (remaining == 0) finishFailure()
                        } else {
                            cancelLocation()
                            current = point
                            map?.let { ready ->
                                ready.animateCamera(CameraUpdateFactory.newCameraPosition(CameraPosition.Builder(ready.cameraPosition)
                                    .target(point).zoom(max(ready.cameraPosition.zoom, if (fine) 13.0 else 10.0)).build()))
                            }
                            updateAnchoredViews()
                        }
                    }
                }
            } catch (_: SecurityException) {
                remaining--
            } catch (_: IllegalArgumentException) {
                remaining--
            }
        }
        if (remaining == 0) finishFailure()
    }

    private fun cancelLocation() {
        locationGeneration++
        locationTimeout?.let { handler.removeCallbacks(it) }
        locationTimeout = null
        locationSignals.forEach { it.cancel() }
        locationSignals.clear()
        if (::recenter.isInitialized) {
            recenter.isEnabled = true
            recenter.alpha = 1f
        }
    }

    private fun queryElevation(point: LatLng) {
        val generation = ++elevationGeneration
        elevationCall?.cancel()
        elevation.visibility = View.VISIBLE
        elevation.setText(R.string.rainshine_map_elevation_wait)
        val request = Request.Builder()
            .url("https://api.open-meteo.com/v1/elevation?latitude=${point.latitude}&longitude=${point.longitude}")
            .header("User-Agent", "Rainshine/0.1 (+https://github.com/Algoraphics/breezy-weather)")
            .build()
        elevationCall = http.newCall(request).also { call ->
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) = showElevation(generation, null)
                override fun onResponse(call: Call, response: Response) {
                    val value = response.use {
                        if (!it.isSuccessful) null else runCatching {
                            JSONObject(it.body.string()).getJSONArray("elevation").getDouble(0)
                        }.getOrNull()?.takeIf { h -> h.isFinite() }
                    }
                    showElevation(generation, value)
                }
            })
        }
    }
    private fun showElevation(generation: Int, meters: Double?) = activity.runOnUiThread {
        if (!disposed && !activity.isFinishing && !activity.isDestroyed && elevationGeneration == generation) {
            elevation.text = if (meters == null) activity.getString(R.string.rainshine_map_elevation_unavailable)
            else activity.getString(R.string.rainshine_map_elevation_format, (meters * 3.2808399).roundToInt(), meters.roundToInt())
        }
    }

    fun onStart() {
        if (disposed || started) return
        started = true
        mapView?.onStart()
    }

    fun onResume() {
        if (disposed || resumed) return
        onStart()
        resumed = true
        mapView?.onResume()
        weatherLayers?.onResume()
    }

    fun onPause() {
        cancelLocation()
        weatherLayers?.onPause()
        if (!resumed) return
        resumed = false
        mapView?.onPause()
    }

    fun onStop() {
        onPause()
        if (!started) return
        started = false
        mapView?.onStop()
    }

    fun onLowMemory() { mapView?.onLowMemory() }

    fun saveState(outState: Bundle) {
        mapView?.onSaveInstanceState(outState)
        outState.putBoolean("topo", topo)
        selected?.let {
            outState.putDouble("selectedLat", it.latitude)
            outState.putDouble("selectedLon", it.longitude)
        }
    }

    fun onDestroy() {
        if (disposed) return
        disposed = true
        weatherLayers?.onDestroy()
        weatherLayers = null
        onStop()
        elevationGeneration++
        elevationCall?.cancel()
        mapView?.onDestroy()
        mapView = null
        map = null
    }

    companion object {
        const val LOCATION_PERMISSION = 117
    }
}
