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

package org.breezyweather.ui.search

import android.app.Application
import androidx.lifecycle.viewModelScope
import breezyweather.domain.location.model.Location
import breezyweather.domain.location.model.LocationAddressInfo
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.breezyweather.BreezyWeather
import org.breezyweather.common.activities.BreezyViewModel
import org.breezyweather.common.extensions.currentLocale
import org.breezyweather.common.extensions.launchIO
import org.breezyweather.common.source.LocationSearchSource
import org.breezyweather.common.utils.helpers.SnackbarHelper
import org.breezyweather.ui.main.utils.RefreshErrorType
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject

@HiltViewModel
class SearchViewModel @Inject constructor(
    application: Application?,
    repository: SearchActivityRepository,
) : BreezyViewModel(application!!) {
    private val _listResource = MutableStateFlow<Pair<List<Location>, LoadableLocationStatus>>(
        Pair(emptyList(), LoadableLocationStatus.SUCCESS)
    )
    val listResource = _listResource.asStateFlow()
    private val _locationSearchSource: MutableStateFlow<String> = MutableStateFlow(
        repository.lastSelectedLocationSearchSource
    )
    val locationSearchSource = _locationSearchSource.asStateFlow()
    private val _dialogLocationSearchSourceOpenState: MutableStateFlow<Boolean> = MutableStateFlow(false)
    val dialogLocationSearchSourceOpenState = _dialogLocationSearchSourceOpenState.asStateFlow()
    private val _selectedLocation: MutableStateFlow<Location?> = MutableStateFlow(null)
    val selectedLocation = _selectedLocation.asStateFlow()
    private val _isLoading: MutableStateFlow<Boolean> = MutableStateFlow(false)
    val isLoading = _isLoading.asStateFlow()
    private val mRepository: SearchActivityRepository = repository
    private val _recentQueries = MutableStateFlow(repository.recentQueries)
    val recentQueries = _recentQueries.asStateFlow()
    private val queryGeneration = AtomicLong()
    private var pendingQuery: Job? = null
    private val selectionGeneration = AtomicLong()
    private var pendingSelection: Job? = null

    // Explicit submits can still use the user's selected source. Inline autocomplete
    // passes Open-Meteo, rather than auto-querying sources such as public Nominatim.
    fun requestLocationList(str: String) = updateQuery(str, locationSearchSource.value, immediate = true)

    fun updateQuery(str: String, sourceId: String = "openmeteo", immediate: Boolean = false) {
        val generation = queryGeneration.incrementAndGet()
        pendingQuery?.cancel()
        mRepository.cancel()
        val query = str.trim()
        // Three characters avoids issuing a remote autocomplete request for each
        // initial keystroke. An explicit search can still submit a shorter query.
        if (query.isEmpty() || (!immediate && query.length < 3)) {
            _listResource.value = Pair(emptyList(), LoadableLocationStatus.SUCCESS)
            return
        }
        _listResource.value = Pair(emptyList(), LoadableLocationStatus.LOADING)
        pendingQuery = viewModelScope.launch {
            if (!immediate) delay(350L)
            if (queryGeneration.get() == generation) executeSearch(query, sourceId, generation)
        }
    }

    private fun executeSearch(query: String, sourceId: String, generation: Long) {
        mRepository.searchLocationList(
            getApplication(),
            query,
            sourceId
        ) { result: Pair<List<LocationAddressInfo>?, RefreshErrorType?>?, _: Boolean ->
            // Cancelled providers can still deliver a late callback. Never display an
            // outdated result, or allow its error to overwrite a newer request.
            if (queryGeneration.get() != generation) return@searchLocationList
            result?.second?.let { msg ->
                msg.showDialogAction?.let { showDialogAction ->
                    SnackbarHelper.showSnackbar(
                        content = (getApplication() as Application).getString(msg.shortMessage),
                        action = (getApplication() as Application).getString(msg.actionButtonMessage)
                    ) {
                        BreezyWeather.instance.topActivity?.let { topActivity ->
                            showDialogAction(topActivity)
                        }
                    }
                } ?: SnackbarHelper.showSnackbar((getApplication() as Application).getString(msg.shortMessage))
                _listResource.value = Pair(emptyList(), LoadableLocationStatus.ERROR)
            } ?: run {
                result?.first?.let {
                    _listResource.value = Pair(
                        it.filter { locAddrInfo ->
                            locAddrInfo.longitude != null &&
                                locAddrInfo.latitude != null &&
                                (locAddrInfo.longitude != 0.0 || locAddrInfo.latitude != 0.0)
                        }
                            .map { locAddrInfo ->
                                Location().toLocationWithAddressInfo(
                                    (getApplication() as Application).currentLocale,
                                    locAddrInfo,
                                    overwriteCoordinates = true
                                )
                            }.filter { loc ->
                                loc.hasValidCountryCode
                            },
                        LoadableLocationStatus.SUCCESS
                    )
                } ?: run {
                    _listResource.value = Pair(emptyList(), LoadableLocationStatus.ERROR)
                }
            }
        }
    }

    fun reloadRecentQueries() {
        _recentQueries.value = mRepository.recentQueries
    }

    fun rememberQuery(query: String) {
        _recentQueries.value = mRepository.rememberQuery(query)
    }

    fun clearSearch() {
        queryGeneration.incrementAndGet()
        pendingQuery?.cancel()
        pendingQuery = null
        mRepository.cancel()
        selectionGeneration.incrementAndGet()
        pendingSelection?.cancel()
        pendingSelection = null
        _selectedLocation.value = null
        _isLoading.value = false
        _listResource.value = Pair(emptyList(), LoadableLocationStatus.SUCCESS)
    }

    fun setEnabledSource(locSearchSource: String) {
        mRepository.lastSelectedLocationSearchSource = locSearchSource
        _locationSearchSource.value = locSearchSource
    }

    fun setSelectedLocation(
        location: Location,
        locationSearchSource: LocationSearchSource,
    ) {
        if (_isLoading.value || _selectedLocation.value != null) return
        _isLoading.value = true
        val generation = selectionGeneration.incrementAndGet()
        pendingSelection = viewModelScope.launchIO {
            try {
                val selected = mRepository.getLocationWithAppliedPreference(
                    mRepository.getLocationWithDisambiguatedCountryCode(location, locationSearchSource, getApplication()),
                    getApplication()
                )
                if (selectionGeneration.get() == generation) _selectedLocation.value = selected
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                    if (selectionGeneration.get() == generation) {
                        SnackbarHelper.showSnackbar((getApplication() as Application).getString(org.breezyweather.R.string.rainshine_map_unavailable))
                    }
                }
            } finally {
                if (selectionGeneration.get() == generation) _isLoading.value = false
            }
        }
    }

    fun openDialogLocationSearchSource() {
        _dialogLocationSearchSourceOpenState.value = true
    }

    fun closeDialogLocationSearchSource() {
        _dialogLocationSearchSourceOpenState.value = false
    }

    override fun onCleared() {
        clearSearch()
        super.onCleared()
    }
}
