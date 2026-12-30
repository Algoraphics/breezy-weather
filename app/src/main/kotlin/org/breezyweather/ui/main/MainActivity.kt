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
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.MotionEvent
import android.view.ViewGroup
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.core.content.IntentCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.isVisible
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.Observer
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import breezyweather.data.location.LocationRepository
import breezyweather.data.weather.WeatherRepository
import breezyweather.domain.location.model.Location
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.breezyweather.BreezyWeather
import org.breezyweather.BuildConfig
import org.breezyweather.Migrations
import org.breezyweather.R
import org.breezyweather.common.activities.BreezyActivity
import org.breezyweather.common.bus.EventBus
import org.breezyweather.common.extensions.conditional
import org.breezyweather.common.extensions.doOnApplyWindowInsets
import org.breezyweather.common.extensions.getThemeColor
import org.breezyweather.common.extensions.isLandscape
import org.breezyweather.common.extensions.isRtl
import org.breezyweather.common.snackbar.SnackbarContainer
import org.breezyweather.common.utils.helpers.IntentHelper
import org.breezyweather.common.utils.helpers.LogHelper
import org.breezyweather.common.utils.helpers.SnackbarHelper
import org.breezyweather.databinding.ActivityMainBinding
import org.breezyweather.domain.settings.SettingsChangedMessage
import org.breezyweather.sources.SourceManager
import org.breezyweather.ui.common.composables.AlertDialogConfirmOnly
import org.breezyweather.ui.common.composables.AlertDialogNoPadding
import org.breezyweather.ui.common.composables.LocationPreference
import org.breezyweather.ui.common.widgets.ForecastSwipeDestination
import org.breezyweather.ui.common.widgets.forecastSwipeDestination
import org.breezyweather.ui.common.widgets.forecastLayerOffset
import org.breezyweather.ui.map.ForecastMapPanel
import org.breezyweather.ui.map.MapEdgeBackGesture
import org.breezyweather.ui.map.RasterForecastMapActivity
import org.breezyweather.ui.main.dialogs.LicenseComplianceDialog
import org.breezyweather.ui.main.fragments.HomeFragment
import org.breezyweather.ui.main.fragments.ManagementFragment
import org.breezyweather.ui.main.fragments.PushedManagementFragment
import org.breezyweather.ui.search.SearchActivity
import org.breezyweather.ui.theme.ThemeManager
import org.breezyweather.ui.theme.compose.BreezyWeatherTheme
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : BreezyActivity(), HomeFragment.Callback, ManagementFragment.Callback {

    @Inject
    lateinit var sourceManager: SourceManager

    @Inject
    lateinit var locationRepository: LocationRepository

    @Inject
    lateinit var weatherRepository: WeatherRepository

    private lateinit var binding: ActivityMainBinding
    private lateinit var viewModel: MainActivityViewModel

    // Both phone pages are live layers over the stationary Home fragment.
    private var layerDestination: ForecastSwipeDestination? = null
    private var layerOpened = false
    private var layerProgress = 0f
    private var layerAnimationGeneration = 0
    private var embeddedMap: ForecastMapPanel? = null
    private var restoredMapState: Bundle? = null
    // MapView creation must run on the UI thread, but never on the forecast's startup path.
    private val preloadMap = Runnable {
        if (isActivityResumed && !isFinishing && !isDestroyed && binding.drawerLayout == null &&
            embeddedMap == null && !supportFragmentManager.isStateSaved
        ) {
            parkEmbeddedMap()
            ensureEmbeddedMap()
        }
    }
    private val mapEdgeBack by lazy { MapEdgeBackGesture(this) }
    private val layerBackCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            if (ViewCompat.getRootWindowInsets(binding.root)?.isVisible(WindowInsetsCompat.Type.ime()) == true) {
                WindowCompat.getInsetsController(window, window.decorView).hide(WindowInsetsCompat.Type.ime())
            } else if (layerDestination == ForecastSwipeDestination.MAP && embeddedMap?.dismissWeatherMenu() == true) {
                // Close the small map layer menu before leaving the map.
            } else {
                dismissForecastLayer()
            }
        }
    }

    private val _dialogPerLocationSettingsOpen = MutableStateFlow(false)
    val dialogPerLocationSettingsOpen = _dialogPerLocationSettingsOpen.asStateFlow()
    private val _isLocationBasedLightTheme: MutableStateFlow<Boolean?> = MutableStateFlow(null)
    val isLocationBasedLightTheme = _isLocationBasedLightTheme.asStateFlow()

    companion object {
        const val SEARCH_ACTIVITY = 4

        const val ACTION_MAIN = "${BuildConfig.APPLICATION_ID}.Main"
        const val KEY_MAIN_ACTIVITY_LOCATION_FORMATTED_ID = "MAIN_ACTIVITY_LOCATION_FORMATTED_ID"
        const val KEY_MAIN_ACTIVITY_ALERT_ID = "MAIN_ACTIVITY_ALERT_ID"

        const val ACTION_MANAGEMENT = "${BuildConfig.APPLICATION_ID}.ACTION_MANAGEMENT"
        const val ACTION_SHOW_ALERTS = "${BuildConfig.APPLICATION_ID}.ACTION_SHOW_ALERTS"

        const val ACTION_SHOW_DAILY_FORECAST = "${BuildConfig.APPLICATION_ID}.ACTION_SHOW_DAILY_FORECAST"
        const val ACTION_VIEW = "android.intent.action.VIEW"
        const val KEY_DAILY_INDEX = "DAILY_INDEX"

        private const val TAG_FRAGMENT_HOME = "fragment_main"
        private const val TAG_FRAGMENT_MANAGEMENT = "fragment_management"

        private const val PERMISSION_CODE_LOCATION_ACCESS = 1
    }

    private val backgroundUpdateObserver: Observer<Location> = Observer { location ->
        viewModel.updateLocationFromBackground(location)
    }

    private val openForecastMapActivity =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val data = result.data
            if (result.resultCode == RESULT_OK && data != null) {
                val latitude = data.getDoubleExtra("latitude", Double.NaN)
                val longitude = data.getDoubleExtra("longitude", Double.NaN)
                if (latitude.isFinite() && longitude.isFinite() &&
                    latitude in -90.0..90.0 && longitude in -180.0..180.0
                ) {
                    if (layerDestination != null) dismissForecastLayer() else setManagementFragmentVisibility(false)
                    viewModel.askToAddLocation(this, latitude, longitude, exactPoint = true)
                }
            }
        }

    private val openSearchActivity =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            if (it.resultCode == RESULT_OK && it.data != null) {
                BreezyWeather.instance.setTopActivity(this)
                val location = IntentCompat.getParcelableExtra(
                    it.data!!,
                    SearchActivity.KEY_LOCATION,
                    Location::class.java
                )
                if (location != null) {
                    if (viewModel.locationExists(location)) {
                        SnackbarHelper.showSnackbar(getString(R.string.location_message_already_exists))
                    } else {
                        viewModel.addLocation(location, null, this)
                        SnackbarHelper.showSnackbar(getString(R.string.location_message_added))
                    }
                }
            }
        }

    fun updateLocation(location: Location) {
        if (!viewModel.initCompleted.value) {
            return
        }

        // Only updates are coming here (no location added or deleted)
        // If we don't find the formattedId in the current list, it means main source was changed
        // for currently focused location
        // TODO: This shouldn't be the case anymore, as only WeatherUpdateJob comes here
        val oldLocation = viewModel.validLocationList.value.firstOrNull {
            it.formattedId == location.formattedId
        } ?: viewModel.currentLocation.value?.location

        if (viewModel.currentLocation.value?.location?.formattedId ==
            (oldLocation?.formattedId ?: location.formattedId)
        ) {
            viewModel.cancelRequest()
        }
        viewModel.updateLocation(location, oldLocation)
    }

    fun deleteLocation(location: Location) {
        if (locationListSize() > 1) {
            val position: Int = viewModel.validLocationList.value.indexOfFirst {
                it.formattedId == location.formattedId
            }
            if (position >= 0) {
                viewModel.deleteLocation(position)
                SnackbarHelper.showSnackbar(
                    this.getString(R.string.location_message_deleted)
                )
            }
        } else {
            SnackbarHelper.showSnackbar(
                this.getString(R.string.location_message_list_cannot_be_empty)
            )
        }
    }

    fun locationListSize(): Int {
        return viewModel.locationListSize()
    }

    private val fragmentsLifecycleCallback = object : FragmentManager.FragmentLifecycleCallbacks() {

        override fun onFragmentViewCreated(
            fm: FragmentManager,
            f: Fragment,
            v: View,
            savedInstanceState: Bundle?,
        ) {
            updateSystemBarStyle()
        }

        override fun onFragmentViewDestroyed(fm: FragmentManager, f: Fragment) {
            updateSystemBarStyle()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()

        val isLaunch = savedInstanceState == null

        super.onCreate(savedInstanceState)

        if (isLaunch) {
            Migrations.upgrade(applicationContext, sourceManager, locationRepository, weatherRepository)
        }

        binding = ActivityMainBinding.inflate(layoutInflater)
        supportFragmentManager.registerFragmentLifecycleCallbacks(fragmentsLifecycleCallback, false)
        setContentView(binding.root)

        initModel(savedInstanceState == null)
        initView()
        onBackPressedDispatcher.addCallback(this, layerBackCallback)
        // Refresh the hidden map's camera as soon as a different usable location becomes current.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.currentLocation.collect { updated ->
                    if (layerDestination != ForecastSwipeDestination.MAP) {
                        updated?.location?.takeIf { it.isUsable }?.let {
                            embeddedMap?.updateInitialLocation(it.latitude, it.longitude)
                        }
                    }
                }
            }
        }
        restoredMapState = savedInstanceState?.getBundle("rainshine_map_state")
        val restoredLayer = savedInstanceState?.getString("rainshine_open_layer")
            ?.let { runCatching { ForecastSwipeDestination.valueOf(it) }.getOrNull() }
        if (binding.drawerLayout == null && restoredLayer != null) {
            openForecastLayer(restoredLayer, animate = false)
        } else if (viewModel.validLocationList.value.isEmpty()) {
            setManagementFragmentVisibility(true)
        } else if (viewModel.validLocationList.value.size == 1 && isLandscape && isDrawerLayoutVisible) {
            setManagementFragmentVisibility(false)
        }

        consumeIntentAction(intent)

        EventBus.instance
            .with(Location::class.java)
            .observeForever(backgroundUpdateObserver) // Only comes from WeatherUpdateJob
        EventBus.instance.with(SettingsChangedMessage::class.java).observe(this) {
            // Force refresh but with latest location used
            viewModel.init(viewModel.currentLocation.value?.location?.formattedId)

            findHomeFragment()?.updateViews()

            viewModel.refreshBackgroundViews(viewModel.validLocationList.value)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        consumeIntentAction(getIntent())
    }

    override fun onActivityReenter(resultCode: Int, data: Intent) {
        super.onActivityReenter(resultCode, data)
        if (resultCode == SEARCH_ACTIVITY) {
            val f = findManagementFragment()
            f?.prepareReenterTransition()
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        updateSystemBarStyle()
        updateDayNightColors()
    }

    override fun onStart() {
        super.onStart()
        embeddedMap?.onStart()

        if (BreezyWeather.instance.isImpersonatingBreezyWeather) {
            viewModel.emptyLocationListFake()
            LicenseComplianceDialog.show(this)
        } else {
            viewModel.checkToUpdate()
        }

        binding.root.doOnApplyWindowInsets { view, insets ->
            if (this.getResources().configuration.orientation == 2) {
                // Apply root insets in landscape mode for a consistent look across different
                // device types and navigation modes.
                view.updatePadding(
                    left = insets.left,
                    right = insets.right
                )
            } else {
                view.updatePadding(
                    left = 0,
                    right = 0
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        embeddedMap?.onResume()
        if (binding.drawerLayout == null && embeddedMap == null) {
            // Let Home and the location list lay out first. Map style/tiles load independently.
            binding.root.postDelayed(preloadMap, 250)
        }
    }

    override fun onPause() {
        binding.root.removeCallbacks(preloadMap)
        embeddedMap?.onPause()
        super.onPause()
    }

    override fun onStop() {
        embeddedMap?.onStop()
        super.onStop()
    }

    override fun onLowMemory() {
        super.onLowMemory()
        embeddedMap?.onLowMemory()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        if (layerOpened) layerDestination?.let { outState.putString("rainshine_open_layer", it.name) }
        embeddedMap?.let { map ->
            outState.putBundle("rainshine_map_state", Bundle().also { map.saveState(it) })
        }
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        binding.root.removeCallbacks(preloadMap)
        embeddedMap?.onDestroy()
        embeddedMap = null
        super.onDestroy()
        supportFragmentManager.unregisterFragmentLifecycleCallbacks(fragmentsLifecycleCallback)
        EventBus.instance
            .with(Location::class.java)
            .removeObserver(backgroundUpdateObserver)
    }

    override val snackbarContainer: SnackbarContainer
        get() {
            if (binding.drawerLayout != null) {
                return super.snackbarContainer
            }

            val f = if (isManagementFragmentVisible) {
                findManagementFragment()
            } else {
                findHomeFragment()
            }

            return f?.snackbarContainer ?: super.snackbarContainer
        }

    // init.

    private fun initModel(newActivity: Boolean) {
        viewModel = ViewModelProvider(this)[MainActivityViewModel::class.java]
        if (!viewModel.checkIsNewInstance()) return
        if (newActivity) {
            viewModel.init(formattedId = getLocationId(intent))
        } else {
            viewModel.init()
        }
    }

    private fun getLocationId(intent: Intent?): String? {
        return intent?.getStringExtra(KEY_MAIN_ACTIVITY_LOCATION_FORMATTED_ID)
    }

    private fun initView() {
        binding.root.post {
            if (isActivityCreated) {
                updateDayNightColors()
            }
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.locationPermissionsRequest.collect {
                    if (it != null &&
                        it.permissionList.isNotEmpty() &&
                        it.consume()
                    ) {
                        // only show dialog if we need request basic location permissions.
                        var showLocationPermissionDialog = false
                        for (permission in it.permissionList) {
                            if (isLocationPermission(permission)) {
                                showLocationPermissionDialog = true
                                break
                            }
                        }

                        if (showLocationPermissionDialog &&
                            !viewModel.statementManager.isLocationPermissionDialogAlreadyShown
                        ) {
                            val dialogLocationPermissionOpenState = mutableStateOf(true)
                            binding.locationPermissionDialog.setContent {
                                BreezyWeatherTheme(
                                    !ThemeManager.isLightTheme(this@MainActivity, daylight = isDaylight)
                                ) {
                                    if (dialogLocationPermissionOpenState.value) {
                                        AlertDialogConfirmOnly(
                                            title = R.string.dialog_permissions_location_title,
                                            content = R.string.dialog_permissions_location_content,
                                            confirmButtonText = R.string.action_next,
                                            onConfirm = {
                                                // mark declared.
                                                viewModel.statementManager
                                                    .setLocationPermissionDialogAlreadyShown()

                                                val request = viewModel.locationPermissionsRequest.value
                                                if (request != null &&
                                                    request.permissionList.isNotEmpty() &&
                                                    request.target != null
                                                ) {
                                                    requestPermissions(
                                                        request.permissionList.toTypedArray(),
                                                        PERMISSION_CODE_LOCATION_ACCESS
                                                    )
                                                }

                                                dialogLocationPermissionOpenState.value = false
                                            }
                                        )
                                    }
                                }
                            }
                        } else {
                            requestPermissions(it.permissionList.toTypedArray(), PERMISSION_CODE_LOCATION_ACCESS)
                        }
                    }
                }
            }
        }
        viewModel.snackbarError.observe(this) { errors ->
            if (errors.size > 1) {
                SnackbarHelper.showSnackbar(
                    content = getString(R.string.message_multiple_refresh_errors),
                    action = getString(R.string.action_show)
                ) {
                    // Inefficient workaround to apply the correct theme while taking the location-based theme setting
                    // into account. TODO: replace with a central solution which can be used in all composables
                    _isLocationBasedLightTheme.value = if (isDrawerLayoutVisible || !isManagementFragmentVisible) {
                        viewModel.currentLocation.value?.daylight
                    } else {
                        null
                    }
                    viewModel.setRefreshErrorDetailsDialogVisible(true)
                }
            } else {
                errors.firstOrNull()?.let { error ->
                    val shortMessage = error.getMessage(this, sourceManager)
                    error.error.showDialogAction?.let { showDialogAction ->
                        SnackbarHelper.showSnackbar(
                            content = shortMessage,
                            action = getString(error.error.actionButtonMessage)
                        ) {
                            showDialogAction(this)
                        }
                    } ?: SnackbarHelper.showSnackbar(shortMessage)
                }
            }
        }

        initPerLocationSettingsView()

        binding.refreshErrorDialog.setContent {
            val isLightTheme = isLocationBasedLightTheme.collectAsState()

            BreezyWeatherTheme(
                !ThemeManager.isLightTheme(this, isLightTheme.value)
            ) {
                RefreshErrorDetails()
            }
        }
    }

    private fun initPerLocationSettingsView() {
        binding.perLocationSettings.setContent {
            val validLocation = viewModel.currentLocation.collectAsState()

            BreezyWeatherTheme(
                !ThemeManager.isLightTheme(this, validLocation.value?.daylight)
            ) {
                PerLocationSettingsDialog(location = validLocation.value?.location)
            }
        }
    }

    @Composable
    fun PerLocationSettingsDialog(
        location: Location?,
        modifier: Modifier = Modifier,
    ) {
        val dialogPerLocationSettingsOpenState = dialogPerLocationSettingsOpen.collectAsState()
        if (dialogPerLocationSettingsOpenState.value) {
            location?.let {
                val dialogDeleteLocationOpenState = remember { mutableStateOf(false) }
                AlertDialogNoPadding(
                    modifier = modifier,
                    onDismissRequest = {
                        _dialogPerLocationSettingsOpen.value = false
                    },
                    title = {
                        Text(
                            text = stringResource(R.string.action_edit_location),
                            color = MaterialTheme.colorScheme.onSurface,
                            style = MaterialTheme.typography.headlineSmall
                        )
                    },
                    text = {
                        LocationPreference(
                            activity = this,
                            location = it,
                            onClose = { newLocation: Location? ->
                                if (newLocation != null) {
                                    updateLocation(newLocation)
                                }
                                _dialogPerLocationSettingsOpen.value = false
                            },
                            locationExists = { loc: Location ->
                                viewModel.locationExists(loc)
                            }
                        )
                    },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                _dialogPerLocationSettingsOpen.value = false
                            }
                        ) {
                            Text(
                                text = stringResource(R.string.action_close),
                                color = MaterialTheme.colorScheme.primary,
                                style = MaterialTheme.typography.labelLarge
                            )
                        }
                    },
                    dismissButton = if (locationListSize() > 1) {
                        {
                            TextButton(
                                onClick = {
                                    dialogDeleteLocationOpenState.value = true
                                }
                            ) {
                                Text(
                                    text = stringResource(R.string.action_delete),
                                    color = MaterialTheme.colorScheme.error,
                                    style = MaterialTheme.typography.labelLarge
                                )
                            }
                        }
                    } else {
                        null
                    }
                )

                if (dialogDeleteLocationOpenState.value) {
                    AlertDialog(
                        onDismissRequest = {
                            dialogDeleteLocationOpenState.value = false
                        },
                        title = {
                            Text(
                                text = stringResource(R.string.location_delete_location_dialog_title),
                                color = MaterialTheme.colorScheme.onSurface,
                                style = MaterialTheme.typography.headlineSmall
                            )
                        },
                        text = {
                            Text(
                                text = if (it.city.isNotEmpty()) {
                                    stringResource(
                                        R.string.location_delete_location_dialog_message,
                                        it.city
                                    )
                                } else {
                                    stringResource(R.string.location_delete_location_dialog_message_no_name)
                                },
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodyMedium
                            )
                        },
                        confirmButton = {
                            TextButton(
                                onClick = {
                                    dialogDeleteLocationOpenState.value = false
                                    _dialogPerLocationSettingsOpen.value = false
                                    deleteLocation(it)
                                }
                            ) {
                                Text(
                                    text = stringResource(R.string.action_confirm),
                                    color = MaterialTheme.colorScheme.primary,
                                    style = MaterialTheme.typography.labelLarge
                                )
                            }
                        },
                        dismissButton = {
                            TextButton(
                                onClick = {
                                    dialogDeleteLocationOpenState.value = false
                                }
                            ) {
                                Text(
                                    text = stringResource(android.R.string.cancel),
                                    color = MaterialTheme.colorScheme.primary,
                                    style = MaterialTheme.typography.labelLarge
                                )
                            }
                        }
                    )
                }
            }
        }
    }

    @Composable
    fun RefreshErrorDetails(
        modifier: Modifier = Modifier,
    ) {
        val dialogRefreshErrorDetailsOpenState = viewModel.dialogRefreshErrorDetails.collectAsState()

        if (dialogRefreshErrorDetailsOpenState.value) {
            AlertDialogNoPadding(
                modifier = modifier,
                onDismissRequest = { /* do nothing */ },
                title = {
                    Column {
                        Text(stringResource(R.string.dialog_refresh_error_details_title))
                        Spacer(modifier = Modifier.height(dimensionResource(R.dimen.small_margin)))
                        Text(
                            text = stringResource(R.string.dialog_refresh_error_details_content),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                confirmButton = {
                    TextButton(
                        onClick = { viewModel.setRefreshErrorDetailsDialogVisible(false) },
                        content = {
                            Text(stringResource(R.string.action_close))
                        }
                    )
                },
                text = {
                    LazyColumn {
                        items(viewModel.snackbarError.value!!) {
                            val source = it.getSourceWithOptionalFeature(this@MainActivity, sourceManager)
                            val message = this@MainActivity.getString(it.error.shortMessage)

                            ListItem(
                                colors = ListItemDefaults.colors(
                                    containerColor = androidx.compose.ui.graphics.Color.Transparent
                                ),
                                modifier = Modifier
                                    .conditional(it.error.showDialogAction != null, {
                                        clickable { it.error.showDialogAction!!(this@MainActivity) }
                                    })
                                    .padding(vertical = dimensionResource(R.dimen.small_margin)),
                                headlineContent = {
                                    Text(
                                        text = source ?: message,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        style = MaterialTheme.typography.titleMedium
                                    )
                                },
                                supportingContent = {
                                    source?.let {
                                        Column {
                                            Spacer(modifier = Modifier.height(dimensionResource(R.dimen.small_margin)))
                                            Text(
                                                text = message,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                style = MaterialTheme.typography.bodyMedium
                                            )
                                        }
                                    }
                                },
                                trailingContent = {
                                    it.error.showDialogAction?.let {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Outlined.HelpOutline,
                                            contentDescription = stringResource(R.string.action_help)
                                        )
                                    }
                                }
                            )
                        }
                    }
                }
            )
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)

        if (requestCode == ForecastMapPanel.LOCATION_PERMISSION) {
            if (layerDestination == ForecastSwipeDestination.MAP) embeddedMap?.onRequestPermissionsResult(requestCode, grantResults)
            return
        }
        if (requestCode == PERMISSION_CODE_LOCATION_ACCESS) {
            viewModel.updateWithUpdatingChecking(
                triggeredByUser = false,
                checkPermissions = false
            )
        }
    }

    private fun isLocationPermission(permission: String): Boolean {
        return permission == Manifest.permission.ACCESS_COARSE_LOCATION ||
            permission == Manifest.permission.ACCESS_FINE_LOCATION
    }

    val isDaylight: Boolean
        get() = viewModel.currentLocation.value?.daylight ?: true

    private fun consumeIntentAction(intent: Intent) {
        val action = intent.action
        if (action.isNullOrEmpty()) return
        val formattedId = intent.getStringExtra(KEY_MAIN_ACTIVITY_LOCATION_FORMATTED_ID)
        when (action) {
            ACTION_SHOW_ALERTS -> {
                val alertId = intent.getStringExtra(KEY_MAIN_ACTIVITY_ALERT_ID)
                if (!alertId.isNullOrEmpty()) {
                    IntentHelper.startAlertActivity(this, formattedId, alertId)
                } else {
                    IntentHelper.startAlertActivity(this, formattedId)
                }
            }
            ACTION_SHOW_DAILY_FORECAST -> {
                val index = intent.getIntExtra(KEY_DAILY_INDEX, 0)
                IntentHelper.startDailyWeatherActivity(this, formattedId, index)
            }
            ACTION_MANAGEMENT -> {
                setManagementFragmentVisibility(true)
            }
            ACTION_VIEW -> {
                val uri = intent.data
                if (uri?.scheme.equals("geo", ignoreCase = true) && !uri?.schemeSpecificPart.isNullOrEmpty()) {
                    if (BreezyWeather.instance.debugMode) {
                        LogHelper.log(msg = "Geo URI found")
                    }
                    val regex = Regex(
                        "^(?<lat>^[-+]?(?:[1-8]?\\d(?:\\.\\d+)?|90(?:\\.0+)?))\\s*,\\s*" +
                            "(?<lng>[-+]?(?:180(?:\\.0+)?|(?:1[0-7]\\d|[1-9]?\\d)(?:\\.\\d+)?))(.*)$"
                    )
                    val matching = regex.find(uri.schemeSpecificPart!!)
                    if (matching != null) {
                        setManagementFragmentVisibility(true)
                        viewModel.askToAddLocation(
                            context = this,
                            latitude = matching.groups[1]!!.value.toDouble(),
                            longitude = matching.groups[2]!!.value.toDouble()
                        )
                    } else {
                        if (BreezyWeather.instance.debugMode) {
                            LogHelper.log(msg = "Geo URI malformed: ${uri.schemeSpecificPart}")
                        }
                    }
                }
            }
        }
    }

    private fun updateSystemBarStyle() {
        if (binding.drawerLayout != null) {
            findHomeFragment()?.setSystemBarStyle()
            return
        }

        if (layerOpened && layerDestination == ForecastSwipeDestination.MAP) {
            embeddedMap?.applyWindowStyle()
        } else {
            embeddedMap?.releaseWindowStyle()
            if (isOrWillManagementFragmentVisible) {
                findManagementFragment()?.setSystemBarStyle()
            } else {
                findHomeFragment()?.setSystemBarStyle()
            }
        }
    }

    private fun updateDayNightColors() {
        if (this.getResources().configuration.orientation == 2) {
            // Set a black background to keep the background of the system bars black when root
            // insets are applied in landscape mode.
            binding.root.setBackgroundColor(Color.BLACK)
        } else {
            binding.root.setBackgroundColor(getThemeColor(android.R.attr.colorBackground))
        }
    }

    private val isOrWillManagementFragmentVisible: Boolean
        get() = binding.drawerLayout?.isUnfold
            ?: (layerOpened && layerDestination == ForecastSwipeDestination.LOCATIONS)

    val isManagementFragmentVisible: Boolean
        get() = isOrWillManagementFragmentVisible

    val isDrawerLayoutVisible: Boolean
        get() = binding.drawerLayout?.isVisible ?: false

    fun setManagementFragmentVisibility(visible: Boolean) {
        val drawerLayout = binding.drawerLayout
        if (drawerLayout != null) {
            drawerLayout.isUnfold = visible
            return
        }
        if (visible) openForecastLayer(ForecastSwipeDestination.LOCATIONS)
        else if (layerDestination == ForecastSwipeDestination.LOCATIONS) dismissForecastLayer()
    }

    private fun layerContainer(destination: ForecastSwipeDestination): ViewGroup =
        findViewById(if (destination == ForecastSwipeDestination.LOCATIONS) {
            R.id.rainshine_locations_layer
        } else {
            R.id.rainshine_map_layer
        })

    private fun layerWidth(view: View): Float =
        (view.width.takeIf { it > 0 } ?: binding.root.width.takeIf { it > 0 }
            ?: resources.displayMetrics.widthPixels).toFloat().coerceAtLeast(1f)

    private fun layerOffset(destination: ForecastSwipeDestination, view: View, progress: Float): Float =
        forecastLayerOffset(destination, layerWidth(view), progress)

    private fun applyLayerProgress(destination: ForecastSwipeDestination, progress: Float) {
        val view = layerContainer(destination)
        layerProgress = progress.coerceIn(0f, 1f)
        view.translationX = layerOffset(destination, view, layerProgress)
    }

    private fun ensureEmbeddedMap(): ForecastMapPanel {
        val location = viewModel.currentLocation.value?.location?.takeIf { it.isUsable }
        val lat = location?.latitude ?: Double.NaN
        val lon = location?.longitude ?: Double.NaN
        val map = embeddedMap ?: ForecastMapPanel(
            this, lat, lon, restoredMapState, embedded = true,
            onClose = { dismissForecastLayer() },
            onSelect = { latitude, longitude ->
                dismissForecastLayer()
                viewModel.askToAddLocation(this, latitude, longitude, exactPoint = true)
            },
            onFallback = { latitude, longitude ->
                dismissForecastLayer(animate = false)
                openForecastMapActivity.launch(Intent(this, RasterForecastMapActivity::class.java)
                    .putExtra("latitude", latitude).putExtra("longitude", longitude))
            }
        ).also {
            embeddedMap = it
            restoredMapState = null
            layerContainer(ForecastSwipeDestination.MAP).addView(it.root, ViewGroup.LayoutParams(-1, -1))
        }
        map.updateInitialLocation(lat, lon)
        ViewCompat.requestApplyInsets(map.root)
        if (isActivityStarted) map.onStart()
        if (isActivityResumed) map.onResume()
        return map
    }

    private fun parkEmbeddedMap() {
        // Keep the TextureView attached, measured and VISIBLE so MapLibre can load tiles
        // behind an opaque Home rather than waiting for its first swipe. A negative Z puts
        // this layer below Home and the location list without detaching/recreating it.
        val home = findViewById<View>(R.id.fragment)
        home.setBackgroundColor(getThemeColor(android.R.attr.colorBackground) or Color.BLACK)
        home.isClickable = true
        embeddedMap?.setWeatherLayerShown(false)
        val view = layerContainer(ForecastSwipeDestination.MAP)
        view.translationZ = -1f
        view.translationX = 0f
        view.visibility = View.VISIBLE
        view.isClickable = false
        view.clearFocus()
        view.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        view.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    }

    private fun prepareForecastLayer(destination: ForecastSwipeDestination): ViewGroup? {
        if (binding.drawerLayout != null || supportFragmentManager.isStateSaved) return null
        val view = layerContainer(destination)
        if (layerDestination == destination) return view
        if (layerDestination != null) hideLayerImmediately()
        layerDestination = destination
        layerOpened = false
        layerProgress = 0f
        view.visibility = View.VISIBLE
        view.isClickable = true
        view.translationX = layerOffset(destination, view, 0f)
        layerBackCallback.isEnabled = true
        if (destination == ForecastSwipeDestination.LOCATIONS) {
            if (findManagementFragment() == null) {
                supportFragmentManager.beginTransaction()
                    .add(R.id.rainshine_locations_layer, PushedManagementFragment.getInstance(), TAG_FRAGMENT_MANAGEMENT)
                    .commitNow()
            }
        } else {
            // Bring the already attached/renderable map above Home without recreating its surface.
            view.translationZ = 0f
            view.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
            view.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
            ensureEmbeddedMap().setWeatherLayerShown(true)
        }
        return view
    }

    fun previewForecastLayer(direction: Int, progress: Float) {
        val destination = forecastSwipeDestination(direction) ?: return
        if (layerOpened) return
        val view = prepareForecastLayer(destination) ?: return
        ++layerAnimationGeneration
        view.animate().cancel()
        applyLayerProgress(destination, progress)
    }

    fun cancelForecastLayerPreview() {
        if (!layerOpened && layerDestination != null) dismissForecastLayer()
    }

    private fun openForecastLayer(destination: ForecastSwipeDestination, animate: Boolean = true) {
        val view = prepareForecastLayer(destination) ?: return
        if (layerOpened && layerProgress == 1f) return
        layerOpened = true
        layerBackCallback.isEnabled = true
        val generation = ++layerAnimationGeneration
        view.animate().cancel()
        // Keep the Home animation visible until the actual layer covers it.
        setHomeAccessible(false)
        updateSystemBarStyle()
        if (!animate) {
            applyLayerProgress(destination, 1f)
            findHomeFragment()?.setLayerCovered(true)
        } else {
            layerProgress = 1f
            view.animate().translationX(0f).setDuration(220)
                .withEndAction {
                    if (generation == layerAnimationGeneration && layerOpened) {
                        findHomeFragment()?.setLayerCovered(true)
                    }
                }.start()
        }
    }

    // Inverse swipe while in an open layer: uncover the still-live Home underneath.
    fun previewLayerDismiss(progress: Float) {
        val destination = layerDestination ?: return
        if (!layerOpened) return
        ++layerAnimationGeneration
        layerContainer(destination).animate().cancel()
        findHomeFragment()?.setLayerCovered(false)
        applyLayerProgress(destination, 1f - progress.coerceIn(0f, 1f))
    }

    fun cancelLayerDismissPreview() {
        val destination = layerDestination ?: return
        if (!layerOpened) return
        val generation = ++layerAnimationGeneration
        val view = layerContainer(destination)
        layerProgress = 1f
        view.animate().translationX(0f).setDuration(180).withEndAction {
            if (generation == layerAnimationGeneration && layerOpened) {
                findHomeFragment()?.setLayerCovered(true)
            }
        }.start()
    }

    private fun dismissForecastLayer(animate: Boolean = true) {
        val destination = layerDestination ?: return
        layerOpened = false
        val generation = ++layerAnimationGeneration
        val view = layerContainer(destination)
        view.animate().cancel()
        findHomeFragment()?.setLayerCovered(false)
        if (destination == ForecastSwipeDestination.LOCATIONS) {
            WindowCompat.getInsetsController(window, window.decorView).hide(WindowInsetsCompat.Type.ime())
            view.clearFocus()
        }
        updateSystemBarStyle()
        if (!animate) {
            hideLayerImmediately()
        } else {
            view.animate().translationX(layerOffset(destination, view, 0f)).setDuration(220)
                .withEndAction {
                    if (generation == layerAnimationGeneration && !layerOpened) hideLayerImmediately()
                }.start()
        }
    }

    private fun hideLayerImmediately() {
        val destination = layerDestination ?: return
        ++layerAnimationGeneration
        val view = layerContainer(destination)
        view.animate().cancel()
        if (destination == ForecastSwipeDestination.MAP) {
            // Keep the visible-but-covered map warm throughout this foreground session.
            parkEmbeddedMap()
        } else {
            view.visibility = View.GONE
            view.translationX = 0f
        }
        layerDestination = null
        layerOpened = false
        layerProgress = 0f
        layerBackCallback.isEnabled = false
        setHomeAccessible(true)
        findHomeFragment()?.setLayerCovered(false)
        updateSystemBarStyle()
    }

    private fun setHomeAccessible(accessible: Boolean) {
        if (binding.drawerLayout != null) return
        findViewById<View>(R.id.fragment).importantForAccessibility =
            if (accessible) View.IMPORTANT_FOR_ACCESSIBILITY_AUTO else View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    }

    private fun dispatchToMain(event: MotionEvent): Boolean = super.dispatchTouchEvent(event)

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        val map = embeddedMap
        return if (layerOpened && layerDestination == ForecastSwipeDestination.MAP && map != null) {
            mapEdgeBack.dispatch(event, window.decorView.width, window.decorView.height,
                map.safeTopInset, map.safeBottomInset, ::dispatchToMain,
                allowStart = !map.isWeatherControlAt(event.rawX, event.rawY),
                onProgress = ::previewLayerDismiss, onCancelled = ::cancelLayerDismissPreview
            ) { dismissForecastLayer() }
        } else {
            super.dispatchTouchEvent(event)
        }
    }

    private fun findHomeFragment(): HomeFragment? {
        return if (binding.drawerLayout == null) {
            supportFragmentManager.findFragmentByTag(TAG_FRAGMENT_HOME) as HomeFragment?
        } else {
            supportFragmentManager.findFragmentById(R.id.fragment_home) as HomeFragment?
        }
    }

    private fun findManagementFragment(): ManagementFragment? {
        return if (binding.drawerLayout == null) {
            supportFragmentManager.findFragmentByTag(TAG_FRAGMENT_MANAGEMENT) as ManagementFragment?
        } else {
            supportFragmentManager.findFragmentById(R.id.fragment_drawer) as ManagementFragment?
        }
    }

    // interface.

    // main fragment callback.
    override fun onForecastMapClicked() {
        if (binding.drawerLayout == null) {
            openForecastLayer(ForecastSwipeDestination.MAP)
            return
        }
        val location = viewModel.currentLocation.value?.location
        val intent = Intent(this, org.breezyweather.ui.map.ForecastMapActivity::class.java)
        location?.let {
            if (it.isUsable) {
                intent.putExtra("latitude", it.latitude)
                intent.putExtra("longitude", it.longitude)
            }
        }
        openForecastMapActivity.launch(intent)
        if (Build.VERSION.SDK_INT < 34) {
            @Suppress("DEPRECATION")
            overridePendingTransition(R.anim.slide_in_right, R.anim.slide_out_left)
        }
    }

    override fun onEditIconClicked() {
        if (viewModel.loading.value) {
            SnackbarHelper.showSnackbar(getString(R.string.message_please_wait_refresh))
        } else {
            _dialogPerLocationSettingsOpen.value = true
            initPerLocationSettingsView()
        }
    }

    override fun onOpenInOtherAppIconClicked() {
        viewModel.currentLocation.value?.location?.let {
            try {
                IntentHelper.startBreezyActivity(this@MainActivity, it)
            } catch (ignored: Exception) {
                SnackbarHelper.showSnackbar(getString(R.string.action_open_in_other_app_no_app))
            }
        }
    }

    override fun onManageIconClicked() {
        setManagementFragmentVisibility(!isOrWillManagementFragmentVisible)
    }

    // management fragment callback.

    override fun onSearchBarClicked() {
        openSearchActivity.launch(
            IntentHelper.buildSearchActivityIntent(this)
        )
    }
}
