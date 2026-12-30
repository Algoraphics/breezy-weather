/*
 * This file is part of Breezy Weather.
 *
 * Breezy Weather is free software: you can redistribute it and/or modify it
 * under the terms of the GNU Lesser General Public License as published by the
 * Free Software Foundation, version 3 of the License.
 *
 * Breezy Weather is distributed in the hope that it will be useful, but
 * WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY
 * or FITNESS FOR A PARTICULAR PURPOSE. See the GNU Lesser General Public
 * License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with Breezy Weather. If not, see <https://www.gnu.org/licenses/>.
 */

package org.breezyweather.ui.common.widgets

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Rect
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.RecyclerView
import kotlin.math.abs
import kotlin.math.max

/** Forecast navigation. Horizontal charts own their gestures, even at their ends. */
class SwipeSwitchLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : FrameLayout(context, attrs, defStyleAttr) {
    private var target: View? = null
    private var switchListener: OnSwitchListener? = null
    var allowedDirection: Int? = null
    /** Destination view handles translation; leave this view stationary. */
    var interactiveLayer = false
    private var pageSwipeListener: OnPagerSwipeListener? = null
    // Retained for the old indicator API, which is no longer shown on the forecast.
    var totalCount = 1
        private set
    var position = 0
        private set

    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val density = resources.displayMetrics.density
    private var downX = 0f
    private var downY = 0f
    private var eligible = false
    private var dragging = false
    private var swipeDistance = 0f
    private var trigger = 1f

    interface OnSwitchListener {
        fun onSwiped(swipeDirection: Int, progress: Float)
        fun onSwitched(swipeDirection: Int)
        fun onCancelled() = Unit
    }

    interface OnPagerSwipeListener {
        fun onPageScrolled(position: Int, positionOffset: Float, positionOffsetPixels: Int)
        fun onPageSelected(position: Int)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        trigger = max(64f * density, measuredWidth * 0.23f)
    }

    private fun begin(event: MotionEvent) {
        target = getChildAt(0)
        target?.animate()?.cancel()
        target?.translationX = 0f
        target?.alpha = 1f
        downX = event.rawX
        downY = event.rawY
        dragging = false
        swipeDistance = 0f
        val systemGestures = ViewCompat.getRootWindowInsets(this)
            ?.getInsets(WindowInsetsCompat.Type.systemGestures())
        val leftEdge = max(systemGestures?.left?.toFloat() ?: 0f, 16f * density)
        val rightEdge = max(systemGestures?.right?.toFloat() ?: 0f, 16f * density)
        eligible = isEnabled && switchListener != null &&
            event.x > leftEdge && event.x < width - rightEdge &&
            !startsOnHorizontalChild(target, event.rawX, event.rawY)
    }

    private fun startsOnHorizontalChild(view: View?, screenX: Float, screenY: Float): Boolean {
        if (view == null || !view.isShown) return false
        val bounds = Rect()
        if (!view.getGlobalVisibleRect(bounds) || !bounds.contains(screenX.toInt(), screenY.toInt())) {
            return false
        }
        if ((view is RecyclerView && view.layoutManager?.canScrollHorizontally() == true) ||
            view is HorizontalScrollView || view.canScrollHorizontally(-1) || view.canScrollHorizontally(1)
        ) return true
        if (view is ViewGroup) {
            for (index in view.childCount - 1 downTo 0) {
                if (startsOnHorizontalChild(view.getChildAt(index), screenX, screenY)) return true
            }
        }
        return false
    }

