package org.breezyweather.domain.weather.model

import android.content.Context
import breezyweather.domain.location.model.Location
import breezyweather.domain.weather.reference.WeatherCode
import org.breezyweather.common.extensions.currentLocale
import org.json.JSONObject
import kotlin.time.Duration.Companion.minutes

internal val FAVORITE_CONDITIONS_MAX_AGE = 30.minutes.inWholeMilliseconds

internal data class FavoriteConditions(
    val sourceId: String,
    val updatedAt: Long,
    val weatherCode: WeatherCode?,
    val weatherText: String?,
)

internal val Location.favoriteConditionsSource: String
    get() = currentSource?.takeIf { it.isNotBlank() } ?: forecastSource

internal fun Location.currentConditionsUpdatedAt(): Long? {
    val weather = weather ?: return null
    if (weather.current == null) return null
    return (weather.base.currentUpdateTime ?: weather.base.forecastUpdateTime ?: weather.base.refreshTime)?.time
}

internal class FavoriteConditionsCache(private val context: Context) {
    private val preferences = context.getSharedPreferences("rainshine_favorite_conditions", Context.MODE_PRIVATE)

    fun read(location: Location): FavoriteConditions? {
        val encoded = preferences.getString(location.formattedId, null) ?: return null
        return runCatching {
            val value = JSONObject(encoded)
            val source = value.getString("source")
            if (source != location.favoriteConditionsSource ||
                value.getString("locale") != context.currentLocale.toLanguageTag()
            ) return null
            FavoriteConditions(
                sourceId = source,
                updatedAt = value.getLong("updatedAt"),
                weatherCode = WeatherCode.getInstance(value.optString("code")),
                weatherText = value.optString("text").ifBlank { null }
            )
        }.getOrNull()
    }

    fun write(location: Location, conditions: FavoriteConditions) {
        val value = JSONObject()
            .put("source", conditions.sourceId)
            .put("locale", context.currentLocale.toLanguageTag())
            .put("updatedAt", conditions.updatedAt)
            .put("code", conditions.weatherCode?.id)
            .put("text", conditions.weatherText)
        preferences.edit().putString(location.formattedId, value.toString()).apply()
    }

    fun retain(locationIds: Set<String>) {
        val expiredIds = preferences.all.keys - locationIds
        if (expiredIds.isEmpty()) return
        val editor = preferences.edit()
        expiredIds.forEach { editor.remove(it) }
        editor.apply()
    }
}
