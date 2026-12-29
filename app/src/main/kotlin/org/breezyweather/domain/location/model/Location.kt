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

package org.breezyweather.domain.location.model

import android.content.Context
import breezyweather.domain.location.model.Location
import breezyweather.domain.location.model.Location.Companion.CLOSE_DISTANCE
import breezyweather.domain.source.SourceFeature
import com.google.maps.android.SphericalUtil
import com.google.maps.android.model.LatLng
import org.breezyweather.R
import org.breezyweather.domain.settings.SettingsManager
import org.breezyweather.domain.weather.model.getRiseProgress
import org.breezyweather.sources.SourceManager

fun Location.getPlace(context: Context, showCurrentPositionInPriority: Boolean = false): String {
    if (showCurrentPositionInPriority && isCurrentPosition) {
        return context.getString(R.string.location_current)
    }
    if (!customName.isNullOrEmpty()) {
        return customName!!
    }
    if (cityAndDistrict.isNotEmpty()) {
        return cityAndDistrict
    }
    if (cityAndDistrict.isEmpty() && isCurrentPosition) {
        return context.getString(R.string.location_current)
    }
    return "$latitude, $longitude"
}

val Location.isDaylight: Boolean
    get() {
        val sunRiseProgress = getRiseProgress(
            astro = this.weather?.today?.sun,
            location = this
        )
        return 0 < sunRiseProgress && sunRiseProgress < 1
    }

fun Location.applyDefaultPreset(sourceManager: SourceManager): Location {
    val forecastSource = sourceManager.getBestSourceForFeatureOrDefault(this, SourceFeature.FORECAST)!!.id

    return copy(
        forecastSource = forecastSource,
        currentSource = sourceManager.getBestSourceForFeature(this, SourceFeature.CURRENT)?.id
            ?: sourceManager.getDefaultSourceForFeature(this, SourceFeature.CURRENT)?.id?.let {
                // If current source is the default (Open-Meteo), let it be null to fallback to forecast,
                // instead of using Open-Meteo "forecast" as current, which would make it inconsistent
                if (it != forecastSource) null else it
            },
        airQualitySource = sourceManager.getBestSourceForFeatureOrDefault(this, SourceFeature.AIR_QUALITY)?.id,
        pollenSource = sourceManager.getBestSourceForFeatureOrDefault(this, SourceFeature.POLLEN)?.id,
        minutelySource = sourceManager.getBestSourceForFeatureOrDefault(this, SourceFeature.MINUTELY)?.id,
        alertSource = sourceManager.getBestSourceForFeatureOrDefault(this, SourceFeature.ALERT)?.id,
        normalsSource = sourceManager.getBestSourceForFeatureOrDefault(this, SourceFeature.NORMALS)?.id,
        reverseGeocodingSource = sourceManager
            .getBestSourceForFeatureOrDefault(this, SourceFeature.REVERSE_GEOCODING)?.id
    )
}

/**
 * The app-wide preferred source applies equally to text and map selection.
 * If unavailable or not configured, retain the automatic location preset.
 */
fun Location.applyPreferredForecastSource(context: Context, sourceManager: SourceManager): Location {
    val automatic = applyDefaultPreset(sourceManager)
    val preferredId = SettingsManager.getInstance(context).defaultForecastSource
    val preferred = if (preferredId == "auto") {
        sourceManager.getWeatherSource("nws")
    } else {
        sourceManager.getWeatherSource(preferredId)
    } ?: return automatic
    if (!sourceManager.isUsableSourceForFeature(preferred, this, SourceFeature.FORECAST)) return automatic

    fun preferredOrAutomatic(feature: SourceFeature, fallback: String?): String? =
        if (sourceManager.isUsableSourceForFeature(preferred, this, feature)) preferred.id else fallback

    return automatic.copy(
        forecastSource = preferred.id,
        currentSource = preferredOrAutomatic(SourceFeature.CURRENT, automatic.currentSource),
        airQualitySource = preferredOrAutomatic(SourceFeature.AIR_QUALITY, automatic.airQualitySource),
        pollenSource = preferredOrAutomatic(SourceFeature.POLLEN, automatic.pollenSource),
        minutelySource = preferredOrAutomatic(SourceFeature.MINUTELY, automatic.minutelySource),
        alertSource = preferredOrAutomatic(SourceFeature.ALERT, automatic.alertSource),
        normalsSource = preferredOrAutomatic(SourceFeature.NORMALS, automatic.normalsSource)
    )
}

fun Location.isCloseTo(location: Location): Boolean {
    return cityId == location.cityId ||
        SphericalUtil.computeDistanceBetween(
            LatLng(location.latitude, location.longitude),
            LatLng(latitude, longitude)
        ) < CLOSE_DISTANCE
}
