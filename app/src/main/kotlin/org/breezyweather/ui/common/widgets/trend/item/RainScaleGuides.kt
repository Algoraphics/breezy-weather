package org.breezyweather.ui.common.widgets.trend.item

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View
import androidx.core.graphics.ColorUtils
import breezyweather.domain.weather.model.Precipitation
import org.breezyweather.common.extensions.dpToPx
import org.breezyweather.common.extensions.fontScaleToApply
import org.breezyweather.common.extensions.formatMeasureIntensity
import org.breezyweather.unit.precipitation.Precipitation.Companion.millimeters

internal data class RainPlot(val bottom: Float, val height: Float, val scale: Double)

internal class RainScaleGuides(private val context: Context, compact: Boolean = false) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = context.dpToPx(1f)
        textSize = context.dpToPx(if (compact) 8f else 9f) * context.fontScaleToApply
    }
    private val light = Precipitation.PRECIPITATION_HOURLY_LIGHT
    private val heavy = Precipitation.PRECIPITATION_HOURLY_HEAVY
    private val label = heavy.millimeters.formatMeasureIntensity(context)

    fun draw(
        canvas: Canvas,
        plot: RainPlot,
        x: Float,
        width: Float,
        offsetY: Float,
        textColor: Int,
        lineColor: Int,
    ) {
        val bottom = offsetY + plot.bottom
        val lowerY = bottom - plot.height * (light / plot.scale).toFloat()
        val upperY = bottom - plot.height * (heavy / plot.scale).toFloat()
        paint.color = lineColor
        canvas.drawLine(x, lowerY, x + width, lowerY, paint)

        val labelBackground = if (ColorUtils.calculateLuminance(textColor) < 0.4) Color.WHITE else Color.BLACK
        val rtl = context.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val padding = context.dpToPx(3f)
        val metrics = paint.fontMetrics
        val halfHeight = (metrics.descent - metrics.ascent) / 2f
        val measured = paint.measureText(label)
        val labelWidth = minOf(measured, (width - padding * 2).coerceAtLeast(0f))
        val pillWidth = labelWidth + padding * 2
        val labelLeft = if (rtl) x + width - pillWidth else x
        if (rtl) canvas.drawLine(x, upperY, labelLeft, upperY, paint)
        else canvas.drawLine(labelLeft + pillWidth, upperY, x + width, upperY, paint)

        paint.color = ColorUtils.setAlphaComponent(labelBackground, 224)
        canvas.drawRoundRect(
            labelLeft, upperY - halfHeight, labelLeft + pillWidth, upperY + halfHeight, padding, padding, paint
        )
        paint.color = textColor
        if (measured > labelWidth) paint.textScaleX = labelWidth / measured
        canvas.drawText(label, labelLeft + padding, upperY - (metrics.ascent + metrics.descent) / 2f, paint)
        paint.textScaleX = 1f
    }
}
