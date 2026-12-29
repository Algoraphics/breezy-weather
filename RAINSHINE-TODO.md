# Rainshine TODO

Only outstanding work. Keep completed features in the release history, not this list.

Preview 4 is building. Its remaining acceptance check is on-device: vector map and rotation/recenter/point picker, foreground-only onboarding, compact forecast cards and disabled background tilt. Remove this note once the build is delivered and any actual issues are recorded below.

## Next

- [ ] **Permanent signing.** Set up a backed-up private signing key when Ethan is home. Verify that consecutive in-place APK updates preserve favorites and settings.
- [ ] **Map data use.** Benchmark cold and cached vector-street loading against raster topo. Consider a simpler vector style or deliberate offline-area downloads within [OpenFreeMap's terms](https://openfreemap.org/tos/) if needed.
- [ ] **Favorites/map integration.** Explore a single natural flow for name search, map point selection and favorite locations; decide the layout before introducing another entry point.

## New data and features

- [ ] **NWS station overlay.** Show optional official station pins with current measured temperatures, station name, source and timestamp; mark stale/missing data, cache visible-area requests. Tapping a pin uses its coordinates for the forecast; tapping arbitrary points still works.
- [ ] **Historical weather.** Browse backward from current forecasts to past conditions at the same point. Distinguish actual station observations from gridded/reanalysis estimates and label dates and sources.
- [ ] **Annual averages card.** Show climate normals with a tap-through to monthly temperature and precipitation details; label the averaging period.
- [ ] **Tides integration.** Add a coastal tide card or detail view using the existing tides app and NOAA data where available. Show local time, tide station, distance, and high/low times; omit inland.

## Larger design changes

- [ ] **Gesture-first navigation.** Explore swiping left/right from the forecast to reveal map/favorites instead of switching locations. Keep explicit navigation controls, vertical scrolling and horizontal chart gestures; respect Android back/edge gestures.
- [ ] **Weather map layers.** Start with optional observed precipitation/radar, timestamp, legend and on/off control; only fetch when enabled and animate on request. Consider forecast rain as a separate, clearly labeled layer, then wind/temperature if useful. Verify free source coverage, terms and caching.

## Design principles

Fast everyday summaries with detail on demand. Forecasts work for any selected geographic point, including mountains and campsites, without needing a weather station. Optional map layers and historical data should not slow down the default view. No required paid API, website or custom server. Preserve visible, readable map data attribution.
