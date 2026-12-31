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

internal class RainScaleGuides(
    private val context: Context,
    private val compact: Boolean = false,
) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = context.dpToPx(1f)
        textSize = context.dpToPx(if (compact) 8f else 9f) * context.fontScaleToApply
    }
    private val labeledRate = if (compact) {
        Precipitation.PRECIPITATION_HOURLY_HEAVY / 2
    } else {
        Precipitation.PRECIPITATION_HOURLY_HEAVY
    }
    private val label = labeledRate.millimeters.formatMeasureIntensity(context)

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
        val labelY = bottom - plot.height * (labeledRate / plot.scale).toFloat()
        paint.color = lineColor
        if (!compact) {
            val lowerY = bottom - plot.height * (Precipitation.PRECIPITATION_HOURLY_LIGHT / plot.scale).toFloat()
            canvas.drawLine(x, lowerY, x + width, lowerY, paint)
        }

        val labelBackground = if (ColorUtils.calculateLuminance(textColor) < 0.4) Color.WHITE else Color.BLACK
        val rtl = context.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val padding = context.dpToPx(3f)
        val metrics = paint.fontMetrics
        val halfHeight = (metrics.descent - metrics.ascent) / 2f
        val measured = paint.measureText(label)
        val labelWidth = minOf(measured, (width - padding * 2).coerceAtLeast(0f))
        val pillWidth = labelWidth + padding * 2
        val labelLeft = if (rtl) x + width - pillWidth else x
        if (rtl) canvas.drawLine(x, labelY, labelLeft, labelY, paint)
        else canvas.drawLine(labelLeft + pillWidth, labelY, x + width, labelY, paint)

        paint.color = ColorUtils.setAlphaComponent(labelBackground, 224)
        canvas.drawRoundRect(
            labelLeft, labelY - halfHeight, labelLeft + pillWidth, labelY + halfHeight, padding, padding, paint
        )
        paint.color = textColor
        if (measured > labelWidth) paint.textScaleX = labelWidth / measured
        canvas.drawText(label, labelLeft + padding, labelY - (metrics.ascent + metrics.descent) / 2f, paint)
        paint.textScaleX = 1f
    }
}
