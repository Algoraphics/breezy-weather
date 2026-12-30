/*
 * One in-memory, unsaved forecast. Never writes to the location database.
 * Detail and alert screens can look up the currently displayed preview.
 */
package org.breezyweather.ui.main

import breezyweather.domain.location.model.Location

internal object PreviewForecastStore {
    @Volatile var current: Location? = null
    fun forId(formattedId: String?): Location? =
        current?.takeIf { formattedId != null && it.formattedId == formattedId }
}
