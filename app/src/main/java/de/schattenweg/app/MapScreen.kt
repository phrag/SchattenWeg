package de.schattenweg.app

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.graphics.RectF
import android.net.Uri
import android.provider.Settings
import android.text.InputType
import android.util.Log
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.PlatformTextInputInterceptor
import androidx.compose.ui.platform.PlatformTextInputMethodRequest
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.Layer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonSource
import uniffi.schattenweg_core.AiZone
import uniffi.schattenweg_core.Camera
import uniffi.schattenweg_core.CameraKind
import uniffi.schattenweg_core.CoverageShape
import uniffi.schattenweg_core.LatLon
import uniffi.schattenweg_core.Place
import uniffi.schattenweg_core.PlaceKind
import uniffi.schattenweg_core.ZoneStatus
import uniffi.schattenweg_core.aiZones
import uniffi.schattenweg_core.aiZonesAsOf
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import org.maplibre.android.geometry.LatLng as MlLatLng

/**
 * The toggleable layer groups and the style-layer ids each owns. Camera dots
 * and coverage are our own overlay layers; labels and buildings are the
 * basemap's, named to match style_template.json. Keep these in sync with the
 * style. Every group starts on; [BUILDINGS_3D] only shows while [BUILDINGS] is
 * on too.
 */
private enum class LayerGroup(val label: String, val ids: List<String>) {
    CAMERAS("Cameras", listOf("sw-camera-dots")),
    COVERAGE("Camera coverage", listOf("sw-camera-coverage-fill")),
    AI_COVERAGE("AI camera coverage", listOf(AI_COVERAGE_FILL)),
    AI_ZONES("AI-monitored zones", listOf(AI_ZONE_FILL, AI_ZONE_LINE)),
    LABELS("Labels", listOf("label-street", "label-transit", "label-place")),
    BUILDINGS(
        "Buildings & landuse",
        listOf("building", "landuse-residential", "landcover", "park"),
    ),
    BUILDINGS_3D("3D buildings", listOf(BUILDING_3D_LAYER)),
}

/** The basemap's extruded-building layer (see style_template.json). */
private const val BUILDING_3D_LAYER = "building-3d"

/**
 * Camera tilt, in degrees, when 3D buildings are on: the map opens at this tilt
 * (3D is on by default) and switching the layer off levels it again.
 */
private const val TILT_3D_DEG = 50.0

private const val CAMERA_SOURCE = "sw-cameras"
private const val COVERAGE_SOURCE = "sw-camera-coverage"

/** Coverage of the cameras tagged as running AI analysis: violet like their dots. */
private const val AI_COVERAGE_SOURCE = "sw-ai-camera-coverage"
private const val AI_COVERAGE_FILL = "sw-ai-camera-coverage-fill"

/** Layer id, needed to hit-test taps against the camera dots. */
private const val CAMERA_LAYER = "sw-camera-dots"
private const val ROUTE_SOURCE = "sw-route"

/**
 * Police AI-video zones. Static data, so it is handed to the source at
 * style-load time rather than pushed from a LaunchedEffect.
 */
private const val AI_ZONE_SOURCE = "sw-ai-zones"
private const val AI_ZONE_FILL = "sw-ai-zones-fill"
private const val AI_ZONE_LINE = "sw-ai-zones-line"

/**
 * The zones come from the Rust core -- the same table its exposure pass scores
 * routes against -- so what is drawn cannot disagree with what is avoided.
 * Lazy: the native library loads on first use, not at class init.
 */
private val AI_ZONES: List<AiZone> by lazy { aiZones() }

private fun ZoneStatus.label() = when (this) {
    ZoneStatus.COMMISSIONING -> "Being set up"
    ZoneStatus.PLANNED -> "Planned"
}
private const val ENDPOINT_SOURCE = "sw-endpoints"

/** The user's own GPS position (dot + accuracy circle), drawn on top of everything. */
private const val POSITION_SOURCE = "sw-position"
private const val POSITION_ACCURACY_SOURCE = "sw-position-accuracy"

/** Zoom the map uses when centring on the user, unless already closer. */
private const val POSITION_ZOOM = 16.0

/** Berlin, Alexanderplatz — where the map opens. */
private val BERLIN = LatLng(52.5216, 13.4127)

/** Where the map opens: the Kottbusser Tor AI-video zone (centre matches `zones.rs`). */
private val KOTTBUSSER_TOR = LatLng(52.4990, 13.4178)

/** Opening zoom: the 150 m zone circle fills the view. */
private const val START_ZOOM = 16.0

/** Where the in-app credit points: the project on GitHub. */
private const val PROJECT_URL = "https://github.com/phrag/SchattenWeg"

/**
 * Direct download of the newest APK from the rolling "latest" release (rebuilt
 * on every push to main — see release.yml). The asset name is fixed by
 * release.yml; if it changes, change this with it. It is opened in the system
 * browser or downloader, so the app itself still makes no network request.
 */
private const val LATEST_APK_URL =
    "https://github.com/phrag/SchattenWeg/releases/download/latest/schattenweg-latest.apk"

/** Where users report bugs and wrong data, linked from the About section. */
private const val ISSUES_URL = "https://github.com/phrag/SchattenWeg/issues"

/** The renderer, credited in the About section (its on-map badge is disabled). */
private const val MAPLIBRE_URL = "https://maplibre.org/"

/** OSM's copyright/licence page — the ODbL attribution link. */
private const val OSM_COPYRIGHT_URL = "https://www.openstreetmap.org/copyright"

/** The OpenMapTiles schema (CC-BY) the basemap is generated from. */
private const val OPENMAPTILES_URL = "https://openmaptiles.org/"

/** Bundled-dependency licences (MapLibre, Noto, JNA, …), kept in the repo. */
private const val THIRD_PARTY_LICENSES_URL =
    "https://github.com/phrag/SchattenWeg/blob/main/THIRD_PARTY_LICENSES.md"

/**
 * The one screen: a full-bleed offline map with the camera layer, the planned
 * route, and the paranoia slider pinned to the bottom.
 *
 * Tap once to drop a start, twice to plan; a third tap starts over.
 * Long-press a camera to see its details, or empty map to undo the last
 * dropped point (single taps always route).
 */
