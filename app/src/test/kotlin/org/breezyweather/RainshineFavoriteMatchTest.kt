package org.breezyweather

import breezyweather.domain.location.model.Location
import io.kotest.matchers.shouldBe
import org.breezyweather.ui.main.FavoriteMatch
import org.breezyweather.ui.main.findFavoriteMatch
import org.junit.jupiter.api.Test

class RainshineFavoriteMatchTest {
    private val current = Location(latitude = 10.0, longitude = 20.0, isCurrentPosition = true)
    private val exactCopy = current.copy(isCurrentPosition = false)
    private val nearbyPin = exactCopy.copy(latitude = 10.0001, customName = "Nearby pin")

    @Test
    fun selectsTheExactSavedCopyEvenWhenAnIndependentPinIsNearby() {
        findFavoriteMatch(current, listOf(current, nearbyPin, exactCopy)) shouldBe FavoriteMatch.Exact(exactCopy)
    }

    @Test
    fun treatsNearbyPinsAsNonRemovableFromCurrentLocation() {
        findFavoriteMatch(current, listOf(current, nearbyPin)) shouldBe FavoriteMatch.Nearby(nearbyPin)
        findFavoriteMatch(nearbyPin, listOf(current, nearbyPin)) shouldBe FavoriteMatch.Exact(nearbyPin)
        findFavoriteMatch(current, listOf(current)) shouldBe null
    }
}
