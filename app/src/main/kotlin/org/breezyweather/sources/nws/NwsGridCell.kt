package org.breezyweather.sources.nws

import java.util.Locale

/** NWS forecasts are indexed by forecast office and the two grid coordinates. */
internal data class NwsGridCell(val office: String, val x: Int, val y: Int) {
    companion object {
        fun from(parameters: Map<String, String>?): NwsGridCell? {
            val values = parameters ?: return null
            val office = values["gridId"]?.trim()?.uppercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }
                ?: return null
            val x = values["gridX"]?.toIntOrNull() ?: return null
            val y = values["gridY"]?.toIntOrNull() ?: return null
            return NwsGridCell(office, x, y)
        }
    }
}
