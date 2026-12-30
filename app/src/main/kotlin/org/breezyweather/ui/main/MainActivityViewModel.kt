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
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import org.breezyweather.BuildConfig
import org.breezyweather.R
import org.breezyweather.background.updater.AppUpdateChecker
import org.breezyweather.common.activities.BreezyViewModel
import org.breezyweather.common.activities.livedata.BusLiveData
import org.breezyweather.common.extensions.hasPermission
import org.breezyweather.common.extensions.launchIO
import org.breezyweather.common.extensions.roundDecimals
import org.breezyweather.common.source.RefreshError
import org.breezyweather.common.utils.helpers.SnackbarHelper
import org.breezyweather.domain.location.model.applyPreferredForecastSource
import org.breezyweather.domain.location.model.getPlace
import org.breezyweather.domain.location.model.isCloseTo
import org.breezyweather.domain.settings.CurrentLocationStore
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

    private val _dialogChooseDebugLocationOpen = MutableStateFlow(false)
    val dialogChooseDebugLocationOpen = _dialogChooseDebugLocationOpen.asStateFlow()

    private val _dialogRefreshErrorDetails = MutableStateFlow(false)
    val dialogRefreshErrorDetails = _dialogRefreshErrorDetails.asStateFlow()

    private val _locationListLoading = MutableStateFlow(false)
    val locationListLoading = _locationListLoading.asStateFlow()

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
    private fun updateInnerData(location: Location, oldLocation: Location? = null) {
        val valid = validLocationList.value.toMutableList()

        for (i in valid.indices) {
            if (valid[i].formattedId == (oldLocation?.formattedId ?: location.formattedId)) {
                valid[i] = location
                break
            }
        }

        updateInnerData(valid)
        postUpdate(validLocationList.value, arrayOf(location.formattedId))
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
            if (validLocationList.value.any { it.formattedId == location.formattedId }) updateInnerData(location)
            updating = false
            return
        }
        snackbarError.postValue(errors)

        updateInnerData(location)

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

    private fun currentLocationIsValid() =
        currentLocation.value?.location?.weather?.isValid(
            SettingsManager.getInstance(getApplication()).updateInterval.validity
        ) ?: false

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

        if (!checkPermissions) {
            updating = true
            SettingsManager.getInstance(getApplication())
                .weatherManualUpdateLastTimestamp = Date().time
            SettingsManager.getInstance(getApplication())
                .weatherManualUpdateLastLocationId = locationToCheck.formattedId
            viewModelScope.launchIO {
                getWeather(
                    getApplication(),
                    locationToCheck,
                    this@MainActivityViewModel
                )
            }
            return
        }

        // check permissions.
        val locationPermissionList: MutableList<String> = mutableListOf()
        if (locationToCheck.isCurrentPosition) {
            locationPermissionList.addAll(
                getLocatePermissionList(getApplication())
                    .filter { !(getApplication() as Application).hasPermission(it) }
                    .toMutableList()
            )
        }
        if (locationPermissionList.isEmpty()) {
            // already got all permissions -> request data directly.
            updating = true
            SettingsManager.getInstance(getApplication())
                .weatherManualUpdateLastTimestamp = Date().time
            SettingsManager.getInstance(getApplication())
                .weatherManualUpdateLastLocationId = locationToCheck.formattedId
            viewModelScope.launchIO {
                getWeather(
                    getApplication(),
                    locationToCheck,
                    this@MainActivityViewModel
                )
            }
        } else {
            updating = false
            locationPermissionsRequest.value = PermissionsRequest(
                locationPermissionList,
                locationToCheck,
                triggeredByUser
            )
        }
    }

    fun cancelRequest() {
        updating = false
        _loading.value = false
    }

    fun checkToUpdate() {
        checkToUpdateCurrentLocation()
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
            saved?.let { updateInnerData(location, it) }
            return
        }
        val oldLocation = saved ?: currentLocation.value?.location

        if (currentLocation.value?.location?.formattedId == (oldLocation?.formattedId ?: location.formattedId)) {
            cancelRequest()
        }
        updateInnerData(location, oldLocation)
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

    /** Opening a search result is navigation, not saving a favorite. */
    fun previewSearchLocation(location: Location) {
        val existing = savedSearchMatch(location)
        if (existing != null) {
            setLocation(existing.formattedId)
            return
        }
        if (!location.isUsable) return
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

    fun isFavorite(location: Location?, saved: List<Location> = validLocationList.value): Boolean {
        if (location?.isUsable != true) return false
        if (!location.isCurrentPosition) return saved.any { it.formattedId == location.formattedId }

        val point = LatLng(location.latitude, location.longitude)
        // Allow for ordinary GPS drift when checking whether the current point is already saved.
        return saved.any {
            !it.isCurrentPosition && it.isUsable &&
                SphericalUtil.computeDistanceBetween(point, LatLng(it.latitude, it.longitude)) <= 25.0
        }
    }

    /** The star persists a search result or a fixed copy of the current GPS point. */
    fun toggleCurrentFavorite() {
        val location = currentLocation.value?.location ?: return
        if (!location.isUsable || _favoriteUpdating.value) return
        val currentPosition = location.isCurrentPosition
        val removing = !currentPosition && isFavorite(location)
        val favorite = if (currentPosition) location.copy(isCurrentPosition = false) else location
        _favoriteUpdating.value = true
        if (!removing && !currentPosition) cancelPreviewRequest()
        viewModelScope.launch {
            var success = false
            var alreadySaved = false
            try {
                locationWrites.withLock {
                    if (currentPosition && isFavorite(location)) {
                        alreadySaved = true
                        return@withLock
                    }
                    success = withContext(Dispatchers.IO) {
                        if (removing) {
                            locationRepository.delete(location.formattedId)
                            locationRepository.getLocation(location.formattedId, withParameters = false) == null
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
                        val updated = if (removing) validLocationList.value.filterNot { it.formattedId == location.formattedId }
                        else validLocationList.value.filterNot { it.formattedId == favorite.formattedId } + favorite
                        _validLocationList.value = updated
                        if (stillCurrent && !currentPosition) {
                            if (removing) {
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
            if (alreadySaved) {
                SnackbarHelper.showSnackbar(getApplication<Application>().getString(R.string.rainshine_current_location_already_saved))
            } else if (!success) {
                SnackbarHelper.showSnackbar(getApplication<Application>().getString(R.string.rainshine_favorite_failed))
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

    /**
     * Does nothing when the location is invalid
     */
    private val mapPinMutex = Mutex()

    fun askToAddLocation(
        context: Context,
        latitude: Double,
        longitude: Double,
        exactPoint: Boolean = false,
    ) {
        val location = Location(latitude = latitude, longitude = longitude)
        if (exactPoint && jumpToExistingMapLocation(context, latitude, longitude)) return
        if (exactPoint && !mapPinMutex.tryLock()) {
            Toast.makeText(context, R.string.rainshine_map_grid_checking, Toast.LENGTH_SHORT).show()
            return
        }

        val duplicate = !exactPoint && validLocationList.value.any { it.isCloseTo(location) }
        if (duplicate) {
            SnackbarHelper.showSnackbar(context.getString(R.string.location_message_already_exists))
        } else {
            viewModelScope.launchIO {
                _locationListLoading.value = true
                try {
                    val locationWithInfo = refreshHelper.requestReverseGeocoding(
                        sourceManager.getReverseGeocodingSource(BuildConfig.DEFAULT_GEOCODING_SOURCE)!!,
                        location,
                        context
                    )
                    if (locationWithInfo.hasValidCountryCode) {
                        var configuredLocation = locationWithInfo.copy(needsGeocodeRefresh = true)
                            .applyPreferredForecastSource(context, sourceManager)
                        if (exactPoint && configuredLocation.forecastSource == "nws") {
                            val nws = sourceManager.getWeatherSource("nws") as? NwsServiceStub
                            val gridParameters = nws?.let { lookupNwsGrid(context, it, configuredLocation) }
                            val selectedGrid = NwsGridCell.from(gridParameters)
                            if (nws == null || gridParameters == null || selectedGrid == null) {
                                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                                    Toast.makeText(context, R.string.rainshine_grid_unavailable, Toast.LENGTH_SHORT).show()
                                }
                                return@launchIO
                            }
                            when (val match = findSavedNwsGrid(context, nws, selectedGrid)) {
                                is NwsGridMatch.Existing -> {
                                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                                        showSavedMapLocation(context, match.favorite)
                                    }
                                    return@launchIO
                                }
                                NwsGridMatch.Unknown -> {
                                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                                        Toast.makeText(context, R.string.rainshine_grid_unavailable, Toast.LENGTH_SHORT).show()
                                    }
                                    return@launchIO
                                }
                                NwsGridMatch.Distinct -> Unit
                            }
                            configuredLocation = configuredLocation.copy(
                                parameters = configuredLocation.parameters + ("nws" to
                                    (configuredLocation.parameters["nws"].orEmpty() + gridParameters))
                            )
                        }
                        val readyLocation = if (configuredLocation.isTimeZoneInvalid) {
                            configuredLocation.copy(timeZone = refreshHelper.getTimeZoneForLocation(context, configuredLocation))
                        } else {
                            configuredLocation
                        }
                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                            // Recheck after geocoding in case a matching favorite was added meanwhile.
                            if (!exactPoint || !jumpToExistingMapLocation(context, latitude, longitude)) {
                                val added = addLocation(readyLocation)
                                if (!added && exactPoint) {
                                    validLocationList.value.firstOrNull { it.formattedId == readyLocation.formattedId }?.let {
                                        setLocation(it.formattedId)
                                        Toast.makeText(context, context.getString(R.string.rainshine_opened_saved_location,
                                            it.getPlace(context)), Toast.LENGTH_SHORT).show()
                                    }
                                } else {
                                    SnackbarHelper.showSnackbar(
                                        context.getString(
                                            if (added) R.string.location_message_added else R.string.location_message_already_exists
                                        )
                                    )
                                }
                            }
                        }
                    } else if (exactPoint) {
                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                            SnackbarHelper.showSnackbar(context.getString(R.string.rainshine_map_unavailable))
                        }
                    }
                } catch (_: Exception) {
                    if (exactPoint) {
                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                            SnackbarHelper.showSnackbar(context.getString(R.string.rainshine_map_unavailable))
                        }
                    }
                } finally {
                    _locationListLoading.value = false
                    if (exactPoint) mapPinMutex.unlock()
                }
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
    ) {
        try {
            val locationPositionErrors = if (location.isCurrentPosition) {
                refreshHelper.updateCurrentCoordinates(context, false)
            } else {
                emptyList()
            }

            val locationResult = refreshHelper.getLocation(context, location, persist = persist)
            if (locationResult.location.isUsable && !locationResult.location.needsGeocodeRefresh) {
                val ignoreCaching = SphericalUtil.computeDistanceBetween(
                    LatLng(locationResult.location.latitude, locationResult.location.longitude),
                    LatLng(location.latitude, location.longitude)
                ) > RefreshHelper.CACHING_DISTANCE_LIMIT
                val weatherResult = refreshHelper.getWeather(
                    context,
                    locationResult.location,
                    location.longitude != locationResult.location.longitude ||
                        location.latitude != locationResult.location.latitude,
                    ignoreCaching,
                    persist = persist
                )
                callback.onCompleted(
                    locationResult.location.copy(weather = weatherResult.weather,
                        parameters = weatherResult.locationParameters ?: locationResult.location.parameters),
                    locationPositionErrors + locationResult.errors + weatherResult.errors
                )
            } else {
                callback.onCompleted(
                    locationResult.location,
                    locationPositionErrors + locationResult.errors
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // Should never happen
            e.printStackTrace()
            callback.onCompleted(
                location,
                listOf(RefreshError(RefreshErrorType.DATA_REFRESH_FAILED))
            )
        }
    }

    override fun onCleared() {
        leavePreview()
        super.onCleared()
    }

    companion object {
        private const val KEY_FORMATTED_ID = "formatted_id"
        private val DELAY_BEFORE_NEXT_MANUAL_REFRESH = 10.seconds.inWholeMilliseconds
    }
}
