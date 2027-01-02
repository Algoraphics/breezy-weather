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

package org.breezyweather.ui.main

import android.Manifest
import android.app.Application
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import breezyweather.data.location.LocationRepository
import breezyweather.data.weather.WeatherRepository
import breezyweather.domain.location.model.Location
import com.google.maps.android.SphericalUtil
import com.google.maps.android.model.LatLng
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.rx3.awaitFirstOrElse
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import org.breezyweather.BuildConfig
import org.breezyweather.R
import org.breezyweather.background.updater.AppUpdateChecker
import org.breezyweather.common.activities.BreezyViewModel
import org.breezyweather.common.activities.livedata.BusLiveData
import org.breezyweather.common.extensions.hasPermission
import org.breezyweather.common.extensions.isOnline
import org.breezyweather.common.extensions.launchIO
import org.breezyweather.common.extensions.roundDecimals
import org.breezyweather.common.source.RefreshError
import org.breezyweather.common.utils.helpers.SnackbarHelper
import org.breezyweather.domain.location.model.applyPreferredForecastSource
import org.breezyweather.domain.location.model.getPlace
import org.breezyweather.domain.location.model.isCloseTo
import org.breezyweather.domain.settings.CurrentLocationStore
import org.breezyweather.domain.weather.model.FAVORITE_CONDITIONS_MAX_AGE
import org.breezyweather.domain.weather.model.FavoriteConditions
import org.breezyweather.domain.weather.model.FavoriteConditionsCache
import org.breezyweather.domain.weather.model.currentConditionsUpdatedAt
import org.breezyweather.domain.weather.model.favoriteConditionsSource
import org.breezyweather.domain.settings.SettingsManager
import org.breezyweather.sources.RefreshHelper
import org.breezyweather.sources.SourceManager
import org.breezyweather.sources.nws.NwsGridCell
import org.breezyweather.sources.nws.NwsGridMatch
import org.breezyweather.sources.nws.classifyNwsGridMatch
import org.breezyweather.sources.nws.NwsServiceStub
import org.breezyweather.ui.main.utils.RefreshErrorType
import org.breezyweather.ui.main.utils.StatementManager
import java.util.Date
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

interface WeatherRequestCallback {
    fun onCompleted(
        location: Location,
        errors: List<RefreshError> = emptyList(),
    )
}

