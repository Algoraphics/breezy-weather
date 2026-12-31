/*
 * Rainshine forecast overview rows. Part of the LGPL-3.0 Breezy Weather fork.
 */
package org.breezyweather.ui.common.widgets.trend.item

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Path
import android.graphics.RectF
import androidx.core.graphics.ColorUtils
import android.graphics.Paint
import android.graphics.drawable.Drawable
import android.view.View
import org.breezyweather.R
import org.breezyweather.common.extensions.dpToPx
import org.breezyweather.common.extensions.fontScaleToApply
import org.breezyweather.common.extensions.getTypefaceFromTextAppearance
import kotlin.math.ceil
import kotlin.math.roundToInt

internal class ForecastOverviewRows(
    private val context: Context,
    compact: Boolean = false,
    private val showGustPill: Boolean = true,
) {
    private val paint = textPaint(context, compact)
    private val gustPaint = makeGustPaint(context, compact)
    private val gustHeight = measureGustHeight(context, compact)
    private val gustPaddingHorizontal = context.dpToPx(if (compact) 4f else 6f)
    private val gap = context.dpToPx(if (compact) 1f else 2f)
    private val arrowSize = context.dpToPx(if (compact) 13f else 16f).toInt()
    private var enabled = false
    private var rainBars: HourlyRainBars? = null
    val hasRainBars: Boolean
        get() = rainBars != null
    private val rowMetrics = paint.fontMetrics
    private val rowHeight = rowMetrics.bottom - rowMetrics.top
    private val rainHeight = rowHeight * 2
    private var rainBottom = 0f
    val precipitationHeight: Float
        get() = if (enabled) rainHeight + 2 * gap else 0f
    var rainPlot: RainPlot? = null
        private set
    private var showWind = false
    private var amount = ""
    private var chance = ""
    private var rainDropCount = 0
    private val raindrop by lazy {
        Path().apply {
            moveTo(0.5f, 0f)
            cubicTo(0.36f, 0.24f, 0f, 0.53f, 0f, 0.68f)
            cubicTo(0f, 1.11f, 1f, 1.11f, 1f, 0.68f)
            cubicTo(1f, 0.53f, 0.64f, 0.24f, 0.5f, 0f)
            close()
        }
    }
    private var speed = ""
    private var gust: String? = null
    private var gustColor = Color.TRANSPARENT
    private var gustTop = 0f
    private var arrow: Drawable? = null
    private var amountBaseline = 0f
    private var chanceBaseline = 0f
    private var windBaseline = 0f
    private var arrowTop = 0f

    companion object {
        private const val BOTTOM_PADDING_REDUCTION_DP = 3f
        private val rainBlue = Color.rgb(53, 145, 230)
        private fun textPaint(context: Context, compact: Boolean = false) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            textSize = (context.dpToPx(if (compact) 10f else 12f) * context.fontScaleToApply).toFloat()
            typeface = context.getTypefaceFromTextAppearance(R.style.content_text)
        }

        private fun makeGustPaint(context: Context, compact: Boolean = false) = textPaint(context, compact).apply {
            textSize = (context.dpToPx(if (compact) 9f else 10f) * context.fontScaleToApply).toFloat()
        }

        private fun measureGustHeight(context: Context, compact: Boolean = false): Float {
            val metrics = makeGustPaint(context, compact).fontMetrics
            return metrics.bottom - metrics.top + 2 * context.dpToPx(2f)
        }

        // Reserve the full new row height in addition to the original trend item.
        // The same font metrics, arrow and gaps are used by measureTop/measureBottom.
        fun expandedHeight(context: Context, baseHeightRes: Int): Int {
            val metrics = textPaint(context).fontMetrics
            val extra = 3 * (metrics.bottom - metrics.top) +
                5 * context.dpToPx(2f) + context.dpToPx(16f).toInt() + measureGustHeight(context)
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

    fun set(
        amount: String,
        chance: String,
        speed: String,
        arrow: Drawable?,
        gust: String? = null,
        gustColor: Int = Color.TRANSPARENT,
        chancePercent: Float? = null,
    ) {
        enabled = true
        rainBars = null
        this.amount = amount
        this.chance = chance
        rainDropCount = when {
            chancePercent == null -> 0
            chancePercent >= 75f -> 4
            chancePercent >= 50f -> 3
            chancePercent >= 25f -> 2
            chancePercent > 1f -> 1
            else -> 0
        }
        setWind(speed, arrow, gust, gustColor)
    }

    fun setHourlyRain(
        bars: HourlyRainBars,
        speed: String? = null,
        arrow: Drawable? = null,
        gust: String? = null,
        gustColor: Int = Color.TRANSPARENT,
    ) {
        enabled = true
        rainBars = bars
        setWind(speed, arrow, gust, gustColor)
    }

    private fun setWind(speed: String?, arrow: Drawable?, gust: String?, gustColor: Int) {
        showWind = speed != null
        this.speed = speed.orEmpty()
        this.gust = gust
        this.gustColor = gustColor
        this.arrow = arrow?.apply { setBounds(0, 0, arrowSize, arrowSize) }
    }

    fun bottomMargin(originalMargin: Float): Float = if (showWind) {
        (originalMargin - context.dpToPx(BOTTOM_PADDING_REDUCTION_DP)).coerceAtLeast(0f)
    } else {
        originalMargin
    }

    fun measureTop(startY: Float): Float {
        if (!enabled) return startY
        amountBaseline = startY - rowMetrics.top
        chanceBaseline = amountBaseline + rowHeight + gap
        rainBottom = startY + rainHeight + gap
        rainPlot = rainBars?.let { RainPlot(rainBottom, rainHeight, it.scale) }
        return rainBottom + gap
    }

    fun measureBottom(height: Int, marginBottom: Float): Float {
        if (!showWind) return 0f
        val metrics = paint.fontMetrics
        val lineHeight = metrics.bottom - metrics.top
        val gustSpace = if (showGustPill) gustHeight + gap else 0f
        val windBottom = height - marginBottom - gustSpace
        gustTop = windBottom + gap
        windBaseline = windBottom - metrics.bottom
        arrowTop = windBottom - lineHeight - gap - arrowSize
        return lineHeight + gap * 2 + arrowSize + gustSpace
    }

    fun draw(canvas: Canvas, width: Int, color: Int) {
        if (!enabled) return
        paint.color = color
        val bars = rainBars
        if (bars == null) {
            drawText(canvas, amount, width, amountBaseline)
            drawChance(canvas, width)
        } else {
            drawRainBars(canvas, width, bars)
        }
        if (!showWind) return
        paint.color = color
        arrow?.let {
            val save = canvas.save()
            canvas.translate((width - arrowSize) / 2f, arrowTop)
            it.draw(canvas)
            canvas.restoreToCount(save)
        }
        drawText(canvas, speed, width, windBaseline)
        if (showGustPill) drawGust(canvas, width)
    }

    private fun drawRainBars(canvas: Canvas, width: Int, bars: HourlyRainBars) {
        if (bars.rates.isEmpty()) {
            val center = rainBottom - rainHeight / 2f
            val metrics = paint.fontMetrics
            drawText(canvas, "—", width, center - (metrics.top + metrics.bottom) / 2f)
            return
        }
        val column = width.toFloat() / bars.rates.size
        val inset = minOf(gap / 2f, column / 4f)
        val rtl = context.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
        bars.rates.forEachIndexed { index, rate ->
            val slot = if (rtl) bars.rates.lastIndex - index else index
            val left = slot * column + inset
            val right = (slot + 1) * column - inset
            val height = if (rate == 0.0) {
                context.dpToPx(1f)
            } else {
                maxOf(context.dpToPx(2f), rainHeight * (rate / bars.scale).toFloat())
            }
            paint.color = rainBlue
            paint.alpha = if (rate == 0.0) 80 else 255
            canvas.drawRoundRect(left, rainBottom - height, right, rainBottom, inset, inset, paint)
        }
    }

    private fun drawChance(canvas: Canvas, width: Int) {
        if (rainDropCount == 0) {
            drawText(canvas, chance, width, chanceBaseline)
            return
        }
        val dropWidth = context.dpToPx(4.5f)
        val dropHeight = context.dpToPx(5.5f)
        val clusterWidth = if (rainDropCount == 1) dropWidth else 2 * dropWidth + gap
        val available = width - context.dpToPx(4f) - clusterWidth - gap
        if (available <= 0f) {
            drawText(canvas, chance, width, chanceBaseline)
            return
        }
        val textWidth = paint.measureText(chance)
        val fittedWidth = minOf(textWidth, available)
        val left = (width - clusterWidth - gap - fittedWidth) / 2f
        paint.textScaleX = if (textWidth > available) available / textWidth else 1f
        canvas.drawText(chance, left + fittedWidth / 2f, chanceBaseline, paint)
        paint.textScaleX = 1f

        val metrics = paint.fontMetrics
        val centerY = chanceBaseline + (metrics.top + metrics.bottom) / 2f
        val centerX = left + fittedWidth + gap + clusterWidth / 2f
        paint.color = rainBlue
        if (rainDropCount <= 2) {
            drawRainDropRow(canvas, centerX, centerY - dropHeight / 2f, rainDropCount, dropWidth, dropHeight)
        } else {
            val rowGap = context.dpToPx(1f)
            drawRainDropRow(canvas, centerX, centerY - dropHeight - rowGap / 2f, rainDropCount - 2, dropWidth, dropHeight)
            drawRainDropRow(canvas, centerX, centerY + rowGap / 2f, 2, dropWidth, dropHeight)
        }
    }

    private fun drawRainDropRow(
        canvas: Canvas,
        centerX: Float,
        top: Float,
        count: Int,
        dropWidth: Float,
        dropHeight: Float,
    ) {
        val step = dropWidth + gap
        val start = centerX - (dropWidth + (count - 1) * step) / 2f
        repeat(count) { index ->
            val save = canvas.save()
            canvas.translate(start + index * step, top)
            canvas.scale(dropWidth, dropHeight)
            canvas.drawPath(raindrop, paint)
            canvas.restoreToCount(save)
        }
    }

    private fun drawGust(canvas: Canvas, width: Int) {
        val value = gust ?: return
        if (value.isEmpty() || Color.alpha(gustColor) == 0) return
        val available = (width - context.dpToPx(4f)).coerceAtLeast(1f)
        val maxTextWidth = (available - 2 * gustPaddingHorizontal).coerceAtLeast(1f)
        val textWidth = gustPaint.measureText(value)
        gustPaint.textScaleX = if (textWidth > maxTextWidth) maxTextWidth / textWidth else 1f
        val pillWidth = maxOf(gustHeight, gustPaint.measureText(value) + 2 * gustPaddingHorizontal)
            .coerceAtMost(available)
        val x = width / 2f
        gustPaint.color = gustColor
        canvas.drawRoundRect(RectF(x - pillWidth / 2, gustTop, x + pillWidth / 2, gustTop + gustHeight),
            gustHeight / 2, gustHeight / 2, gustPaint)
        val opaque = gustColor or Color.BLACK
        gustPaint.color = if (ColorUtils.calculateContrast(Color.BLACK, opaque) >=
            ColorUtils.calculateContrast(Color.WHITE, opaque)) Color.BLACK else Color.WHITE
        val metrics = gustPaint.fontMetrics
        canvas.drawText(value, x, gustTop + (gustHeight - metrics.bottom - metrics.top) / 2f, gustPaint)
        gustPaint.textScaleX = 1f
    }

    private fun drawText(canvas: Canvas, value: String, width: Int, baseline: Float) {
        val available = (width - context.dpToPx(4f)).coerceAtLeast(1f)
        val measured = paint.measureText(value)
        paint.textScaleX = if (measured > available) available / measured else 1f
        canvas.drawText(value, width / 2f, baseline, paint)
        paint.textScaleX = 1f
    }
}
