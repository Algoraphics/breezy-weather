# Rainshine

A personal, modified Android fork of [Breezy Weather](https://github.com/breezy-weather/breezy-weather), under the original GNU LGPL 3.0 license. Not affiliated with or endorsed by the Breezy project.

## First preview
- Independent Android app identity; keep Breezy installed alongside it.
- Forecast map button on the main toolbar. Tap a location; optionally view terrain elevation; select **Use point**. The map and text-search flows add locations directly using the app-wide default forecast source (or a compatible automatic preset). The chosen coordinates are preserved, rather than snapped to a city.
- OpenStreetMap street map by default, with remembered street/topo preference and a USGS National Map topo toggle. Open-Meteo supplies elevation estimates; forecasts remain Breezy's existing weather sources.
- NWS (US), Open-Meteo (worldwide) and MET Norway (worldwide) are available without bundled commercial API credentials. Bring your own provider credentials through settings if desired, subject to provider terms.
- Experimental APK, not yet a substitute for official mountain weather advisories.

## Backlog
See [Rainshine improvements backlog](RAINSHINE-TODO.md) for proposed UI and source-selection changes.

## Install / build
Use an APK from [releases](https://github.com/Algoraphics/breezy-weather/releases) once the preview workflow succeeds. Run `./gradlew assembleBasicDebug` without `-Pbreezy`. The first preview signed with the permanent key requires uninstalling the previously installed Rainshine preview. Later previews signed with that key can update in place. Leave the original Breezy app installed.

## Privacy and attribution
This fork uses the original [Breezy privacy policy](PRIVACY.md) with the added map feature: map tiles request the displayed map region from USGS or OpenStreetMap, and tapping a point requests elevation for that coordinate from Open-Meteo. Confirming a point sends coordinates to the selected forecast provider. No new account, analytics, or server is needed. Leaflet is bundled under its BSD 2-Clause license (see app assets). Map data attribution is displayed in the map; OpenStreetMap data © OpenStreetMap contributors ([copyright](https://www.openstreetmap.org/copyright)); USGS National Map public-domain data; Open-Meteo elevation credited in the map.


## Preview signing

Keep a backed-up PKCS#12 keystore with the alias `rainshine`. Published previews on `main` require the GitHub Actions repository secrets `RAINSHINE_KEYSTORE_BASE64` (the base64-encoded keystore) and `RAINSHINE_KEYSTORE_PASSWORD`. The release notes show the public signing certificate's SHA-256 fingerprint. Keep the same key for future updates.
