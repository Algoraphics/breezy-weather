/*
 * Rainshine map panel backdrop. Part of the LGPL-3.0 Breezy Weather fork.
 */
package org.breezyweather.ui.map

import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.os.Build
import android.view.View
import android.widget.FrameLayout
import androidx.annotation.RequiresApi
import kotlin.math.ceil

/** Shares the live texture-backed map display list with the two panel backgrounds. */
@RequiresApi(Build.VERSION_CODES.S)
internal class WeatherMapBackdrop(context: Context) : FrameLayout(context) {
    private val mapContent = RenderNode("Rainshine map")

    override fun dispatchDraw(canvas: Canvas) {
        if (!canvas.isHardwareAccelerated || width == 0 || height == 0) {
            super.dispatchDraw(canvas)
            return
        }

        mapContent.setPosition(0, 0, width, height)
        val recording = mapContent.beginRecording()
        try {
            super.dispatchDraw(recording)
        } finally {
            mapContent.endRecording()
        }
        canvas.drawRenderNode(mapContent)
    }

    fun panelBackground(panel: View, tint: Int, cornerRadius: Float): Drawable =
        PanelBackground(panel, tint, cornerRadius, 12f * resources.displayMetrics.density).also { drawable ->
            panel.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> drawable.invalidateSelf() }
        }

    private inner class PanelBackground(
        private val panel: View,
        tint: Int,
        private val cornerRadius: Float,
        blurRadius: Float,
    ) : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = tint }
        private val tintAlpha = paint.alpha
        private val outline = Path()
        private val padding = ceil(blurRadius * 3).toInt()
        private val blurredPanel = RenderNode("Rainshine panel blur").apply {
            setRenderEffect(RenderEffect.createBlurEffect(blurRadius, blurRadius, Shader.TileMode.CLAMP))
        }
        private var sampleX = Float.NaN
        private var sampleY = Float.NaN

        override fun onBoundsChange(bounds: Rect) {
            outline.rewind()
            outline.addRoundRect(
                bounds.left.toFloat(), bounds.top.toFloat(), bounds.right.toFloat(), bounds.bottom.toFloat(),
                cornerRadius, cornerRadius, Path.Direction.CW
            )
            blurredPanel.discardDisplayList()
        }

        override fun draw(canvas: Canvas) {
            if (canvas.isHardwareAccelerated && mapContent.hasDisplayList() && !bounds.isEmpty) {
                val x = panel.x - this@WeatherMapBackdrop.x + bounds.left
                val y = panel.y - this@WeatherMapBackdrop.y + bounds.top
                if (!blurredPanel.hasDisplayList() || x != sampleX || y != sampleY) {
                    recordBackdrop(x, y)
                }
                val save = canvas.save()
                canvas.clipPath(outline)
                canvas.drawRenderNode(blurredPanel)
                canvas.restoreToCount(save)
            }
            canvas.drawPath(outline, paint)
        }

        private fun recordBackdrop(x: Float, y: Float) {
            sampleX = x
            sampleY = y
            // Include surrounding map pixels so the blur stays smooth at the panel edges.
            blurredPanel.setPosition(
                bounds.left - padding, bounds.top - padding, bounds.right + padding, bounds.bottom + padding
            )
            val recording = blurredPanel.beginRecording()
            try {
                recording.translate(padding - x, padding - y)
                recording.drawRenderNode(mapContent)
            } finally {
                blurredPanel.endRecording()
            }
        }

        override fun setAlpha(alpha: Int) {
            paint.alpha = tintAlpha * alpha / 255
            blurredPanel.setAlpha(alpha / 255f)
            invalidateSelf()
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            paint.colorFilter = colorFilter
            invalidateSelf()
        }

        @Deprecated("Deprecated in Android")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }
}
