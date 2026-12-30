/*
 * Rainshine map time ruler. Part of the LGPL-3.0 Breezy Weather fork.
 */
package org.breezyweather.ui.map

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Bundle
import android.text.format.DateFormat
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityNodeInfo
import androidx.core.view.ViewCompat
import org.breezyweather.R
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date
import kotlin.math.abs
import kotlin.math.roundToInt

internal class WeatherTimeRuler(context: Context) : View(context) {
    private data class Tick(val x: Float, val label: String, val spokenTime: String, val major: Boolean)
    private data class Day(val date: LocalDate, val x: Float, val label: String)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val zone = ZoneId.systemDefault()
    private val locale = resources.configuration.locales[0]
    private val dateLabel = DateTimeFormatter.ofPattern("EEE d", locale)
    private val exactTime = DateFormat.getTimeFormat(context)
    private val hourLabel = DateTimeFormatter.ofPattern(
        DateFormat.getBestDateTimePattern(locale, if (DateFormat.is24HourFormat(context)) "Hm" else "h"),
        locale
    )
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var times = emptyList<Long?>()
    private var ticks = emptyList<Tick>()
    private var days = emptyList<Day>()
    private var selected = 0
    private var scroll = 0f
    private var downX = 0f
    private var downScroll = 0f
    private var pointerId = NO_POINTER
    private var dragging = false

    var onScrubStart: () -> Unit = {}
    var onScrub: (Int) -> Unit = {}
    var onScrubEnd: (Int) -> Unit = {}

    init {
        layoutDirection = LAYOUT_DIRECTION_LTR
        isFocusable = true
        isClickable = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        contentDescription = context.getString(R.string.rainshine_layer_time_slider)
    }

    fun showFrames(values: List<Long?>, index: Int) {
        if (times != values) {
            times = values
            rebuildMarks()
        }
        selected = index.coerceIn(0, ticks.lastIndex.coerceAtLeast(0))
        if (pointerId == NO_POINTER) {
            scroll = ticks.getOrNull(selected)?.x ?: 0f
            val description = ticks.getOrNull(selected)?.spokenTime?.takeIf { it.isNotBlank() }
            ViewCompat.setStateDescription(this, description)
        }
        invalidate()
    }

    fun cancelTouch() {
        if (pointerId != NO_POINTER) parent?.requestDisallowInterceptTouchEvent(false)
        pointerId = NO_POINTER
        dragging = false
        scroll = ticks.getOrNull(selected)?.x ?: 0f
        invalidate()
    }

    private fun rebuildMarks() {
        val dayStarts = mutableListOf<Day>()
        var position = 0f
        ticks = times.mapIndexed { index, value ->
            val previous = times.getOrNull(index - 1)
            val next = times.getOrNull(index + 1)
            val fromPrevious = if (value != null && previous != null) value - previous else Long.MAX_VALUE
            val toNext = if (value != null && next != null) next - value else Long.MAX_VALUE
            if (index > 0) {
                position += dp(when {
                    fromPrevious <= 15 * MINUTE -> 19f
                    fromPrevious <= 30 * MINUTE -> 28f
                    fromPrevious <= 60 * MINUTE -> 47f
                    else -> 55f
                })
            }
            val time = value?.let { Instant.ofEpochMilli(it).atZone(zone) }
            val date = time?.toLocalDate()
            if (date != null && dayStarts.lastOrNull()?.date != date) {
                dayStarts.add(Day(date, position, dateLabel.format(date)))
            }
            val dense = minOf(fromPrevious, toNext) <= 30 * MINUTE
            val major = time != null && (!dense || time.minute == 0)
            Tick(
                position,
                if (major && time != null) hourLabel.format(time) else "",
                if (value != null && date != null) "${dateLabel.format(date)}, ${exactTime.format(Date(value))}" else "",
                major
            )
        }
        days = dayStarts
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (ticks.isEmpty()) return
        if (times.getOrNull(selected) == null) {
            paint.color = Color.WHITE
            paint.textSize = sp(12f)
            paint.textAlign = Paint.Align.CENTER
            canvas.drawText(context.getString(R.string.rainshine_layer_time_unknown), width / 2f, dp(38f), paint)
            return
        }

        val center = width / 2f
        val baseline = height - dp(8f)
        val tickTop = dp(29f)
        val tickBottom = dp(42f)
        val selectedX = ticks[selected].x + center - scroll
        val selectedTime = times[selected]?.let { exactTime.format(Date(it)) }.orEmpty()

        paint.textSize = sp(12f)
        paint.textAlign = Paint.Align.CENTER
        val selectedWidth = paint.measureText(selectedTime) / 2f + dp(6f)
        var previousRight = 0f
        for ((i, tick) in ticks.withIndex()) {
            val x = tick.x + center - scroll
            if (x < 0f || x > width) continue
            paint.color = if (i == selected) ACCENT else if (tick.major) 0xffe5edf4.toInt() else 0x8ce5edf4.toInt()
            paint.strokeWidth = dp(if (i == selected) 2.5f else 1f)
            canvas.drawLine(x, if (tick.major || i == selected) tickTop else dp(35f), x, tickBottom, paint)
            if (i == selected || tick.label.isEmpty()) continue
            val textWidth = paint.measureText(tick.label) / 2f
            val left = x - textWidth
            val right = x + textWidth
            if (left >= previousRight && right <= width &&
                (right + dp(3f) < selectedX - selectedWidth || left - dp(3f) > selectedX + selectedWidth)
            ) {
                canvas.drawText(tick.label, x, baseline, paint)
                previousRight = right + dp(5f)
            }
        }

        val pillCenter = selectedX.coerceIn(selectedWidth, (width - selectedWidth).coerceAtLeast(selectedWidth))
        paint.color = SELECTED
        canvas.drawRoundRect(
            pillCenter - selectedWidth, baseline - sp(12f) - dp(3f),
            pillCenter + selectedWidth, baseline + dp(4f), dp(8f), dp(8f), paint
        )
        paint.color = Color.WHITE
        canvas.drawText(selectedTime, pillCenter, baseline, paint)

        drawDays(canvas, center)
    }

