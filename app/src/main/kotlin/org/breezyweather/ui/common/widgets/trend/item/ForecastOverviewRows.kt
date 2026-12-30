/*
 * Rainshine forecast overview rows. Part of the LGPL-3.0 Breezy Weather fork.
 */
package org.breezyweather.ui.common.widgets.trend.item

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.Drawable
import org.breezyweather.R
import org.breezyweather.common.extensions.dpToPx
import org.breezyweather.common.extensions.fontScaleToApply
import org.breezyweather.common.extensions.getTypefaceFromTextAppearance
import kotlin.math.ceil
import kotlin.math.roundToInt

internal class ForecastOverviewRows(private val context: Context) {
    private val paint = textPaint(context)
    private val gap = context.dpToPx(2f)
    private val arrowSize = context.dpToPx(16f).toInt()
    private var enabled = false
    private var amount = ""
    private var chance = ""
    private var speed = ""
    private var arrow: Drawable? = null
    private var amountBaseline = 0f
    private var chanceBaseline = 0f
    private var windBaseline = 0f
    private var arrowTop = 0f

    companion object {
        private const val BOTTOM_PADDING_REDUCTION_DP = 3f
        private fun textPaint(context: Context) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            textSize = (context.dpToPx(12f) * context.fontScaleToApply).toFloat()
            typeface = context.getTypefaceFromTextAppearance(R.style.content_text)
        }

        // Reserve the full new row height in addition to the original trend item.
        // The same font metrics, arrow and gaps are used by measureTop/measureBottom.
        fun expandedHeight(context: Context, baseHeightRes: Int): Int {
            val metrics = textPaint(context).fontMetrics
            val extra = 3 * (metrics.bottom - metrics.top) +
                4 * context.dpToPx(2f) + context.dpToPx(16f).toInt()
            return context.resources.getDimensionPixelSize(baseHeightRes) + ceil(extra).toInt() -
                context.dpToPx(BOTTOM_PADDING_REDUCTION_DP).toInt()
        }

        // Both overview charts have the same plot margins. The daily column has
        // one extra date row, so subtract its actual scaled height from hourly.
        fun matchedHourlyHeight(context: Context): Int {
            val datePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = context.getTypefaceFromTextAppearance(R.style.content_text)
                textSize = context.resources.getDimensionPixelSize(R.dimen.content_text_size).toFloat()
            }
            val metrics = datePaint.fontMetrics
            val dateRowHeight = metrics.bottom - metrics.top + 2 * context.dpToPx(2f)
            return expandedHeight(context, R.dimen.daily_trend_item_height) - dateRowHeight.roundToInt()
        }
    }

    fun set(amount: String, chance: String, speed: String, arrow: Drawable?) {
        enabled = true
        this.amount = amount
        this.chance = chance
        this.speed = speed
        this.arrow = arrow?.apply { setBounds(0, 0, arrowSize, arrowSize) }
    }

    fun bottomMargin(originalMargin: Float): Float = if (enabled) {
        (originalMargin - context.dpToPx(BOTTOM_PADDING_REDUCTION_DP)).coerceAtLeast(0f)
    } else {
        originalMargin
    }

    fun measureTop(startY: Float): Float {
        if (!enabled) return startY
        val metrics = paint.fontMetrics
        val height = metrics.bottom - metrics.top
        amountBaseline = startY - metrics.top
        chanceBaseline = amountBaseline + height + gap
        return startY + height * 2 + gap * 2
    }

    fun measureBottom(height: Int, marginBottom: Float): Float {
        if (!enabled) return 0f
        val metrics = paint.fontMetrics
        val lineHeight = metrics.bottom - metrics.top
        windBaseline = height - marginBottom - metrics.bottom
        arrowTop = height - marginBottom - lineHeight - gap - arrowSize
        return lineHeight + gap * 2 + arrowSize
    }

    fun draw(canvas: Canvas, width: Int, color: Int) {
        if (!enabled) return
        paint.color = color
        drawText(canvas, amount, width, amountBaseline)
        drawText(canvas, chance, width, chanceBaseline)
        arrow?.let {
            val save = canvas.save()
            canvas.translate((width - arrowSize) / 2f, arrowTop)
            it.draw(canvas)
            canvas.restoreToCount(save)
        }
        drawText(canvas, speed, width, windBaseline)
    }

    private fun drawText(canvas: Canvas, value: String, width: Int, baseline: Float) {
        val available = (width - context.dpToPx(4f)).coerceAtLeast(1f)
        val measured = paint.measureText(value)
        paint.textScaleX = if (measured > available) available / measured else 1f
        canvas.drawText(value, width / 2f, baseline, paint)
        paint.textScaleX = 1f
    }
}