@HiltViewModel
class MainActivityViewModel @Inject constructor(
    application: Application,
    private val savedStateHandle: SavedStateHandle,
    val statementManager: StatementManager,
    private val refreshHelper: RefreshHelper,
    private val sourceManager: SourceManager,
    private val locationRepository: LocationRepository,
    private val weatherRepository: WeatherRepository,
    private val currentLocationStore: CurrentLocationStore,
    private val updateChecker: AppUpdateChecker,
) : BreezyViewModel(application), WeatherRequestCallback {

    // flow
    private val _currentLocation: MutableStateFlow<DayNightLocation?> = MutableStateFlow(null)
    val currentLocation = _currentLocation.asStateFlow()
    private val _validLocationList = MutableStateFlow<List<Location>>(emptyList())
    val validLocationList = _validLocationList.asStateFlow()
    private val favoriteConditionsCache = FavoriteConditionsCache(application)
    private val _favoriteConditions = MutableStateFlow<Map<String, FavoriteConditions>>(emptyMap())
    internal val favoriteConditions = _favoriteConditions.asStateFlow()
    private var favoriteConditionsJob: Job? = null
    private val recentlyViewed = RecentLocations(application)
    val recentLocations = combine(recentlyViewed.locations, validLocationList) { history, saved ->
        val savedById = saved.associateBy { it.formattedId }
        history.mapNotNull { recent ->
            val favorite = savedById[recent.formattedId]
            when {
                recent.isCurrentPosition && favorite == null -> null
                favorite != null -> recent.copy(customName = favorite.customName)
                else -> recent
            }
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _dialogChooseDebugLocationOpen = MutableStateFlow(false)
    val dialogChooseDebugLocationOpen = _dialogChooseDebugLocationOpen.asStateFlow()

    private val _dialogRefreshErrorDetails = MutableStateFlow(false)
    val dialogRefreshErrorDetails = _dialogRefreshErrorDetails.asStateFlow()

    private val _locationListLoading = MutableStateFlow(false)
    val locationListLoading = _locationListLoading.asStateFlow()
    private val _mapForecastOpening = MutableStateFlow(false)
    private val relocating = MutableStateFlow(false)
    val forecastOpening = combine(_mapForecastOpening, relocating) { mapOpening, moving ->
        mapOpening || moving
    }.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    private val _loading = MutableStateFlow(false)
    val loading = _loading.asStateFlow()
    private val _indicator = MutableStateFlow(
        Indicator(
            total = 0,
            index = 0
        )
    ) // Is overwritten on init
    val indicator = _indicator.asStateFlow()

    val locationPermissionsRequest: MutableStateFlow<PermissionsRequest?> = MutableStateFlow(null)
    val snackbarError = BusLiveData<List<RefreshError>>(Handler(Looper.getMainLooper()))

    // inner data.

    private val _initCompleted = MutableStateFlow(false)
    val initCompleted = _initCompleted.asStateFlow()
    private var updating = false
    private var forecastRequest: Job? = null
    // A search result is an in-memory forecast until the user stars it.
    @Volatile private var previewLocation: Location? = null
    private val previewGeneration = AtomicLong(0)
    private var previewRequest: Job? = null
    private var lastPreviewRefresh = 0L
    private val locationWrites = Mutex()
    private val _favoriteUpdating = MutableStateFlow(false)
    val favoriteUpdating = _favoriteUpdating.asStateFlow()

    // life cycle.
    fun init(formattedId: String? = null) {
        // Settings updates should not turn an open unsaved search result into a saved location.
        if (previewLocation?.formattedId?.let { it == formattedId } == true) return
        leavePreview()
        onCleared()

        // init live data.
        // TODO: Not doing that causes blinking, to be investigated
        runBlocking {
            val validList = initLocations()

            val id = formattedId ?: validList.getOrNull(0)?.formattedId
            val current = validList.firstOrNull { item -> item.formattedId == id } ?: validList.firstOrNull()

            _currentLocation.value = current?.let { DayNightLocation(location = it) }
            _validLocationList.value = validList
            current?.let(recentlyViewed::record)
            postUpdate(validList)

            _loading.value = false
            _indicator.value = Indicator(
                total = validList.size,
                index = validList.indexOfFirst { it.formattedId == current?.formattedId }
            )

            locationPermissionsRequest.value = null
            snackbarError.setValue(emptyList())

            _initCompleted.value = true
        }
    }

    // update inner data.
    private fun updateInnerData(
        location: Location,
        oldLocation: Location? = null,
        keepCustomName: Boolean = false,
    ) {
        val valid = validLocationList.value.toMutableList()

        for (i in valid.indices) {
            if (valid[i].formattedId == (oldLocation?.formattedId ?: location.formattedId)) {
                valid[i] = if (keepCustomName && !valid[i].isCurrentPosition) {
                    location.copy(customName = valid[i].customName)
                } else {
                    location
                }
                break
            }
        }

        updateInnerData(valid)
        postUpdate(validLocationList.value, arrayOf(location.formattedId))
    }

    fun jumpToCurrentLocation(context: Context) {
        val previousRequest = locationPermissionsRequest.value
        val current = validLocationList.value.firstOrNull { it.isCurrentPosition }
        if (current != null) {
            setLocation(current.formattedId)
        } else {
            addCurrentLocation(context)
        }

        // Selecting a cached current forecast may not have requested a new location fix.
        if (locationPermissionsRequest.value === previousRequest && currentLocation.value?.location?.isCurrentPosition == true) {
            updateWithUpdatingChecking(triggeredByUser = true, checkPermissions = true)
        }
    }

    fun addCurrentLocation(context: Context): Boolean {
        if (validLocationList.value.any { it.isCurrentPosition }) return false
        val location = Location(isCurrentPosition = true).applyPreferredForecastSource(context, sourceManager)
        // Coordinates and country are resolved after foreground permission is granted.
        return addLocation(location)
    }

    fun openChooseDebugLocationDialog() {
        _dialogChooseDebugLocationOpen.value = true
    }

    fun closeChooseDebugLocationDialog() {
        _dialogChooseDebugLocationOpen.value = false
    }

    fun setRefreshErrorDetailsDialogVisible(visible: Boolean) {
        _dialogRefreshErrorDetails.value = visible
    }

    private fun updateInnerData(newValid: List<Location>) {
        if (previewLocation != null) {
            // Background refreshes and edits to other saved locations must not steal focus.
            _validLocationList.value = newValid
            _indicator.value = Indicator(total = newValid.size, index = -1)
            return
        }
        // get valid locations and current index.
        var index: Int? = null
        if (newValid.size != validLocationList.value.size) {
            if (newValid.size > validLocationList.value.size) {
                // New location added case
                index = newValid.size - 1
            } else {
                // Look for our location by formattedId in the new list (maybe the location deleted
                // is not the currently focused location!)
                for (i in newValid.indices) {
                    if (newValid[i].formattedId == currentLocation.value?.location?.formattedId) {
                        index = i
                        break
                    }
                }
            } // Deleted location case
        } else {
            // If the size didn't change, look for our location by formattedId in the new list
            for (i in newValid.indices) {
                if (newValid[i].formattedId == currentLocation.value?.location?.formattedId) {
                    index = i
                    break
                }
            }

            // If we didn't find it, it means formattedId changed (main weather source was changed)!
            // In that case, pick up latest known index for that location
            if (index == null) {
                for (i in validLocationList.value.indices) {
                    if (validLocationList.value[i].formattedId == currentLocation.value?.location?.formattedId) {
                        index = i
                        break
                    }
                }
            }
        }

        index = index ?: 0

        _indicator.value = Indicator(total = newValid.size, index = index)

        // check difference in valid locations.
        if (newValid.isNotEmpty()) {
            val diffInValidLocations = validLocationList.value != newValid
            if (diffInValidLocations ||
                (currentLocation.value?.location?.formattedId ?: "") != newValid[index].formattedId
            ) {
                // update current location.
                setCurrentLocation(newValid[index])

                _validLocationList.value = newValid
            } else {
                // update current location.
                setCurrentLocation(newValid[index])
            }
        } else {
            setCurrentLocation(null)
            _validLocationList.value = newValid
        }
    }

    /**
     * A few things to do after an update to the list was done
     * @param locationList the full list of locations
     * @param updatedLocationIds list of locations which received a weather updated. Make empty if it was an added,
     * swapped, or removed locations. If you just want a refresh, leave null.
     */
    private fun postUpdate(locationList: List<Location>, updatedLocationIds: Array<String>? = null) {
        if (locationList.isNotEmpty()) {
            viewModelScope.launchIO {
                refreshHelper.updateWidgetIfNecessary(getApplication(), locationList)
                refreshHelper.updateNotificationIfNecessary(getApplication(), locationList)
                refreshHelper.updateWallpaperIfNecessary(locationList)

                // If it's null, it's not coming from an update, so no need to broadcast anything
                if (updatedLocationIds != null) {
                    refreshHelper.broadcastDataIfNecessary(getApplication(), locationList, updatedLocationIds)
                }

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N_MR1) {
                    refreshHelper.refreshShortcuts(getApplication(), locationList)
                }
            }
        }
    }

    fun refreshBackgroundViews(locationList: List<Location>) {
        postUpdate(locationList)
    }

    private fun setCurrentLocation(location: Location?) {
        _currentLocation.value = location?.let {
            DayNightLocation(location = it)
        }
        savedStateHandle[KEY_FORMATTED_ID] = location?.formattedId
        location?.let(recentlyViewed::record)

        checkToUpdateCurrentLocation()
    }

    fun locationListSize(): Int {
        return validLocationList.value.size
    }

    /**
     * Called on background thread
     */
    private fun onUpdateResult(
        location: Location,
        errors: List<RefreshError> = emptyList(),
    ) {
        if (previewLocation != null) {
            // A late saved-location request may finish after a search preview was opened.
            if (validLocationList.value.any { it.formattedId == location.formattedId }) {
                updateInnerData(location, keepCustomName = true)
            }
            updating = false
            return
        }
        snackbarError.postValue(errors)

        updateInnerData(location, keepCustomName = true)

        relocating.value = false
        _loading.value = false
        updating = false
    }

    private fun checkToUpdateCurrentLocation() {
        if (previewLocation != null) {
            if (!currentLocationIsValid()) requestPreviewWeather(triggeredByUser = false)
            return
        }
        // is not loading
        if (!updating) {
            // if already valid, just return.
            if (currentLocationIsValid()) return

            // If we don't have any location yet, just return
            if (currentLocation.value?.location == null) {
                updating = false
                return
            }

            // if is not valid, we need:
            // update if init completed.
            // otherwise, mark a loading state and wait the init progress complete.
            if (initCompleted.value) {
                if (dialogRefreshErrorDetails.value) {
                    // When refreshing, some of the errors shown in the dialog might be outdated. We should close it,
                    // so users can directly see new errors if any occur.
                    setRefreshErrorDetailsDialogVisible(false)
                }
                updateWithUpdatingChecking(
                    triggeredByUser = false,
                    checkPermissions = true
                )
            } else {
                _loading.value = true
                updating = false
            }
            return
        }

        // is loading, do nothing.
    }

    private fun currentLocationIsValid(): Boolean {
        val location = currentLocation.value?.location ?: return false
        if (location.isCurrentPosition &&
            System.currentTimeMillis() - currentLocationStore.lastSuccessfulRefresh >= CURRENT_COORDINATE_VALIDITY
        ) {
            return false
        }
        return location.weather?.isValid(SettingsManager.getInstance(getApplication()).updateInterval.validity) ?: false
    }

    // update.
    fun updateWithUpdatingChecking(
        triggeredByUser: Boolean,
        checkPermissions: Boolean,
    ) {
        if (previewLocation != null) {
            requestPreviewWeather(triggeredByUser)
            return
        }
        if (updating) return
        val locationToCheck = currentLocation.value?.location
        if (locationToCheck == null) {
            _loading.value = true
            _loading.value = false
            return
        }

        if (SettingsManager.getInstance(getApplication()).weatherManualUpdateLastLocationId ==
            locationToCheck.formattedId &&
            SettingsManager.getInstance(getApplication()).weatherManualUpdateLastTimestamp +
            DELAY_BEFORE_NEXT_MANUAL_REFRESH >
            Date().time
        ) {
            _loading.value = true
            _loading.value = false
            SnackbarHelper.showSnackbar(
                getApplication<Application>()
                    .getString(R.string.weather_message_too_frequent_refreshes)
            )
            return
        }
        _loading.value = true

        if (BuildConfig.FLAVOR != "freenet" && SettingsManager.getInstance(getApplication()).isAppUpdateCheckEnabled) {
            viewModelScope.launchIO {
                try {
                    updateChecker.checkForUpdate(getApplication(), forceCheck = false)
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }
        }

        if (checkPermissions && requestLocationPermissions(getApplication(), locationToCheck, triggeredByUser)) {
            updating = false
            return
        }
        updating = true
        SettingsManager.getInstance(getApplication())
            .weatherManualUpdateLastTimestamp = Date().time
        SettingsManager.getInstance(getApplication())
            .weatherManualUpdateLastLocationId = locationToCheck.formattedId
        forecastRequest = viewModelScope.launchIO {
            getWeather(
                getApplication(),
                locationToCheck,
                this@MainActivityViewModel,
                onRelocating = { relocating.value = true }
            )
        }
    }

    private fun requestLocationPermissions(context: Context, location: Location, triggeredByUser: Boolean): Boolean {
        if (!location.isCurrentPosition) return false
        val hasLocationPermission = context.hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION) ||
            context.hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)
        val missing = getLocatePermissionList(context).filterNot { permission ->
            context.hasPermission(permission) || (hasLocationPermission &&
                (permission == Manifest.permission.ACCESS_COARSE_LOCATION || permission == Manifest.permission.ACCESS_FINE_LOCATION))
        }
        if (missing.isEmpty()) return false
        locationPermissionsRequest.value = PermissionsRequest(missing, location, triggeredByUser)
        return true
    }

    fun cancelRequest() {
        forecastRequest?.cancel()
        forecastRequest = null
        relocating.value = false
        updating = false
        _loading.value = false
    }

    fun checkToUpdate() {
        checkToUpdateCurrentLocation()
    }

    fun refreshFavoriteConditions() {
        if (favoriteConditionsJob?.isActive == true) return
        favoriteConditionsJob = viewModelScope.launchIO {
            val favorites = validLocationList.value.filter { !it.isCurrentPosition && it.isUsable }
            val cached = favorites.mapNotNull { location ->
                favoriteConditionsCache.read(location)?.let { location.formattedId to it }
            }.toMap()
            favoriteConditionsCache.retain(favorites.map { it.formattedId }.toSet())
            _favoriteConditions.value = cached

            val context = getApplication<Application>()
            if (!context.isOnline()) return@launchIO
            val permits = Semaphore(2)
            coroutineScope {
                favorites.map { location ->
                    async {
                        permits.withPermit {
                            val id = location.formattedId
                            val updatedAt = maxOf(
                                location.currentConditionsUpdatedAt() ?: 0,
                                cached[id]?.updatedAt ?: 0
                            )
                            val age = System.currentTimeMillis() - updatedAt
                            if (age in 0L..<FAVORITE_CONDITIONS_MAX_AGE) return@withPermit

                            val conditions = withTimeoutOrNull(20.seconds.inWholeMilliseconds) {
                                refreshHelper.getFavoriteConditions(context, location)
                            } ?: return@withPermit
                            if (validLocationList.value.none {
                                it.formattedId == id && it.favoriteConditionsSource == conditions.sourceId
                            }) return@withPermit

                            favoriteConditionsCache.write(location, conditions)
                            _favoriteConditions.update { it + (id to conditions) }
                        }
                    }
                }.awaitAll()
            }
        }
    }

    fun updateLocationFromBackground(location: Location) {
        if (!initCompleted.value) {
            return
        }

        // Only updates are coming here (no location added or deleted)
        // If we don't find the formattedId in the current list, it means main source was changed
        // for currently focused location
        val saved = validLocationList.value.firstOrNull { it.formattedId == location.formattedId }
        if (previewLocation != null) {
            saved?.let { updateInnerData(location, it, keepCustomName = true) }
            return
        }
        val oldLocation = saved ?: currentLocation.value?.location
        if (location.isCurrentPosition && updating && currentLocation.value?.location?.isCurrentPosition == true) {
            return
        }

        if (currentLocation.value?.location?.formattedId == (oldLocation?.formattedId ?: location.formattedId)) {
            cancelRequest()
        }
        updateInnerData(location, oldLocation, keepCustomName = true)
    }

    // set location.
    fun setLocation(formattedId: String) {
        val locationList = validLocationList.value
        val index = locationList.indexOfFirst { it.formattedId == formattedId }
        if (index < 0) return
        if (previewLocation != null || formattedId != currentLocation.value?.location?.formattedId) {
            leavePreview()
            cancelRequest()
            setCurrentLocation(locationList[index])
            _indicator.value = Indicator(total = locationList.size, index = index)
        }
    }

    fun openRecentLocation(context: Context, location: Location) {
        if (location.isCurrentPosition) {
            validLocationList.value.firstOrNull { it.isCurrentPosition }?.let { setLocation(it.formattedId) }
        } else {
            previewSearchLocation(location.applyPreferredForecastSource(context, sourceManager))
        }
    }

    /** Opening a search result is navigation, not saving a favorite. */
    fun previewSearchLocation(location: Location) {
        val existing = savedSearchMatch(location)
        if (existing != null) {
            setLocation(existing.formattedId)
            return
        }
        if (location.isUsable) openForecastPreview(location)
    }

    private fun openForecastPreview(location: Location) {
        leavePreview()
        cancelRequest()
        showPreview(location)
        lastPreviewRefresh = 0L
        requestPreviewWeather(triggeredByUser = false)
    }

    private fun savedSearchMatch(location: Location): Location? =
        validLocationList.value.firstOrNull {
            !it.isCurrentPosition && it.isUsable &&
                kotlin.math.abs(it.latitude - location.latitude) < 0.00001 &&
                kotlin.math.abs(it.longitude - location.longitude) < 0.00001
        }

    private fun showPreview(location: Location) {
        previewLocation = location
        PreviewForecastStore.current = location
        _currentLocation.value = DayNightLocation(location = location)
        recentlyViewed.record(location)
        _indicator.value = Indicator(total = validLocationList.value.size, index = -1)
    }

    private fun cancelPreviewRequest() {
        previewGeneration.incrementAndGet()
        previewRequest?.cancel()
        previewRequest = null
        _loading.value = false
    }

    private fun leavePreview() {
        if (previewLocation == null) return
        cancelPreviewRequest()
        previewLocation = null
        PreviewForecastStore.current = null
    }

    private fun requestPreviewWeather(triggeredByUser: Boolean) {
        val requested = previewLocation ?: return
        if (previewRequest?.isActive == true || _favoriteUpdating.value) return
        val now = Date().time
        if (triggeredByUser && now - lastPreviewRefresh < DELAY_BEFORE_NEXT_MANUAL_REFRESH) {
            _loading.value = false
            SnackbarHelper.showSnackbar(getApplication<Application>().getString(R.string.weather_message_too_frequent_refreshes))
            return
        }
        lastPreviewRefresh = now
        val generation = previewGeneration.incrementAndGet()
        _loading.value = true
        previewRequest = viewModelScope.launchIO {
            getWeather(getApplication(), requested, object : WeatherRequestCallback {
                override fun onCompleted(location: Location, errors: List<RefreshError>) {
                    viewModelScope.launch {
                        if (previewGeneration.get() != generation || previewLocation == null) return@launch
                        showPreview(location)
                        _loading.value = false
                        snackbarError.postValue(errors)
                    }
                }
            }, persist = false)
        }
    }

    /** The star toggles a fixed favorite while keeping the displayed forecast open. */
    fun toggleCurrentFavorite() {
        val location = currentLocation.value?.location ?: return
        if (!location.isUsable || _favoriteUpdating.value) return
        val currentPosition = location.isCurrentPosition
        val favorite = if (currentPosition) location.copy(isCurrentPosition = false) else location
        _favoriteUpdating.value = true
        viewModelScope.launch {
            var success = false
            var nearbyName: String? = null
            try {
                locationWrites.withLock {
                    val match = findFavoriteMatch(location, validLocationList.value)
                    if (match is FavoriteMatch.Nearby) {
                        nearbyName = match.location.getPlace(getApplication())
                        return@withLock
                    }
                    val existing = (match as? FavoriteMatch.Exact)?.location
                    if (existing == null && !currentPosition) cancelPreviewRequest()
                    success = withContext(Dispatchers.IO) {
                        if (existing != null) {
                            locationRepository.delete(existing.formattedId)
                            locationRepository.getLocation(existing.formattedId, withParameters = false) == null
                        } else {
                            val added = locationRepository.appendFavorite(favorite)
                            if (added) {
                                favorite.weather?.let { weather ->
                                    runCatching { weatherRepository.insert(favorite, weather) }
                                }
                            }
                            added
                        }
                    }
                    if (success) {
                        val stillCurrent = currentLocation.value?.location?.formattedId == location.formattedId
                        val updated = if (existing != null) {
                            validLocationList.value.filterNot { it.formattedId == existing.formattedId }
                        } else {
                            validLocationList.value.filterNot { it.formattedId == favorite.formattedId } + favorite
                        }
                        _validLocationList.value = updated
                        if (stillCurrent && !currentPosition) {
                            if (existing != null) {
                                // The current forecast stays visible, but is no longer persisted.
                                cancelRequest()
                                showPreview(currentLocation.value?.location?.takeIf { it.formattedId == location.formattedId } ?: location)
                                if (savedStateHandle.get<String>(KEY_FORMATTED_ID) == location.formattedId) {
                                    savedStateHandle[KEY_FORMATTED_ID] = updated.firstOrNull()?.formattedId
                                }
                            } else {
                                leavePreview()
                                cancelRequest()
                                _currentLocation.value = DayNightLocation(location = location)
                                savedStateHandle[KEY_FORMATTED_ID] = location.formattedId
                                _indicator.value = Indicator(total = updated.size,
                                    index = updated.indexOfFirst { it.formattedId == location.formattedId })
                            }
                        } else {
                            _indicator.value = Indicator(total = updated.size,
                                index = updated.indexOfFirst { it.formattedId == currentLocation.value?.location?.formattedId })
                        }
                        postUpdate(updated, emptyArray())
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                success = false
            } finally {
                _favoriteUpdating.value = false
            }
            val application = getApplication<Application>()
            if (nearbyName != null) {
                SnackbarHelper.showSnackbar(application.getString(R.string.rainshine_remove_nearby_favorite, nearbyName))
            } else if (!success) {
                SnackbarHelper.showSnackbar(application.getString(R.string.rainshine_favorite_failed))
            }
            // An unfinished preview whose request was cancelled on starring must now load normally
            // if persisted, or resume its ephemeral request if the save failed.
            if (!currentPosition) checkToUpdateCurrentLocation()
        }
    }

    // return true if current location changed.
    fun offsetLocation(offset: Int): Boolean {
        if (validLocationList.value.isEmpty()) return false
        leavePreview()
        cancelRequest()

        val oldFormattedId = currentLocation.value?.location?.formattedId ?: ""

        // ensure current index.
        var index = 0
        validLocationList.value.let {
            for (i in it.indices) {
                if (it[i].formattedId == currentLocation.value?.location?.formattedId) {
                    index = i
                    break
                }
            }
        }

        // update index.
        index = (index + offset + (validLocationList.value.size)) % (validLocationList.value.size)

        // update location.
        setCurrentLocation(validLocationList.value[index])

        _indicator.value = Indicator(total = validLocationList.value.size, index = index)

        return currentLocation.value?.location?.formattedId != oldFormattedId
    }

    // list.

    // return false if failed.
    fun addLocation(
        location: Location,
        index: Int? = null,
        context: Context? = null, // Needed for timezone
    ): Boolean {
        // do not add an existing location.
        if (validLocationList.value.firstOrNull { it.formattedId == location.formattedId } != null) {
            return false
        }

        leavePreview()
        _locationListLoading.value = true

        val locationWithValidTimeZone = if (context != null && location.isTimeZoneInvalid) {
            location.copy(
                timeZone = runBlocking {
                    refreshHelper.getTimeZoneForLocation(context, location)
                }
            )
        } else {
            location
        }

        val valid = validLocationList.value.toMutableList()
        valid.add(index ?: valid.size, locationWithValidTimeZone)

        updateInnerData(valid)
        writeLocationList(locationList = valid)
        postUpdate(valid, emptyArray())

        _locationListLoading.value = false

        return true
    }

    private val mapPinMutex = Mutex()

    private suspend fun resolveForecastPoint(context: Context, point: Location): Location? = withContext(Dispatchers.IO) {
        val geocoder = sourceManager.getReverseGeocodingSource(BuildConfig.DEFAULT_GEOCODING_SOURCE)
            ?: return@withContext null
        val resolved = refreshHelper.requestReverseGeocoding(geocoder, point, context)
        if (!resolved.hasValidCountryCode) return@withContext null
        val configured = resolved.copy(needsGeocodeRefresh = true)
            .applyPreferredForecastSource(context, sourceManager)
        if (configured.isTimeZoneInvalid) {
            configured.copy(timeZone = refreshHelper.getTimeZoneForLocation(context, configured))
        } else {
            configured
        }
    }

    /** Preserve the location-management action for external geo links. */
    fun askToAddLocation(context: Context, latitude: Double, longitude: Double) {
        val point = Location(latitude = latitude, longitude = longitude)
        if (validLocationList.value.any { it.isCloseTo(point) }) {
            SnackbarHelper.showSnackbar(context.getString(R.string.location_message_already_exists))
            return
        }
        viewModelScope.launch {
            _locationListLoading.value = true
            try {
                val location = resolveForecastPoint(context, point) ?: return@launch
                val added = addLocation(location)
                SnackbarHelper.showSnackbar(context.getString(
                    if (added) R.string.location_message_added else R.string.location_message_already_exists
                ))
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                // A failed lookup leaves the location list intact.
            } finally {
                _locationListLoading.value = false
            }
        }
    }

    fun previewMapLocation(context: Context, latitude: Double, longitude: Double) {
        val point = Location(latitude = latitude, longitude = longitude)
        if (!point.isUsable || jumpToExistingMapLocation(context, latitude, longitude)) return

        viewModelScope.launch {
            if (!mapPinMutex.tryLock()) {
                Toast.makeText(context, R.string.rainshine_map_grid_checking, Toast.LENGTH_SHORT).show()
                return@launch
            }

            _mapForecastOpening.value = true
            _locationListLoading.value = true
            try {
                val location = resolveForecastPoint(context, point)
                if (location == null) {
                    SnackbarHelper.showSnackbar(context.getString(R.string.rainshine_map_unavailable))
                    return@launch
                }

                val preview = if (location.forecastSource == "nws") {
                    val nws = sourceManager.getWeatherSource("nws") as? NwsServiceStub
                    val parameters = nws?.let { withContext(Dispatchers.IO) { lookupNwsGrid(context, it, location) } }
                    val selectedGrid = NwsGridCell.from(parameters)
                    if (nws == null || parameters == null || selectedGrid == null) {
                        Toast.makeText(context, R.string.rainshine_grid_unavailable, Toast.LENGTH_SHORT).show()
                        return@launch
                    }

                    when (val match = withContext(Dispatchers.IO) { findSavedNwsGrid(context, nws, selectedGrid) }) {
                        is NwsGridMatch.Existing -> {
                            showSavedMapLocation(context, match.favorite)
                            return@launch
                        }
                        NwsGridMatch.Unknown -> {
                            Toast.makeText(context, R.string.rainshine_grid_unavailable, Toast.LENGTH_SHORT).show()
                            return@launch
                        }
                        NwsGridMatch.Distinct -> location.copy(
                            parameters = location.parameters + ("nws" to
                                (location.parameters["nws"].orEmpty() + parameters))
                        )
                    }
                } else {
                    location
                }

                // A favorite may have been added while the point was being resolved.
                if (!jumpToExistingMapLocation(context, latitude, longitude)) openForecastPreview(preview)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                SnackbarHelper.showSnackbar(context.getString(R.string.rainshine_map_unavailable))
            } finally {
                _mapForecastOpening.value = false
                _locationListLoading.value = false
                mapPinMutex.unlock()
            }
        }
    }

    // For non-NWS sources only identical persisted coordinates are duplicates.
    // No geographic distance cutoff: two nearby points may have distinct forecasts.
    private fun jumpToExistingMapLocation(context: Context, latitude: Double, longitude: Double): Boolean {
        val match = validLocationList.value.firstOrNull {
            !it.isCurrentPosition && it.isUsable &&
                it.latitude.roundDecimals(6) == latitude.roundDecimals(6) &&
                it.longitude.roundDecimals(6) == longitude.roundDecimals(6)
        } ?: return false
        showSavedMapLocation(context, match)
        return true
    }

    private fun showSavedMapLocation(context: Context, match: Location) {
        setLocation(match.formattedId)
        Toast.makeText(context, context.getString(R.string.rainshine_opened_saved_location,
            match.getPlace(context)), Toast.LENGTH_SHORT).show()
    }

    private suspend fun lookupNwsGrid(
        context: Context,
        nws: NwsServiceStub,
        location: Location,
    ): Map<String, String>? = try {
        withTimeoutOrNull(8_000L) {
            nws.requestForecastGrid(context, location).awaitFirstOrElse { emptyMap() }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private suspend fun findSavedNwsGrid(
        context: Context,
        nws: NwsServiceStub,
        selected: NwsGridCell,
    ): NwsGridMatch<Location> {
        val currentId = currentLocation.value?.location?.formattedId
        val favorites = validLocationList.value
            .filter { !it.isCurrentPosition && it.isUsable && it.forecastSource == "nws" }
            .sortedBy { if (it.formattedId == currentId) 0 else 1 }
        val cached = favorites.map { favorite ->
            favorite to (NwsGridCell.from(favorite.parameters["nws"])
                ?: NwsGridCell.from(locationRepository.getLocation(favorite.formattedId)?.parameters?.get("nws")))
        }
        when (val match = classifyNwsGridMatch(selected, cached)) {
            is NwsGridMatch.Existing -> return match
            NwsGridMatch.Distinct -> return match
            NwsGridMatch.Unknown -> Unit
        }

        // Limit uncached lookups and fail explicitly instead of creating a
        // potential duplicate if a saved point's grid cannot be established.
        val semaphore = Semaphore(4)
        val resolved = withTimeoutOrNull(10_000L) {
            coroutineScope {
                cached.filter { it.second == null }.map { (favorite, _) ->
                    async {
                        semaphore.withPermit {
                            favorite to NwsGridCell.from(lookupNwsGrid(context, nws, favorite))
                        }
                    }
                }.awaitAll()
            }
        } ?: return NwsGridMatch.Unknown
        return classifyNwsGridMatch(selected, cached.filter { it.second != null } + resolved)
    }

    fun swapLocations(from: Int, to: Int) {
        /*val fromItem = _validLocationList.value.first[from]
        val toItem = _validLocationList.value.first[to]
        val newList = _validLocationList.value.first.toMutableList()
        newList[from] = toItem
        newList[to] = fromItem

        _validLocationList.value = Pair(newList, _validLocationList.value.second)*/
        if (from == to) {
            return
        }

        val valid = validLocationList.value.toMutableList()
        valid.add(to, valid.removeAt(from))

        updateInnerData(valid)

        writeLocationList(locationList = validLocationList.value)
        postUpdate(validLocationList.value, emptyArray())
    }

    // Settings updates of the location: sources, per-location settings
    fun updateLocation(newLocation: Location, oldLocation: Location?) {
        updateInnerData(newLocation, oldLocation)
        writeLocationList(locationList = validLocationList.value)
    }

    fun renameFavorite(formattedId: String, name: String) {
        val customName = name.trim().takeIf { it.isNotEmpty() }
        viewModelScope.launch {
            locationWrites.withLock {
                val favorite = validLocationList.value.firstOrNull {
                    it.formattedId == formattedId && !it.isCurrentPosition
                } ?: return@withLock
                if (favorite.customName == customName) return@withLock
                val saved = withContext(Dispatchers.IO) {
                    locationRepository.renameFavorite(formattedId, customName)
                }
                if (!saved) {
                    SnackbarHelper.showSnackbar(getApplication<Application>().getString(R.string.rainshine_rename_favorite_failed))
                    return@withLock
                }
                _validLocationList.update { locations ->
                    locations.map { if (it.formattedId == formattedId) it.copy(customName = customName) else it }
                }
                _currentLocation.update { current ->
                    if (current?.location?.formattedId == formattedId) {
                        DayNightLocation(current.location.copy(customName = customName), current.daylight)
                    } else {
                        current
                    }
                }
            }
        }
    }

    fun locationExists(location: Location): Boolean {
        return validLocationList.value.firstOrNull { item ->
            item.longitude == location.longitude &&
                item.latitude == location.latitude &&
                item.forecastSource == location.forecastSource
        } != null
    }

    fun deleteLocation(position: Int): Location {
        val valid = validLocationList.value.toMutableList()
        val location = valid.removeAt(position)

        updateInnerData(valid)
        deleteLocation(location = location)
        postUpdate(valid, emptyArray())
        // If we no longer have any current position locations, clear the current location store data9
        if (location.isCurrentPosition && !valid.any { it.isCurrentPosition }) {
            currentLocationStore.clearCurrentLocation()
        }

        return location
    }

    fun emptyLocationListFake() {
        updateInnerData(emptyList())
    }

    fun deleteAllLocations() {
        leavePreview()
        updateInnerData(emptyList())
        viewModelScope.launchIO {
            locationWrites.withLock { locationRepository.deleteAll() }
        }
    }

    // MARK: - getter.
    fun getValidLocation(offset: Int?): Location? {
        if (offset == null) return null
        // ensure current index.
        var index: Int? = null
        validLocationList.value.let {
            for (i in it.indices) {
                if (it[i].formattedId == currentLocation.value?.location?.formattedId) {
                    index = i
                    break
                }
            }
        }

        return index?.let {
            return validLocationList.value.getOrNull(
                (it + offset + validLocationList.value.size) % validLocationList.value.size
            )
        }
    }

    // impl.

    override fun onCompleted(location: Location, errors: List<RefreshError>) {
        onUpdateResult(location, errors)
    }

    // Repository
    suspend fun initLocations(): List<Location> {
        val list = locationRepository.getAllLocations()

        return list.map {
            it.copy(weather = weatherRepository.getWeatherByLocationId(it.formattedId))
        }
    }

    fun writeLocationList(locationList: List<Location>) {
        viewModelScope.launchIO {
            // Serialize whole-list writes with single-star mutations. Read the latest list
            // under the lock, so an old reorder cannot delete a freshly starred location.
            locationWrites.withLock { locationRepository.addAll(validLocationList.value) }
        }
    }

    fun deleteLocation(location: Location) {
        viewModelScope.launchIO {
            // Note: we will have a gap in the listOrder, but this doesn't cause any issue, and
            // it will fix by itself on next rewrite of the full location list
            locationWrites.withLock {
                if (validLocationList.value.none { it.formattedId == location.formattedId }) {
                    locationRepository.delete(location.formattedId)
                }
            }
            // It cascades delete location parameters, weather and so on
        }
    }

    fun getLocatePermissionList(context: Context) = refreshHelper.getPermissions(context)

    suspend fun getWeather(
        context: Context,
        location: Location,
        callback: WeatherRequestCallback,
        persist: Boolean = true,
        onRelocating: () -> Unit = {},
    ) {
        fun hasMoved(latitude: Double, longitude: Double): Boolean = SphericalUtil.computeDistanceBetween(
            LatLng(location.latitude, location.longitude),
            LatLng(latitude, longitude)
        ) > RefreshHelper.CACHING_DISTANCE_LIMIT

        var requestedLocation = location
        try {
            val locationPositionErrors = if (location.isCurrentPosition) {
                refreshHelper.updateCurrentCoordinates(context, false)
            } else {
                emptyList()
            }

            if (location.isCurrentPosition && locationPositionErrors.isEmpty() && currentLocationStore.isUsable &&
                hasMoved(currentLocationStore.lastKnownLatitude.toDouble(), currentLocationStore.lastKnownLongitude.toDouble())
            ) {
                onRelocating()
            }

            val locationResult = refreshHelper.getLocation(context, location, persist = persist)
            requestedLocation = locationResult.location
            val ignoreCaching = hasMoved(requestedLocation.latitude, requestedLocation.longitude)
            if (ignoreCaching) requestedLocation = requestedLocation.copy(weather = null)
            if (requestedLocation.isUsable && !requestedLocation.needsGeocodeRefresh) {
                val weatherResult = refreshHelper.getWeather(
                    context,
                    requestedLocation,
                    location.longitude != requestedLocation.longitude || location.latitude != requestedLocation.latitude,
                    ignoreCaching,
                    persist = persist
                )
                callback.onCompleted(
                    requestedLocation.copy(
                        weather = weatherResult.weather,
                        parameters = weatherResult.locationParameters ?: requestedLocation.parameters
                    ),
                    locationPositionErrors + locationResult.errors + weatherResult.errors
                )
            } else {
                callback.onCompleted(
                    requestedLocation,
                    locationPositionErrors + locationResult.errors
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // Should never happen
            e.printStackTrace()
            callback.onCompleted(
                requestedLocation,
                listOf(RefreshError(RefreshErrorType.DATA_REFRESH_FAILED))
            )
        }
    }

    override fun onCleared() {
        cancelRequest()
        leavePreview()
        super.onCleared()
    }

    companion object {
        private const val KEY_FORMATTED_ID = "formatted_id"
        private val DELAY_BEFORE_NEXT_MANUAL_REFRESH = 10.seconds.inWholeMilliseconds
        private val CURRENT_COORDINATE_VALIDITY = 30.minutes.inWholeMilliseconds
    }
}
