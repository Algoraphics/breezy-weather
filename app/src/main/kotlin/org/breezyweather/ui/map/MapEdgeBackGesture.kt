package org.breezyweather.ui.map

import android.content.Context
import android.view.MotionEvent
import android.view.ViewConfiguration
import kotlin.math.abs

/** Map is to the right of Home. An inward swipe from its left edge returns. */
internal class MapEdgeBackGesture(context: Context) {
    private val density = context.resources.displayMetrics.density
    private val slop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private var downX = 0f
    private var downY = 0f
    private var candidate = false
    private var consuming = false

    fun dispatch(
        event: MotionEvent,
        width: Int,
        height: Int,
        topInset: Int,
        bottomInset: Int,
        forward: (MotionEvent) -> Boolean,
        allowStart: Boolean = true,
        onProgress: (Float) -> Unit = {},
        onCancelled: () -> Unit = {},
        navigateHome: () -> Unit,
    ): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                consuming = false
                candidate = allowStart && canStartEdgeBack(downX, downY, width, height, topInset, bottomInset, density)
            }
            MotionEvent.ACTION_MOVE -> {
                if (!consuming && candidate && event.pointerCount == 1) {
                    val dx = event.x - downX
                    val dy = event.y - downY
                    if (dx > slop && dx > abs(dy) * 1.25f) {
                        // End the map's touch sequence before consuming the return swipe.
                        val cancellation = MotionEvent.obtain(event)
                        cancellation.action = MotionEvent.ACTION_CANCEL
                        forward(cancellation)
                        cancellation.recycle()
                        consuming = true
                    } else if ((abs(dy) > slop && abs(dy) >= abs(dx)) || dx < -slop) {
                        candidate = false
                    }
                }
                if (consuming) {
                    onProgress(((event.x - downX) / width.coerceAtLeast(1)).coerceIn(0f, 1f))
                    return true
                }
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                candidate = false
                if (consuming) return true
            }
            MotionEvent.ACTION_UP -> {
                if (consuming) {
                    val commit = candidate && shouldCommitEdgeBack(event.x - downX, event.y - downY, density)
                    candidate = false
                    consuming = false
                    if (commit) navigateHome() else onCancelled()
                    return true
                }
                candidate = false
            }
            MotionEvent.ACTION_CANCEL -> {
                candidate = false
                if (consuming) {
                    consuming = false
                    onCancelled()
                    return true
                }
            }
        }
        return if (consuming) true else forward(event)
    }
}

internal fun canStartEdgeBack(
    x: Float, y: Float, width: Int, height: Int, topInset: Int, bottomInset: Int, density: Float,
): Boolean = x >= 0 && x <= minOf(48f * density, width * 0.18f) &&
    y > topInset + 64f * density && y < height - bottomInset - 24f * density

internal fun shouldCommitEdgeBack(dx: Float, dy: Float, density: Float): Boolean =
    dx >= 72f * density && dx >= abs(dy) * 1.25f
