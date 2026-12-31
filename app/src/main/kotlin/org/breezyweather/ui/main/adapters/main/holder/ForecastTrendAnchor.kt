/*
 * Rainshine chart scroll anchor. Part of the LGPL-3.0 Breezy Weather fork.
 */
package org.breezyweather.ui.main.adapters.main.holder

import android.animation.ValueAnimator
import android.graphics.Rect
import android.os.Build
import android.view.View
import androidx.recyclerview.widget.LinearSmoothScroller
import org.breezyweather.ui.common.widgets.trend.TrendLayoutManager
import org.breezyweather.ui.common.widgets.trend.TrendRecyclerView
import java.util.Date
import kotlin.math.abs

internal data class ForecastTrendAnchor(val timestamp: Long, val offset: Int)

internal fun captureForecastTrendAnchor(view: TrendRecyclerView, dates: List<Date>): ForecastTrendAnchor? {
    val layout = view.layoutManager as? TrendLayoutManager ?: return null
    val position = layout.findFirstVisibleItemPosition()
    val date = dates.getOrNull(position) ?: return null
    val child = layout.findViewByPosition(position) ?: return null
    val bounds = Rect()
    layout.getDecoratedBoundsWithMargins(child, bounds)
    val offset = if (view.layoutDirection == View.LAYOUT_DIRECTION_RTL) {
        view.width - view.paddingRight - bounds.right
    } else {
        bounds.left - view.paddingLeft
    }
    return ForecastTrendAnchor(date.time, offset)
}

internal fun restoreForecastTrendAnchor(
    view: TrendRecyclerView,
    anchor: ForecastTrendAnchor?,
    dates: List<Date>,
    defaultPosition: Int,
) {
    val layout = view.layoutManager as? TrendLayoutManager ?: return
    if (dates.isEmpty()) return
    if (anchor == null) {
        layout.scrollToPositionWithOffset(defaultPosition.coerceIn(dates.indices), 0)
        return
    }
    // When the previous hour/day has expired, keep the nearest surviving one.
    val index = nearestForecastDateIndex(dates, anchor.timestamp) ?: return
    layout.scrollToPositionWithOffset(index, anchor.offset)
}

internal fun smoothScrollToForecastNow(view: TrendRecyclerView, dates: List<Date>, position: Int) {
    val layout = view.layoutManager as? TrendLayoutManager ?: return
    if (dates.isEmpty()) return
    view.stopScroll()
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !ValueAnimator.areAnimatorsEnabled()) {
        restoreForecastTrendAnchor(view, null, dates, position)
        return
    }

    val rtl = view.layoutDirection == View.LAYOUT_DIRECTION_RTL
    layout.startSmoothScroll(object : LinearSmoothScroller(view.context) {
        override fun getHorizontalSnapPreference(): Int = if (rtl) SNAP_TO_END else SNAP_TO_START
    }.apply {
        targetPosition = position.coerceIn(dates.indices)
    })
}

internal fun nearestForecastDateIndex(dates: List<Date>, timestamp: Long): Int? =
    dates.indices.minByOrNull { abs(dates[it].time - timestamp) }

internal fun resolveRefreshCardAnchor(before: List<Int>, after: List<Int>, oldPosition: Int): Int? {
    if (oldPosition !in before.indices || after.isEmpty()) return null
    return before.drop(oldPosition).firstNotNullOfOrNull { type ->
        after.indexOf(type).takeIf { it >= 0 }
    } ?: before.take(oldPosition).asReversed().firstNotNullOfOrNull { type ->
        after.indexOf(type).takeIf { it >= 0 }
    } ?: oldPosition.coerceIn(after.indices)
}
