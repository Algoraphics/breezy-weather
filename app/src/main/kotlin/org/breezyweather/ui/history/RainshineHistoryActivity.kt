/* Rainshine History detail page. LGPL-3.0. */
package org.breezyweather.ui.history

import android.app.DatePickerDialog
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import breezyweather.domain.location.model.Location
import breezyweather.domain.weather.model.Weather
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.appbar.MaterialToolbar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.breezyweather.R
import org.breezyweather.common.activities.BreezyActivity
import org.breezyweather.common.extensions.getThemeColor
import org.breezyweather.domain.location.model.forecastTitleWithRegion
import org.breezyweather.domain.location.model.getPlace
import org.breezyweather.domain.settings.SettingsManager
import org.breezyweather.sources.openmeteo.RainshineHistoryRepository
import org.breezyweather.sources.openmeteo.RainshineMonthlyNormal
import org.breezyweather.ui.common.widgets.trend.TrendLayoutManager
import org.breezyweather.ui.common.widgets.trend.TrendRecyclerView
import org.breezyweather.ui.common.widgets.trend.item.ForecastOverviewRows
import org.breezyweather.ui.main.adapters.main.holder.historyDate
import org.breezyweather.ui.main.adapters.main.holder.historyPointKey
import org.breezyweather.ui.main.adapters.main.holder.historyToday
import org.breezyweather.ui.main.adapters.main.holder.mergeHistoryDaily
import org.breezyweather.ui.main.adapters.main.holder.mergeHistoryHours
import org.breezyweather.ui.main.adapters.trend.DailyTrendAdapter
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Calendar

class RainshineHistoryActivity : BreezyActivity() {
    private lateinit var location: Location
    private lateinit var dateButton: MaterialButton
    private lateinit var dateStatus: TextView
    private lateinit var dateTrend: TrendRecyclerView
    private lateinit var climateStatus: TextView
    private lateinit var climateButton: MaterialButton
    private lateinit var climateHost: LinearLayout
    private lateinit var selectedDate: LocalDate
    private var rangeJob: Job? = null
    private var climateJob: Job? = null

