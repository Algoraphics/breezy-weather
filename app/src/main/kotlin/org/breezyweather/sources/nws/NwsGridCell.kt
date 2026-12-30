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

internal sealed interface NwsGridMatch<out T> {
    data class Existing<T>(val favorite: T) : NwsGridMatch<T>
    data object Distinct : NwsGridMatch<Nothing>
    data object Unknown : NwsGridMatch<Nothing>
}

/** Unknown cells must never be treated as confirmed distinct forecasts. */
internal fun <T> classifyNwsGridMatch(
    selected: NwsGridCell,
    candidates: List<Pair<T, NwsGridCell?>>,
): NwsGridMatch<T> =
    candidates.firstOrNull { it.second == selected }?.let { NwsGridMatch.Existing(it.first) }
        ?: if (candidates.any { it.second == null }) NwsGridMatch.Unknown else NwsGridMatch.Distinct
