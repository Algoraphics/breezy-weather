/*
 * Rainshine forecast map. Part of a modified Breezy Weather build.
 * Distributed under GNU LGPL version 3; see LICENSE.
 */
package org.breezyweather.ui.map

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat

class ForecastMapActivity : Activity() {
    private var mapView: WebView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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

        // Android 15+ enforces edge-to-edge for modern target SDKs. Inset the WebView
        // itself rather than placing HTML controls behind system bars.
        WindowCompat.setDecorFitsSystemWindows(window, false)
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
            root.setPadding(bars.left, bars.top, bars.right, bars.bottom)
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
