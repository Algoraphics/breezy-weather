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

package org.breezyweather.ui.main.fragments

import android.Manifest
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.MyLocation
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ConcatAdapter
import androidx.recyclerview.widget.RecyclerView
import breezyweather.domain.location.model.Location
import com.google.accompanist.permissions.PermissionStatus
import com.google.accompanist.permissions.rememberMultiplePermissionsState
import kotlinx.coroutines.launch
import org.breezyweather.BreezyWeather
import org.breezyweather.R
import org.breezyweather.common.activities.BreezyActivity
import org.breezyweather.common.extensions.isDarkMode
import org.breezyweather.common.extensions.setSystemBarStyle
import org.breezyweather.common.source.getName
import org.breezyweather.common.utils.helpers.IntentHelper
import org.breezyweather.common.utils.helpers.SnackbarHelper
import org.breezyweather.domain.location.model.getPlace
import org.breezyweather.domain.settings.SettingsManager
import org.breezyweather.sources.SourceManager
import org.breezyweather.ui.common.composables.AlertDialogNoPadding
import org.breezyweather.ui.common.composables.AnimatedVisibilitySlideVertically
import org.breezyweather.ui.common.composables.NotificationCard
import org.breezyweather.ui.common.decorations.Material3ListItemDecoration
import org.breezyweather.ui.common.widgets.Material3ExpressiveCardListItem
import org.breezyweather.ui.common.widgets.Material3Scaffold
import org.breezyweather.ui.common.widgets.SwipeSwitchLayout
import org.breezyweather.ui.common.widgets.defaultCardListItemElevation
import org.breezyweather.ui.common.widgets.insets.BWCenterAlignedTopAppBar
import org.breezyweather.ui.main.MainActivity
import org.breezyweather.ui.main.MainActivityViewModel
import org.breezyweather.ui.main.adapters.location.LocationAdapter
import org.breezyweather.ui.main.widgets.LocationItemTouchCallback
import org.breezyweather.ui.main.widgets.LocationItemTouchCallback.TouchReactor
import org.breezyweather.ui.search.SearchViewModel
import org.breezyweather.ui.search.LoadableLocationStatus
import org.breezyweather.ui.theme.compose.BreezyWeatherTheme
import org.breezyweather.ui.theme.compose.themeRipple
import org.breezyweather.ui.theme.resource.ResourcesProviderFactory
import org.breezyweather.ui.theme.resource.providers.ResourceProvider

class PushedManagementFragment : ManagementFragment() {

    companion object {
        fun getInstance() = PushedManagementFragment()
    }

    override fun setSystemBarStyle() {
        requireActivity().window.setSystemBarStyle(!requireActivity().isDarkMode)
    }
}

open class ManagementFragment : MainModuleFragment(), TouchReactor {

    protected lateinit var viewModel: MainActivityViewModel
    private lateinit var inlineSearch: SearchViewModel
    private var renameTarget by mutableStateOf<Location?>(null)

    private lateinit var layout: LinearLayoutManager
    private lateinit var adapter: LocationAdapter
    private lateinit var recyclerView: RecyclerView
    private lateinit var itemTouchHelper: ItemTouchHelper
    private var resourceProvider: ResourceProvider? = null

    private var callback: Callback? = null

    interface Callback {
        fun onSearchBarClicked()
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        initModel()
        initView()
        setCallback(requireActivity() as Callback)

        val content = ComposeView(requireContext()).apply {
            setContent {
                BreezyWeatherTheme {
                    ContentView()
                }
            }
        }
        if (this !is PushedManagementFragment) return content
        // Locations lives on the left of the forecast; swipe left to return.
        // The opposite direction remains available for saved-location row gestures.
        return SwipeSwitchLayout(requireContext()).apply {
            allowedDirection = SwipeSwitchLayout.SWIPE_DIRECTION_LEFT
            interactiveLayer = true
            addView(content, android.widget.FrameLayout.LayoutParams(-1, -1))
            setOnSwitchListener(object : SwipeSwitchLayout.OnSwitchListener {
                override fun onSwiped(swipeDirection: Int, progress: Float) {
                    (activity as? MainActivity)?.previewLayerDismiss(progress)
                }
                override fun onCancelled() {
                    (activity as? MainActivity)?.cancelLayerDismissPreview()
                }
                override fun onSwitched(swipeDirection: Int) {
                    if (isAdded && isResumed) {
                        (activity as? MainActivity)?.setManagementFragmentVisibility(false)
                    }
                }
            })
            ViewCompat.setOnApplyWindowInsetsListener(this) { view, insets ->
                // Protect keyboard editing gestures.
                view.isEnabled = !insets.isVisible(WindowInsetsCompat.Type.ime())
                insets
            }
        }
    }