    private fun drawDays(canvas: Canvas, center: Float) {
        val anchor = dp(5f)
        val active = days.indexOfLast { it.x + center - scroll <= anchor }.coerceAtLeast(0)
        paint.textAlign = Paint.Align.LEFT
        paint.textSize = sp(13f)
        for (index in active..days.lastIndex) {
            val day = days[index]
            val start = day.x + center - scroll
            val next = days.getOrNull(index + 1)?.let { it.x + center - scroll } ?: Float.POSITIVE_INFINITY
            val labelWidth = paint.measureText(day.label)
            val left = if (index == active) minOf(anchor, next - labelWidth - dp(9f)) else start + dp(5f)
            if (left >= width || left + labelWidth < 0f) continue
            if (index > 0 && start in 0f..width.toFloat()) {
                paint.color = 0x62ffffff
                paint.strokeWidth = dp(1f)
                canvas.drawLine(start, dp(4f), start, dp(26f), paint)
            }
            paint.color = Color.WHITE
            canvas.drawText(day.label, left, dp(20f), paint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled || ticks.size < 2) return false
        if (event.actionMasked != MotionEvent.ACTION_DOWN && pointerId == NO_POINTER) return true
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pointerId = event.getPointerId(0)
                downX = event.x
                downScroll = scroll
                dragging = false
                parent?.requestDisallowInterceptTouchEvent(true)
                onScrubStart()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val index = event.findPointerIndex(pointerId)
                if (index >= 0) {
                    val delta = downX - event.getX(index)
                    if (abs(delta) > touchSlop) dragging = true
                    if (dragging) {
                        scroll = (downScroll + delta).coerceIn(0f, ticks.last().x)
                        val nearest = nearestTick(scroll)
                        if (nearest != selected) {
                            selected = nearest
                            onScrub(nearest)
                        }
                        invalidate()
                    }
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_UP -> {
                if (event.actionMasked == MotionEvent.ACTION_POINTER_UP &&
                    event.getPointerId(event.actionIndex) != pointerId
                ) return true
                val clicked = event.actionMasked == MotionEvent.ACTION_UP && !dragging
                val index = if (clicked) nearestTick(scroll + event.x - width / 2f) else selected
                cancelTouch()
                onScrubEnd(index)
                if (clicked) performClick()
                return true
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        return when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> moveTo(selected - 1)
            KeyEvent.KEYCODE_DPAD_RIGHT -> moveTo(selected + 1)
            else -> super.onKeyDown(keyCode, event)
        }
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = "android.widget.SeekBar"
        if (isEnabled && ticks.size > 1) {
            info.rangeInfo = AccessibilityNodeInfo.RangeInfo.obtain(
                AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_INT, 0f, ticks.lastIndex.toFloat(), selected.toFloat()
            )
            if (selected > 0) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD)
            if (selected < ticks.lastIndex) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD)
            info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS)
        }
    }

    override fun performAccessibilityAction(action: Int, arguments: Bundle?): Boolean {
        return when (action) {
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> moveTo(selected - 1)
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> moveTo(selected + 1)
            AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.id -> {
                val progress = arguments?.getFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE) ?: return false
                moveTo(progress.roundToInt())
            }
            else -> super.performAccessibilityAction(action, arguments)
        }
    }

    private fun moveTo(index: Int): Boolean {
        if (!isEnabled || index !in ticks.indices || index == selected) return false
        onScrubEnd(index)
        return true
    }

    private fun nearestTick(position: Float): Int = ticks.indices.minByOrNull { abs(ticks[it].x - position) } ?: 0
    private fun dp(value: Float): Float = value * resources.displayMetrics.density
    private fun sp(value: Float): Float = android.util.TypedValue.applyDimension(
        android.util.TypedValue.COMPLEX_UNIT_SP, value, resources.displayMetrics
    )

    private companion object {
        const val NO_POINTER = -1
        const val MINUTE = 60_000L
        val ACCENT = 0xff7cd2ff.toInt()
        val SELECTED = 0xff1767a6.toInt()
    }
}