@Composable
fun MapScreen(viewModel: RouteViewModel = viewModel()) {
    val context = LocalContext.current
    // Shown in the About section. Read from the installed package so it always
    // matches the actual APK; null (and so hidden) only if the lookup fails.
    val appVersion = remember(context) {
        runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull()
    }
    // How fresh the bundled OpenStreetMap data is, for the About section; null
    // (and so hidden) when the build bundles no data.
    val dataDate = remember(context) { MapAssets.snapshotDate(context) }
    val state by viewModel.state.collectAsState()
    val level by viewModel.level.collectAsState()
    val cameras by viewModel.cameras.collectAsState()
    val coverage by viewModel.coverage.collectAsState()
    val route by viewModel.route.collectAsState()
    val start by viewModel.start.collectAsState()
    val end by viewModel.end.collectAsState()

    val mapAssets by viewModel.mapAssets.collectAsState()
    val searchQuery by viewModel.searchQuery.collectAsState()
    val searchResults by viewModel.searchResults.collectAsState()
    val basemapReady by viewModel.basemapReady.collectAsState()
    val location by viewModel.location.collectAsState()
    val mapView = remember {
        MapLibre.getInstance(context)
        MapView(context)
    }
    // Held so the zoom buttons can drive the camera. The click listener below
    // is registered once, so selection is kept in a MutableState it can write
    // to rather than a value it would capture stale.
    val mapRef = remember { mutableStateOf<MapLibreMap?>(null) }
    val selectedCameraId = remember { mutableStateOf<Long?>(null) }
    val selectedZoneId = remember { mutableStateOf<String?>(null) }
    val layersOn: SnapshotStateMap<LayerGroup, Boolean> = remember {
        mutableStateMapOf(*LayerGroup.entries.map { it to true }.toTypedArray())
    }
    val panelOpen = remember { mutableStateOf(false) }
    // The full-screen open-source-licences view (BSD/OFL texts bundled offline).
    val licensesOpen = remember { mutableStateOf(false) }
    // The avoidance panel starts open (so the honesty notes are seen) but can
    // be slid shut to uncover the map.
    val panelCollapsed = remember { mutableStateOf(false) }

    // MapView is a plain Android view with its own lifecycle contract; forward
    // the host lifecycle to it or the renderer leaks.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_CREATE -> mapView.onCreate(null)

                Lifecycle.Event.ON_START -> mapView.onStart()

                Lifecycle.Event.ON_RESUME -> mapView.onResume()

                Lifecycle.Event.ON_PAUSE -> mapView.onPause()

                Lifecycle.Event.ON_STOP -> {
                    mapView.onStop()
                    // A GPS request never outlives the screen being visible.
                    viewModel.cancelLocate()
                }

                // ON_DESTROY is deliberately not handled here: onDispose below
                // owns teardown, so onDestroy is called exactly once.
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            mapView.onDestroy()
        }
    }

    val selectedCamera = cameras.firstOrNull { it.osmId == selectedCameraId.value }
    val selectedZone = AI_ZONES.firstOrNull { it.id == selectedZoneId.value }

    Box(Modifier.fillMaxSize()) {
        // The style can only be built once provisioning has told us whether
        // offline tiles exist, so it is applied here rather than in factory().
        LaunchedEffect(basemapReady, mapAssets) {
            if (!basemapReady) return@LaunchedEffect
            // Captured into a local: delegated properties do not smart-cast.
            val assets = mapAssets
            val tiles = assets?.pmtiles
            if (tiles == null) {
                Log.w(
                    TAG,
                    "No basemap bundled: rendering cameras and routes " +
                        "on a plain background. Run scripts/build_map_assets.sh.",
                )
            } else {
                Log.i(
                    TAG,
                    "Basemap: ${tiles.absolutePath} (${tiles.length()} bytes), " +
                        "glyphs: ${assets.glyphsDir?.name ?: "none"}",
                )
            }
            val styleJson = MapAssets.styleJson(
                context,
                assets ?: MapAssets.Provisioned(
                    routingPbf = null,
                    routingCache = null,
                    pmtiles = null,
                    glyphsDir = null,
                ),
            )
            mapView.getMapAsync { map ->
                map.setStyle(Style.Builder().fromJson(styleJson)) { style ->
                    style.addSource(GeoJsonSource(AI_ZONE_SOURCE, aiZonesGeoJson()))
                    style.addSource(GeoJsonSource(COVERAGE_SOURCE, EMPTY_COLLECTION))
                    style.addSource(GeoJsonSource(AI_COVERAGE_SOURCE, EMPTY_COLLECTION))
                    style.addSource(GeoJsonSource(ROUTE_SOURCE, EMPTY_COLLECTION))
                    style.addSource(GeoJsonSource(CAMERA_SOURCE, EMPTY_COLLECTION))
                    style.addSource(GeoJsonSource(ENDPOINT_SOURCE, EMPTY_COLLECTION))
                    style.addSource(GeoJsonSource(POSITION_ACCURACY_SOURCE, EMPTY_COLLECTION))
                    style.addSource(GeoJsonSource(POSITION_SOURCE, EMPTY_COLLECTION))

                    // Where police AI video analysis runs or is announced.
                    // Violet, not the cameras' red, and drawn lowest: it is a
                    // policy zone, not a modelled field of view. The router
                    // does avoid it (see zones.rs), but buildings do not
                    // shield it the way they shield a camera's view. It goes
                    // just under the 3D buildings: a layer drawn after an
                    // extrusion paints over it, which tinted the towers inside
                    // the circle. With no basemap there is no extrusion layer,
                    // so it simply goes on top.
                    fun addUnder3d(layer: Layer) {
                        if (style.getLayer(BUILDING_3D_LAYER) != null) {
                            style.addLayerBelow(layer, BUILDING_3D_LAYER)
                        } else {
                            style.addLayer(layer)
                        }
                    }
                    addUnder3d(
                        FillLayer(AI_ZONE_FILL, AI_ZONE_SOURCE).withProperties(
                            PropertyFactory.fillColor("#b48cf2"),
                            PropertyFactory.fillOpacity(0.14f),
                        ),
                    )
                    addUnder3d(
                        LineLayer(AI_ZONE_LINE, AI_ZONE_SOURCE).withProperties(
                            PropertyFactory.lineColor("#b48cf2"),
                            PropertyFactory.lineWidth(2f),
                            PropertyFactory.lineDasharray(arrayOf(2f, 2f)),
                        ),
                    )
                    // What the router believes each camera sees. Drawn next
                    // so the dots and the route stay on top of it.
                    style.addLayer(
                        FillLayer("sw-camera-coverage-fill", COVERAGE_SOURCE)
                            .withProperties(
                                PropertyFactory.fillColor("#e0575b"),
                                PropertyFactory.fillOpacity(0.16f),
                            )
                            .also { it.minZoom = 14f },
                    )
                    style.addLayer(
                        FillLayer(AI_COVERAGE_FILL, AI_COVERAGE_SOURCE)
                            .withProperties(
                                PropertyFactory.fillColor("#b48cf2"),
                                PropertyFactory.fillOpacity(0.2f),
                            )
                            .also { it.minZoom = 14f },
                    )
                    style.addLayer(
                        LineLayer("sw-route-line", ROUTE_SOURCE).withProperties(
                            PropertyFactory.lineColor("#7fd4a2"),
                            PropertyFactory.lineWidth(5f),
                            PropertyFactory.lineCap("round"),
                            PropertyFactory.lineJoin("round"),
                        ),
                    )
                    style.addLayer(
                        CircleLayer(CAMERA_LAYER, CAMERA_SOURCE).withProperties(
                            PropertyFactory.circleRadius(5f),
                            // Cameras OSM tags as running AI analysis take the
                            // AI-zone violet; scoring treats them like any other.
                            PropertyFactory.circleColor(
                                Expression.switchCase(
                                    Expression.get("ai"),
                                    Expression.literal("#b48cf2"),
                                    Expression.literal("#e0575b"),
                                ),
                            ),
                            PropertyFactory.circleOpacity(0.85f),
                            PropertyFactory.circleStrokeWidth(1f),
                            PropertyFactory.circleStrokeColor("#2a0f11"),
                        ),
                    )
                    style.addLayer(
                        CircleLayer("sw-endpoint-dots", ENDPOINT_SOURCE).withProperties(
                            PropertyFactory.circleRadius(7f),
                            PropertyFactory.circleColor("#f2f4f8"),
                            PropertyFactory.circleStrokeWidth(2f),
                            PropertyFactory.circleStrokeColor("#10141a"),
                        ),
                    )
                    // The user's GPS position: our own layer, not MapLibre's
                    // LocationComponent (which would want its own engine).
                    style.addLayer(
                        FillLayer("sw-position-accuracy", POSITION_ACCURACY_SOURCE)
                            .withProperties(
                                PropertyFactory.fillColor("#4da3ff"),
                                PropertyFactory.fillOpacity(0.15f),
                            ),
                    )
                    style.addLayer(
                        CircleLayer("sw-position-dot", POSITION_SOURCE).withProperties(
                            PropertyFactory.circleRadius(7f),
                            PropertyFactory.circleColor("#4da3ff"),
                            PropertyFactory.circleStrokeWidth(2.5f),
                            PropertyFactory.circleStrokeColor("#f2f4f8"),
                        ),
                    )

                    // The style can finish before factory() has applied the
                    // camera, leaving the target null or at null island. Berlin
                    // is where this map always opens, so ask about it directly
                    // rather than querying the middle of the Atlantic.
                    val centre = map.cameraPosition.target
                        ?.takeIf { it.latitude != 0.0 || it.longitude != 0.0 }
                        ?: BERLIN
                    viewModel.refreshCameras(
                        LatLon(centre.latitude, centre.longitude),
                        map.viewportRadiusM(),
                    )
                }
            }
        }

        // Overlay data is pushed from here rather than from AndroidView's
        // update block. The writes happen inside getMapAsync's callback, and
        // snapshot reads made inside an async callback are not recorded as
        // recomposition dependencies -- so update() would run once with empty
        // data and never again. Naming the values as keys makes the dependency
        // explicit and survives the callback.
        LaunchedEffect(cameras, coverage, route, start, end) {
            // Serialising a few thousand features is real work; a whole-city
            // viewport makes it large enough to drop frames on the main thread.
            val cameraJson = withContext(Dispatchers.Default) { camerasGeoJson(cameras) }
            // Same shapes, split by whether the camera is tagged as AI, so the
            // two can be coloured and toggled apart.
            val (coverageJson, aiCoverageJson) = withContext(Dispatchers.Default) {
                val aiIds = cameras.filter { it.ai }.mapTo(HashSet()) { it.osmId }
                val (ai, plain) = coverage.partition { it.osmId in aiIds }
                coverageGeoJson(plain) to coverageGeoJson(ai)
            }
            val routeJson = routeGeoJson(route?.polyline)
            val endpointJson = pointsGeoJson(listOfNotNull(start, end))
            mapView.getMapAsync { map ->
                val style = map.style
                if (style == null) {
                    Log.w(TAG, "Overlay update skipped: style not ready yet.")
                    return@getMapAsync
                }
                val cameraSource = style.getSourceAs<GeoJsonSource>(CAMERA_SOURCE)
                val coverageSource = style.getSourceAs<GeoJsonSource>(COVERAGE_SOURCE)
                val aiCoverageSource = style.getSourceAs<GeoJsonSource>(AI_COVERAGE_SOURCE)
                val routeSource = style.getSourceAs<GeoJsonSource>(ROUTE_SOURCE)
                val endpointSource = style.getSourceAs<GeoJsonSource>(ENDPOINT_SOURCE)
                Log.d(
                    TAG,
                    "Overlays: cameras=${cameras.size} " +
                        "route=${route?.polyline?.size ?: 0} " +
                        "endpoints=${listOfNotNull(start, end).size} " +
                        "sources=[${cameraSource != null},${routeSource != null}," +
                        "${endpointSource != null}]",
                )
                cameraSource?.setGeoJson(cameraJson)
                coverageSource?.setGeoJson(coverageJson)
                aiCoverageSource?.setGeoJson(aiCoverageJson)
                routeSource?.setGeoJson(routeJson)
                endpointSource?.setGeoJson(endpointJson)
            }
        }

        // The position dot, pushed the same way as the other overlays. The
        // style's own sources start empty, so basemapReady re-pushes it if the
        // style is rebuilt.
        val fix = location as? RouteViewModel.LocationState.Fixed
        LaunchedEffect(fix, basemapReady) {
            val dotJson = pointsGeoJson(listOfNotNull(fix?.point))
            val accuracyJson = fix?.takeIf { (it.accuracyM ?: 0f) > 0f }?.let { f ->
                val acc = f.accuracyM ?: 0f
                val ring = discRing(f.point.lat, f.point.lon, acc.toDouble(), steps = 48)
                    .joinToString(",") { (lat, lon) -> "[$lon,$lat]" }
                """{"type":"FeatureCollection","features":[{"type":"Feature",""" +
                    """"geometry":{"type":"Polygon","coordinates":[[$ring]]},""" +
                    """"properties":{}}]}"""
            } ?: EMPTY_COLLECTION
            mapView.getMapAsync { map ->
                val style = map.style ?: return@getMapAsync
                style.getSourceAs<GeoJsonSource>(POSITION_SOURCE)?.setGeoJson(dotJson)
                style.getSourceAs<GeoJsonSource>(POSITION_ACCURACY_SOURCE)
                    ?.setGeoJson(accuracyJson)
            }
        }

        // A fresh fix moves the map to it. A one-shot event rather than state,
        // so rotating the screen does not yank the map back.
        LaunchedEffect(Unit) {
            viewModel.centreOn.collect { point -> mapRef.value?.centreOn(point) }
        }

        // Push layer visibility to the style. Keyed on the toggle map and the
        // asset load so it re-applies when the style is rebuilt.
        LaunchedEffect(layersOn.toMap(), basemapReady) {
            mapView.getMapAsync { map ->
                val style = map.style ?: return@getMapAsync
                val flatBuildingsOn = layersOn[LayerGroup.BUILDINGS] != false
                for (group in LayerGroup.entries) {
                    // 3D buildings extrude the building layer, so hiding the
                    // buildings hides them too.
                    val visible = layersOn[group] != false &&
                        (group != LayerGroup.BUILDINGS_3D || flatBuildingsOn)
                    for (id in group.ids) {
                        style.getLayer(id)?.setProperties(
                            PropertyFactory.visibility(
                                if (visible) Property.VISIBLE else Property.NONE,
                            ),
                        )
                    }
                }
            }
        }

        // Tilt in step with the 3D toggle: extruded buildings are pointless seen
        // straight down, and a flat view is wanted again once they are off. The
        // first run is skipped because the map already opens tilted (see the
        // camera setup below); after that the user is free to tilt by hand, and
        // only a toggle moves it again.
        val threeDOn = layersOn[LayerGroup.BUILDINGS_3D] == true &&
            layersOn[LayerGroup.BUILDINGS] != false
        val bearing = remember { mutableStateOf(0.0) }
        val firstTiltPass = remember { mutableStateOf(true) }
        LaunchedEffect(threeDOn) {
            if (firstTiltPass.value) {
                firstTiltPass.value = false
                return@LaunchedEffect
            }
            mapView.getMapAsync { map ->
                map.animateCamera(
                    CameraUpdateFactory.tiltTo(if (threeDOn) TILT_3D_DEG else 0.0),
                    600,
                )
            }
        }

        AndroidView(
            factory = {
                // Without these, a renderer or tile failure is invisible: the
                // map just stays blank.
                mapView.addOnDidFailLoadingMapListener(
                    MapView.OnDidFailLoadingMapListener { error ->
                        Log.e(TAG, "MapLibre failed to load the map: $error")
                    },
                )
                mapView.addOnDidFinishLoadingStyleListener(
                    MapView.OnDidFinishLoadingStyleListener {
                        Log.i(TAG, "Map style loaded.")
                    },
                )
                mapView.getMapAsync { map ->
                    mapRef.value = map
                    // The renderer's own bottom-left badge (MapLibre logo + the
                    // ⓘ attribution button) is turned off; that credit now lives
                    // in the layers panel's About section instead.
                    map.uiSettings.isLogoEnabled = false
                    map.uiSettings.isAttributionEnabled = false
                    // The native compass is drawn at the top-right corner and
                    // ignores the system bars (it sat on top of the battery
                    // icon). The compass is a button in the right-hand control
                    // column instead, which lays out with the other buttons.
                    map.uiSettings.isCompassEnabled = false
                    map.addOnCameraMoveListener {
                        bearing.value = map.cameraPosition.bearing
                    }
                    // Two-finger tilt is what makes 3D buildings readable.
                    map.uiSettings.isTiltGesturesEnabled = true
                    map.cameraPosition = CameraPosition.Builder()
                        .target(KOTTBUSSER_TOR)
                        .zoom(START_ZOOM)
                        .tilt(TILT_3D_DEG)
                        .build()

                    // A single tap always routes — it drops the start, then the
                    // destination. It is deliberately never hijacked into
                    // opening camera info: Berlin is camera-dense (hundreds
                    // within the viewport), so a finger-sized hit-box around a
                    // camera would swallow taps across much of the map, exactly
                    // where routing matters most. Any open camera card is closed
                    // so the tap reads purely as a routing action.
                    map.addOnMapClickListener { point ->
                        // No coordinates in the log: a tap is often where the
                        // user is going.
                        Log.d(TAG, "Map tapped")
                        selectedCameraId.value = null
                        selectedZoneId.value = null
                        viewModel.onMapTap(LatLon(point.latitude, point.longitude))
                        true
                    }

                    // Long-press is the secondary gesture, split by target:
                    // on a camera it opens the info card, on an AI zone the zone
                    // card (cameras win where they overlap); on empty map it
                    // undoes the last dropped routing point. Hit-test with a
                    // finger-sized box, not the exact pixel. Either way it never
                    // drops a waypoint, so it can't collide with single-tap
                    // routing.
                    map.addOnMapLongClickListener { point ->
                        val at = map.projection.toScreenLocation(point)
                        val touch = RectF(at.x - 28f, at.y - 28f, at.x + 28f, at.y + 28f)
                        val hit = map.queryRenderedFeatures(touch, CAMERA_LAYER)
                            .firstOrNull()
                            ?.getNumberProperty("osm_id")
                            ?.toLong()
                        val zoneHit = if (hit == null) {
                            map.queryRenderedFeatures(touch, AI_ZONE_FILL)
                                .firstOrNull()
                                ?.getStringProperty("id")
                        } else {
                            null
                        }
                        if (hit != null) {
                            Log.d(TAG, "Camera long-pressed: osm id $hit")
                            selectedZoneId.value = null
                            selectedCameraId.value = hit
                        } else if (zoneHit != null) {
                            Log.d(TAG, "AI zone long-pressed: $zoneHit")
                            selectedCameraId.value = null
                            selectedZoneId.value = zoneHit
                        } else {
                            Log.d(TAG, "Long-press on empty map: undo last point")
                            selectedCameraId.value = null
                            selectedZoneId.value = null
                            viewModel.clearLastPoint()
                        }
                        true
                    }

                    map.addOnCameraIdleListener {
                        val centre = map.cameraPosition.target ?: return@addOnCameraIdleListener
                        viewModel.refreshCameras(
                            LatLon(centre.latitude, centre.longitude),
                            map.viewportRadiusM(),
                        )
                    }
                }
                mapView
            },
            modifier = Modifier.fillMaxSize(),
        )

        Column(
            Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                // targetSdk 36 draws edge to edge, so without this it sits
                // under the clock and status icons.
                .statusBarsPadding()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SearchBar(
                query = searchQuery,
                results = searchResults,
                onQueryChange = { viewModel.searchQuery.value = it },
                onPick = { place ->
                    mapRef.value?.animateCamera(
                        CameraUpdateFactory.newLatLngZoom(
                            MlLatLng(place.lat, place.lon),
                            15.0,
                        ),
                    )
                    viewModel.clearSearch()
                },
                onUse = { place, asStart ->
                    val point = LatLon(place.lat, place.lon)
                    if (asStart) viewModel.setStart(point) else viewModel.setEnd(point)
                    mapRef.value?.animateCamera(
                        CameraUpdateFactory.newLatLngZoom(
                            MlLatLng(place.lat, place.lon),
                            15.0,
                        ),
                    )
                    viewModel.clearSearch()
                },
            )
            StatusCard(state = state, modifier = Modifier.fillMaxWidth())
        }

        // Location is opt-in: nothing is asked at launch. The permission
        // dialog appears only from the my-location button, and asks for both
        // precise and approximate together, as Android 12+ requires for the
        // "precise / approximate" choice to be offered.
        val permissionLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.RequestMultiplePermissions(),
        ) { grants ->
            val activity = context as? Activity
            when {
                grants[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
                    GpsFix.hasPrecisePermission(context) -> viewModel.locate()

                grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true ||
                    GpsFix.hasApproximatePermission(context) ->
                    viewModel.reportLocationProblem(
                        RouteViewModel.LocationState.Problem(
                            "Approximate location can't place you on a street, and " +
                                "SchattenWeg uses GPS only. Allow precise location " +
                                "to use your position.",
                            RouteViewModel.LocationState.Settings.APP,
                        ),
                    )

                else -> {
                    // After a denial Android stops showing the dialog once the
                    // user has said no twice; only Settings can change it then.
                    val canAskAgain = activity?.shouldShowRequestPermissionRationale(
                        Manifest.permission.ACCESS_FINE_LOCATION,
                    ) == true
                    viewModel.reportLocationProblem(
                        RouteViewModel.LocationState.Problem(
                            "Location not allowed. Your position is optional: " +
                                "tap the map to pick a start instead.",
                            if (canAskAgain) null else RouteViewModel.LocationState.Settings.APP,
                        ),
                    )
                }
            }
        }

        // Layers toggle + zoom controls, clear of both cards.
        Column(
            Modifier
                .align(Alignment.CenterEnd)
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CompassButton(bearing.value) {
                mapRef.value?.animateCamera(CameraUpdateFactory.bearingTo(0.0), 400)
            }
            ThreeDButton(on = threeDOn) {
                // One tap flips between the tilted 3D view and the flat
                // bird's-eye view. The tilt follows from the layer state (see
                // the LaunchedEffect above), so this only flips the layer, and
                // switches the flat buildings back on if they were hidden since
                // the extrusion needs them.
                if (threeDOn) {
                    layersOn[LayerGroup.BUILDINGS_3D] = false
                } else {
                    layersOn[LayerGroup.BUILDINGS] = true
                    layersOn[LayerGroup.BUILDINGS_3D] = true
                }
            }
            LocationButton(
                active = location is RouteViewModel.LocationState.Fixed,
                busy = location is RouteViewModel.LocationState.Locating,
            ) {
                when {
                    location is RouteViewModel.LocationState.Locating ->
                        viewModel.cancelLocate()

                    GpsFix.hasPrecisePermission(context) -> viewModel.locate()

                    else -> permissionLauncher.launch(
                        arrayOf(
                            Manifest.permission.ACCESS_FINE_LOCATION,
                            Manifest.permission.ACCESS_COARSE_LOCATION,
                        ),
                    )
                }
            }
            ZoomButton("\u2261") { panelOpen.value = !panelOpen.value }
            ZoomButton("+") {
                mapRef.value?.animateCamera(CameraUpdateFactory.zoomIn())
            }
            ZoomButton("−") {
                mapRef.value?.animateCamera(CameraUpdateFactory.zoomOut())
            }
        }

        if (panelOpen.value) {
            LayersPanel(
                layersOn = layersOn,
                version = appVersion,
                dataDate = dataDate,
                onOpenLicenses = { licensesOpen.value = true },
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 68.dp),
            )
        }

        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Always-on OSM credit (ODbL asks for a visible attribution on the
            // map, not one buried in a menu). The full ODbL+CC-BY credit and the
            // licence links live in the ☰ About panel; this line keeps the
            // OpenStreetMap credit on screen and taps through to them.
            Text(
                "© OpenStreetMap",
                style = MaterialTheme.typography.labelSmall,
                color = Color(0xCCC8D0DC),
                modifier = Modifier
                    // Near-opaque, like the panels: a see-through chip lets map
                    // labels (large when the map is tilted) run through the credit.
                    .background(Color(0xF210141A), RoundedCornerShape(4.dp))
                    .clickable { panelOpen.value = true }
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )

            LocationCard(
                state = location,
                onCentre = { point -> mapRef.value?.centreOn(point) },
                onStartHere = { viewModel.startFromPosition() },
                onCancel = { viewModel.cancelLocate() },
                onDismiss = { viewModel.clearLocation() },
                onOpenSettings = { target ->
                    val intent = when (target) {
                        RouteViewModel.LocationState.Settings.APP -> Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", context.packageName, null),
                        )

                        RouteViewModel.LocationState.Settings.LOCATION ->
                            Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
                    }
                    runCatching { context.startActivity(intent) }
                        .onFailure { Log.w(TAG, "No settings screen for $target", it) }
                },
            )
            selectedCamera?.let { cam ->
                CameraInfoCard(cam) { selectedCameraId.value = null }
            }
            selectedZone?.let { zone ->
                AiZoneInfoCard(zone) { selectedZoneId.value = null }
            }

            // Avoidance control + the two honesty notes (see CLAUDE.md §5 — these
            // are non-negotiable, so they live in the panel that is open by
            // default). The panel slides shut to uncover the map.
            AvoidancePanel(
                level = level,
                onSelect = {
                    viewModel.level.value = it
                    // A manual pick is honoured as-is for this route; it is
                    // reset to High when the next A→B pair is dropped.
                    viewModel.plan()
                },
                collapsed = panelCollapsed.value,
                onCollapsedChange = { panelCollapsed.value = it },
            )
            // The map attribution (a licence obligation), the version and the
            // project links all live in the layers panel's About section now —
            // the map's own bottom-left MapLibre/attribution badge is disabled.
        }

        // Opened from About. A full-bleed overlay showing the bundled licence
        // texts; the system back button closes it rather than leaving the app.
        if (licensesOpen.value) {
            BackHandler { licensesOpen.value = false }
            LicensesScreen(onClose = { licensesOpen.value = false })
        }
    }
}

