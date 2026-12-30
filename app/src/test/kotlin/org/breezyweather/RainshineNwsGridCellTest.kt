package org.breezyweather

import io.kotest.matchers.shouldBe
import org.breezyweather.sources.nws.NwsGridCell
import org.junit.jupiter.api.Test

class RainshineNwsGridCellTest {
    @Test
    fun gridIdentityRequiresOfficeAndBothCoordinates() {
        val grid = NwsGridCell.from(mapOf("gridId" to "MTR", "gridX" to "80", "gridY" to "95"))
        grid shouldBe NwsGridCell("MTR", 80, 95)
        (grid == NwsGridCell("MTR", 80, 96)) shouldBe false
        (grid == NwsGridCell("STO", 80, 95)) shouldBe false
        NwsGridCell.from(mapOf("gridId" to "mtr", "gridX" to "080", "gridY" to "95")) shouldBe grid
        NwsGridCell.from(mapOf("gridId" to "MTR", "gridX" to "80")) shouldBe null
        NwsGridCell.from(null) shouldBe null
    }
}
