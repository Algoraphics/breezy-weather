# Rainshine TODO

Only outstanding work. Keep completed features in release history, not this list.

## Next

- [ ] **Permanent signing.** Set up a backed-up private signing key when Ethan is home. Verify that consecutive in-place APK updates preserve favorites, settings and home-screen widgets.
- [ ] **Validate forecast map layers.** Preview 10's cloud, temperature and wind layers reported "layer unavailable"; Preview 11 tries NOAA's documented alternate WMS endpoints and exposes diagnostics. Test each on-device and resolve any remaining provider/time/rendering issues. Confirm radar live scrubbing and 15-minute steps, actual provider timestamps, long-range horizon, and frosted panel responsiveness. Only keep the item until verified; the layer menu and gesture navigation are already implemented.
- [ ] **Map data use.** Benchmark cold and cached vector-street loading against raster topo. Consider a simpler vector style or deliberate offline-area downloads within [OpenFreeMap's terms](https://openfreemap.org/tos/) if needed.

## Historical weather & climate (design before implementation)

### Recent history on the forecast page
- [ ] Extend the daily and hourly charts backward 14 local calendar days; they should open at today/current hour as they do now. Scrolling toward earlier dates reveals the past without changing the selected location or moving the main page. At the historical/forecast boundary, make past versus future clear without a distracting new card.
- [ ] Use the same compact forecast columns: condition, precipitation amount, high/low or hourly temperature, wind direction/speed and reported/estimated gust where available. Do not invent historical precipitation probabilities; omit or mark unavailable. Missing archive periods stay missing rather than silently using a forecast for the wrong date.
- [ ] Lazy-load recent history when approaching the boundary; cache per coordinates, timezone and source. Keep normal forecast loading independent. Maintain scroll anchors on refresh and local-time/DST date boundaries. Current day may contain both elapsed and future hours.

### Monthly averages card
- [ ] Add a compact climate card at the bottom of the weather screen, showing about five months centered on the location's current month; horizontally scroll the full 12 months and let December/January wrap naturally if feasible. Keep this useful at a glance, with no sprawling tabs.
- [ ] Default candidate: monthly average daily high/low temperature lines; consider a compact average monthly precipitation total and wind summary if legible. Clearly label units, averaging period and data source. Tapping anywhere on the card (not a swipe) opens the History detail page.
- [ ] Cache the twelve computed monthly values (not decades of hourly data) by coordinates, source and baseline. Avoid recalculating on every weather refresh or network call. Handle missing months and show a loading/placeholder state only for this card.

### History detail page
- [ ] New location-specific History page, launched by the monthly averages card, including for an unsaved searched location. Same visual style and back navigation as existing detail pages.
- [ ] Show all 12 months with separate temperature, precipitation and wind breakdowns. Temperature: mean daily highs/lows and perhaps mean temperature. Precipitation: average monthly accumulation (not average of daily totals mislabeled as monthly), optionally typical rainy days. Wind: mean sustained speed, optional prevailing direction using a vector average, not an arithmetic mean of angles.
- [ ] Calendar/date picker: choose any supported historical date; display the standard daily chart with that date centered and 14 days on either side (29 dates total if available). Preserve selected date and location, load an independent date range rather than replacing today's forecast. The selected day should be obvious. If the range reaches current/future dates, use the live forecast for those days and distinguish the source.
- [ ] Optional next step: tap a particular historical day for its hourly detail if needed, not required in initial pass.

### Data choices, constraints and open questions
- Recent history: [Open-Meteo Historical Weather API](https://open-meteo.com/en/docs/historical-weather-api) ECMWF IFS is a candidate for gridded historical estimates back to 2017 with no stated processing delay; ERA5/ERA5-Land provide consistent older reanalysis from 1940/1950 but usually have a five-day delay. [Forecast API past_days](https://open-meteo.com/en/docs) is an accessible fallback for the latest days (up to 92), but is archived model output, not a station observation. Verify variable coverage and actual recent-day availability on the device.
- Climate averages: consider fixed 1991–2020 climatological baseline from ERA5 / ERA5-Land seamless, consistently using one source across the baseline (temperature/precipitation/wind availability and resolution may differ). Calculate from daily aggregates where available, no multi-decade hourly download. Show actual baseline and source; consider a NOAA station normals mode later, not a requirement for coordinate-based forecasts.
- Open questions: Should the recent past be fetched on first scroll or prewarmed as the forecast completes? Should recent history prefer the highest-resolution available model estimates or a consistent reanalysis model with explicit gaps/fallback? How much of the monthly overview should include rain/wind versus leaving that breakdown to details? What is the most useful historical date range and calendar navigation for dates near today? Is it useful to show historical wind gusts, precipitation type, or a wet-day indicator?
- Treat gridded/reanalysis data as estimates, not precise measured conditions at a pin, especially in mountains and microclimates. No required paid API or backend. Test request cost, rate limits, cache size and responsive scrolling before deciding whether to precompute anything. Keep data attribution visible.

## Other features

- [ ] **NWS station overlay.** Optional official station pins with current measured temperatures, station name, source and timestamp; mark stale/missing data, cache visible-area requests. Tapping a pin uses coordinates for the forecast; tapping arbitrary points still works.
- [ ] **Tides integration.** Coastal tide card or detail page using the existing tides app and NOAA data where available. Display local time, tide station, distance and high/low times; omit inland.

## Design principles

Fast everyday summaries with detail on demand. Forecasts work for any selected geographic point, including mountains and campsites, without requiring a station. Optional map layers and historical data should not slow down the default view. No required paid API, website or custom server. Preserve readable map data attribution.