@Composable
private fun SearchBar(
    query: String,
    results: List<Place>,
    onQueryChange: (String) -> Unit,
    onPick: (Place) -> Unit,
    onUse: (Place, Boolean) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        PrivateTextInput {
            OutlinedTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                placeholder = { Text("Search a street or place") },
                modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    autoCorrectEnabled = false,
                    keyboardType = KeyboardType.Text,
                ),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color(0xF210141A),
                    unfocusedContainerColor = Color(0xF210141A),
                    focusedTextColor = Color(0xFFF2F4F8),
                    unfocusedTextColor = Color(0xFFF2F4F8),
                ),
            )
        }
        if (results.isNotEmpty()) {
            Card(
                Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = Color(0xF210141A)),
            ) {
                Column(
                    Modifier
                        .heightIn(max = 260.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    for (place in results) {
                        SearchResultRow(place, onPick, onUse)
                    }
                }
            }
        }
    }
}

/**
 * Asks the keyboard not to learn from, or suggest on, what is typed inside
 * [content]. Searches are destinations, so a keyboard that remembers them (or
 * offers them back in its suggestion strip) would leak exactly what this app
 * keeps on the device. Compose has no option for these two flags, so they are
 * set on the editor info as the input connection is created: no suggestions
 * for the field, and no personalised learning for the keyboard. Keyboards are
 * free to ignore either flag, so this is a request, not a guarantee.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun PrivateTextInput(content: @Composable () -> Unit) {
    InterceptPlatformTextInput(
        interceptor = PlatformTextInputInterceptor { request, nextHandler ->
            nextHandler.startInputMethod(
                object : PlatformTextInputMethodRequest {
                    override fun createInputConnection(outAttrs: EditorInfo): InputConnection {
                        val connection = request.createInputConnection(outAttrs)
                        outAttrs.inputType =
                            outAttrs.inputType or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                        outAttrs.imeOptions =
                            outAttrs.imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                        return connection
                    }
                },
            )
        },
        content = content,
    )
}

@Composable
private fun SearchResultRow(
    place: Place,
    onPick: (Place) -> Unit,
    onUse: (Place, Boolean) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { onPick(place) }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text(
                place.name,
                style = MaterialTheme.typography.bodyMedium,
                color = Color(0xFFF2F4F8),
            )
            Text(
                when (place.kind) {
                    PlaceKind.STREET -> "Street"
                    PlaceKind.LOCALITY -> "District"
                    PlaceKind.STATION -> "Station"
                },
                style = MaterialTheme.typography.labelSmall,
                color = Color(0xFF9AA4B2),
            )
        }
        // Set as start or destination directly from a result.
        Text(
            "A",
            style = MaterialTheme.typography.labelLarge,
            color = Color(0xFF7FD4A2),
            modifier = Modifier
                .clickable { onUse(place, true) }
                .padding(horizontal = 8.dp, vertical = 2.dp),
        )
        Text(
            "B",
            style = MaterialTheme.typography.labelLarge,
            color = Color(0xFF7FD4A2),
            modifier = Modifier
                .clickable { onUse(place, false) }
                .padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}

@Composable
private fun LayersPanel(
    layersOn: SnapshotStateMap<LayerGroup, Boolean>,
    version: String?,
    dataDate: LocalDate?,
    onOpenLicenses: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier,
        colors = CardDefaults.cardColors(containerColor = Color(0xF210141A)),
        shape = RoundedCornerShape(12.dp),
    ) {
        Column(
            Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                "Layers",
                style = MaterialTheme.typography.labelMedium,
                color = Color(0xFF9AA4B2),
                modifier = Modifier.padding(bottom = 4.dp),
            )
            for (group in LayerGroup.entries) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        group.label,
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color(0xFFF2F4F8),
                        modifier = Modifier.padding(end = 12.dp),
                    )
                    Switch(
                        checked = layersOn[group] != false,
                        onCheckedChange = { layersOn[group] = it },
                        // No flat buildings, nothing to extrude.
                        enabled = group != LayerGroup.BUILDINGS_3D ||
                            layersOn[LayerGroup.BUILDINGS] != false,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color(0xFF7FD4A2),
                            checkedTrackColor = Color(0x557FD4A2),
                        ),
                    )
                }
            }
            // Credits live here, out of the way of the map: the version, the map
            // attribution (a licence obligation — OSM data is ODbL, the
            // OpenMapTiles schema CC-BY, both needing a visible credit even
            // offline), the renderer credit (MapLibre's own on-map badge is
            // disabled — see the map setup), and the project/maintainer links.
            Text(
                "About",
                style = MaterialTheme.typography.labelMedium,
                color = Color(0xFF9AA4B2),
                modifier = Modifier.padding(top = 10.dp),
            )
            version?.let {
                Text(
                    "SchattenWeg v$it",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFF9AA4B2),
                )
            }
            // How old the cameras are: the day the bundled OSM extract was cut,
            // in the user's own date format. Real coverage and recent changes
            // are not in it, so this is the age of the data, not a promise.
            dataDate?.let {
                Text(
                    "Camera data: OpenStreetMap, " +
                        it.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)),
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFF9AA4B2),
                )
            }
            LinkText("Get the latest version", LATEST_APK_URL, Modifier.padding(top = 2.dp))
            // The credit lines link to their licences (ODbL / CC-BY), as both
            // ask attribution to point at the terms.
            LinkText(
                "© OpenStreetMap contributors",
                OSM_COPYRIGHT_URL,
                Modifier.padding(top = 2.dp),
            )
            LinkText("© OpenMapTiles", OPENMAPTILES_URL)
            LinkText("Rendered with MapLibre", MAPLIBRE_URL)
            // Opens the bundled licence texts in-app (offline) rather than a URL.
            Text(
                "Open-source licences",
                style = MaterialTheme.typography.labelSmall,
                color = Color(0xFF7FD4A2),
                modifier = Modifier.clickable { onOpenLicenses() },
            )
            LinkText("SchattenWeg on GitHub", PROJECT_URL, Modifier.padding(top = 2.dp))
            LinkText("Report a problem", ISSUES_URL)
        }
    }
}

/** A bundled licence: the display name and the asset path holding its text. */
private val BUNDLED_LICENCES = listOf(
    "MapLibre GL Native" to "licenses/maplibre-gl-native-BSD-2-Clause.txt",
    "Noto Sans" to "licenses/noto-sans-OFL-1.1.txt",
)

