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

import android.animation.Animator
import android.annotation.SuppressLint
import android.content.res.Configuration
import android.graphics.Rect
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.widget.TooltipCompat
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.view.children
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.SimpleItemAnimator
import androidx.recyclerview.widget.RecyclerView
import breezyweather.domain.location.model.Location
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.combine
import org.breezyweather.R
import org.breezyweather.common.activities.BreezyActivity
import org.breezyweather.common.extensions.density
import org.breezyweather.common.extensions.doOnApplyWindowInsets
import org.breezyweather.common.extensions.getBlocksPerRow
import org.breezyweather.common.extensions.getThemeColor
import org.breezyweather.common.extensions.isDarkMode
import org.breezyweather.common.extensions.isMotionReduced
import org.breezyweather.common.extensions.isTabletDevice
import org.breezyweather.common.extensions.setSystemBarStyle
import org.breezyweather.common.options.appearance.BackgroundAnimationMode
import org.breezyweather.databinding.FragmentHomeBinding
import org.breezyweather.domain.location.model.getPlace
import org.breezyweather.domain.location.model.forecastTitleWithRegion
import org.breezyweather.domain.settings.SettingsManager
import org.breezyweather.ui.common.widgets.SwipeSwitchLayout
import org.breezyweather.ui.common.widgets.ForecastSwipeDestination
import org.breezyweather.ui.common.widgets.forecastSwipeDestination
import org.breezyweather.ui.history.RainshineHistoryActivity
import org.breezyweather.ui.main.FavoriteMatch
import org.breezyweather.ui.main.MainActivity
import org.breezyweather.ui.main.findFavoriteMatch
import org.breezyweather.ui.main.MainActivityViewModel
import org.breezyweather.ui.main.adapters.main.MainAdapter
import org.breezyweather.ui.main.adapters.main.ViewType
import org.breezyweather.ui.main.adapters.main.holder.resolveRefreshCardAnchor
import org.breezyweather.ui.main.layouts.MainLayoutManager
import org.breezyweather.ui.main.utils.MainModuleUtils
import org.breezyweather.ui.theme.ThemeManager
import org.breezyweather.ui.theme.resource.ResourcesProviderFactory
import org.breezyweather.ui.theme.resource.providers.ResourceProvider
import org.breezyweather.ui.theme.weatherView.WeatherView
import org.breezyweather.ui.theme.weatherView.WeatherViewController

class HomeFragment : MainModuleFragment() {

    private lateinit var binding: FragmentHomeBinding
    private lateinit var viewModel: MainActivityViewModel
    private lateinit var weatherView: WeatherView

    private var adapter: MainAdapter? = null
    private var scrollListener: OnScrollListener? = null
    private var recyclerViewAnimator: Animator? = null
    private var resourceProvider: ResourceProvider? = null

    private var callback: Callback? = null
    private var lastCurrentLocation: Location? = null
    private var renderedLocationId: String? = null
    private var coveredByLayer = false
    private val forecastActionBounds = Rect()

    interface Callback {
        fun onForecastMapClicked()
        fun onEditIconClicked()
        fun onManageIconClicked()
        fun onOpenInOtherAppIconClicked()
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        binding = FragmentHomeBinding.inflate(layoutInflater, container, false)

        initModel()

        // attach weather view.
        weatherView = ThemeManager
            .getInstance(requireContext())
            .weatherThemeDelegate
            .getWeatherView(requireContext())
        (binding.switchLayout.parent.parent.parent as CoordinatorLayout).addView(
            weatherView as View,
            0,
            CoordinatorLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        initView()
        setCallback(requireActivity() as Callback)

        return binding.root
    }

    private fun isBackgroundAnimationEnabled() =
        when (SettingsManager.getInstance(requireContext()).backgroundAnimationMode) {
            BackgroundAnimationMode.SYSTEM -> !requireContext().isMotionReduced
            BackgroundAnimationMode.ENABLED -> true
            BackgroundAnimationMode.DISABLED -> false
        }

    override fun onResume() {
        super.onResume()
        weatherView.setDrawable(!isHidden && !coveredByLayer)
    }

    override fun onPause() {
        super.onPause()
        weatherView.setDrawable(false)
    }

    override fun onDestroyView() {
        super.onDestroyView()
        adapter = null
        renderedLocationId = null
        lastCurrentLocation = null
        binding.recyclerView.clearOnScrollListeners()
        scrollListener = null
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        weatherView.setDrawable(!hidden && !coveredByLayer)
    }

