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

package org.breezyweather.remoteviews.trend

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.widget.LinearLayout
import androidx.core.graphics.ColorUtils
import org.breezyweather.common.extensions.dpToPx
import org.breezyweather.ui.common.widgets.trend.item.RainScaleGuides

/** Draw forecast-only grid lines behind the temperature chart using its actual plot bounds. */
class TrendLinearLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyle: Int = 0,
) : LinearLayout(context, attrs, defStyle) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = context.dpToPx(1f)
    }
    private val rainGuides by lazy { RainScaleGuides(context, compact = true) }
    private var guideTextColor = Color.BLACK
    private var grid = emptyList<Float>()
    private var highest: Float? = null
    private var lowest: Float? = null

    init {
        setWillNotDraw(false)
        setColor(true)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val high = highest ?: return
        val low = lowest ?: return
        if (grid.isEmpty() || high <= low) return
        val child = getChildAt(0) as? WidgetItemView ?: return
        val chart = child.trendItemView
        val top = (child.top + chart.top + chart.marginTop).toFloat()
        val bottom = (child.top + chart.bottom - chart.marginBottom).toFloat()
        if (bottom <= top) return
        grid.forEach { value ->
            val y = bottom - (bottom - top) * (value - low) / (high - low)
            canvas.drawLine(0f, y, measuredWidth.toFloat(), y, paint)
        }
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        val firstHour = getChildAt(0) as? WidgetItemView ?: return
        val rainPlot = firstHour.rainPlot ?: return
        rainGuides.draw(canvas, rainPlot, 0f, width.toFloat(), firstHour.top.toFloat(), guideTextColor, paint.color)
    }

    fun setColor(lightTheme: Boolean) {
        guideTextColor = if (lightTheme) Color.BLACK else Color.WHITE
        paint.color = ColorUtils.setAlphaComponent(guideTextColor,
            if (lightTheme) 28 else 48)
    }

    fun setForecastGrid(values: List<Float>, highestTemp: Float?, lowestTemp: Float?) {
        grid = values
        highest = highestTemp
        lowest = lowestTemp
        invalidate()
    }
}