    private fun dp(value: Int) = (resources.displayMetrics.density * value).toInt()
    private fun text(value: String, size: Float = 14f) = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(context.getThemeColor(R.attr.colorTitleText))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        val point = intent.getParcelableExtra<Location>("point")
        if (point == null) { finish(); return }
        location = activeSnapshot?.takeIf { historyPointKey(it) == historyPointKey(point) } ?: point
        val today = historyToday(location)
        selectedDate = savedInstanceState?.getString("selectedDate")?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: today.minusDays(1)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(context.getThemeColor(com.google.android.material.R.attr.colorSurface))
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        val toolbar = MaterialToolbar(this).apply {
            title = "History"
            subtitle = location.forecastTitleWithRegion(location.getPlace(this@RainshineHistoryActivity))
            setNavigationIcon(R.drawable.ic_toolbar_back)
            navigationContentDescription = "Back"
            setNavigationOnClickListener { finish() }
        }
        root.addView(toolbar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(64)))
        val scroll = ScrollView(this).apply { isFillViewport = true }
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        val stack = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(16))
        }
        scroll.addView(stack)
        setContentView(root)

        val climate = section(stack)
        climate.addView(text("Monthly averages", 18f))
        climateStatus = text(RainshineHistoryRepository.NORMALS_ATTRIBUTION, 13f)
        climate.addView(climateStatus)
        climateButton = MaterialButton(this).apply {
            text = "Load averages"
            setOnClickListener { loadNormals() }
        }
        climate.addView(climateButton)
        climateHost = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        climate.addView(climateHost)

        val daily = section(stack)
        daily.addView(text("Weather by date", 18f))
        dateButton = MaterialButton(this).apply { setOnClickListener { pickDate() } }
        daily.addView(dateButton)
        dateStatus = text("", 13f)
        daily.addView(dateStatus)
        dateTrend = TrendRecyclerView(this).apply {
            layoutManager = TrendLayoutManager(this@RainshineHistoryActivity)
            setHasFixedSize(true)
            itemAnimator = null
            setLineColor(context.getThemeColor(com.google.android.material.R.attr.colorOutline))
            setTextColor(context.getThemeColor(R.attr.colorBodyText))
            setKeyLineVisibility(SettingsManager.getInstance(context).isTrendHorizontalLinesEnabled)
        }
        daily.addView(dateTrend, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
            ForecastOverviewRows.expandedHeight(this, R.dimen.daily_trend_item_height)))
        lifecycleScope.launch {
            try {
                RainshineHistoryRepository.cachedNormals(applicationContext, location)?.let { showNormals(it) }
            } catch (cancel: CancellationException) { throw cancel } catch (_: Exception) { }
        }
        loadDate()
    }

    private fun section(stack: LinearLayout): LinearLayout {
        val card = MaterialCardView(this).apply {
            radius = dp(14).toFloat()
            strokeWidth = 0
            cardElevation = dp(2).toFloat()
        }
        stack.addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(8)
        })
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
            card.addView(this)
        }
    }

    private fun showNormals(normals: List<RainshineMonthlyNormal>) {
        climateHost.removeAllViews()
        climateStatus.text = RainshineHistoryRepository.NORMALS_ATTRIBUTION + "\nAverage daily highs/lows, average monthly precipitation, mean sustained wind"
        climateButton.visibility = View.GONE
        for ((label, metric) in listOf("Temperature" to ClimateMetric.TEMPERATURE,
            "Precipitation" to ClimateMetric.PRECIPITATION, "Wind" to ClimateMetric.WIND)) {
            climateHost.addView(text(label, 15f).apply { setPadding(0, dp(12), 0, 0) })
            climateHost.addView(ClimateChart(this, normals, historyToday(location).monthValue, metric),
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(166)))
        }
    }

    private fun loadNormals() {
        if (climateJob?.isActive == true) return
        climateButton.isEnabled = false
        climateStatus.text = "Loading 30 years of climate records. This is cached for future visits."
        climateJob = lifecycleScope.launch {
            try {
                val normals = RainshineHistoryRepository.loadNormals(applicationContext, location) { done, total ->
                    runOnUiThread { if (!isFinishing && !isDestroyed) climateStatus.text = "Loading climate averages · $done/$total" }
                }
                showNormals(normals)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                climateStatus.text = if (error.message.orEmpty().contains("budget reached")) {
                    "Daily download limit reached. Try tomorrow; completed batches are saved."
                } else "Could not load climate averages. Cached progress can be resumed."
                climateButton.isEnabled = true
                climateButton.text = "Retry"
            }
        }
    }

    private fun pickDate() {
        val dialog = DatePickerDialog(this, { _, year, month, day ->
            selectedDate = LocalDate.of(year, month + 1, day)
            loadDate()
        }, selectedDate.year, selectedDate.monthValue - 1, selectedDate.dayOfMonth)
        val today = historyToday(location)
        dialog.datePicker.minDate = Calendar.getInstance().apply { clear(); set(1940, Calendar.JANUARY, 1) }.timeInMillis
        dialog.datePicker.maxDate = Calendar.getInstance().apply { clear(); set(today.year, today.monthValue - 1, today.dayOfMonth, 23, 59) }.timeInMillis
        dialog.show()
    }

    private fun loadDate() {
        rangeJob?.cancel()
        val date = selectedDate
        dateButton.text = date.format(DateTimeFormatter.ofPattern("MMM d, yyyy"))
        dateStatus.text = "Loading historical estimates…"
        dateTrend.adapter = null
        rangeJob = lifecycleScope.launch {
            try {
                val start = date.minusDays(14).coerceAtLeast(LocalDate.of(1940, 1, 1))
                val end = date.plusDays(14)
                val range = RainshineHistoryRepository.loadRange(applicationContext, location, start, end.coerceAtMost(historyToday(location)))
                if (selectedDate != date) return@launch
                val original = location.weather ?: Weather()
                val daily = mergeHistoryDaily(location, range, start, end)
                val hourly = mergeHistoryHours(location, range, nextOnly = false)
                if (daily.isEmpty()) {
                    dateStatus.text = "No historical weather available for this date."
                    return@launch
                }
                val display = location.copy(weather = original.copy(dailyForecast = daily, hourlyForecast = hourly))
                dateTrend.adapter = DailyTrendAdapter(this@RainshineHistoryActivity, dateTrend, combinedOverview = true).apply {
                    bindData(display, selectedHistoryDate = date)
                }
                val index = daily.indexOfFirst { historyDate(location, it.date) >= date }.let { if (it < 0) daily.lastIndex else it }
                dateTrend.post {
                    if (selectedDate == date) {
                        val offset = ((dateTrend.width - resources.getDimensionPixelSize(R.dimen.trend_item_width)) / 2).coerceAtLeast(0)
                        (dateTrend.layoutManager as TrendLayoutManager).scrollToPositionWithOffset(index, offset)
                    }
                }
                dateStatus.text = range.attribution + (if (range.hasGaps) " · Some dates unavailable" else "") +
                    (if (end >= historyToday(location)) " · Today onward: live forecast (where available)" else "")
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                dateStatus.text = "Historical weather unavailable. Tap the date to retry."
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        if (::selectedDate.isInitialized) outState.putString("selectedDate", selectedDate.toString())
        super.onSaveInstanceState(outState)
    }

    companion object {
        // The location parcel intentionally excludes weather. Keep a single in-process
        // snapshot for adjacent live-forecast days without sending it through Binder.
        private var activeSnapshot: Location? = null
        fun open(activity: BreezyActivity, location: Location) {
            activeSnapshot = location
            activity.startActivity(Intent(activity, RainshineHistoryActivity::class.java).putExtra("point", location.copy(weather = null)))
        }
    }
}
