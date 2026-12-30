package org.breezyweather.ui.common.widgets.trend.item

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View
import androidx.core.graphics.ColorUtils
import breezyweather.domain.weather.model.Precipitation
import org.breezyweather.R
import org.breezyweather.common.extensions.dpToPx
import org.breezyweather.common.extensions.fontScaleToApply
import org.breezyweather.common.extensions.formatMeasureIntensity
import org.breezyweather.unit.precipitation.Precipitation.Companion.millimeters

internal data class RainPlot(val bottom: Float, val height: Float, val scale: Double)

internal class RainScaleGuides(private val context: Context, private val compact: Boolean = false) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = context.dpToPx(1f)
        textSize = context.dpToPx(if (compact) 8f else 9f) * context.fontScaleToApply
    }
    private val light = Precipitation.PRECIPITATION_HOURLY_LIGHT
    private val moderate = Precipitation.PRECIPITATION_HOURLY_MEDIUM
    private val heavy = Precipitation.PRECIPITATION_HOURLY_HEAVY
    private val lightLabel = if (compact) light.millimeters.formatMeasureIntensity(context)
        else context.getString(R.string.precipitation_intensity_light)
    private val moderateLabel = context.getString(R.string.precipitation_intensity_medium)
    private val heavyLabel = context.getString(R.string.precipitation_intensity_heavy)

    fun draw(canvas: Canvas, plot: RainPlot, x: Float, width: Float, offsetY: Float, textColor: Int) {
        val labelBackground = if (ColorUtils.calculateLuminance(textColor) < 0.4) Color.WHITE else Color.BLACK
        val rtl = context.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val padding = context.dpToPx(3f)
        val metrics = paint.fontMetrics
        val halfHeight = (metrics.descent - metrics.ascent) / 2f

        fun drawLine(rate: Double, label: String) {
            val y = offsetY + plot.bottom - plot.height * (rate / plot.scale).toFloat()
            val labelWidth = minOf(paint.measureText(label), (width - padding * 2).coerceAtLeast(0f))
            val pillWidth = labelWidth + padding * 2
            val labelLeft = if (rtl) x + width - pillWidth else x
            paint.color = ColorUtils.setAlphaComponent(textColor, 100)
            if (rtl) canvas.drawLine(x, y, labelLeft, y, paint)
            else canvas.drawLine(labelLeft + pillWidth, y, x + width, y, paint)
            paint.color = ColorUtils.setAlphaComponent(labelBackground, 224)
            canvas.drawRoundRect(labelLeft, y - halfHeight, labelLeft + pillWidth, y + halfHeight, padding, padding, paint)
            paint.color = textColor
            val measured = paint.measureText(label)
            if (measured > labelWidth) paint.textScaleX = labelWidth / measured
            canvas.drawText(label, labelLeft + padding, y - (metrics.ascent + metrics.descent) / 2f, paint)
            paint.textScaleX = 1f
        }

        if (compact || plot.scale < heavy * 2) drawLine(light, lightLabel)
        if (!compact) {
            if (plot.scale <= heavy) drawLine(moderate, moderateLabel)
            drawLine(heavy, heavyLabel)
        }
    }
}