    fun setLayerCovered(covered: Boolean) {
        coveredByLayer = covered
        if (::weatherView.isInitialized) weatherView.setDrawable(isResumed && !isHidden && !covered)
    }

    override fun setSystemBarStyle() {
        val delegate = ThemeManager
            .getInstance(requireContext())
            .weatherThemeDelegate
        val location = if (::viewModel.isInitialized) viewModel.currentLocation.value?.location else null
        val isLightBackground = location?.let {
            delegate.isLightBackground(
                requireContext(),
                WeatherViewController.getWeatherKind(it),
                WeatherViewController.isDaylight(it)
            )
        } ?: false

        requireActivity().window.setSystemBarStyle(isLightBackground)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        updateForecastActionLayout()
        updateDayNightColors()
        updateViews()
    }

    // init.

    private fun initModel() {
        viewModel = ViewModelProvider(requireActivity())[MainActivityViewModel::class.java]
    }

    @SuppressLint("ClickableViewAccessibility", "NonConstantResourceId", "NotifyDataSetChanged")
    private fun initView() {
        ensureResourceProvider()

        weatherView.setGravitySensorEnabled(
            SettingsManager.getInstance(requireContext()).isGravitySensorEnabled
        )

        weatherView.setDoAnimate(
            isBackgroundAnimationEnabled()
        )

        binding.appBar.doOnApplyWindowInsets { view, insets ->
            view.updatePadding(
                top = insets.top
            )
        }

        updateForecastActionLayout()
        binding.forecastActions.actionCurrentForecastLocation.setOnClickListener {
            viewModel.jumpToCurrentLocation(requireContext())
        }
        binding.toolbar.setNavigationOnClickListener { callback?.onManageIconClicked() }
        binding.forecastActions.actionForecastMap.setOnClickListener { callback?.onForecastMapClicked() }
        binding.forecastActions.actionRainshineHistory.setOnClickListener {
            val location = visibleForecast()
            if (location?.isUsable == true) {
                RainshineHistoryActivity.open(requireActivity() as BreezyActivity, location)
            }
        }
        binding.forecastActions.actionRainshineFavorite.setOnClickListener { viewModel.toggleCurrentFavorite() }
        for (action in listOf(
            binding.forecastActions.actionCurrentForecastLocation,
            binding.forecastActions.actionForecastMap,
            binding.forecastActions.actionRainshineHistory
        )) {
            TooltipCompat.setTooltipText(action, action.contentDescription)
        }
        binding.root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            positionForecastActions()
        }

        binding.switchLayout.interactiveLayer = resources.configuration.screenWidthDp < 640
        binding.switchLayout.setOnSwitchListener(switchListener)
        binding.switchLayout.reset()
        binding.indicator.visibility = View.GONE

        binding.refreshLayout.setOnRefreshListener {
            viewModel.updateWithUpdatingChecking(
                triggeredByUser = true,
                checkPermissions = true
            )
        }

        val listAnimationEnabled = SettingsManager
            .getInstance(requireContext())
            .isCardsFadeInEnabled
        val itemAnimationEnabled = SettingsManager
            .getInstance(requireContext())
            .isElementsAnimationEnabled
        adapter = MainAdapter(
            (requireActivity() as MainActivity),
            binding.recyclerView,
            weatherView,
            null,
            resourceProvider!!,
            listAnimationEnabled,
            itemAnimationEnabled
        ).apply {
            itemTouchHelper.attachToRecyclerView(binding.recyclerView)
        }

        binding.recyclerView.adapter = adapter
        (binding.recyclerView.itemAnimator as? SimpleItemAnimator)?.supportsChangeAnimations = false
        binding.recyclerView.layoutManager = MainLayoutManager(requireContext(), GRID_SPAN_COUNT).apply {
            spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
                override fun getSpanSize(position: Int): Int {
                    return if (
                        ViewType.isHalfSizeableBlock(binding.recyclerView.adapter!!.getItemViewType(position)) != true
                    ) {
                        // Spreads on the full width
                        GRID_SPAN_COUNT
                    } else {
                        // This takes into account the actual available width (if drawer is open or not)
                        GRID_SPAN_COUNT.div(
                            requireContext().getBlocksPerRow(width.toFloat().div(requireContext().density))
                        )
                    }
                }
            }
        }
        binding.recyclerView.doOnApplyWindowInsets { view, insets ->
            view.updatePadding(bottom = insets.bottom)
            positionForecastActions()
        }
        binding.recyclerView.addOnScrollListener(OnScrollListener().also { scrollListener = it })

