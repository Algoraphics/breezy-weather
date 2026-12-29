# Rainshine

A personal, modified Android fork of [Breezy Weather](https://github.com/breezy-weather/breezy-weather), under the original GNU LGPL 3.0 license. Not affiliated with or endorsed by the Breezy project.

## First preview
- Independent Android app identity; keep Breezy installed alongside it.
- Forecast map button on the main toolbar. Tap a location; optionally view terrain elevation; select **Use point**. The existing add-location flow offers available forecasts. The chosen coordinates are preserved, rather than snapped to a city.
- USGS National Map topo and OpenStreetMap street maps. Open-Meteo supplies elevation estimates; forecasts remain Breezy's existing weather sources.
- NWS (US), Open-Meteo (worldwide) and MET Norway (worldwide) are available without bundled commercial API credentials. Bring your own provider credentials through settings if desired, subject to provider terms.
- Experimental APK, not yet a substitute for official mountain weather advisories.

## Backlog
See [Rainshine improvements backlog](RAINSHINE-TODO.md) for proposed UI and source-selection changes.

## Install / build
Use an APK from [releases](https://github.com/Algoraphics/breezy-weather/releases) once the preview workflow succeeds. Run `./gradlew assembleBasicDebug` without `-Pbreezy`. Preview debug builds may need to be uninstalled to replace builds signed with a different debug key. We will establish a stable release signing key before routine updates.

## Privacy and attribution
This fork uses the original [Breezy privacy policy](PRIVACY.md) with the added map feature: map tiles request the displayed map region from USGS or OpenStreetMap, and tapping a point requests elevation for that coordinate from Open-Meteo. Confirming a point sends coordinates to the selected forecast provider. No new account, analytics, or server is needed. Leaflet is bundled under its BSD 2-Clause license (see app assets). Map data attribution is displayed in the map; OpenStreetMap data © OpenStreetMap contributors ([copyright](https://www.openstreetmap.org/copyright)); USGS National Map public-domain data; Open-Meteo elevation credited in the map.
