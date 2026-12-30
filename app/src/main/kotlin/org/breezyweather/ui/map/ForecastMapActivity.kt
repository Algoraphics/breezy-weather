/*
 * Rainshine forecast map. Part of a modified Breezy Weather build.
 * Distributed under GNU LGPL version 3; see LICENSE.
 */
package org.breezyweather.ui.map

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.view.MotionEvent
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

class ForecastMapActivity : Activity() {
    private var mapView: MapView? = null
    private var map: MapLibreMap? = null
    private lateinit var root: FrameLayout
    private lateinit var back: ImageButton
    private lateinit var recenter: ImageButton
    private lateinit var compass: ImageButton
    private lateinit var layers: TextView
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 34) {
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, R.anim.slide_in_right, R.anim.slide_out_left)
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, R.anim.slide_in_left, R.anim.slide_out_right)
        }
        try {
            MapLibre.getInstance(this)
            mapView = MapView(this, MapLibreMapOptions().setPrefetchZoomDelta(0))
        } catch (_: LinkageError) {
            openRasterFallback()
            return
        } catch (_: RuntimeException) {
            openRasterFallback()
            return
        }
        val view = mapView ?: return
        WindowCompat.setDecorFitsSystemWindows(window, false)
        @Suppress("DEPRECATION")
        window.statusBarColor = Color.TRANSPARENT
        @Suppress("DEPRECATION")
        window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isStatusBarContrastEnforced = false
            window.isNavigationBarContrastEnforced = false
        }
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }

        root = FrameLayout(this).apply {
            setBackgroundColor(Color.rgb(28, 45, 61))
            addView(view, FrameLayout.LayoutParams(-1, -1))
        }
        scrim = View(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0x66000000, 0x26000000)
            )
        }
        root.addView(scrim, FrameLayout.LayoutParams(-1, 0, Gravity.TOP))
        bottomScrim = View(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0x00000000, 0x55000000)
            )
        }
        root.addView(bottomScrim, FrameLayout.LayoutParams(-1, 0, Gravity.BOTTOM))
        selectedDot = addDot(0xff0879c4.toInt(), 18)
        currentDot = addDot(0xff2988f0.toInt(), 14)
        back = iconButton(R.drawable.ic_toolbar_back, android.R.string.cancel) { finish() }
        layers = pill(getString(R.string.rainshine_map_street)).apply {
            setOnClickListener {
                topo = !topo
                getPreferences(MODE_PRIVATE).edit().putBoolean("topo", topo).apply()
                loadMapStyle()
            }
        }
        root.addView(back, FrameLayout.LayoutParams(dp(48), dp(48), Gravity.TOP or Gravity.START))
        root.addView(layers, FrameLayout.LayoutParams(-2, dp(48), Gravity.TOP or Gravity.END))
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
        attribution = TextView(this).apply {
            textSize = 10f
            setTextColor(Color.DKGRAY)
            setLinkTextColor(Color.DKGRAY)
            setPadding(dp(4), dp(2), dp(4), dp(2))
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
        use = pill(getString(R.string.rainshine_map_use_point)).apply {
            visibility = View.GONE
            setOnClickListener { selected?.let { completeSelection(it) } }
        }
        root.addView(use, FrameLayout.LayoutParams(-2, dp(44), Gravity.TOP or Gravity.START))
        error = pill(getString(R.string.rainshine_map_load_failed)).apply {
            textSize = 12f
            visibility = View.GONE
            setOnClickListener { openRasterFallback() }
        }
        root.addView(error, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL))

        ViewCompat.setOnApplyWindowInsetsListener(root) { container, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            // Render the entire map under both system bars. Only controls need safe insets.
            container.setPadding(bars.left, 0, bars.right, 0)
            topInset = bars.top
            bottomInset = bars.bottom
            val tappableBottom = insets.getInsets(WindowInsetsCompat.Type.tappableElement()).bottom
            val cutoutBottom = insets.getInsets(WindowInsetsCompat.Type.displayCutout()).bottom
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                window.isNavigationBarContrastEnforced = tappableBottom > 0
            }
            creditInset = maxOf(tappableBottom, cutoutBottom, bottomInset / 2)
            updateControlsInsets()
            insets
        }
        root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> updateAnchoredViews() }
        setContentView(root)
        ViewCompat.requestApplyInsets(root)
        updateControlsInsets()

        topo = savedInstanceState?.getBoolean("topo") ?: getPreferences(MODE_PRIVATE).getBoolean("topo", false)
        view.onCreate(savedInstanceState)
        view.addOnDidFailLoadingMapListener { error.visibility = View.VISIBLE }
        view.getMapAsync { ready ->
            if (isFinishing || isDestroyed) return@getMapAsync
            map = ready
            ready.uiSettings.apply {
                isLogoEnabled = false
                isAttributionEnabled = false // visible, linked credits are drawn above
                isCompassEnabled = false
                isRotateGesturesEnabled = true
                isTiltGesturesEnabled = false
            }
            val initial = validPoint(intent.getDoubleExtra("latitude", Double.NaN),
                intent.getDoubleExtra("longitude", Double.NaN))
            if (savedInstanceState == null) {
                ready.cameraPosition = CameraPosition.Builder()
                    .target(initial ?: LatLng(37.5, -96.0))
                    .zoom(if (initial != null) 12.0 else 4.0).build()
            }
            ready.addOnMapClickListener { point ->
                validPoint(point.latitude, point.longitude)?.let {
                    selected = it
                    updateAnchoredViews()
                    queryElevation(it)
                }
                true
            }
            ready.addOnCameraMoveListener { updateAnchoredViews() }
            ready.addOnCameraIdleListener { updateAnchoredViews() }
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
        layers.setText(if (usingTopo) R.string.rainshine_map_topo else R.string.rainshine_map_street)
        val credits = if (usingTopo) "USGS National Map" else "© OpenStreetMap contributors · OpenMapTiles"
        attribution.text = SpannableString(credits).apply {
            if (usingTopo) {
                setSpan(URLSpan("https://www.usgs.gov/programs/national-geospatial-program/national-map"), 0, length, 0)
            } else {
                val separator = credits.indexOf(" · ")
                setSpan(URLSpan("https://www.openstreetmap.org/copyright"), 0, separator, 0)
                setSpan(URLSpan("https://openmaptiles.org/"), separator + 3, length, 0)
            }
        }
        val style = if (usingTopo) "asset://rainshine-topo-style.json"
            else "https://tiles.openfreemap.org/styles/liberty"
        ready.setStyle(Style.Builder().fromUri(style)) {
            if (topo == usingTopo) {
                error.visibility = View.GONE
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
        setResult(RESULT_OK, Intent().putExtra("latitude", point.latitude).putExtra("longitude", point.longitude))
        finish()
    }

    private fun openRasterFallback() {
        if (isFinishing) return
        val point = map?.cameraPosition?.target
        val fallback = Intent(this, RasterForecastMapActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_FORWARD_RESULT)
        intent.extras?.let { fallback.putExtras(it) }
        point?.let { fallback.putExtra("latitude", it.latitude).putExtra("longitude", it.longitude) }
        startActivity(fallback)
        finish()
    }

    private fun updateControlsInsets() {
        if (!::scrim.isInitialized) return
        scrim.layoutParams = scrim.layoutParams.apply { height = topInset }
        bottomScrim.layoutParams = bottomScrim.layoutParams.apply { height = bottomInset }
        for (control in listOf(back, layers, error)) {
            control.layoutParams = (control.layoutParams as FrameLayout.LayoutParams).apply {
                topMargin = topInset + dp(if (control === error) 68 else 12)
                if (control === back) marginStart = dp(12)
                if (control === layers) marginEnd = dp(12)
            }
        }
        for ((control, offset) in listOf(recenter to 12, compass to 70, elevation to 36)) {
            control.layoutParams = (control.layoutParams as FrameLayout.LayoutParams).apply {
                bottomMargin = bottomInset + dp(offset)
            }
        }
        // Credits can sit lower in gesture mode, but stay clear of three-button navigation.
        attribution.layoutParams = (attribution.layoutParams as FrameLayout.LayoutParams).apply {
            bottomMargin = creditInset + dp(3)
        }
        updateAnchoredViews()
    }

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
                use.post { if (!isDestroyed) updateAnchoredViews() }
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

    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()
    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }
    private fun pill(label: String) = TextView(this).apply {
        text = label
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
        textSize = 14f
        setPadding(dp(14), dp(6), dp(14), dp(6))
        background = rounded(0xff203443.toInt(), 24)
        minHeight = dp(44)
        elevation = dp(3).toFloat()
    }
    private fun iconButton(icon: Int, description: Int, click: () -> Unit) = ImageButton(this).apply {
        setImageResource(icon)
        imageTintList = if (icon == R.drawable.ic_rainshine_compass) null else ColorStateList.valueOf(Color.WHITE)
        contentDescription = getString(description)
        background = rounded(0xff203443.toInt(), 24)
        setPadding(dp(12), dp(12), dp(12), dp(12))
        scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
        elevation = dp(3).toFloat()
        setOnClickListener { click() }
    }
    private fun addDot(color: Int, size: Int) = View(this).apply {
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color)
            setStroke(dp(2), Color.WHITE)
        }
        visibility = View.GONE
        root.addView(this, FrameLayout.LayoutParams(dp(size), dp(size), Gravity.TOP or Gravity.START))
    }

    private fun requestCurrentPosition() {
        val fine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!fine && !coarse) {
            requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), LOCATION_PERMISSION)
            return
        }
        locate(fine)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != LOCATION_PERMISSION) return
        if (grantResults.any { it == PackageManager.PERMISSION_GRANTED }) requestCurrentPosition()
        else Toast.makeText(this, R.string.rainshine_map_location_permission, Toast.LENGTH_SHORT).show()
    }

    @SuppressLint("MissingPermission")
    private fun locate(fine: Boolean) {
        cancelLocation()
        val manager = getSystemService(LOCATION_SERVICE) as LocationManager
        val providers = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(LocationManager.FUSED_PROVIDER)
            add(LocationManager.NETWORK_PROVIDER)
            if (fine) add(LocationManager.GPS_PROVIDER)
        }.filter { runCatching { manager.isProviderEnabled(it) }.getOrDefault(false) }
        if (providers.isEmpty()) {
            Toast.makeText(this, R.string.rainshine_map_location_unavailable, Toast.LENGTH_SHORT).show()
            return
        }
        recenter.isEnabled = false
        recenter.alpha = .65f
        Toast.makeText(this, R.string.rainshine_map_location_wait, Toast.LENGTH_SHORT).show()
        val generation = locationGeneration
        var remaining = providers.size
        fun finishFailure() {
            if (generation != locationGeneration) return
            cancelLocation()
            Toast.makeText(this, R.string.rainshine_map_location_unavailable, Toast.LENGTH_SHORT).show()
        }
        locationTimeout = Runnable { finishFailure() }.also { handler.postDelayed(it, 15000) }
        for (provider in providers) {
            if (generation != locationGeneration) break
            val signal = CancellationSignal()
            locationSignals.add(signal)
            try {
                LocationManagerCompat.getCurrentLocation(manager, provider, signal, ContextCompat.getMainExecutor(this)) { fix ->
                    if (generation == locationGeneration && !isFinishing && !isDestroyed) {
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
    private fun showElevation(generation: Int, meters: Double?) = runOnUiThread {
        if (!isFinishing && !isDestroyed && elevationGeneration == generation) {
            elevation.text = if (meters == null) getString(R.string.rainshine_map_elevation_unavailable)
            else getString(R.string.rainshine_map_elevation_format, (meters * 3.2808399).roundToInt(), meters.roundToInt())
        }
    }

    override fun onStart() { super.onStart(); mapView?.onStart() }
    override fun onResume() { super.onResume(); mapView?.onResume() }
    override fun onPause() { cancelLocation(); mapView?.onPause(); super.onPause() }
    override fun onStop() { mapView?.onStop(); super.onStop() }
    override fun onLowMemory() { super.onLowMemory(); mapView?.onLowMemory() }
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        mapView?.onSaveInstanceState(outState)
        outState.putBoolean("topo", topo)
        selected?.let {
            outState.putDouble("selectedLat", it.latitude)
            outState.putDouble("selectedLon", it.longitude)
        }
    }
    private val edgeBackGesture by lazy { MapEdgeBackGesture(this) }

    private fun dispatchToMap(event: MotionEvent): Boolean = super.dispatchTouchEvent(event)

    override fun dispatchTouchEvent(event: MotionEvent): Boolean = edgeBackGesture.dispatch(
        event, window.decorView.width, window.decorView.height,
        topInset, bottomInset, ::dispatchToMap
    ) { finish() }

    override fun finish() {
        super.finish()
        if (Build.VERSION.SDK_INT < 34) {
            @Suppress("DEPRECATION")
            overridePendingTransition(R.anim.slide_in_left, R.anim.slide_out_right)
        }
    }

    override fun onDestroy() {
        cancelLocation()
        elevationGeneration++
        elevationCall?.cancel()
        mapView?.onDestroy()
        mapView = null
        map = null
        super.onDestroy()
    }

    private companion object {
        const val LOCATION_PERMISSION = 117
    }
}