/**
 * Full-screen, fully offline licence view. MapLibre (BSD-2-Clause) and Noto Sans
 * (SIL OFL 1.1) require their licence text to ship with the binary, so it is
 * bundled in assets and shown verbatim here. The remaining dependencies use
 * permissive licences that do not require bundling; they are catalogued in
 * THIRD_PARTY_LICENSES.md, linked below.
 */
@Composable
private fun LicensesScreen(onClose: () -> Unit) {
    val context = LocalContext.current
    val licences = remember {
        BUNDLED_LICENCES.map { (name, path) ->
            name to runCatching {
                context.assets.open(path).bufferedReader().use { it.readText() }
            }.getOrElse { "Licence text unavailable in this build." }
        }
    }
    Column(
        Modifier
            .fillMaxSize()
            .background(Color(0xFF10141A))
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "←",
                style = MaterialTheme.typography.titleLarge,
                color = Color(0xFFF2F4F8),
                modifier = Modifier
                    .clickable { onClose() }
                    .padding(end = 14.dp),
            )
            Text(
                "Open-source licences",
                style = MaterialTheme.typography.titleMedium,
                color = Color(0xFFF2F4F8),
            )
        }
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                "These components require their licence text to be distributed " +
                    "with the app. Every other bundled library, crate and dataset " +
                    "is catalogued in THIRD_PARTY_LICENSES.md.",
                style = MaterialTheme.typography.bodySmall,
                color = Color(0xFF9AA4B2),
            )
            LinkText("THIRD_PARTY_LICENSES.md", THIRD_PARTY_LICENSES_URL)
            for ((name, text) in licences) {
                Text(
                    name,
                    style = MaterialTheme.typography.titleSmall,
                    color = Color(0xFF7FD4A2),
                    modifier = Modifier.padding(top = 14.dp),
                )
                Text(
                    text,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = Color(0xFFC8D0DC),
                )
            }
        }
    }
}

