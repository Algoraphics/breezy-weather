# Rainshine TODO

Only outstanding work. Keep completed features in release history, not this list.

## Next

- [ ] **Permanent signing.** Set up a backed-up private signing key when Ethan is home. Verify that consecutive in-place APK updates preserve favorites, settings and home-screen widgets.
- [ ] **Validate forecast map layers.** Verify radar frame swaps no longer flash blank while scrubbing, new common translucent panels, and availability of cloud/temperature/wind provider tiles on the phone. Preserve actual times and source attribution.
- [ ] **Map data use.** Benchmark cold and cached vector-street loading against raster topo. Consider a simpler vector style or deliberate offline-area downloads within [OpenFreeMap's terms](https://openfreemap.org/tos/) if needed.

## Historical weather & climate validation

- [ ] Validate the previous 14 local days and elapsed hours on daily/hourly cards, including the transition to the forecast, location switches, unavailable gaps and daylight-saving days. Cards open at today/current hour and preserve scroll on forecast refresh. Historical values are estimates, not station observations.
- [ ] Verify monthly average highs/lows card (five visible months centered now), all 12 months, and detailed precipitation/wind charts. The initial 1991–2020 ERA5 fill is user-initiated, throttled and resumable; verify rate accounting, cache retention, missing fields, and no extra network fetch on ordinary refresh. No paid service.
- [ ] Verify the location-specific History page and calendar date picker ±14 days, with historical/forecast seam, unsaved locations, and unavailable dates. Optional later: tap historical day for hourly details; wet-day count/prevailing wind, NOAA normals or higher-resolution monthly data if useful.

## Other features

- [ ] **NWS station overlay.** Optional official station pins with current measured temperatures, station name, source and timestamp; mark stale/missing data, cache visible-area requests. Tapping a pin uses coordinates for the forecast; tapping arbitrary points still works.
- [ ] **Tides integration.** Coastal tide card or detail page using the existing tides app and NOAA data where available. Display local time, tide station, distance and high/low times; omit inland.

## Design principles

Fast everyday summaries with detail on demand. Forecasts work for any selected geographic point, including mountains and campsites, without requiring a station. Optional map layers and historical data should not slow down the default view. No required paid API, website or custom server. Preserve readable map data attribution.
