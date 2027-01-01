// Lightweight interaction test for the bundled picker, without network or a browser.
const assert = require('node:assert/strict');
const fs = require('node:fs');
const html = fs.readFileSync('app/src/main/assets/rainshine-map.html','utf8');
const scripts = [...html.matchAll(/<script>([\s\S]*?)<\/script>/g)].map(m=>m[1]);
assert.equal(scripts.length, 2);
new Function(scripts[0]); // bundled Leaflet parses
const source = scripts[1].replace('__RAINSHINE_LAT__','37.6').replace('__RAINSHINE_LON__','-122.4').replace('__RAINSHINE_HAS_INITIAL__','true');
const elements = Object.fromEntries(['layers','tileError','cancel'].map(id=>[id,{style:{}}]));
function element(tag){return {tag,style:{},children:[],attributes:{},appendChild(child){this.children.push(child)},setAttribute(key,value){this.attributes[key]=value}}}
let click,tile,latlon,popupLat,popupContent,popupOptions,options,attributionPrefix,pending=[];
const map={setView(){return this},hasLayer(l){return l===tile},removeLayer(){tile=null},on(event,cb){assert.equal(event,'click');click=cb},attributionControl:{setPrefix(v){attributionPrefix=v}}};
const L={
 map:(id,opts)=>{options=opts;return map},
 tileLayer:(url,opts)=>({url,opts,on(){return this},addTo(){tile=this;return this}}),
 circleMarker:(arr)=>({addTo(){latlon=arr;return this},setLatLng(a){latlon=a}}),
 popup:(opts)=>({options:(popupOptions=opts),setContent(c){popupContent=c;return this},setLatLng(p){popupLat=p;return this},openOn(){return this}}),
 DomEvent:{disableClickPropagation(){}}
};
const location={href:''};
const fetch=(url)=>{pending.push(url);throw new Error('Unexpected fetch')};
const css={};
const document={getElementById:id=>elements[id],createElement:element,documentElement:{style:{setProperty:(k,v)=>{css[k]=v}}}};
const window={devicePixelRatio:3};
const savedLayer = {};
const storage={getItem:key=>savedLayer[key]??null,setItem:(key,value)=>{savedLayer[key]=value}};
const execute=new Function('L','document','location','fetch','AbortController','localStorage','window',source);
execute(L,document,location,fetch,AbortController,storage,window);
window.setRainshineTopInset(90,72,36);
assert.equal(css['--rainshine-bottom-inset'],'24px');
assert.equal(css['--rainshine-credit-inset'],'12px');
assert.deepEqual(popupOptions.autoPanPaddingBottomRight,[16,64]);
assert.equal(css['--rainshine-top-inset'],'30px');
assert.deepEqual(popupOptions.autoPanPaddingTopLeft,[16,100]);
window.setRainshineTopInset(0);
assert.equal(css['--rainshine-top-inset'],'0px');
assert.deepEqual(popupOptions.autoPanPaddingTopLeft,[16,70]);
assert.equal(options.zoomControl,false);
assert.equal(attributionPrefix,false,'Remove redundant library link only');
assert.match(tile.opts.attribution,/OpenStreetMap<\/a>/);
assert.match(html,/\.leaflet-bottom\{bottom:var\(--rainshine-credit-inset\)\}/);
assert.equal(pending.length,0,'No network request before selecting a point');
assert.match(tile.url,/openstreetmap/);
elements.layers.onclick();assert.match(tile.url,/USGSTopo/);
assert.equal(savedLayer['rainshine.map.layer'],'topo');
execute(L,document,location,fetch,AbortController,storage,window);
assert.match(tile.url,/USGSTopo/,'Map style is remembered');
click({latlng:{lat:37.75432,lng:-119.59321}});
assert.equal(pending.length,0,'Selecting a point should not fetch elevation');
assert.equal(popupLat[0],37.75432);
assert.equal(latlon[0],37.75432);
assert.equal(popupContent.textContent,'View');
assert.equal(popupContent.children[0].className,'use-chevron');
popupContent.onclick();
assert.equal(location.href,'rainshine://select?latitude=37.754320&longitude=-119.593210');
click({latlng:{lat:40,lng:240}});
assert.equal(latlon[1],-120,'Wrap longitude');
assert.equal(popupLat[1],-120);
popupContent.onclick();
assert.equal(location.href,'rainshine://select?latitude=40.000000&longitude=-120.000000');
elements.cancel.onclick();
assert.equal(location.href,'rainshine://cancel');
console.log('Map smoke test passed');

