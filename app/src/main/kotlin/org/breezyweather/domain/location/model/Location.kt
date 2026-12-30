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
import java.util.Locale

fun Location.getPlace(
    context: Context,
    showCurrentPositionInPriority: Boolean = false,
    preferNeighborhood: Boolean = false,
): String {
    if (showCurrentPositionInPriority && isCurrentPosition) {
        return context.getString(R.string.location_current)
    }
    if (!customName.isNullOrEmpty()) {
        return customName!!
    }
    val label = if (preferNeighborhood) neighborhoodPlaceLabel() else cityAndDistrict
    if (label.isNotEmpty()) return label
    if (isCurrentPosition) {
        return context.getString(R.string.location_current)
    }
    return "$latitude, $longitude"
}

internal fun Location.neighborhoodPlaceLabel(): String {
    val broadAreas = listOf(city, admin3, admin2, admin1, country)
    val neighborhood = listOfNotNull(district, admin4)
        .map(String::trim)
        .firstOrNull { name ->
            name.isNotEmpty() && broadAreas.none { name.equals(it?.trim(), ignoreCase = true) }
        }
    return listOfNotNull(neighborhood, city.trim().takeIf { it.isNotEmpty() }).joinToString(", ")
}

internal val usStateNames = mapOf(
    "ALABAMA" to "AL", "ALASKA" to "AK", "ARIZONA" to "AZ", "ARKANSAS" to "AR",
    "CALIFORNIA" to "CA", "COLORADO" to "CO", "CONNECTICUT" to "CT", "DELAWARE" to "DE",
    "FLORIDA" to "FL", "GEORGIA" to "GA", "HAWAII" to "HI", "IDAHO" to "ID",
    "ILLINOIS" to "IL", "INDIANA" to "IN", "IOWA" to "IA", "KANSAS" to "KS",
    "KENTUCKY" to "KY", "LOUISIANA" to "LA", "MAINE" to "ME", "MARYLAND" to "MD",
    "MASSACHUSETTS" to "MA", "MICHIGAN" to "MI", "MINNESOTA" to "MN", "MISSISSIPPI" to "MS",
    "MISSOURI" to "MO", "MONTANA" to "MT", "NEBRASKA" to "NE", "NEVADA" to "NV",
    "NEW HAMPSHIRE" to "NH", "NEW JERSEY" to "NJ", "NEW MEXICO" to "NM", "NEW YORK" to "NY",
    "NORTH CAROLINA" to "NC", "NORTH DAKOTA" to "ND", "OHIO" to "OH", "OKLAHOMA" to "OK",
    "OREGON" to "OR", "PENNSYLVANIA" to "PA", "RHODE ISLAND" to "RI", "SOUTH CAROLINA" to "SC",
    "SOUTH DAKOTA" to "SD", "TENNESSEE" to "TN", "TEXAS" to "TX", "UTAH" to "UT",
    "VERMONT" to "VT", "VIRGINIA" to "VA", "WASHINGTON" to "WA", "WEST VIRGINIA" to "WV",
    "WISCONSIN" to "WI", "WYOMING" to "WY", "DISTRICT OF COLUMBIA" to "DC",
    "PUERTO RICO" to "PR", "GUAM" to "GU", "AMERICAN SAMOA" to "AS",
    "U.S. VIRGIN ISLANDS" to "VI", "NORTHERN MARIANA ISLANDS" to "MP"
)

/** A compact administrative region on the forecast title, without guessing from coordinates. */
internal fun Location.forecastTitleWithRegion(place: String): String {
    val country = countryCode?.uppercase(Locale.ROOT)
    val state = admin1?.trim()?.takeIf { it.isNotEmpty() }
    val territories = setOf("PR", "GU", "AS", "VI", "MP")
    val region = when {
        country != null && country in territories -> country
        country == "US" -> {
            val code = admin1Code?.trim()?.uppercase(Locale.ROOT)?.removePrefix("US-")?.removePrefix("US.")
            code?.takeIf { it in usStateNames.values }
                ?: state?.uppercase(Locale.ROOT)?.let { name ->
                    usStateNames[name] ?: name.takeIf { it in usStateNames.values }
                }
                ?: state
        }
        else -> state
    } ?: return place
    if (place.isBlank()) return region
    val suffix = place.substringAfterLast(',').trim()
    // Preserve a user-supplied state suffix instead of appending it a second time.
    val alreadyQualified = ',' in place && (suffix.equals(region, true) || suffix.equals(state, true))
    if (alreadyQualified || place.equals(region, true)) return place
    return "$place, $region"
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
