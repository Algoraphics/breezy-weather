package org.breezyweather

import io.kotest.matchers.shouldBe
import org.breezyweather.ui.common.widgets.classifyForecastSwipe
import org.breezyweather.ui.common.widgets.committedForecastSwipe
import org.junit.jupiter.api.Test

class RainshineNavigationGestureTest {
    @Test
    fun distinguishesHorizontalFromVerticalAndIndeterminateMotion() {
        classifyForecastSwipe(-90f, 12f, 8f) shouldBe 1
        classifyForecastSwipe(90f, 12f, 8f) shouldBe 1
        classifyForecastSwipe(12f, 90f, 8f) shouldBe -1
        classifyForecastSwipe(8f, 4f, 8f) shouldBe 0
        classifyForecastSwipe(40f, 35f, 8f) shouldBe 0
    }

    @Test
    fun leftOpensLocationsAndRightOpensMapOnlyPastThreshold() {
        committedForecastSwipe(-100f, 80f) shouldBe -1
        committedForecastSwipe(100f, 80f) shouldBe 1
        committedForecastSwipe(79f, 80f) shouldBe 0
        committedForecastSwipe(-79f, 80f) shouldBe 0
    }
}