/**
 * The bottom control: the avoidance picker and the honesty notes, behind a grab
 * handle that slides the whole thing shut to uncover the map. Tap the handle to
 * toggle, or drag it up/down. Open by default so the caveats are seen first.
 */
@Composable
private fun AvoidancePanel(
    level: AvoidanceLevel,
    onSelect: (AvoidanceLevel) -> Unit,
    collapsed: Boolean,
    onCollapsedChange: (Boolean) -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = Color(0xE6161B22)),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .clickable { onCollapsedChange(!collapsed) }
                    // Key on `collapsed` so the gesture reads the current state,
                    // not the value captured when the modifier was first applied.
                    .pointerInput(collapsed) {
                        detectVerticalDragGestures { _, dragAmount ->
                            if (dragAmount > 4f && !collapsed) onCollapsedChange(true)
                            if (dragAmount < -4f && collapsed) onCollapsedChange(false)
                        }
                    }
                    .padding(vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .size(width = 36.dp, height = 4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(Color(0xFF48505C)),
                )
            }
            AnimatedVisibility(visible = !collapsed) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "Camera avoidance",
                        style = MaterialTheme.typography.labelMedium,
                        color = Color(0xFFF2F4F8),
                    )
                    AvoidanceSelector(selected = level, onSelect = onSelect)
                    Text(
                        "Only cameras mapped in OpenStreetMap — real coverage is " +
                            "higher. Mapped buildings are assumed to block a " +
                            "camera's view; trees, fences and unmapped buildings " +
                            "do not. Police AI-video zones (purple) are approximate " +
                            "circles, also avoided; purple dots are cameras OSM " +
                            "tags as AI. Avoiding them is not anonymity.",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFF9AA4B2),
                    )
                }
            }
        }
    }
}

