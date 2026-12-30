/*
 * Rainshine native map activity for tablet/fallback entry points.
 * Distributed under GNU LGPL version 3; see LICENSE.
 */
package org.breezyweather.ui.map

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.MotionEvent
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import org.breezyweather.R

class ForecastMapActivity : Activity() {
    private var panel: ForecastMapPanel? = null
    private val edgeBackGesture by lazy { MapEdgeBackGesture(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 34) {
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, R.anim.slide_in_right, R.anim.slide_out_left)
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, R.anim.slide_in_left, R.anim.slide_out_right)
        }
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val view = ForecastMapPanel(
            this,
            intent.getDoubleExtra("latitude", Double.NaN),
            intent.getDoubleExtra("longitude", Double.NaN),
            savedInstanceState,
            embedded = false,
            onClose = { finish() },
            onSelect = { latitude, longitude ->
                setResult(RESULT_OK, Intent().putExtra("latitude", latitude).putExtra("longitude", longitude))
                finish()
            },
            onFallback = { latitude, longitude ->
                val fallback = Intent(this, RasterForecastMapActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_FORWARD_RESULT)
                    .putExtra("latitude", latitude).putExtra("longitude", longitude)
                startActivity(fallback)
                finish()
            }
        )
        panel = view
        setContentView(view.root)
        ViewCompat.requestApplyInsets(view.root)
        view.applyWindowStyle()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        panel?.onRequestPermissionsResult(requestCode, grantResults)
    }
    override fun onStart() { super.onStart(); panel?.onStart() }
    override fun onResume() { super.onResume(); panel?.onResume() }
    override fun onPause() { panel?.onPause(); super.onPause() }
    override fun onStop() { panel?.onStop(); super.onStop() }
    override fun onLowMemory() { super.onLowMemory(); panel?.onLowMemory() }
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        panel?.saveState(outState)
    }
    override fun onDestroy() {
        panel?.onDestroy()
        panel = null
        super.onDestroy()
    }

    private fun dispatchToMap(event: MotionEvent): Boolean = super.dispatchTouchEvent(event)

    override fun dispatchTouchEvent(event: MotionEvent): Boolean = edgeBackGesture.dispatch(
        event, window.decorView.width, window.decorView.height,
        panel?.safeTopInset ?: 0, panel?.safeBottomInset ?: 0, ::dispatchToMap,
        allowStart = panel?.isWeatherControlAt(event.rawX, event.rawY) != true
    ) { finish() }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (panel?.dismissWeatherMenu() != true) super.onBackPressed()
    }

    override fun finish() {
        super.finish()
        if (Build.VERSION.SDK_INT < 34) {
            @Suppress("DEPRECATION")
            overridePendingTransition(R.anim.slide_in_left, R.anim.slide_out_right)
        }
    }
}
