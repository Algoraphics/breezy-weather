package org.breezyweather

import io.kotest.matchers.shouldBe
import org.breezyweather.ui.common.widgets.classifyForecastSwipe
import org.breezyweather.ui.common.widgets.ForecastSwipeDestination
import org.breezyweather.ui.common.widgets.forecastSwipeDestination
import org.breezyweather.ui.common.widgets.forecastLayerOffset
import org.breezyweather.ui.map.canStartEdgeBack
import org.breezyweather.ui.map.shouldCommitEdgeBack
import org.breezyweather.ui.common.widgets.committedForecastSwipe
import org.junit.jupiter.api.Test

class RainshineNavigationGestureTest {
    @Test
    fun distinguishesPanelSwipesFromVerticalMotionAndTouchSlop() {
        classifyForecastSwipe(-90f, 12f, 8f) shouldBe 1
        classifyForecastSwipe(90f, 12f, 8f) shouldBe 1
        classifyForecastSwipe(12f, 90f, 8f) shouldBe -1
        classifyForecastSwipe(8f, 4f, 8f) shouldBe 0
        classifyForecastSwipe(40f, 35f, 8f) shouldBe 1
    }

    @Test
    fun switchesToVerticalAtFiftyDegreesInBothDirections() {
        for (dx in listOf(-100f, 100f)) {
            classifyForecastSwipe(dx, 119f, 8f) shouldBe 1
            classifyForecastSwipe(dx, -119f, 8f) shouldBe 1
            classifyForecastSwipe(dx, 120f, 8f) shouldBe -1
            classifyForecastSwipe(dx, -120f, 8f) shouldBe -1
        }
    }

    @Test
    fun rightOpensLocationsAndLeftOpensMapOnlyPastThreshold() {
        committedForecastSwipe(-100f, 80f) shouldBe -1
        committedForecastSwipe(100f, 80f) shouldBe 1
        committedForecastSwipe(79f, 80f) shouldBe 0
        committedForecastSwipe(-79f, 80f) shouldBe 0
        forecastSwipeDestination(-1) shouldBe ForecastSwipeDestination.MAP
        forecastSwipeDestination(1) shouldBe ForecastSwipeDestination.LOCATIONS
        forecastSwipeDestination(0) shouldBe null
    }

    @Test
    fun mapReturnIsOnlyAnInwardLeftEdgeGesture() {
        canStartEdgeBack(20f, 300f, 400, 800, 24, 24, 1f) shouldBe true
        canStartEdgeBack(200f, 300f, 400, 800, 24, 24, 1f) shouldBe false
        canStartEdgeBack(20f, 40f, 400, 800, 24, 24, 1f) shouldBe false
        shouldCommitEdgeBack(100f, 10f, 1f) shouldBe true
        shouldCommitEdgeBack(30f, 10f, 1f) shouldBe false
        shouldCommitEdgeBack(-100f, 10f, 1f) shouldBe false
    }

    @Test
    fun overlayMovesOverHomeInItsOwnDirection() {
        forecastLayerOffset(ForecastSwipeDestination.LOCATIONS, 400f, 0f) shouldBe -400f
        forecastLayerOffset(ForecastSwipeDestination.LOCATIONS, 400f, .25f) shouldBe -300f
        forecastLayerOffset(ForecastSwipeDestination.MAP, 400f, .25f) shouldBe 300f
        forecastLayerOffset(ForecastSwipeDestination.MAP, 400f, 1f) shouldBe 0f
        forecastLayerOffset(ForecastSwipeDestination.LOCATIONS, 400f, .75f) shouldBe -100f
    }
}
