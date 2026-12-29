# Rainshine improvements backlog

Working design list for improving the Breezy-based Android app after the first forecast-map preview has been tested. Items here are proposals, not implemented features. Keep this document current as the design evolves.

## UI and navigation

- [ ] **Simplify the wind card.** Drop the separate nighttime wind-speed row on the conditions card; keep the primary wind speed easy to read. Confirm which daily/conditions visualization is meant when reviewing the screen; do not remove useful gust or hourly detail by accident.
- [ ] **Consider a map in Add Favorite Location.** Explore a map section within the favorite-location flow, so that adding a place by map and adding one by search are both natural options. This is an open design decision; the prototype currently exposes the map from the main forecast toolbar.
- [ ] **Inline search on Favorites.** Put the search bar directly on the favorites/location-list page rather than requiring an extra plus-button screen. Start searching automatically after a short debounce as the user types; cancel or discard outdated requests and keep results responsive. Preserve the ability to select and save a result, and handle loading, no results, and errors clearly.

## Weather source behavior

- [ ] **Make provider selection automatic by default.** Remove the need to choose a custom forecast source for each location when jumping to or adding a place. Use the user's app-wide default forecast source, or a sensible location-based automatic selection. If the preferred source cannot serve the location, fall back transparently to a supported source. Decide whether source overrides remain available in advanced settings; they should not interrupt routine location selection.

## Before routine use

- [ ] Test the existing preview on the phone: map opens, selected coordinates are preserved, a destination forecast loads from a keyless provider, and the original Breezy app remains unaffected.
- [ ] Establish a stable private APK signing key and verify in-place updates preserve favorites/settings before moving beyond disposable previews.

## Design principles

Fast, intuitive everyday summaries with details available when wanted. A forecast is for a selected geographic point, including mountain and campsite locations, not necessarily a physical weather station. No required paid API, website, or custom server for this scope.
