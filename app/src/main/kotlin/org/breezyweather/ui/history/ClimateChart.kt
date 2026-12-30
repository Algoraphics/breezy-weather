/* Rainshine climate chart, LGPL-3.0. */
package org.breezyweather.ui.history

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import org.breezyweather.R
import org.breezyweather.common.extensions.formatMeasure
import org.breezyweather.common.extensions.getThemeColor
import org.breezyweather.domain.settings.SettingsManager
import org.breezyweather.sources.openmeteo.RainshineMonthlyNormal
import org.breezyweather.unit.formatting.UnitWidth
import org.breezyweather.unit.temperature.Temperature.Companion.celsius
import org.breezyweather.unit.precipitation.Precipitation.Companion.millimeters
import org.breezyweather.unit.speed.Speed.Companion.metersPerSecond
import java.time.Month
import java.time.format.TextStyle
import java.util.Locale

internal enum class ClimateMetric { TEMPERATURE, PRECIPITATION, WIND }

internal class ClimateChart(
    context: Context,
    normals: List<RainshineMonthlyNormal>,
    currentMonth: Int,
    metric: ClimateMetric,
    onOpen: (() -> Unit)? = null,
) : HorizontalScrollView(context) {
    private val plot = ClimatePlot(context, normals, currentMonth, metric)
    init {
        isHorizontalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
        addView(plot, ViewGroup.LayoutParams(1, ViewGroup.LayoutParams.MATCH_PARENT))
        if (onOpen != null) plot.setOnClickListener { onOpen() }
    }
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val columnWidth = (View.MeasureSpec.getSize(widthMeasureSpec) / 5).coerceAtLeast(1)
        plot.layoutParams.width = columnWidth * 12
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }
}

private class ClimatePlot(
    context: Context,
    normals: List<RainshineMonthlyNormal>,
    currentMonth: Int,
    private val metric: ClimateMetric,
) : View(context) {
    private val monthNumbers = List(12) { ((currentMonth - 1 - 2 + it + 12) % 12) + 1 }
    private val data = monthNumbers.map { month -> normals.firstOrNull { it.month == month } }
    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val titleColor = context.getThemeColor(R.attr.colorTitleText)
    private val mutedColor = context.getThemeColor(R.attr.colorBodyText)
    private val highColor = 0xffe79b35.toInt()
    private val lowColor = 0xff54a5d8.toInt()
    private val temperatureUnit = SettingsManager.getInstance(context).getTemperatureUnit(context)
    private val monthNames = monthNumbers.map { Month.of(it).getDisplayName(TextStyle.SHORT, Locale.getDefault()) }
    private val primary = data.map {
        when (metric) {
            ClimateMetric.TEMPERATURE -> it?.highCelsius
            ClimateMetric.PRECIPITATION -> it?.precipitationMillimeters
            ClimateMetric.WIND -> it?.windMetersPerSecond
        }?.takeIf(Double::isFinite)
    }
    private val secondary = if (metric == ClimateMetric.TEMPERATURE) data.map { it?.lowCelsius?.takeIf(Double::isFinite) } else emptyList()
    init {
        contentDescription = monthNames.indices.joinToString("; ") { index ->
            "${monthNames[index]}: ${primary[index]?.let(::label) ?: "unavailable"}" +
                (secondary.getOrNull(index)?.let { ", low ${label(it)}" } ?: "")
        }
    }
    private fun label(value: Double): String = when (metric) {
        ClimateMetric.TEMPERATURE -> value.celsius.formatMeasure(context, temperatureUnit, valueWidth = UnitWidth.NARROW, unitWidth = UnitWidth.NARROW)
        ClimateMetric.PRECIPITATION -> value.millimeters.formatMeasure(context, valueWidth = UnitWidth.NARROW, unitWidth = UnitWidth.NARROW)
        ClimateMetric.WIND -> value.metersPerSecond.formatMeasure(context, valueWidth = UnitWidth.NARROW, unitWidth = UnitWidth.NARROW)
    }
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val all = (primary + secondary).filterNotNull()
        val low = if (metric == ClimateMetric.TEMPERATURE) all.minOrNull() ?: 0.0 else 0.0
        val high = all.maxOrNull() ?: 0.0
        val range = (high - low).coerceAtLeast(1.0)
        val column = width / 12f
        val top = 40f * density
        val bottom = (height - 27f * density).coerceAtLeast(top + 1f)
        fun x(i: Int) = column * (i + .5f)
        fun y(v: Double) = bottom - ((v - low) / range).toFloat() * (bottom - top)
        paint.textSize = 12f * density
        paint.strokeWidth = density
        paint.color = mutedColor
        paint.alpha = 55
        for (i in 0..3) {
            val lineY = top + (bottom - top) * i / 3f
            canvas.drawLine(0f, lineY, width.toFloat(), lineY, paint)
        }
        paint.alpha = 255
        for (i in monthNames.indices) {
            paint.color = if (i == 2) titleColor else mutedColor
            paint.textSize = 14f * density
            paint.isFakeBoldText = i == 2
            canvas.drawText(monthNames[i], x(i), 19f * density, paint)
            paint.isFakeBoldText = false
        }
        fun series(values: List<Double?>, color: Int, labelsAbove: Boolean) {
            paint.color = color
            paint.strokeWidth = 2f * density
            values.forEachIndexed { i, v ->
                if (v != null && i > 0) values[i - 1]?.let { prev ->
                    canvas.drawLine(x(i - 1), y(prev), x(i), y(v), paint)
                }
            }
            values.forEachIndexed { i, v ->
                paint.textSize = 12f * density
                if (v == null) {
                    paint.color = mutedColor
                    canvas.drawText("—", x(i), bottom + 16f * density, paint)
                    paint.color = color
                } else {
                    canvas.drawCircle(x(i), y(v), 2.5f * density, paint)
                    val label = label(v)
                    val measured = paint.measureText(label)
                    paint.textScaleX = if (measured > column - 4f * density) (column - 4f * density).coerceAtLeast(1f) / measured else 1f
                    canvas.drawText(label, x(i), y(v) + if (labelsAbove) -7f * density else 15f * density, paint)
                    paint.textScaleX = 1f
                }
            }
        }
        series(primary, if (metric == ClimateMetric.TEMPERATURE) highColor else lowColor, true)
        if (secondary.isNotEmpty()) series(secondary, lowColor, false)
    }
}
