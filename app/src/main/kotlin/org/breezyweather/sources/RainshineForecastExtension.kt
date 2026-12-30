/*
 * Rainshine's bounded forecast extension. Distributed under GNU LGPL v3.
 */
package org.breezyweather.sources

import breezyweather.domain.weather.wrappers.DailyWrapper
import breezyweather.domain.weather.wrappers.WeatherWrapper
import java.util.Calendar
import java.util.Date
import java.util.TimeZone

internal data class ForecastExtension(
    val weather: WeatherWrapper,
    val start: Date? = null,
)

/** Use local calendar midnights, including DST changes, rather than 24-hour arithmetic. */
private fun startOfLocalDay(date: Date, zone: TimeZone): Date = Calendar.getInstance(zone).apply {
    time = date
    set(Calendar.HOUR_OF_DAY, 0)
    set(Calendar.MINUTE, 0)
    set(Calendar.SECOND, 0)
    set(Calendar.MILLISECOND, 0)
}.time

private fun plusLocalDays(date: Date, days: Int, zone: TimeZone): Date = Calendar.getInstance(zone).apply {
    time = date
    add(Calendar.DAY_OF_MONTH, days)
}.time

internal fun extensionNeeded(primary: WeatherWrapper, zone: TimeZone, today: Date): Boolean {
    val last = primary.dailyForecast?.maxOfOrNull { startOfLocalDay(it.date, zone) } ?: return false
    val cutoff = plusLocalDays(startOfLocalDay(today, zone), 15, zone)
    return last >= startOfLocalDay(today, zone) && plusLocalDays(last, 1, zone) < cutoff
}

/**
 * Extend the primary daily horizon to at most 15 local calendar days including today.
 * Preserve all primary days and their hourly data; use Open-Meteo only on subsequent
 * complete calendar dates. Require a substantially complete temperature series so
 * a provider's null-padded tail cannot appear as empty forecast days.
 */
internal fun extendForecast(
    primary: WeatherWrapper,
    fallback: WeatherWrapper,
    zone: TimeZone,
    today: Date = Date(),
): ForecastExtension {
    val primaryDays = primary.dailyForecast.orEmpty()
    val last = primaryDays.maxOfOrNull { startOfLocalDay(it.date, zone) }
        ?: return ForecastExtension(primary)
    val start = plusLocalDays(last, 1, zone)
    val cutoff = plusLocalDays(startOfLocalDay(today, zone), 15, zone)
    if (last < startOfLocalDay(today, zone) || start >= cutoff) return ForecastExtension(primary)

    val fallbackHoursByDay = fallback.hourlyForecast.orEmpty()
        .filter { it.date >= start && it.date < cutoff }
        .distinctBy { it.date.time }
        .groupBy { startOfLocalDay(it.date, zone) }
    val fallbackDays = fallback.dailyForecast.orEmpty().associateBy { startOfLocalDay(it.date, zone) }
    val dates = mutableListOf<Date>()
    var day = start
    while (day < cutoff) {
        val hours = fallbackHoursByDay[day].orEmpty()
        val nextDay = plusLocalDays(day, 1, zone)
        val expectedHours = (nextDay.time - day.time) / 3_600_000
        // Allows an occasional missing observation, handles 23/25-hour DST days.
        val temperatures = hours.count { it.temperature?.temperature != null }
        if (temperatures < expectedHours - 2) break
        dates.add(day)
        day = nextDay
    }
    if (dates.isEmpty()) return ForecastExtension(primary)
    val extraDays = dates.map { date ->
        fallbackDays[date]?.copy(date = date) ?: DailyWrapper(date = date)
    }
    val extraHours = dates.flatMap { fallbackHoursByDay[it].orEmpty() }
    return ForecastExtension(
        primary.copy(
            dailyForecast = (primaryDays + extraDays).sortedBy { it.date },
            hourlyForecast = (primary.hourlyForecast.orEmpty().filter { it.date < start } + extraHours)
                .distinctBy { it.date.time }.sortedBy { it.date }
        ),
        start
    )
}
