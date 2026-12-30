package org.breezyweather

import io.kotest.matchers.shouldBe
import org.breezyweather.sources.openmeteo.hasCityMatch
import org.breezyweather.sources.openmeteo.json.OpenMeteoLocationResult
import org.breezyweather.sources.openmeteo.rankLocationResults
import org.breezyweather.sources.openmeteo.spellingLookups
import org.junit.jupiter.api.Test

class RainshineLocationSpellingTest {
    @Test
    fun matchesAdjacentSwapsWithoutIgnoringStateQualifiers() {
        val california = place(1, "San Francisco", "California")
        val texas = place(2, "San Francisco", "Texas")
        rankLocationResults("San Francsico CA", listOf(texas, california)) shouldBe listOf(california)
    }

    @Test
    fun ranksExactSpellingBeforeASwap() {
        val exact = place(1, "Salem", "Oregon")
        val swapped = place(2, "Slaem", "Oregon")
        rankLocationResults("Salem", listOf(swapped, exact)) shouldBe listOf(exact, swapped)
        hasCityMatch("Seattel", listOf(place(3, "Seattle", "Washington"))) shouldBe true
        hasCityMatch("Seattel", listOf(exact)) shouldBe false
    }

    @Test
    fun boundsCorrectiveLookupsAndKeepsCountryFilters() {
        val lookups = spellingLookups("Sna Francisco CA")
        lookups.size shouldBe 3
        lookups.any { it.name == "san francisco, CALIFORNIA" } shouldBe true
        lookups.all { it.countryCode == "US" && it.name.endsWith(", CALIFORNIA") } shouldBe true
    }

    private fun place(id: Int, name: String, state: String) = OpenMeteoLocationResult(
        id = id,
        name = name,
        latitude = 40.0,
        longitude = -100.0,
        timezone = "America/Los_Angeles",
        countryCode = "US",
        country = "United States",
        admin1 = state,
        admin2 = null,
        admin3 = null,
        admin4 = null,
        population = 100_000
    )
}
