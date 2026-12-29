# Rainshine improvements backlog

Prioritized design list for Rainshine, a personal Android fork of Breezy Weather. The smaller signed preview installed successfully on Ethan's phone on December 29, 2026. Checked items are implemented in a preview; physical-device verification is noted separately. Remaining items are proposed changes. Keep the list updated as we test and iterate.

## 1. Quick fixes and polish

Preview 2 compiled, passed the map smoke test, signature verification and Android 15 emulator installation alongside stock Breezy. [Download the updated APKs](https://github.com/Algoraphics/breezy-weather/releases/tag/rainshine-preview-250ac60757-52621200752). Use the ARM64 variant for most modern phones. Verify actual map insets, source selection and wind UI on the phone before treating these changes as fully accepted.

- [x] **Fix map screen insets.** *(Implemented in preview 2; verify on Ethan's phone.)* The top and bottom map controls overlap Android's status/navigation bars. Respect system bar and gesture-navigation insets (including landscape); keep all buttons fully visible and tappable. Test on the user's actual phone.
- [x] **Simplify the wind card.** *(Implemented in preview 2; verify on Ethan's phone.)* Drop the separate nighttime wind-speed row on the conditions card; keep the primary wind speed easy to read. Confirm which daily/conditions visualization is meant when reviewing the screen; preserve useful gust and hourly detail.
- [x] **Handle unconfigured forecast providers.** *(Implemented in preview 2; verify on Ethan's phone.)* AccuWeather complains about its missing API key in the fork. Do not attempt to use upstream's credentials. Default to a usable keyless provider (NWS in the US or Open-Meteo worldwide, subject to availability); don't select unconfigured keyed sources automatically. Keep optional self-configured keys accessible in settings and show clear fallback/source attribution.
- [x] **Make the road map the lightweight starting view.** *(Implemented in preview 2; verify on Ethan's phone.)* Start with the existing OpenStreetMap street layer, with topo a deliberate toggle. Remember the preference and cache normally permitted, previously viewed tiles; request only visible tiles and avoid prefetching or loading optional overlays until enabled. Measure actual network use rather than assuming street tiles are always smaller. Provide a clear error or coordinate-entry fallback for poor connectivity.

- [ ] **Correct the launcher app label.** The Android home-screen icon is still labeled “Weather”. Set the launcher activity label to exactly “Rainshine weather”, without changing the stable package ID or confusing it with the original Breezy installation.

## 2. Everyday location-flow improvements

- [x] **Make provider selection automatic by default.** *(Implemented in preview 2; verify on Ethan's phone.)* No custom forecast source dialog every time a location is added or visited. Use an app-wide preference or sensible location-based automatic choice; fall back transparently when the preferred source cannot serve a point. Decide whether per-location overrides remain available in advanced settings.
- [ ] **Debounced search as you type.** Start searching automatically after a short debounce, cancel or discard outdated results, handle loading/no results/errors clearly, and make selections responsive. Avoid unnecessary network calls.
- [ ] **Inline search on Favorites.** Put the search bar directly on the favorites/location-list page rather than behind a plus-button screen.
- [ ] **Consider a map section in the Favorites/add-location flow.** Explore a single natural place to search by name, select an arbitrary point on a map, or select an existing favorite. The current map toolbar button works as an entry point; don't duplicate awkward location-add paths. Discuss layout before committing.
## 3. Bigger features: historical context and specialized data

- [ ] **NWS station map overlay with current temperatures.** Add official NWS station pins as optional map context, like Weather Underground's current-temperature labels. Tap a pin to use its coordinates for the forecast; still allow tapping anywhere on the map. A station may be at an airport or away from the city center, so label the place/station and show actual measured temperature, units, source, timestamp and stale/missing state. Fetch nearby/visible stations and readings at appropriate zoom levels, with caching and limits; don't require private station networks, keys or a dense network to use the forecast map. Offer city/place labels or location search independently of station coverage.

- [ ] **Past weather / historical timeline.** Let the user go backward from the current forecast to review historical conditions at the selected point (confirm whether “reverse the weather conditions” means a scrollable past timeline or something else). Distinguish observed station history from gridded/reanalysis estimates, display date/time and provenance, fetch on demand, and avoid presenting old forecasts as measurements.
- [ ] **Annual averages card.** Show a concise annual climate-average/normals summary for the place, with a tap-through to month-by-month details such as typical highs/lows and precipitation. Clearly label the averaging period and distinguish long-term climatology from recent history and current forecasts. Reuse existing Breezy normals support where practical.
- [ ] **Incorporate tides.** Explore a context-sensitive coastal tides card or dedicated detail view using Ethan's existing tides-app workflow and NOAA tide data where available. Preserve existing useful tides features; show local time, tide station, distance from selected forecast point, and relevant high/low times. No tides card for inland locations by default. Decide how much of the separate tides app to integrate rather than duplicating everything.

## 4. Larger experience redesign and optional map layers

- [ ] **Map controls and rotation.** Put a recenter/current-location button and compass in the bottom-right map control area; support deliberate two-finger map rotation during panning, reset north-up with the compass, preserve pinch zoom, and avoid interfering with Android navigation and accessibility. Assess Leaflet rotation support or a native map renderer before implementing.

- [ ] **Gesture-first navigation (design discussion).** Consider swiping left/right from the main weather view to reveal the map/favorites panels instead of switching saved locations. Still provide visible map/favorites affordances for discoverability, accessibility and non-gesture use. Preserve normal vertical scrolling, respect Android system edge/back gestures, and avoid conflicts with horizontal chart gestures. Prototype transitions and decide which side opens which panel before changing default navigation.
- [ ] **Weather map layers (design discussion).** Keep the base map useful and fast by default. Start with an optional observed precipitation/radar layer; provide a legend, timestamp and obvious on/off toggle. Fetch only when visible/enabled, keep the forecast-point picker responsive, and only animate if intentionally requested. Add forecast precipitation as a separately labeled layer later if useful; never confuse predicted rain with observed radar. Consider wind/temperature or other overlays only after the first layer proves useful. Identify genuinely free/keyless sources, data constraints, coverage and caching requirements before implementation.

## Delivery / routine use

- [x] First signed preview installed on Ethan's phone (December 29, 2026). Validate live forecast source and exact-coordinate behavior during testing; app-wide default and missing-key handling remain follow-up work.
- [ ] Establish a stable private APK signing key after Ethan returns home (temporary signing accepted during testing) and verify in-place updates preserve favorites/settings before relying on it routinely. Continue publishing smaller ARM64 and universal variants where appropriate.

## Design principles

Fast, intuitive everyday summaries with details available when wanted. A forecast is for a selected geographic point, including mountain and campsite locations, not necessarily a physical weather station. Observations and history are optional context, not a prerequisite for point forecasts. Keep the simple base view fast; map layers and additional data are opt-in. No required paid API, website, or custom server for this scope.
