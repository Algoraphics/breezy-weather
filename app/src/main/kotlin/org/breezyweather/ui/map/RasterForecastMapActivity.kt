/*
 * Rainshine forecast map. Part of a modified Breezy Weather build.
 * Distributed under GNU LGPL version 3; see LICENSE.
 */
package org.breezyweather.ui.map

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.MotionEvent
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import org.breezyweather.R

class RasterForecastMapActivity : Activity() {
    private var mapView: WebView? = null
    private var topInsetPx = 0
    private var bottomInsetPx = 0
    private var creditInsetPx = 0

    private fun applyMapTopInset(view: WebView) {
        view.evaluateJavascript(
            "window.setRainshineTopInset && window.setRainshineTopInset($topInsetPx, $bottomInsetPx, $creditInsetPx)", null
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (android.os.Build.VERSION.SDK_INT >= 34) {
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, R.anim.slide_in_right, R.anim.slide_out_left)
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, R.anim.slide_in_left, R.anim.slide_out_right)
        }
        val lat = intent.getDoubleExtra("latitude", Double.NaN)
        val lon = intent.getDoubleExtra("longitude", Double.NaN)
        val hasInitial = lat.isFinite() && lon.isFinite() &&
            lat in -90.0..90.0 && lon in -180.0..180.0
        val template = assets.open("rainshine-map.html").bufferedReader().use { it.readText() }
        val html = template
            .replace("__RAINSHINE_LAT__", if (hasInitial) lat.toString() else "37.5")
            .replace("__RAINSHINE_LON__", if (hasInitial) lon.toString() else "-96.0")
            .replace("__RAINSHINE_HAS_INITIAL__", hasInitial.toString())

        val view = WebView(this)
        mapView = view
        view.settings.apply {
            javaScriptEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            domStorageEnabled = true
            mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
            userAgentString += " Rainshine/0.1 (+https://github.com/Algoraphics/breezy-weather)"
        }
        view.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String) {
                super.onPageFinished(view, url)
                applyMapTopInset(view)
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (request.isForMainFrame) handleNavigation(request.url)
                return true
            }

            @Suppress("DEPRECATION")
            override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean {
                handleNavigation(Uri.parse(url))
                return true
            }
        }

        // Map tiles extend behind both bars; pass safe control insets to the HTML.
        WindowCompat.setDecorFitsSystemWindows(window, false)
        @Suppress("DEPRECATION")
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        @Suppress("DEPRECATION")
        window.navigationBarColor = android.graphics.Color.TRANSPARENT
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            window.isStatusBarContrastEnforced = false
            window.isNavigationBarContrastEnforced = false
        }
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        val container = FrameLayout(this).apply {
            setBackgroundColor(android.graphics.Color.rgb(28, 45, 61))
            addView(view, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            ))
        }
        ViewCompat.setOnApplyWindowInsetsListener(container) { root, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            root.setPadding(bars.left, 0, bars.right, 0)
            topInsetPx = bars.top
            bottomInsetPx = bars.bottom
            val tappableBottom = insets.getInsets(WindowInsetsCompat.Type.tappableElement()).bottom
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                window.isNavigationBarContrastEnforced = tappableBottom > 0
            }
            creditInsetPx = maxOf(
                tappableBottom,
                insets.getInsets(WindowInsetsCompat.Type.displayCutout()).bottom,
                bars.bottom / 2
            )
            applyMapTopInset(view)
            insets
        }
        setContentView(container)
        ViewCompat.requestApplyInsets(container)
        view.loadDataWithBaseURL("https://appassets.androidplatform.net/", html, "text/html", "UTF-8", null)
    }

    private fun handleNavigation(uri: Uri) {
        if (uri.toString() == "https://www.openstreetmap.org/copyright") {
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, uri)) }
            return
        }
        if (uri.scheme != "rainshine") return
        when (uri.host) {
            "cancel" -> finish()
            "select" -> {
                val latitude = uri.getQueryParameter("latitude")?.toDoubleOrNull() ?: return
                val longitude = uri.getQueryParameter("longitude")?.toDoubleOrNull() ?: return
                if (!latitude.isFinite() || !longitude.isFinite() ||
                    latitude !in -90.0..90.0 || longitude !in -180.0..180.0
                ) return
                val result = Intent()
                    .putExtra("latitude", latitude)
                    .putExtra("longitude", longitude)
                setResult(RESULT_OK, result)
                finish()
            }
        }
    }

    private val edgeBackGesture by lazy { MapEdgeBackGesture(this) }

    private fun dispatchToMap(event: MotionEvent): Boolean = super.dispatchTouchEvent(event)

    override fun dispatchTouchEvent(event: MotionEvent): Boolean = edgeBackGesture.dispatch(
        event, window.decorView.width, window.decorView.height,
        topInsetPx, bottomInsetPx, ::dispatchToMap
    ) { finish() }

    override fun finish() {
        super.finish()
        if (android.os.Build.VERSION.SDK_INT < 34) {
            @Suppress("DEPRECATION")
            overridePendingTransition(R.anim.slide_in_left, R.anim.slide_out_right)
        }
    }

    override fun onDestroy() {
        mapView?.apply {
            stopLoading()
            (parent as? android.view.ViewGroup)?.removeView(this)
            destroy()
        }
        mapView = null
        super.onDestroy()
    }
}