/**
 * Three-way camera-avoidance picker (Low / Medium / High), replacing the old
 * free λ slider. The selected segment is filled; the others read as muted
 * outlines. Mirrors [AvoidanceLevel].
 */
@Composable
private fun AvoidanceSelector(
    selected: AvoidanceLevel,
    onSelect: (AvoidanceLevel) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (lvl in AvoidanceLevel.entries) {
            val on = lvl == selected
            Card(
                Modifier
                    .weight(1f)
                    .clickable { onSelect(lvl) },
                shape = RoundedCornerShape(10.dp),
                colors = CardDefaults.cardColors(
                    containerColor = if (on) Color(0xFF7FD4A2) else Color(0x22FFFFFF),
                ),
            ) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        lvl.label,
                        style = MaterialTheme.typography.labelLarge,
                        color = if (on) Color(0xFF10141A) else Color(0xFFC7D0DA),
                    )
                }
            }
        }
    }
}

/**
 * A tappable link that opens [url] in a browser. The app declares no INTERNET
 * permission, but an ACTION_VIEW intent hands the URL to the browser — a
 * different app with its own network access — so this leaks nothing and needs
 * no permission of ours.
 */
@Composable
private fun LinkText(text: String, url: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        color = Color(0xFF7FD4A2),
        modifier = modifier.clickable {
            runCatching {
                context.startActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse(url))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }.onFailure { Log.w(TAG, "No app to open $url", it) }
        },
    )
}

@Composable
private fun ZoomButton(label: String, onClick: () -> Unit) {
    Card(
        Modifier
            .size(44.dp)
            .clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = Color(0xE6161B22)),
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                label,
                style = MaterialTheme.typography.titleLarge,
                color = Color(0xFFF2F4F8),
            )
        }
    }
}

/**
 * Resets the map to north-up. The arrow points to north whichever way the map
 * has been turned, so it also shows how far the map is rotated.
 */