    @Composable
    private fun ContentView() {
        ensureResourceProvider()

        val validLocationListState = viewModel.validLocationList.collectAsState()
        val recentLocations by viewModel.recentLocations.collectAsState()
        var query by remember { mutableStateOf("") }
        var searchFocused by remember { mutableStateOf(false) }
        val showRecentlyViewed = searchFocused && query.isBlank() && recentLocations.isNotEmpty()
        val remoteResults by inlineSearch.listResource.collectAsState()
        val resolving by inlineSearch.isLoading.collectAsState()
        val chosenResult by inlineSearch.selectedLocation.collectAsState()
        val keyboard = LocalSoftwareKeyboardController.current
        val focusManager = LocalFocusManager.current
        val searchSource = (requireActivity() as MainActivity).sourceManager.getLocationSearchSourceOrDefault("openmeteo")

        BackHandler(enabled = showRecentlyViewed) {
            focusManager.clearFocus()
            keyboard?.hide()
        }
        DisposableEffect(Unit) {
            onDispose { inlineSearch.clearSearch() }
        }
        LaunchedEffect(chosenResult) {
            chosenResult?.let { location ->
                viewModel.previewSearchLocation(location)
                query = ""
                inlineSearch.clearSearch()
                keyboard?.hide()
                focusManager.clearFocus()
                val activity = requireActivity() as MainActivity
                if (!activity.isDrawerLayoutVisible) activity.setManagementFragmentVisibility(false)
            }
        }

        var notificationAppUpdateCheckDismissed by remember {
            mutableStateOf(viewModel.statementManager.isAppUpdateCheckDialogAlreadyShown)
        }

        val dialogChooseDebugLocationOpenState = viewModel.dialogChooseDebugLocationOpen.collectAsState()

        val locationLoadingState = viewModel.locationListLoading.collectAsState()

        /*
         * We should add a scroll behavior to make the top bar change color when scrolling, but
         * as we mix ComposeView and XML views, this leads to stuttering in scrolling.
         * Implement it later once we replace the RecyclerView as a LazyList. It’s not an easy
         * task as we need to implement drag & drop and swipe left/right
         */
        Material3Scaffold(
            topBar = {
                BWCenterAlignedTopAppBar(
                    title = stringResource(R.string.locations),
                    onBackPressed = if (!((requireActivity() as MainActivity).isDrawerLayoutVisible)) {
                        { (requireActivity() as MainActivity).setManagementFragmentVisibility(false) }
                    } else {
                        null
                    },
                    actions = {
                        IconButton(
                            onClick = {
                                activity?.let { IntentHelper.startSettingsActivity(it) }
                            }
                        ) {
                            Icon(
                                painterResource(R.drawable.ic_settings),
                                contentDescription = stringResource(R.string.action_settings),
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    },
                    windowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top)
                )
            },
            floatingActionButton = {
                if (validLocationListState.value.isNotEmpty() && query.isBlank()) {
                    Column {
                        if (BreezyWeather.instance.debugMode) {
                            FloatingActionButton(
                                containerColor = MaterialTheme.colorScheme.tertiary,
                                onClick = {
                                    viewModel.openChooseDebugLocationDialog()
                                }
                            ) {
                                Icon(
                                    Icons.Outlined.BugReport,
                                    stringResource(R.string.action_add_debug_location)
                                )
                            }
                            Spacer(modifier = Modifier.height(dimensionResource(R.dimen.normal_margin)))
                        }
                        if (validLocationListState.value.firstOrNull { it.isCurrentPosition } == null) {
                            FloatingActionButton(
                                containerColor = MaterialTheme.colorScheme.tertiary,
                                onClick = {
                                    addCurrentLocation()
                                }
                            ) {
                                Icon(
                                    Icons.Outlined.MyLocation,
                                    stringResource(R.string.action_add_current_location)
                                )
                            }
                            Spacer(modifier = Modifier.height(dimensionResource(R.dimen.normal_margin)))
                        }
                    }
                }
            }
        ) { paddings ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    // Scaffold safeDrawing already includes the IME. Consume its padding once.
                    .padding(paddings)
                    .consumeWindowInsets(paddings)
                    .padding(horizontal = dimensionResource(R.dimen.normal_margin))
            ) {
                OutlinedTextField(
                    value = query,
                    enabled = !resolving,
                    onValueChange = {
                        query = it
                        inlineSearch.updateQuery(it)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp)
                        .onFocusChanged { searchFocused = it.isFocused },
                    singleLine = true,
                    placeholder = { Text(stringResource(R.string.location_search_placeholder)) },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    trailingIcon = if (query.isNotEmpty()) {
                        {
                            IconButton(onClick = {
                                query = ""
                                inlineSearch.clearSearch()
                                keyboard?.hide()
                                focusManager.clearFocus()
                            }) {
                                Icon(Icons.Default.Close, contentDescription = stringResource(R.string.rainshine_clear_search))
                            }
                        }
                    } else null,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = {
                        if (query.trim().length >= 3 && !resolving) {
                            inlineSearch.updateQuery(query, immediate = true)
                        }
                        keyboard?.hide()
                    })
                )
                Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
                    Column(modifier = Modifier.fillMaxSize()) {
                        if (query.isNotBlank()) {
                            when {
                                query.trim().length < 3 -> Text(
                                    stringResource(R.string.rainshine_search_minimum),
                                    modifier = Modifier.padding(12.dp),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                remoteResults.second == LoadableLocationStatus.LOADING || resolving -> LinearProgressIndicator(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)
                                )
                                remoteResults.second == LoadableLocationStatus.ERROR -> Text(
                                    stringResource(R.string.rainshine_search_failed),
                                    modifier = Modifier.padding(12.dp),
                                    color = MaterialTheme.colorScheme.error
                                )
                                remoteResults.first.isEmpty() -> Text(
                                    stringResource(R.string.rainshine_search_empty),
                                    modifier = Modifier.padding(12.dp),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                else -> LazyColumn(
                                    modifier = Modifier.fillMaxWidth().weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    items(remoteResults.first) { result ->
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable(enabled = !resolving) {
                                                    keyboard?.hide()
                                                    inlineSearch.setSelectedLocation(result, searchSource)
                                                }
                                                .padding(horizontal = 12.dp, vertical = 7.dp)
                                        ) {
                                            Text(result.getPlace(requireContext()),
                                                style = MaterialTheme.typography.bodyLarge,
                                                fontSize = 18.sp,
                                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text(result.administrationLevels(),
                                                style = MaterialTheme.typography.bodySmall,
                                                fontSize = 14.sp,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                    // Required credits are part of the scrolling results, not a persistent bar.
                                    item {
                                        Text(
                                            buildAnnotatedString {
                                                val underlined = TextLinkStyles(style = SpanStyle(textDecoration = TextDecoration.Underline))
                                                withLink(LinkAnnotation.Url("https://open-meteo.com/en/docs/geocoding-api", underlined)) {
                                                    append("Open-Meteo")
                                                }
                                                append(" · ")
                                                withLink(LinkAnnotation.Url("https://www.geonames.org/", underlined)) {
                                                    append("GeoNames")
                                                }
                                                append(" · ")
                                                withLink(LinkAnnotation.Url("https://creativecommons.org/licenses/by/4.0/", underlined)) {
                                                    append("CC BY 4.0")
                                                }
                                            },
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            style = MaterialTheme.typography.bodySmall,
                                            modifier = Modifier.padding(8.dp)
                                        )
                                    }
                                }
                            }
                        } else if (validLocationListState.value.isNotEmpty() || recentLocations.isNotEmpty()) {
                        Column(modifier = Modifier.fillMaxWidth().weight(1f)) {
                            if (locationLoadingState.value) {
                                LinearProgressIndicator(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(bottom = dimensionResource(R.dimen.small_margin))
                                )
                            } else {
                                Spacer(
                                    modifier = Modifier.height(4.dp + dimensionResource(R.dimen.small_margin))
                                )
                            }
                            var hasNotificationPermission: Boolean? = null
                            if (BreezyWeather.instance.isGitHubUpdateCheckerEnabled && !notificationAppUpdateCheckDismissed) {
                                val notificationPermissionState = rememberMultiplePermissionsState(
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                        listOf(Manifest.permission.POST_NOTIFICATIONS)
                                    } else {
                                        // permission not needed
                                        emptyList()
                                    }
                                )
                                hasNotificationPermission = notificationPermissionState.permissions.isEmpty() ||
                                    notificationPermissionState.permissions[0].status == PermissionStatus.Granted
                            }
                            if (BreezyWeather.instance.isGitHubUpdateCheckerEnabled) {
                                AnimatedVisibilitySlideVertically(
                                    hasNotificationPermission == true && !notificationAppUpdateCheckDismissed
                                ) {
                                    Column {
                                        NotificationCard(
                                            title = stringResource(R.string.dialog_app_update_check_title),
                                            summary = stringResource(R.string.dialog_app_update_check_content),
                                            onClick = {
                                                viewModel.statementManager.setAppUpdateCheckDialogAlreadyShown()
                                                notificationAppUpdateCheckDismissed = true
                                                SettingsManager.getInstance(requireContext()).isAppUpdateCheckEnabled = true
                                            },
                                            onClose = {
                                                viewModel.statementManager.setAppUpdateCheckDialogAlreadyShown()
                                                notificationAppUpdateCheckDismissed = true
                                            }
                                        )
                                        Spacer(modifier = Modifier.height(dimensionResource(R.dimen.small_margin)))
                                    }
                                }
                            }
                            AndroidView(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clipToBounds(),
                                factory = {
                                    recyclerView
                                }
                            )
                        }
                        } else {
                        Row(
                            modifier = Modifier.fillMaxWidth().weight(1f),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth(),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(dimensionResource(R.dimen.large_margin))
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        addCurrentLocation()
                                    }
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.MyLocation,
                                        contentDescription = stringResource(R.string.location_current),
                                        modifier = Modifier.size(ButtonDefaults.IconSize)
                                    )
                                    Spacer(modifier = Modifier.size(ButtonDefaults.IconSpacing))
                                    Text(
                                        text = stringResource(R.string.action_add_current_location),
                                        color = MaterialTheme.colorScheme.primary,
                                        style = MaterialTheme.typography.bodyLarge,
                                        textAlign = TextAlign.Center
                                    )
                                }
                                if (BreezyWeather.instance.debugMode) {
                                    OutlinedButton(
                                        onClick = {
                                            viewModel.openChooseDebugLocationDialog()
                                        }
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.BugReport,
                                            contentDescription = stringResource(R.string.settings_debug),
                                            modifier = Modifier.size(ButtonDefaults.IconSize)
                                        )
                                        Spacer(modifier = Modifier.size(ButtonDefaults.IconSpacing))
                                        Text(
                                            text = stringResource(R.string.action_add_debug_location),
                                            color = MaterialTheme.colorScheme.primary,
                                            style = MaterialTheme.typography.bodyLarge,
                                            textAlign = TextAlign.Center
                                        )
                                    }
                                }
                            }
                        }
                        }
                    }
                    if (showRecentlyViewed) {
                        Box(
                            modifier = Modifier.matchParentSize().clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClickLabel = stringResource(R.string.action_close)
                            ) {
                                focusManager.clearFocus()
                                keyboard?.hide()
                            }
                        )
                        RecentlyViewedDropdown(
                            locations = recentLocations,
                            onLocation = { location ->
                                focusManager.clearFocus()
                                keyboard?.hide()
                                openRecentlyViewed(location)
                            }
                        )
                    }
                }
            }
        }

        renameTarget?.let { favorite -> RenameFavoriteDialog(favorite) }

        if (BreezyWeather.instance.debugMode && dialogChooseDebugLocationOpenState.value) {
            DebugLocationScreen(
                sourceManager = (requireActivity() as MainActivity).sourceManager,
                onClose = { addedLocation: Location? ->
                    viewModel.closeChooseDebugLocationDialog()

                    if (addedLocation != null) {
                        if (viewModel.locationExists(addedLocation)) {
                            SnackbarHelper.showSnackbar(getString(R.string.location_message_already_exists))
                        } else {
                            viewModel.addLocation(addedLocation, null, requireContext())
                            SnackbarHelper.showSnackbar(getString(R.string.location_message_added))
                        }
                    }
                }
            )
        }
    }

    override fun setSystemBarStyle() {
        // do nothing.
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val firstHolderPosition = layout.findFirstVisibleItemPosition()
        adapter.notifyItemRangeChanged(
            firstHolderPosition,
            layout.findLastVisibleItemPosition() - firstHolderPosition + 1
        )
    }

    private fun addCurrentLocation() {
        if (viewModel.addCurrentLocation(requireContext())) {
            val activity = requireActivity() as MainActivity
            if (!activity.isDrawerLayoutVisible) activity.setManagementFragmentVisibility(false)
        }
    }

    @Composable
    private fun RenameFavoriteDialog(location: Location) {
        var name by remember(location.formattedId) { mutableStateOf(location.customName.orEmpty()) }
        val focus = remember { FocusRequester() }
        val context = LocalContext.current
        val save = {
            viewModel.renameFavorite(location.formattedId, name)
            renameTarget = null
        }
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text(stringResource(R.string.rainshine_rename_favorite)) },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                    label = { Text(stringResource(R.string.location_custom_name)) },
                    placeholder = { Text(location.copy(customName = null).getPlace(context)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { save() })
                )
                LaunchedEffect(Unit) { focus.requestFocus() }
            },
            confirmButton = {
                TextButton(onClick = save) { Text(stringResource(R.string.action_save)) }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) { Text(stringResource(android.R.string.cancel)) }
            }
        )
    }

    private fun initModel() {
        viewModel = ViewModelProvider(requireActivity())[MainActivityViewModel::class.java]
        inlineSearch = ViewModelProvider(requireActivity())[SearchViewModel::class.java]
    }

    private fun initView() {
        adapter =
            LocationAdapter(
                requireActivity(),
                ArrayList(),
                null,
                (requireActivity() as MainActivity).sourceManager,
                mClickListener = { formattedId ->
                    viewModel.setLocation(formattedId)
                    // Phone Locations is now a live overlay, not a back-stack entry.
                    if (this is PushedManagementFragment) {
                        (requireActivity() as MainActivity).setManagementFragmentVisibility(false)
                    }
                },
                mRenameListener = { location -> renameTarget = location }
            ) { holder ->
                itemTouchHelper.startDrag(holder)
            }
        recyclerView = RecyclerView(requireContext())
        recyclerView.adapter = ConcatAdapter(adapter, RecentlyViewedAdapter())
        recyclerView.layoutManager = LinearLayoutManager(
            requireActivity(),
            RecyclerView.VERTICAL,
            false
        ).also { layout = it }
        while (recyclerView.itemDecorationCount > 0) {
            recyclerView.removeItemDecorationAt(0)
        }
        recyclerView.addItemDecoration(
            Material3ListItemDecoration(
                requireContext()
            )
        )

        itemTouchHelper = ItemTouchHelper(
            LocationItemTouchCallback(
                requireActivity() as BreezyActivity,
                viewModel,
                this
            )
        )
        itemTouchHelper.attachToRecyclerView(recyclerView)

        // Start a coroutine in the lifecycle scope
        // FIXME: Race condition
        lifecycleScope.launch {
            // repeatOnLifecycle launches the block in a new coroutine every time the
            // lifecycle is in the STARTED state (or above) and cancels it when it's STOPPED.
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                // Trigger the flow and start listening for values.
                // Note that this happens when lifecycle is STARTED and stops
                // collecting when the lifecycle is STOPPED
                viewModel.validLocationList.collect {
                    // New value received
                    adapter.update(it, viewModel.currentLocation.value?.location?.formattedId)
                }
            }
        }
        lifecycleScope.launch {
            // repeatOnLifecycle launches the block in a new coroutine every time the
            // lifecycle is in the STARTED state (or above) and cancels it when it's STOPPED.
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                // Trigger the flow and start listening for values.
                // Note that this happens when lifecycle is STARTED and stops
                // collecting when the lifecycle is STOPPED
                viewModel.currentLocation.collect {
                    // New value received
                    adapter.update(viewModel.validLocationList.value, it?.location?.formattedId)
                }
            }
        }
    }

    private inner class RecentlyViewedAdapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        override fun getItemCount(): Int = 1

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            val view = ComposeView(parent.context).apply {
                layoutParams = RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                )
                setContent {
                    BreezyWeatherTheme { RecentlyViewedSection() }
                }
            }
            return object : RecyclerView.ViewHolder(view) {}
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) = Unit
    }

    @Composable
    private fun RecentlyViewedSection() {
        val locations by viewModel.recentLocations.collectAsState()
        if (locations.isEmpty()) return
        Column(modifier = Modifier.fillMaxWidth()) {
            HistoryHeading(stringResource(R.string.rainshine_recently_viewed))
            locations.forEach { location -> RecentLocationRow(location) { openRecentlyViewed(location) } }
        }
    }

    @Composable
    private fun RecentlyViewedDropdown(
        locations: List<Location>,
        onLocation: (Location) -> Unit,
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.medium,
            tonalElevation = 3.dp,
            shadowElevation = 4.dp
        ) {
            LazyColumn(modifier = Modifier.heightIn(max = 300.dp)) {
                item { HistoryHeading(stringResource(R.string.rainshine_recently_viewed)) }
                items(locations) { location -> RecentLocationRow(location) { onLocation(location) } }
            }
        }
    }

    @Composable
    private fun HistoryHeading(label: String) {
        Text(
            label,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp).semantics { heading() },
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.titleSmall
        )
    }

    @Composable
    private fun RecentLocationRow(location: Location, onClick: () -> Unit) {
        val context = LocalContext.current
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            Text(
                location.getPlace(context, showCurrentPositionInPriority = true),
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            val region = if (location.isCurrentPosition) "" else location.administrationLevels()
            if (region.isNotEmpty()) {
                Text(
                    region,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }

    private fun openRecentlyViewed(location: Location) {
        viewModel.openRecentLocation(requireContext(), location)
        if (this is PushedManagementFragment) {
            (requireActivity() as MainActivity).setManagementFragmentVisibility(false)
        }
    }

    fun prepareReenterTransition() {
        // TODO
        postponeEnterTransition()
        startPostponedEnterTransition()
    }

    // interface.
    private fun setCallback(l: Callback?) {
        callback = l
    }

    // location item touch reactor.
    override fun resetViewHolderAt(position: Int) {
        adapter.notifyItemChanged(position)
    }

    override fun reorderByDrag(from: Int, to: Int) {
        adapter.update(from, to)
    }

    private fun ensureResourceProvider() {
        val iconProvider = SettingsManager
            .getInstance(requireContext())
            .iconProvider
        if (resourceProvider == null || resourceProvider!!.packageName != iconProvider) {
            resourceProvider = ResourcesProviderFactory.newInstance
        }
    }

    @Composable
    fun DebugLocationScreen(
        sourceManager: SourceManager,
        onClose: ((location: Location?) -> Unit),
        modifier: Modifier = Modifier,
    ) {
        val context = LocalContext.current
        val sourcesWithTestingLocations = sourceManager.getWeatherSources().filter { it.testingLocations.isNotEmpty() }

        AlertDialogNoPadding(
            modifier = modifier,
            onDismissRequest = {
                onClose(null)
            },
            title = {
                Text(
                    text = stringResource(R.string.action_add_debug_location),
                    color = MaterialTheme.colorScheme.onSurface,
                    style = MaterialTheme.typography.headlineSmall
                )
            },
            text = {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = dimensionResource(R.dimen.small_margin)),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    itemsIndexed(sourcesWithTestingLocations) { sourceIndex, source ->
                        Text(
                            source.name,
                            modifier = Modifier.padding(
                                start = dimensionResource(R.dimen.normal_margin),
                                bottom = dimensionResource(R.dimen.small_margin)
                            )
                        )

                        source.testingLocations.forEachIndexed { locationIndex, location ->
                            val enabled = !viewModel.locationExists(location)
                            Material3ExpressiveCardListItem(
                                elevation = if (enabled) defaultCardListItemElevation else 0.dp,
                                isFirst = locationIndex == 0,
                                isLast = locationIndex == source.testingLocations.lastIndex
                            ) {
                                ListItem(
                                    tonalElevation = if (enabled) defaultCardListItemElevation else 0.dp,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .alpha(if (enabled) 1f else 0.5f)
                                        .clickable(
                                            interactionSource = remember { MutableInteractionSource() },
                                            indication = themeRipple(),
                                            onClick = { onClose(location) },
                                            enabled = enabled
                                        ),
                                    colors = ListItemDefaults.colors(
                                        containerColor = Color.Transparent
                                    ),
                                    headlineContent = {
                                        Text(
                                            source.getName(context),
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    },
                                    supportingContent = {
                                        Text(
                                            location.getPlace(context),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                )
                            }
                            if (locationIndex != source.testingLocations.lastIndex) {
                                Spacer(modifier = Modifier.height(2.dp))
                            }
                        }
                        if (sourceIndex != sourcesWithTestingLocations.lastIndex) {
                            Spacer(modifier = Modifier.height(dimensionResource(R.dimen.normal_margin)))
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onClose(null)
                    }
                ) {
                    Text(
                        text = stringResource(R.string.action_close),
                        color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }
        )
    }
}
