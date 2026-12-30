/*
 * Rainshine forecast temperature grid. Part of the LGPL-3.0 Breezy Weather fork.
 */
package org.breezyweather.ui.main.adapters.trend

import org.breezyweather.unit.temperature.TemperatureUnit
import kotlin.math.ceil
import kotlin.math.floor

/**
 * Return exact five-degree increments in the selected display unit, mapped back to
 * the chart's deci-Celsius coordinates. Do not round or enlarge the forecast bounds.
 */
internal fun forecastTemperatureGrid(lowest: Float?, highest: Float?, unit: TemperatureUnit): List<Float> {
    if (lowest == null || highest == null || !lowest.isFinite() || !highest.isFinite() || highest <= lowest) {
        return emptyList()
    }
    val step = if (unit == TemperatureUnit.DECI_CELSIUS) 50.0 else 5.0
    val start = ceil(unit.convertFromReference(lowest.toDouble()) / step - 1e-8).toInt()
    val end = floor(unit.convertFromReference(highest.toDouble()) / step + 1e-8).toInt()
    return (start..end).map { unit.convertToReference(it * step).toFloat() }
        .filter { it in lowest..highest }
}