        if (isAdded && context != null) {
            updatePreviewSubviews()
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(viewModel.currentLocation, viewModel.mapForecastOpening) { current, opening ->
                    current?.location.takeUnless { opening }
                }.collect { location ->
                    val showEmpty = location != null && location.weather == null && !viewModel.loading.value
                    binding.emptyText.visibility = if (showEmpty) View.VISIBLE else View.GONE
                    if (location != lastCurrentLocation) {
                        updateViews(location)
                        lastCurrentLocation = location
                    }
                }
            }
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(
                    viewModel.currentLocation, viewModel.validLocationList,
                    viewModel.favoriteUpdating, viewModel.mapForecastOpening
                ) { current, saved, busy, opening ->
                    Triple(current?.location.takeUnless { opening }, saved, busy)
                }.collect { (location, saved, busy) ->
                    val usable = location?.isUsable == true
                    binding.forecastActions.actionRainshineHistory.apply {
                        isEnabled = usable
                        alpha = if (usable) 1f else 0.4f
                    }
                    binding.forecastActions.actionRainshineFavorite.apply {
                        visibility = if (location?.let { it.isCurrentPosition || it.isUsable } == true) {
                            View.VISIBLE
                        } else {
                            View.INVISIBLE
                        }
                        isEnabled = usable && !busy
                        alpha = if (isEnabled) 1f else 0.4f
                        val match = findFavoriteMatch(location, saved)
                        setImageResource(
                            if (match != null) R.drawable.ic_rainshine_star_filled else R.drawable.ic_rainshine_star_outline
                        )
                        contentDescription = getString(
                            when (match) {
                                is FavoriteMatch.Exact -> R.string.rainshine_remove_favorite
                                is FavoriteMatch.Nearby -> R.string.rainshine_manage_nearby_favorite
                                null -> R.string.rainshine_add_favorite
                            }
                        )
                        TooltipCompat.setTooltipText(this, contentDescription)
                    }
                }
            }
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(viewModel.loading, viewModel.mapForecastOpening) { loading, opening ->
                    loading || opening
                }.collect { refreshing ->
                    updateForecastTitle()
                    setRefreshing(refreshing)
                }
            }
        }

    }

    private val hasLandscapeActionColumn: Boolean
        get() = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    private fun updateForecastActionLayout() {
        val inset = if (hasLandscapeActionColumn) {
            resources.getDimensionPixelSize(R.dimen.rainshine_forecast_actions_width)
        } else {
            0
        }
        binding.refreshLayout.updateLayoutParams<ViewGroup.MarginLayoutParams> {
            marginStart = inset
        }
        binding.emptyText.updateLayoutParams<ViewGroup.MarginLayoutParams> {
            marginStart = inset
        }
        positionForecastActions()
    }

    // In portrait the controls share the header's space. In landscape they stay beside the cards.
    private fun positionForecastActions() {
        val actions = binding.forecastActions.root
        val recycler = binding.recyclerView
        if (recycler.height == 0) return

        val viewport = forecastActionBounds
        viewport.set(0, 0, recycler.width, recycler.height)
        binding.root.offsetDescendantRectToMyCoords(recycler, viewport)
        val forecastTop = viewport.top
        val landscape = hasLandscapeActionColumn
        val forecastBottom = viewport.bottom - if (landscape) recycler.paddingBottom else 0
        val actionHeight = resources.getDimensionPixelSize(R.dimen.rainshine_forecast_action_height)
        val desiredHeight = binding.forecastActions.forecastActionColumn.childCount * actionHeight
        val navigationDescription = binding.toolbar.navigationContentDescription
        val navigationButton = binding.toolbar.children.firstOrNull {
            navigationDescription != null && it.contentDescription == navigationDescription
        }
        val top = if (navigationButton != null) {
            viewport.set(0, 0, navigationButton.width, navigationButton.height)
            binding.root.offsetDescendantRectToMyCoords(navigationButton, viewport)
            actions.translationX = viewport.exactCenterX() - actions.left - actions.width / 2f
            // The first action's center is one row below the toolbar button's center.
            viewport.centerY() + actionHeight / 2
        } else {
            actions.translationX = 0f
            forecastTop
        }

        val anchorToHeader = !landscape && (adapter?.itemCount ?: 0) > 0
        val header = if (anchorToHeader) recycler.layoutManager?.findViewByPosition(0) else null
        if (header == null && anchorToHeader) {
            actions.visibility = View.INVISIBLE
            return
        }
        val bottom = if (header == null) {
            forecastBottom
        } else {
            viewport.set(0, 0, header.width, header.height)
            binding.root.offsetDescendantRectToMyCoords(header, viewport)
            minOf(forecastBottom, viewport.bottom)
        }
        val height = minOf(desiredHeight, bottom - top)
        actions.visibility = if (bottom > forecastTop && height >= actionHeight) View.VISIBLE else View.INVISIBLE
        if (actions.visibility == View.VISIBLE) {
            actions.translationY = (top - actions.top).toFloat()
            if (actions.layoutParams.height != height) {
                actions.layoutParams = actions.layoutParams.apply { this.height = height }
            }
        }
    }

    private fun updateDayNightColors() {
        binding.refreshLayout.setProgressBackgroundColorSchemeColor(
            requireContext().getThemeColor(com.google.android.material.R.attr.colorSurface)
        )
    }

    // control.
    private fun visibleForecast(): Location? =
        viewModel.currentLocation.value?.location.takeUnless { viewModel.mapForecastOpening.value }

    fun updateViews(location: Location? = visibleForecast()) {
        ensureResourceProvider()
        updateDarkMode(location)
        updateContentViews(location = location)
        if (isAdded && context != null) {
            updatePreviewSubviews(location)
        }
    }

    private fun updateDarkMode(location: Location?) {
        val expectedLightTheme = ThemeManager.isLightTheme(requireContext(), location)

        (activity as BreezyActivity).updateLocalNightMode(expectedLightTheme)
    }

    @SuppressLint("ClickableViewAccessibility", "NotifyDataSetChanged")
    private fun updateContentViews(location: Location?) {
        val currentAdapter = adapter ?: return
        val recycler = binding.recyclerView
        val layout = recycler.layoutManager as? MainLayoutManager ?: return
        val preserve = location?.weather != null && renderedLocationId == location.formattedId &&
            currentAdapter.itemCount > 0
        val before = currentAdapter.snapshotViewTypes()
        val firstPosition = if (preserve) layout.findFirstVisibleItemPosition() else RecyclerView.NO_POSITION
        val firstView = if (firstPosition == RecyclerView.NO_POSITION) null else layout.findViewByPosition(firstPosition)
        val anchor = firstView?.let {
            val bounds = Rect()
            layout.getDecoratedBoundsWithMargins(it, bounds)
            bounds.top - recycler.paddingTop
        }

        recyclerViewAnimator?.cancel()
        recyclerViewAnimator = null
        updateDayNightColors()
        if (!preserve) binding.switchLayout.reset()
        recycler.alpha = 1f

        if (location?.weather == null) {
            currentAdapter.setNullWeather()
            currentAdapter.notifyDataSetChanged()
            renderedLocationId = null
            positionForecastActions()
            return
        }

        recycler.setOnTouchListener(null)
        val listAnimationEnabled = !preserve && SettingsManager
            .getInstance(requireContext())
            .isCardsFadeInEnabled
        val itemAnimationEnabled = !preserve && SettingsManager
            .getInstance(requireContext())
            .isElementsAnimationEnabled
        currentAdapter.update(
            (requireActivity() as MainActivity),
            recycler,
            weatherView,
            location,
            resourceProvider!!,
            listAnimationEnabled,
            itemAnimationEnabled
        )
        renderedLocationId = location.formattedId
        if (preserve) {
            val after = currentAdapter.snapshotViewTypes()
            // Only rebind the content of the existing cards; insert/remove a card
            // only when availability actually changes (e.g. a new weather alert).
            if (before == after) {
                currentAdapter.notifyItemRangeChanged(0, after.size)
            } else {
                DiffUtil.calculateDiff(object : DiffUtil.Callback() {
                    override fun getOldListSize() = before.size
                    override fun getNewListSize() = after.size
                    override fun areItemsTheSame(oldItemPosition: Int, newItemPosition: Int) =
                        before[oldItemPosition] == after[newItemPosition]
                    override fun areContentsTheSame(oldItemPosition: Int, newItemPosition: Int) = false
                }).dispatchUpdatesTo(currentAdapter)
            }
            if (anchor != null && firstPosition in before.indices && after.isNotEmpty()) {
                resolveRefreshCardAnchor(before, after, firstPosition)?.let {
                    layout.scrollToPositionWithOffset(it, anchor)
                }
            }
        } else {
            currentAdapter.notifyDataSetChanged()
            layout.scrollToPositionWithOffset(0, 0)
        }

        scrollListener?.postReset(recycler)

        // Only animate entry after changing locations, never after a content refresh.
        if (!preserve && !listAnimationEnabled) {
            recycler.alpha = 0f
            recyclerViewAnimator = MainModuleUtils.getEnterAnimator(recycler, 0).apply {
                startDelay = 150
            }.also { it.start() }
        }
    }

    private fun ensureResourceProvider() {
        val iconProvider = SettingsManager
            .getInstance(requireContext())
            .iconProvider
        if (resourceProvider == null || resourceProvider!!.packageName != iconProvider) {
            resourceProvider = ResourcesProviderFactory.newInstance
        }
    }

    private fun updatePreviewSubviews(location: Location? = visibleForecast()) {
        val daylight = WeatherViewController.isDaylight(location)
        val backgroundWeatherKind = if (SettingsManager.getInstance(requireContext()).mainScreenBackgroundEnabled) {
            WeatherViewController.getWeatherKind(location)
        } else {
            WeatherView.WEATHER_KIND_NULL
        }

        updateForecastTitle(location)

        weatherView.setWeather(backgroundWeatherKind, daylight, requireContext().isDarkMode)
        binding.refreshLayout.setColorSchemeColors(
            ThemeManager
                .getInstance(requireContext())
                .weatherThemeDelegate
                .getThemeColors(
                    requireContext(),
                    WeatherViewController.getWeatherKind(location),
                    daylight
                )[0]
        )
    }

    private fun updateForecastTitle(location: Location? = visibleForecast()) {
        val loadingNewForecast = viewModel.loading.value && location != null && location.weather == null
        if (viewModel.mapForecastOpening.value || loadingNewForecast) {
            binding.toolbar.setTitle(R.string.rainshine_layer_loading)
            return
        }

        // Show "current position" icon:
        // - On the left on mobile because it might not be visible on small displays otherwise
        // - On the right on tablet because on the left it would be confused with the action icon
        binding.toolbar.title =
            (if (location?.isCurrentPosition == true && !requireContext().isTabletDevice) "⊙ " else "") +
            (location?.let {
                it.forecastTitleWithRegion(it.getPlace(requireContext(), preferNeighborhood = true))
            } ?: "") +
            (if (location?.isCurrentPosition == true && requireContext().isTabletDevice) " ⊙" else "")
    }

    private fun setRefreshing(isRefreshing: Boolean) {
        binding.refreshLayout.post {
            if (isFragmentViewCreated) {
                binding.refreshLayout.isRefreshing = isRefreshing
                binding.emptyText.visibility = if (isRefreshing) {
                    View.GONE
                } else {
                    visibleForecast().let { loc ->
                        if (loc == null) {
                            View.GONE
                        } else if (loc.weather == null) {
                            View.VISIBLE
                        } else {
                            View.GONE
                        }
                    }
                }
            }
        }
    }

    // interface.

    private fun setCallback(callback: Callback?) {
        this.callback = callback
    }

    // Swipe right opens Locations; swipe left opens the point forecast map.
    private val switchListener = object : SwipeSwitchLayout.OnSwitchListener {
        override fun onSwiped(swipeDirection: Int, progress: Float) {
            (activity as? MainActivity)?.previewForecastLayer(swipeDirection, progress)
        }

        override fun onCancelled() {
            (activity as? MainActivity)?.cancelForecastLayerPreview()
        }

        override fun onSwitched(swipeDirection: Int) {
            if (!isAdded || isHidden || !isResumed) return
            when (forecastSwipeDestination(swipeDirection)) {
                ForecastSwipeDestination.LOCATIONS -> (activity as? MainActivity)?.setManagementFragmentVisibility(true)
                ForecastSwipeDestination.MAP -> callback?.onForecastMapClicked()
                null -> Unit
            }
        }
    }

    // on scroll changed listener.

    private inner class OnScrollListener : RecyclerView.OnScrollListener() {

        private var mScrollY = 0

        fun postReset(recyclerView: RecyclerView) {
            recyclerView.post {
                if (!isFragmentViewCreated) {
                    return@post
                }
                mScrollY = 0
                onScrolled(recyclerView, 0, 0)
            }
        }

        override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
            mScrollY = recyclerView.computeVerticalScrollOffset()
            weatherView.onScroll(mScrollY)
            adapter?.onScroll()
            positionForecastActions()
        }
    }

    companion object {
        // 60 is 5 * 4 * 3, which allows us to divide from 1, 2, 3, 4 or 5 and have a whole number
        const val GRID_SPAN_COUNT = 60
    }
}
