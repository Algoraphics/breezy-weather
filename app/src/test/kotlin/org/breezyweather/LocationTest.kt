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

package org.breezyweather

import breezyweather.domain.location.model.Location
import io.kotest.matchers.shouldBe
import org.breezyweather.domain.location.model.neighborhoodPlaceLabel
import org.junit.jupiter.api.Test

class LocationTest {
    @Test
    fun neighborhoodComesBeforeTheCityWhenAvailable() {
        Location(city = "San Francisco", district = "Outer Sunset").neighborhoodPlaceLabel() shouldBe
            "Outer Sunset, San Francisco"
        Location(city = "San Francisco", admin4 = "Outer Sunset").neighborhoodPlaceLabel() shouldBe
            "Outer Sunset, San Francisco"
    }

    @Test
    fun ignoresDuplicateCityAndRegionalNames() {
        Location(city = "San Francisco", district = "san francisco", admin4 = "California", admin1 = "California")
            .neighborhoodPlaceLabel() shouldBe "San Francisco"
        Location(city = "San Francisco").neighborhoodPlaceLabel() shouldBe "San Francisco"
    }
}