@Composable
private fun CompassButton(bearing: Double, onClick: () -> Unit) {
    Card(
        Modifier
            .size(44.dp)
            .clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = Color(0xE6161B22)),
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                "\u25B2",
                style = MaterialTheme.typography.titleLarge,
                color = Color(0xFFF2F4F8),
                modifier = Modifier.rotate(-bearing.toFloat()),
            )
        }
    }
}

/**
 * Asks GPS for the user's position (and, the first time, for the permission).
 * Blue while a position is shown; "…" while a fix is being sought, when a
 * second tap cancels it.
 */
@Composable
private fun LocationButton(active: Boolean, busy: Boolean, onClick: () -> Unit) {
    Card(
        Modifier
            .size(44.dp)
            .semantics {
                contentDescription = "My location"
                stateDescription = when {
                    busy -> "Finding position, tap to cancel"
                    active -> "Position shown"
                    else -> "Off"
                }
            }
            .clickable(onClick = onClick),
        colors = CardDefaults.cardColors(
            containerColor = if (active) Color(0xFF2B5F95) else Color(0xE6161B22),
        ),
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                if (busy) "\u2026" else "\u25CE",
                style = MaterialTheme.typography.titleLarge,
                color = Color(0xFFF2F4F8),
            )
        }
    }
}

/**
 * What the my-location button found: the position with its two actions, a
 * GPS search in progress, or why there is no position. Hidden when idle.
 */
@Composable
private fun LocationCard(
    state: RouteViewModel.LocationState,
    onCentre: (LatLon) -> Unit,
    onStartHere: () -> Unit,
    onCancel: () -> Unit,
    onDismiss: () -> Unit,
    onOpenSettings: (RouteViewModel.LocationState.Settings) -> Unit,
) {
    if (state is RouteViewModel.LocationState.Idle) return
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = Color(0xE6161B22)),
    ) {
        Column(
            Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            when (state) {
                RouteViewModel.LocationState.Idle -> Unit

                RouteViewModel.LocationState.Locating -> {
                    Text(
                        "Finding your position with GPS\u2026",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color(0xFFF2F4F8),
                    )
                    CardActions("Cancel" to onCancel)
                }

                is RouteViewModel.LocationState.Fixed -> {
                    Text(
                        state.accuracyM?.let { "Your position (\u00B1${it.roundToInt()} m)" }
                            ?: "Your position",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color(0xFFF2F4F8),
                    )
                    Text(
                        "From GPS, on this phone only. Not saved.",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFF9AA4B2),
                    )
                    CardActions(
                        "Start route here" to onStartHere,
                        "Centre" to { onCentre(state.point) },
                        "Hide" to onDismiss,
                    )
                }

                is RouteViewModel.LocationState.Problem -> {
                    Text(
                        state.message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color(0xFFF2F4F8),
                    )
                    val settings = state.settings
                    if (settings != null) {
                        CardActions(
                            "Open settings" to { onOpenSettings(settings) },
                            "Dismiss" to onDismiss,
                        )
                    } else {
                        CardActions("Dismiss" to onDismiss)
                    }
                }
            }
        }
    }
}

@Composable
private fun CardActions(vararg actions: Pair<String, () -> Unit>) {
    Row(
        Modifier.padding(top = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        for ((label, action) in actions) {
            Text(
                label,
                style = MaterialTheme.typography.labelLarge,
                color = Color(0xFF7FD4A2),
                modifier = Modifier.clickable(onClick = action),
            )
        }
    }
}

/**
 * Toggles between the tilted 3D view and the flat bird's-eye view. Lit green
 * while 3D is on so the state reads at a glance.
 */
@Composable
private fun ThreeDButton(on: Boolean, onClick: () -> Unit) {
    Card(
        Modifier
            .size(44.dp)
            .semantics {
                contentDescription = "3D view"
                stateDescription = if (on) "On" else "Off, bird's-eye view"
            }
            .clickable(onClick = onClick),
        colors = CardDefaults.cardColors(
            containerColor = if (on) Color(0xFF2E7D55) else Color(0xE6161B22),
        ),
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                "3D",
                style = MaterialTheme.typography.titleMedium,
                color = Color(0xFFF2F4F8),
            )
        }
    }
}

@Composable
private fun CameraDetailRow(label: String, value: String) {
    Text(
        "$label: $value",
        style = MaterialTheme.typography.bodySmall,
        color = Color(0xFFC7D0DA),
    )
}

/**
 * What this app knows about one camera, and what it is only assuming.
 *
 * The distinction matters: OSM supplies the position, the type and sometimes
 * a bearing. Range and field of view are this project's defaults
 * (`camera::defaults`), chosen conservatively and never tuned against ground
 * truth -- so the card says so rather than presenting them as fact.
 */
@Composable
private fun CameraInfoCard(camera: Camera, onDismiss: () -> Unit) {
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = Color(0xE6161B22)),
    ) {
        Column(
            Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            val kind = when (camera.kind) {
                CameraKind.FIXED -> "Fixed camera"
                CameraKind.DOME -> "Dome camera"
                CameraKind.PANNING -> "Panning camera"
                CameraKind.UNKNOWN -> "Camera, type not mapped"
            }
            Text(
                if (camera.ai) "$kind \u2014 AI analysis" else kind,
                style = MaterialTheme.typography.titleSmall,
                color = Color(0xFFF2F4F8),
            )
            if (camera.ai) {
                Text(
                    "Tagged in OpenStreetMap as running AI analysis (camera:features). " +
                        "Mappers' tag, not an official list; routing avoids it like " +
                        "any other camera.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFFB48CF2),
                )
            }

            // Only what OSM carries: a row only for a tag that is mapped.
            camera.manufacturer?.let { CameraDetailRow("Manufacturer", it) }
            camera.model?.let { CameraDetailRow("Model", it) }

            val dir = camera.directionDeg
            Text(
                if (dir != null) {
                    "Faces ${dir.roundToInt()}° (${compassPoint(dir)})"
                } else {
                    "No direction mapped — treated as covering all round"
                },
                style = MaterialTheme.typography.bodySmall,
                color = Color(0xFFC7D0DA),
            )
            Text(
                if (dir != null && camera.kind == CameraKind.FIXED) {
                    "Modelled cover: ${camera.rangeM.roundToInt()} m, " +
                        "${(camera.halfFovDeg * 2).roundToInt()}° wide"
                } else {
                    "Modelled cover: ${camera.rangeM.roundToInt()} m in every direction"
                },
                style = MaterialTheme.typography.bodySmall,
                color = Color(0xFFC7D0DA),
            )
            Text(
                "Range and field of view are this app's assumptions, not OSM " +
                    "data: roughly how far a face could be recognised, and " +
                    "from the maker's datasheet where the model is known. " +
                    "OSM node ${camera.osmId}.",
                style = MaterialTheme.typography.labelSmall,
                color = Color(0xFF9AA4B2),
            )
            Text(
                "Dismiss",
                style = MaterialTheme.typography.labelLarge,
                color = Color(0xFF7FD4A2),
                modifier = Modifier
                    .clickable(onClick = onDismiss)
                    .padding(top = 4.dp),
            )
        }
    }
}

/**
 * What is known about one AI-video zone. The wording is careful on purpose:
 * the circle is ours, the boundary is not published, and a zone says nothing
 * about how many lenses are in it -- routing treats it as watched ground all
 * the same.
 */
