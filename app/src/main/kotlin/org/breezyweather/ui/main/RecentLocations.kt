package org.breezyweather.ui.main

import android.content.Context
import breezyweather.domain.location.model.Location
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.TimeZone

/** Viewing a forecast stores a lookup target here without changing the favorites list. */
internal class RecentLocations(context: Context) {
    private val preferences = context.getSharedPreferences("rainshine_recent_locations", Context.MODE_PRIVATE)
    private val recent = MutableStateFlow(read())
    val locations = recent.asStateFlow()

    @Synchronized
    fun record(location: Location) {
        if (!location.isCurrentPosition &&
            (!location.isUsable || location.latitude !in -90.0..90.0 || location.longitude !in -180.0..180.0)
        ) return
        val item = if (location.isCurrentPosition) Location(isCurrentPosition = true)
        else location.copy(weather = null, parameters = emptyMap())
        val updated = (listOf(item) + recent.value.filterNot { key(it) == key(item) }).take(LIMIT)
        if (updated == recent.value) return
        recent.value = updated
        val data = JSONArray()
        updated.forEach { data.put(encode(it)) }
        preferences.edit().putString(ENTRIES, data.toString()).apply()
    }

    private fun read(): List<Location> {
        val raw = preferences.getString(ENTRIES, null) ?: return emptyList()
        val array = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        return (0 until minOf(array.length(), LIMIT))
            .mapNotNull { array.optJSONObject(it)?.let(::decode) }
            .distinctBy(::key)
    }

    private fun encode(location: Location): JSONObject = JSONObject().apply {
        put("current", location.isCurrentPosition)
        if (!location.isCurrentPosition) {
            put("latitude", location.latitude)
            put("longitude", location.longitude)
            put("timezone", location.timeZone.id)
            put("customName", location.customName)
            put("city", location.city)
            put("cityId", location.cityId)
            put("district", location.district)
            put("country", location.country)
            put("countryCode", location.countryCode)
            put("admin1", location.admin1)
            put("admin1Code", location.admin1Code)
            put("admin2", location.admin2)
            put("admin2Code", location.admin2Code)
            put("admin3", location.admin3)
            put("admin3Code", location.admin3Code)
            put("admin4", location.admin4)
            put("admin4Code", location.admin4Code)
            put("forecastSource", location.forecastSource)
            put("needsGeocodeRefresh", location.needsGeocodeRefresh)
        }
    }

    private fun decode(data: JSONObject): Location? {
        if (data.optBoolean("current")) return Location(isCurrentPosition = true)
        val latitude = data.optDouble("latitude")
        val longitude = data.optDouble("longitude")
        if (latitude !in -90.0..90.0 || longitude !in -180.0..180.0) return null
        return Location(
            latitude = latitude,
            longitude = longitude,
            timeZone = TimeZone.getTimeZone(data.optString("timezone", "GMT")),
            customName = data.optionalString("customName"),
            city = data.optString("city"),
            cityId = data.optionalString("cityId"),
            district = data.optionalString("district"),
            country = data.optString("country"),
            countryCode = data.optionalString("countryCode"),
            admin1 = data.optionalString("admin1"),
            admin1Code = data.optionalString("admin1Code"),
            admin2 = data.optionalString("admin2"),
            admin2Code = data.optionalString("admin2Code"),
            admin3 = data.optionalString("admin3"),
            admin3Code = data.optionalString("admin3Code"),
            admin4 = data.optionalString("admin4"),
            admin4Code = data.optionalString("admin4Code"),
            forecastSource = data.optString("forecastSource", "openmeteo"),
            needsGeocodeRefresh = data.optBoolean("needsGeocodeRefresh")
        ).takeIf { it.isUsable }
    }

    private fun JSONObject.optionalString(name: String): String? = optString(name).takeIf { it.isNotEmpty() }

    private fun key(location: Location): String =
        if (location.isCurrentPosition) Location.CURRENT_POSITION_ID else location.formattedId.substringBeforeLast('&')

    private companion object {
        const val LIMIT = 10
        const val ENTRIES = "entries"
    }
}