    private fun recognize(event: MotionEvent): Boolean {
        if (!eligible || event.pointerCount != 1) return false
        if (dragging) return true
        val dx = event.rawX - downX
        val dy = event.rawY - downY
        when (classifyForecastSwipe(dx, dy, slop.toFloat())) {
            1 -> {
                val direction = if (dx < 0f) SWIPE_DIRECTION_LEFT else SWIPE_DIRECTION_RIGHT
                if (allowedDirection == null || allowedDirection == direction) dragging = true
                else eligible = false
            }
            -1 -> eligible = false
        }
        return dragging
    }

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> begin(event)
            MotionEvent.ACTION_MOVE -> return recognize(event)
            MotionEvent.ACTION_POINTER_DOWN -> {
                eligible = false
                if (dragging) switchListener?.onCancelled()
                settle()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                eligible = false
                if (dragging) {
                    settle()
                    switchListener?.onCancelled()
                }
            }
        }
        return false
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                begin(event)
                return eligible
            }
            MotionEvent.ACTION_MOVE -> {
                if (recognize(event)) {
                    swipeDistance = event.rawX - downX
                    val fullDistance = if (interactiveLayer) width.toFloat().coerceAtLeast(1f) else trigger
                    val progress = (abs(swipeDistance) / fullDistance).coerceIn(0f, 1f)
                    if (!interactiveLayer) {
                        target?.translationX = (swipeDistance * 0.35f).coerceIn(-width * 0.12f, width * 0.12f)
                    }
                    switchListener?.onSwiped(
                        if (swipeDistance < 0) SWIPE_DIRECTION_LEFT else SWIPE_DIRECTION_RIGHT,
                        progress
                    )
                }
            }
            MotionEvent.ACTION_UP -> {
                val direction = if (eligible && dragging) committedForecastSwipe(event.rawX - downX, trigger) else 0
                eligible = false
                settle()
                if (direction != 0 && (allowedDirection == null || allowedDirection == direction)) {
                    switchListener?.onSwitched(direction)
                } else {
                    switchListener?.onCancelled()
                }
            }
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> {
                eligible = false
                if (dragging) switchListener?.onCancelled()
                settle()
            }
        }
        return true
    }

    private fun settle() {
        dragging = false
        swipeDistance = 0f
        target?.animate()?.translationX(0f)?.setDuration(150L)?.start()
    }

    fun reset() {
        if (dragging) switchListener?.onCancelled()
        eligible = false
        dragging = false
        swipeDistance = 0f
        target = getChildAt(0)
        target?.animate()?.cancel()
        target?.translationX = 0f
        target?.alpha = 1f
    }

    fun setData(currentIndex: Int, pageCount: Int) {
        if (currentIndex in 0 until pageCount) {
            position = currentIndex
            totalCount = pageCount
        }
    }

    fun setOnSwitchListener(listener: OnSwitchListener?) {
        switchListener = listener
    }

    fun setOnPageSwipeListener(listener: OnPagerSwipeListener?) {
        pageSwipeListener = listener
    }

    companion object {
        const val SWIPE_DIRECTION_LEFT = -1
        const val SWIPE_DIRECTION_RIGHT = 1
    }
}

// tan(50°), measured from either horizontal direction.
private const val FORECAST_VERTICAL_SLOPE = 1.1917536f

/** 1 = panel swipe, -1 = vertical, 0 = within touch slop. */
internal fun classifyForecastSwipe(dx: Float, dy: Float, slop: Float): Int {
    val horizontal = abs(dx)
    val vertical = abs(dy)
    return when {
        max(horizontal, vertical) <= slop -> 0
        vertical >= horizontal * FORECAST_VERTICAL_SLOPE -> -1
        else -> 1
    }
}

internal fun committedForecastSwipe(dx: Float, threshold: Float): Int = when {
    dx <= -threshold -> SwipeSwitchLayout.SWIPE_DIRECTION_LEFT
    dx >= threshold -> SwipeSwitchLayout.SWIPE_DIRECTION_RIGHT
    else -> 0
}

internal enum class ForecastSwipeDestination { LOCATIONS, MAP }

internal fun forecastSwipeDestination(direction: Int): ForecastSwipeDestination? = when (direction) {
    SwipeSwitchLayout.SWIPE_DIRECTION_RIGHT -> ForecastSwipeDestination.LOCATIONS
    SwipeSwitchLayout.SWIPE_DIRECTION_LEFT -> ForecastSwipeDestination.MAP
    else -> null
}

internal fun forecastLayerOffset(destination: ForecastSwipeDestination, width: Float, progress: Float): Float =
    (if (destination == ForecastSwipeDestination.LOCATIONS) -1f else 1f) * width * (1f - progress.coerceIn(0f, 1f))
