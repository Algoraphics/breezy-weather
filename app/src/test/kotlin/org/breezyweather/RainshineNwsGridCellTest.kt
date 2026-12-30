package org.breezyweather

import io.kotest.matchers.shouldBe
import org.breezyweather.sources.nws.NwsGridCell
import org.breezyweather.sources.nws.NwsGridMatch
import org.breezyweather.sources.nws.classifyNwsGridMatch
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

    @Test
    fun sameForecastCellWinsWithoutAnyDistanceRule() {
        val selected = NwsGridCell("MTR", 80, 95)
        classifyNwsGridMatch(selected, listOf("nearby-other-cell" to NwsGridCell("MTR", 80, 96),
            "distant-same-cell" to selected, "unknown" to null)) shouldBe NwsGridMatch.Existing("distant-same-cell")
        classifyNwsGridMatch(selected, listOf("nearby-other-cell" to NwsGridCell("MTR", 80, 96),
            "other-office" to NwsGridCell("STO", 80, 95))) shouldBe NwsGridMatch.Distinct
        classifyNwsGridMatch(selected, listOf("unknown" to null)) shouldBe NwsGridMatch.Unknown
        classifyNwsGridMatch<String>(selected, emptyList()) shouldBe NwsGridMatch.Distinct
    }
}