// Verify native vector route and fallback wiring; Android compilation/rendering is tested separately.
const native = fs.readFileSync('app/src/main/kotlin/org/breezyweather/ui/map/ForecastMapPanel.kt','utf8');
const standalone = fs.readFileSync('app/src/main/kotlin/org/breezyweather/ui/map/ForecastMapActivity.kt','utf8');
const mainActivity = fs.readFileSync('app/src/main/kotlin/org/breezyweather/ui/main/MainActivity.kt','utf8');
const manifest = fs.readFileSync('app/src/main/AndroidManifest.xml','utf8');
const topoStyle = JSON.parse(fs.readFileSync('app/src/main/assets/rainshine-topo-style.json','utf8'));
assert.equal(native.includes('/v1/elevation'),false);
assert.equal(html.includes('/v1/elevation'),false);
assert.match(native,/https:\/\/tiles\.openfreemap\.org\/styles\/liberty/);
assert.match(native,/setPrefetchZoomDelta\(0\)/);
assert.match(native,/creditInset = cutoutBottom/);
assert.match(native,/© OpenMapTiles · OpenStreetMap/);
assert.match(native,/Gravity\.BOTTOM or Gravity\.END/);
assert.match(native,/getCurrentLocation\(manager, provider, signal/);
assert.match(standalone,/FLAG_ACTIVITY_FORWARD_RESULT/);
assert.match(native,/textureMode\(embedded \|\| liveBackdrop\)/);
assert.match(native,/use = pill[\s\S]*?setTextColor\(Color\.BLACK\)[\s\S]*?rounded\(Color\.WHITE, 24\)[\s\S]*?ic_rainshine_chevron_right[\s\S]*?setCompoundDrawablesRelative/);
assert.match(html,/\.use-point\{[^}]*background:#fff;color:#000/);
assert.match(html,/\.use-chevron\{[^}]*height:1\.12em/);
assert.match(mainActivity,/previewForecastLayer/);
assert.match(mainActivity,/embedded = true/);
assert.match(native,/WeatherLayerPanel\(/);
assert.match(mainActivity,/ensureEmbeddedMap\(\)\.setWeatherLayerShown\(true\)/);
assert.match(mainActivity,/allowStart = !map\.isWeatherControlAt/);
assert.match(mainActivity,/postDelayed\(preloadMap, 250\)/);
assert.match(mainActivity,/fun parkEmbeddedMap\(\)[\s\S]*?view\.translationZ = -1f[\s\S]*?view\.visibility = View\.VISIBLE/);
assert.match(mainActivity,/fun prepareForecastLayer[\s\S]*?view\.translationZ = 0f[\s\S]*?ensureEmbeddedMap\(\)/);
assert.match(mainActivity,/fun hideLayerImmediately[\s\S]*?parkEmbeddedMap\(\)/);
assert.match(manifest,/\.ui\.map\.RasterForecastMapActivity/);
assert.equal(manifest.includes('ACCESS_BACKGROUND_LOCATION'),false);
assert.equal(topoStyle.sources.topo.type,'raster');
assert.match(topoStyle.sources.topo.tiles[0],/USGSTopo/);
console.log('Native map source wiring checks passed (not device rendering)');

const mainVm = fs.readFileSync('app/src/main/kotlin/org/breezyweather/ui/main/MainActivityViewModel.kt','utf8');
const management = fs.readFileSync('app/src/main/kotlin/org/breezyweather/ui/main/fragments/ManagementFragment.kt','utf8');
const refresh = fs.readFileSync('app/src/main/kotlin/org/breezyweather/sources/RefreshHelper.kt','utf8');
const forecastLayout = fs.readFileSync('app/src/main/res/layout/rainshine_forecast_actions.xml','utf8');
for (const path of ['app/src/main/res/layout/fragment_home.xml', 'app/src/main/res/layout-w640dp/fragment_home.xml']) {
    const layout = fs.readFileSync(path,'utf8');
    assert.match(layout, /layout="@layout\/rainshine_forecast_actions"/);
    assert.match(layout, /app:navigationIcon="@drawable\/ic_list"/);
}
assert.match(management,/LaunchedEffect\(chosenResult\)[\s\S]*?viewModel\.previewSearchLocation\(location\)/);
assert.match(mainVm,/fun previewSearchLocation\(location: Location\)[\s\S]*?openForecastPreview\(location\)/);
assert.equal((mainActivity.match(/viewModel\.previewMapLocation\(this, latitude, longitude\)/g)||[]).length,2);
assert.match(mainActivity,/ACTION_VIEW -> \{[\s\S]*?viewModel\.askToAddLocation\(/);
assert.match(mainVm,/fun askToAddLocation\([\s\S]*?addLocation\(location\)/);
const mapPreview = mainVm.slice(mainVm.indexOf('    fun previewMapLocation('), mainVm.indexOf('    // For non-NWS sources'));
assert.match(mapPreview,/_mapForecastOpening\.value = true[\s\S]*?resolveForecastPoint/);
assert.match(mapPreview,/openForecastPreview\(preview\)[\s\S]*?finally \{\s*_mapForecastOpening\.value = false/);
const home = fs.readFileSync('app/src/main/kotlin/org/breezyweather/ui/main/fragments/HomeFragment.kt','utf8');
assert.match(home,/combine\(viewModel\.currentLocation, viewModel\.forecastOpening\)[\s\S]*?current\?\.location\.takeUnless \{ opening \}/);
assert.match(home,/combine\(viewModel\.loading, viewModel\.forecastOpening\)/);
assert.match(mainVm,/val forecastOpening = combine\(_mapForecastOpening, relocating\)/);
assert.match(mainVm,/if \(location\.isCurrentPosition && locationPositionErrors\.isEmpty\(\)[\s\S]*?onRelocating\(\)[\s\S]*?refreshHelper\.getLocation\(/);
assert.match(mainVm,/if \(ignoreCaching\) requestedLocation = requestedLocation\.copy\(weather = null\)/);
assert.equal(/addLocation\(|appendFavorite\(/.test(mapPreview),false,'Opening a map point should only preview it');
assert.match(mainVm,/fun requestPreviewWeather[\s\S]*?persist = false/);
assert.match(refresh,/if \(persist\) \{\s*locationRepository\.insertParameters[\s\S]*?weatherRepository\.insert/);
assert.match(mainVm,/fun toggleCurrentFavorite[\s\S]*?if \(match is FavoriteMatch\.Nearby\) \{[\s\S]*?return@withLock[\s\S]*?val existing = \(match as\? FavoriteMatch\.Exact\)\?\.location[\s\S]*?locationRepository\.delete\(existing\.formattedId\)[\s\S]*?locationRepository\.appendFavorite/);
assert.deepEqual(
    [...forecastLayout.matchAll(/android:id="@\+id\/(action_[^"]+)"/g)].map(([, id]) => id),
    ['action_current_forecast_location', 'action_rainshine_favorite', 'action_rainshine_history', 'action_forecast_map']
);
assert.match(home,/binding\.toolbar\.setNavigationOnClickListener\s*\{\s*callback\?\.onManageIconClicked\(\)/);
assert.match(home,/binding\.forecastActions\.actionCurrentForecastLocation\.setOnClickListener\s*\{\s*viewModel\.jumpToCurrentLocation/);
assert.match(mainVm,/fun jumpToCurrentLocation[\s\S]*?it\.isCurrentPosition[\s\S]*?setLocation\(current\.formattedId\)[\s\S]*?addCurrentLocation\(context\)/);
console.log('Search/favorite source wiring passed (not device interaction)');

const panel = fs.readFileSync('app/src/main/kotlin/org/breezyweather/ui/map/WeatherLayerPanel.kt','utf8');
const catalog = fs.readFileSync('app/src/main/kotlin/org/breezyweather/ui/map/WeatherLayerCatalog.kt','utf8');
assert.equal(native.includes('snapshot {'),false,'No delayed map screenshot for the panels');
const backdrop = fs.readFileSync('app/src/main/kotlin/org/breezyweather/ui/map/WeatherMapBackdrop.kt','utf8');
assert.equal((panel.match(/background = panelBackground\(this\)/g)||[]).length,2);
assert.match(panel,/val tint = \(MAP_CONTROL_COLOR and 0x00ffffff\) or 0xbb000000\.toInt\(\)/);
assert.match(native,/rounded\(MAP_CONTROL_COLOR, 24\)/);
assert.match(panel,/rasterResampling\("linear"\)/);
assert.match(native,/backdropBackground = panelBackground/);
assert.match(backdrop,/RenderEffect\.createBlurEffect/);
assert.match(backdrop,/drawRenderNode\(mapContent\)/);
assert.equal(backdrop.includes('Bitmap'),false,'The map backdrop stays in the hardware drawing pipeline');
assert.match(panel,/setImageResource\(R\.drawable\.ic_rainshine_jump_to_now\)/);
assert.match(panel,/nowButton\.background = InsetDrawable\(chipBackground\(followNow\), dp\(6\)\)/);
assert.match(panel,/sliderRow\.addView\(nowButton, LinearLayout\.LayoutParams\(dp\(48\), dp\(48\)\)\)/);
assert.match(panel,/ruler\.showFrames\(frames\.map \{ it\.timelineMillis \}, frameIndex\)/);
assert.match(native,/TileOperation\.EndParse -> weatherLayers\?\.onTileData/);
assert.match(native,/OnDidFinishRenderingFrameListener \{ fully, _, _ ->/);
assert.match(panel,/fully && buffer\.tileDataSeen/);
assert.match(panel,/layer\.setProperties\(rasterOpacity\(buffer\.frame\.opacity\)\)\s*removeBuffer\(ready, displayed\)/);
assert.match(panel,/if \(pending != null\) return/);
assert.match(panel,/rasterOpacity\(if \(displayed == null\) frame\.opacity else 0\.005f\)/);
assert.match(panel,/discardPending\(ready\)\s*if \(frames\.getOrNull\(frameIndex\)\?\.tileUrl != frame\.tileUrl\)/);
assert.match(catalog,/digital\.weather\.gov\/ndfd\.conus\/wms/);
assert.match(catalog,/GEOMET_TEMPERATURE = "GDPS_15km_AirTemp_2m"/);
assert.match(catalog,/val exact = ndfdLayerFromText\(xml, overlay\)/);
assert.equal(/WeatherOverlay\.WIND|windspd\.gridbarbs/.test(catalog + panel),false,'Forecast wind is absent from the map');
assert.match(catalog,/ndfdForecastFrames\(catalog, overlay, now\)/);
assert.match(catalog,/INTERPOLATION=TRUE/);
assert.equal(/CloudGIS|get_issuancetimes\.php/.test(catalog),false,'No broken temperature fallback requests');
console.log('Double-buffer weather overlays and bounded metadata fallback wiring checked (not device rendering)');