@Composable
private fun AiZoneInfoCard(zone: AiZone, onDismiss: () -> Unit) {
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = Color(0xE6161B22)),
    ) {
        Column(
            Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                "${zone.name} \u2014 ${zone.status.label()}",
                style = MaterialTheme.typography.titleSmall,
                color = Color(0xFFF2F4F8),
            )
            Text(
                zone.note,
                style = MaterialTheme.typography.bodySmall,
                color = Color(0xFFC7D0DA),
            )
            Text(
                "Detects: ${zone.detects}",
                style = MaterialTheme.typography.bodySmall,
                color = Color(0xFFC7D0DA),
            )
            Text(
                "Police say the AI does not analyse faces. Nobody independent can " +
                    "check that: the software is secret, there is no public audit, " +
                    "and updates can change it. The vendor advertises tracking " +
                    "people across cameras and does not say how. The circle is an " +
                    "approximation: no boundary or camera positions are published. " +
                    "Routes treat it as watched ground. Checked ${aiZonesAsOf()}.",
                style = MaterialTheme.typography.labelSmall,
                color = Color(0xFF9AA4B2),
            )
            Text(
                "Dismiss",
                style = MaterialTheme.typography.labelLarge,
                color = Color(0xFF7FD4A2),
                modifier = Modifier
                    .clickable(onClick = onDismiss)
                    .padding(top = 4.dp),
            )
        }
    }
}

@Composable
private fun StatusCard(state: RouteViewModel.UiState, modifier: Modifier = Modifier) {
    val text = when (state) {
        is RouteViewModel.UiState.Loading -> "Loading Berlin surveillance map…"

        is RouteViewModel.UiState.Ready ->
            "${state.cameraCount} mapped cameras. Tap a start, then a destination. " +
                "Long-press a camera for details."

        is RouteViewModel.UiState.Planning -> "Planning the quiet way…"

        is RouteViewModel.UiState.Routed ->
            "${state.route.lengthM.toInt()} m · " +
                "${(state.route.meanExposure * 100).toInt()}% under watch"

        is RouteViewModel.UiState.Error -> state.message
    }
    Card(
        modifier,
        colors = CardDefaults.cardColors(containerColor = Color(0xE6161B22)),
    ) {
        Text(
            text,
            Modifier.padding(12.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = Color(0xFFF2F4F8),
        )
    }
}

/** How far around the viewport centre to pull cameras for the map layer. */
private const val TAG = "SchattenWeg"

/**
 * How far to ask for cameras, derived from what is actually on screen.
 *
 * A fixed radius means zooming out shows more map but no more cameras --
 * they stop in a disc around the centre. Berlin's extract is a few thousand
 * cameras, so asking for the whole viewport is cheap; the bounds keep a
 * degenerate projection from asking for a metre or for the planet.
 */
private fun MapLibreMap.viewportRadiusM(): Double {
    val centre = cameraPosition.target ?: return 2_000.0
    val bounds = projection.visibleRegion.latLngBounds
    // LatLngBounds is Kotlin, so these are public fields; getLatNorth()/
    // getLonEast() are plain functions, not synthesised properties.
    val corner = LatLng(bounds.latitudeNorth, bounds.longitudeEast)
    return centre.distanceTo(corner).coerceIn(500.0, 40_000.0)
}

/** Move the map to [point], zooming in to street level unless already closer. */
private fun MapLibreMap.centreOn(point: LatLon) {
    animateCamera(
        CameraUpdateFactory.newLatLngZoom(
            MlLatLng(point.lat, point.lon),
            max(cameraPosition.zoom, POSITION_ZOOM),
        ),
        600,
    )
}

/**
 * Above this many cameras the coverage wedges are sub-pixel clutter and cost
 * more to build than they convey, so only the dots are drawn. The fill layer
 * also carries a minzoom for the same reason.
 */
internal const val MAX_COVERAGE_FEATURES = 1_500

private const val EMPTY_COLLECTION = """{"type":"FeatureCollection","features":[]}"""

private fun camerasGeoJson(cameras: List<Camera>): String {
    if (cameras.isEmpty()) return EMPTY_COLLECTION
    // osm_id is carried so a tap can be resolved back to the camera it hit.
    val features = cameras.joinToString(",") { c ->
        """{"type":"Feature","geometry":{"type":"Point",""" +
            """"coordinates":[${c.lon},${c.lat}]},""" +
            """"properties":{"osm_id":${c.osmId},"ai":${c.ai}}}"""
    }
    return """{"type":"FeatureCollection","features":[$features]}"""
}

/** The AI-zone circles as polygons, with the id a long-press resolves back to. */
private fun aiZonesGeoJson(): String {
    val features = AI_ZONES.joinToString(",") { z ->
        val coords = discRing(z.lat, z.lon, z.radiusM, steps = 48)
            .joinToString(",") { (lat, lon) -> "[$lon,$lat]" }
        """{"type":"Feature","geometry":{"type":"Polygon",""" +
            """"coordinates":[[$coords]]},"properties":{"id":"${z.id}"}}"""
    }
    return """{"type":"FeatureCollection","features":[$features]}"""
}

/**
 * The coverage the router actually models, as polygons. The outlines come
 * straight from the core (`Router.coverageNear`): a wedge for a fixed camera
 * with a known bearing, a disc for anything else, cut short where a mapped
 * building blocks the view. There is no second copy of that rule here, so what
 * you see is what the exposure score used -- including the fact that range,
 * field of view and the height at which a building blocks are assumptions, not
 * OSM data.
 */
private fun coverageGeoJson(shapes: List<CoverageShape>): String {
    if (shapes.isEmpty() || shapes.size > MAX_COVERAGE_FEATURES) return EMPTY_COLLECTION
    val features = shapes.joinToString(",") { s ->
        val coords = s.ring.joinToString(",") { "[${it.lon},${it.lat}]" }
        """{"type":"Feature","geometry":{"type":"Polygon",""" +
            """"coordinates":[[$coords]]},"properties":{}}"""
    }
    return """{"type":"FeatureCollection","features":[$features]}"""
}

/** Metres offset to a lat/lon. Flat-earth is fine over a few tens of metres. */
private fun offsetMetres(lat: Double, lon: Double, bearingDeg: Double, distM: Double):
    Pair<Double, Double> {
    val br = Math.toRadians(bearingDeg)
    val dLat = distM * cos(br) / 111_320.0
    val dLon = distM * sin(br) / (111_320.0 * cos(Math.toRadians(lat)))
    return (lat + dLat) to (lon + dLon)
}

private fun discRing(
    lat: Double,
    lon: Double,
    rangeM: Double,
    steps: Int = 24,
): List<Pair<Double, Double>> {
    val ring = (0 until steps).map { i ->
        offsetMetres(lat, lon, 360.0 * i / steps, rangeM)
    }
    return ring + ring.first()
}

/** 0 = N, 90 = E. */
private fun compassPoint(deg: Double): String {
    val names = listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
    val norm = ((deg % 360.0) + 360.0) % 360.0
    return names[(norm / 45.0).roundToInt() % 8]
}

private fun pointsGeoJson(points: List<LatLon>): String {
    if (points.isEmpty()) return EMPTY_COLLECTION
    val features = points.joinToString(",") {
        """{"type":"Feature","geometry":{"type":"Point","coordinates":[${it.lon},${it.lat}]}}"""
    }
    return """{"type":"FeatureCollection","features":[$features]}"""
}

private fun routeGeoJson(polyline: List<LatLon>?): String {
    if (polyline.isNullOrEmpty()) return EMPTY_COLLECTION
    val coords = polyline.joinToString(",") { "[${it.lon},${it.lat}]" }
    return """{"type":"FeatureCollection","features":[
        {"type":"Feature","geometry":{"type":"LineString","coordinates":[$coords]}}]}"""
}
