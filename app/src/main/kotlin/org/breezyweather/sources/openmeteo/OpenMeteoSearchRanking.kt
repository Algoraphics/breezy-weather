/*
 * Rainshine place ranking. Part of the LGPL-3.0 Breezy Weather fork.
 */
package org.breezyweather.sources.openmeteo

import org.breezyweather.domain.location.model.usStateNames
import org.breezyweather.sources.openmeteo.json.OpenMeteoLocationResult
import java.text.Normalizer
import java.util.Locale

internal data class GeocodingLookup(val name: String, val countryCode: String? = null)

internal fun locationWords(value: String?): List<String> =
    Normalizer.normalize(value.orEmpty(), Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "").lowercase(Locale.ROOT)
        .split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotBlank() }

private val countryAliases: Map<String, String> by lazy {
    buildMap {
        for (code in Locale.getISOCountries()) {
            put(locationWords(Locale("", code).getDisplayCountry(Locale.ENGLISH)).joinToString(" "), code)
            put(code.lowercase(Locale.ROOT), code)
        }
        put("usa", "US")
        put("united states of america", "US")
        put("uk", "GB")
        put("great britain", "GB")
        put("uae", "AE")
    }
}

private val stateAliases = usStateNames.entries.flatMap { (name, code) ->
    listOf(locationWords(name).joinToString(" ") to name, code.lowercase(Locale.ROOT) to name)
}.toMap()

/** Optimize candidate retrieval for known qualifiers at either end, without requiring
 * the user to enter a comma or a particular word order. The local matcher is authoritative. */
internal fun qualifiedLookup(query: String): GeocodingLookup? {
    val words = locationWords(query)
    if (words.size < 2) return null
    for (count in words.size - 1 downTo 1) {
        for (atEnd in listOf(true, false)) {
            val qualifier = (if (atEnd) words.takeLast(count) else words.take(count)).joinToString(" ")
            val name = (if (atEnd) words.dropLast(count) else words.drop(count)).joinToString(" ")
            val state = stateAliases[qualifier]
            if (state != null) return GeocodingLookup("$name, $state", "US")
            val country = countryAliases[qualifier]
            if (country != null) return GeocodingLookup(name, country)
        }
    }
    return null
}

/** Try plausible multiword city names before individual tokens. Bound additional
 * autocomplete traffic; only use these requests if the primary search had no matches. */
internal fun fallbackLookups(query: String): List<GeocodingLookup> {
    val words = locationWords(query)
    if (words.size < 2) return emptyList()
    return (listOf(words.dropLast(1).joinToString(" "), words.drop(1).joinToString(" ")) + words)
        .filter { it.length >= 2 }.distinct().take(4).map { GeocodingLookup(it) }
}

private fun termMatches(term: String, word: String) =
    term == word || (term.length >= 3 && word.startsWith(term))

private fun OpenMeteoLocationResult.addressWords(): Set<String> {
    val country = countryCode?.uppercase(Locale.ROOT)
    val countryNames = countryAliases.filterValues { it == country }.keys
    val state = if (country == "US") admin1?.uppercase(Locale.ROOT)?.let { usStateNames[it] } else null
    return (listOf(name, this.country, countryCode, admin1, admin2, admin3, admin4, state) +
        countryNames).flatMap { locationWords(it) }.toSet()
}

/** Require every entered term to match a city, administrative area, or country
 * (including aliases/codes). Keep single-token provider matches for localized aliases. */
internal fun rankLocationResults(query: String, candidates: List<OpenMeteoLocationResult>): List<OpenMeteoLocationResult> {
    val terms = locationWords(query)
    if (terms.isEmpty()) return emptyList()
    val cityQuery = qualifiedLookup(query)?.name?.substringBefore(',')?.let(::locationWords)
    return candidates.distinctBy { it.id }
        .filter { result ->
            if (terms.size == 1) true
            else {
                val address = result.addressWords()
                val city = locationWords(result.name)
                terms.all { term -> address.any { termMatches(term, it) } } &&
                    terms.any { term -> city.any { termMatches(term, it) } }
            }
        }
        .sortedWith(compareBy<OpenMeteoLocationResult> {
            val city = locationWords(it.name)
            when {
                city == terms || city == cityQuery -> 0
                city.all { name -> terms.any { term -> term == name } } -> 1
                terms.any { term -> city.any { name -> termMatches(term, name) } } -> 2
                else -> 3
            }
        }.thenByDescending { it.population ?: 0L }
            .thenByDescending { it.countryCode.equals("US", ignoreCase = true) })
}
