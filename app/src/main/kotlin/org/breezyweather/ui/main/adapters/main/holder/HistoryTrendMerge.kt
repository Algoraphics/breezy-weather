/* Rainshine history chart integration. LGPL-3.0. */
package org.breezyweather.ui.main.adapters.main.holder

import breezyweather.domain.location.model.Location
import breezyweather.domain.weather.model.Daily
import breezyweather.domain.weather.model.Hourly
import org.breezyweather.sources.openmeteo.RainshineHistoryRange
import java.time.LocalDate
import java.util.Date

internal fun historyPointKey(location: Location): String =
    "${location.latitude}:${location.longitude}:${location.timeZone.id}"

internal fun historyDate(location: Location, date: Date): LocalDate =
    date.toInstant().atZone(location.timeZone.toZoneId()).toLocalDate()

internal fun historyToday(location: Location): LocalDate = LocalDate.now(location.timeZone.toZoneId())

internal fun mergeHistoryDaily(location: Location, history: RainshineHistoryRange, start: LocalDate, end: LocalDate? = null, today: LocalDate = historyToday(location)): List<Daily> {
    val future = location.weather?.dailyForecast.orEmpty().filter { historyDate(location, it.date) >= today }
    return (history.daily.filter { historyDate(location, it.date) < today } + future)
        .filter { val day = historyDate(location, it.date); day >= start && (end == null || day <= end) }
        .distinctBy { historyDate(location, it.date) }.sortedBy { it.date.time }
}

internal fun mergeHistoryHours(location: Location, history: RainshineHistoryRange, nextOnly: Boolean): List<Hourly> {
    val weather = location.weather ?: return history.hourly
    val now = System.currentTimeMillis()
    val current = (if (nextOnly) weather.nextHourlyForecast else weather.fullNextHourlyForecast)
        .sortedBy { it.date.time }
    val first = current.firstOrNull()?.date?.time ?: now
    return (history.hourly.filter { it.date.time < first && it.date.time < now } + current)
        .distinctBy { it.date.time }.sortedBy { it.date.time }
}
