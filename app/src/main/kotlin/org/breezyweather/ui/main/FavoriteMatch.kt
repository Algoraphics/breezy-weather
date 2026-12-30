package org.breezyweather.ui.main

import breezyweather.domain.location.model.Location
import com.google.maps.android.SphericalUtil
import com.google.maps.android.model.LatLng

internal sealed interface FavoriteMatch {
    data class Exact(val location: Location) : FavoriteMatch
    data class Nearby(val location: Location) : FavoriteMatch
}

internal fun findFavoriteMatch(location: Location?, saved: List<Location>): FavoriteMatch? {
    if (location?.isUsable != true) return null
    val fixedId = if (location.isCurrentPosition) location.copy(isCurrentPosition = false).formattedId
    else location.formattedId
    saved.firstOrNull { !it.isCurrentPosition && it.formattedId == fixedId }?.let {
        return FavoriteMatch.Exact(it)
    }
    if (!location.isCurrentPosition) return null

    val point = LatLng(location.latitude, location.longitude)
    return saved.asSequence()
        .filter { !it.isCurrentPosition && it.isUsable }
        .map { it to SphericalUtil.computeDistanceBetween(point, LatLng(it.latitude, it.longitude)) }
        .filter { (_, distance) -> distance <= 25.0 }
        .minByOrNull { (_, distance) -> distance }
        ?.let { (nearby, _) -> FavoriteMatch.Nearby(nearby) }
}
