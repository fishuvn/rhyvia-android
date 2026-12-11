package app.rhyvia.android.venue

import android.graphics.Color
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.rhyvia.android.core.model.ClusterMarker
import app.rhyvia.android.core.model.MapStylesConfig
import app.rhyvia.android.core.model.VenueDiscoveryGeometry
import app.rhyvia.android.core.model.VenueMarkersGeoJsonBuilder
import app.rhyvia.android.core.model.ViewportBounds
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonOptions
import org.maplibre.android.style.sources.GeoJsonSource

private const val SOURCE_MARKERS = "rhyvia-cabinet-markers"
private const val LAYER_CLUSTER_HALO = "rhyvia-cluster-halo"
private const val LAYER_CLUSTER_CIRCLE = "rhyvia-cluster-circle"
private const val LAYER_CLUSTER_LABEL = "rhyvia-cluster-label"
private const val LAYER_VENUE_WARNING = "rhyvia-venue-warning"
private const val LAYER_VENUE_CIRCLE = "rhyvia-venue-circle"
private const val LAYER_VENUE_LABEL = "rhyvia-venue-label"

private const val SOURCE_USER_LOC = "rhyvia-user-location"
private const val LAYER_USER_LOC_RING = "rhyvia-user-location-ring"
private const val LAYER_USER_LOC_DOT = "rhyvia-user-location-dot"

// Browsing starts in Hanoi. Only Locate Me requests the device position.
internal const val INITIAL_MAP_LAT = 21.0285
internal const val INITIAL_MAP_LNG = 105.8542
internal const val INITIAL_MAP_ZOOM = 11.0
private const val CAMERA_BOUNDS_PADDING_PX = 96
private val MARKER_TEXT_FONTS = arrayOf("Noto Sans Regular")

@Suppress("LongMethod", "LongParameterList")
@Composable
fun RhyviaMapLibreView(
    markers: List<ClusterMarker>,
    selectedMarkerId: String?,
    mapStyles: MapStylesConfig,
    userLocation: UserLocationFix?,
    cameraCommand: MapCameraCommand?,
    onSelectMarker: (ClusterMarker?) -> Unit,
    onViewportChanged: (MapViewportSnapshot) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val isDark = isSystemInDarkTheme()
    val styleUrl = if (isDark) mapStyles.dark else mapStyles.light

    val currentMarkers by rememberUpdatedState(markers)
    val currentSelectedId by rememberUpdatedState(selectedMarkerId)
    val currentUserLoc by rememberUpdatedState(userLocation)
    val currentOnSelect by rememberUpdatedState(onSelectMarker)
    val currentOnViewport by rememberUpdatedState(onViewportChanged)

    var mapRef by remember { mutableStateOf<MapLibreMap?>(null) }
    var loadedStyleUrl by remember { mutableStateOf<String?>(null) }
    var styleReadyVersion by remember { mutableIntStateOf(0) }
    val userGestureFlag = remember { booleanArrayOf(false) }

    val mapView =
        remember(context) {
            MapLibre.getInstance(context.applicationContext)
            MapView(context).apply { onCreate(null) }
        }

    MapViewLifecycleEffect(mapView = mapView)
    MapDataSyncEffects(
        mapRef = mapRef,
        styleUrl = styleUrl,
        loadedStyleUrl = loadedStyleUrl,
        styleReadyVersion = styleReadyVersion,
        onStyleLoaded = { url ->
            loadedStyleUrl = url
            styleReadyVersion += 1
        },
        markers = markers,
        selectedMarkerId = selectedMarkerId,
        userLocation = userLocation,
        markersProvider = { currentMarkers },
        selectedIdProvider = { currentSelectedId },
        userLocProvider = { currentUserLoc },
        cameraCommand = cameraCommand,
        userGestureFlag = userGestureFlag,
        isDark = isDark,
    )

    AndroidView(
        factory = {
            mapView.getMapAsync { map ->
                configureMapInstance(
                    mapView = mapView,
                    map = map,
                    styleUrl = styleUrl,
                    isDark = isDark,
                    userGestureFlag = userGestureFlag,
                    markersProvider = { currentMarkers },
                    selectedIdProvider = { currentSelectedId },
                    userLocProvider = { currentUserLoc },
                    onStyleReady = { styleReadyVersion += 1 },
                    onSelect = { currentOnSelect(it) },
                    onViewport = { currentOnViewport(it) },
                )
                loadedStyleUrl = styleUrl
                mapRef = map
            }
            mapView
        },
        modifier =
            modifier.semantics {
                contentDescription = "Interactive cabinet-aware rhythm game venue map"
            },
    )
}

@Composable
private fun MapViewLifecycleEffect(mapView: MapView) {
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, mapView) {
        val observer =
            LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_START -> mapView.onStart()
                    Lifecycle.Event.ON_RESUME -> mapView.onResume()
                    Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                    Lifecycle.Event.ON_STOP -> mapView.onStop()
                    Lifecycle.Event.ON_DESTROY -> mapView.onDestroy()
                    else -> Unit
                }
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            mapView.onPause()
            mapView.onStop()
            mapView.onDestroy()
        }
    }
}

@Suppress("LongParameterList")
@Composable
private fun MapDataSyncEffects(
    mapRef: MapLibreMap?,
    styleUrl: String,
    loadedStyleUrl: String?,
    styleReadyVersion: Int,
    onStyleLoaded: (String) -> Unit,
    markers: List<ClusterMarker>,
    selectedMarkerId: String?,
    userLocation: UserLocationFix?,
    markersProvider: () -> List<ClusterMarker>,
    selectedIdProvider: () -> String?,
    userLocProvider: () -> UserLocationFix?,
    cameraCommand: MapCameraCommand?,
    userGestureFlag: BooleanArray,
    isDark: Boolean,
) {
    LaunchedEffect(mapRef, styleUrl, isDark) {
        val map = mapRef ?: return@LaunchedEffect
        if (loadedStyleUrl != styleUrl) {
            map.setStyle(Style.Builder().fromUri(styleUrl)) { style ->
                installMarkerLayers(style, markersProvider(), selectedIdProvider(), userLocProvider(), isDark)
                onStyleLoaded(styleUrl)
            }
        }
    }

    LaunchedEffect(mapRef, styleReadyVersion, markers, selectedMarkerId, isDark) {
        val style = mapRef?.style ?: return@LaunchedEffect
        val geoJson = VenueMarkersGeoJsonBuilder.buildFeatureCollectionJson(markers, selectedMarkerId, isDark)
        style.getSourceAs<GeoJsonSource>(SOURCE_MARKERS)?.setGeoJson(geoJson)
    }

    LaunchedEffect(mapRef, styleReadyVersion, userLocation) {
        val style = mapRef?.style ?: return@LaunchedEffect
        style.getSourceAs<GeoJsonSource>(SOURCE_USER_LOC)?.setGeoJson(buildUserLocationGeoJson(userLocation))
    }

    LaunchedEffect(mapRef, cameraCommand?.nonce) {
        val map = mapRef ?: return@LaunchedEffect
        val cmd = cameraCommand ?: return@LaunchedEffect
        userGestureFlag[0] = false
        applyCameraCommand(map, cmd)
    }
}

@Suppress("LongParameterList")
private fun configureMapInstance(
    mapView: MapView,
    map: MapLibreMap,
    styleUrl: String,
    isDark: Boolean,
    userGestureFlag: BooleanArray,
    markersProvider: () -> List<ClusterMarker>,
    selectedIdProvider: () -> String?,
    userLocProvider: () -> UserLocationFix?,
    onStyleReady: () -> Unit,
    onSelect: (ClusterMarker?) -> Unit,
    onViewport: (MapViewportSnapshot) -> Unit,
) {
    map.uiSettings.isAttributionEnabled = true
    map.uiSettings.isLogoEnabled = true
    map.uiSettings.isCompassEnabled = true
    map.moveCamera(
        CameraUpdateFactory.newLatLngZoom(
            LatLng(INITIAL_MAP_LAT, INITIAL_MAP_LNG),
            INITIAL_MAP_ZOOM,
        ),
    )

    map.setStyle(Style.Builder().fromUri(styleUrl)) { style ->
        installMarkerLayers(style, markersProvider(), selectedIdProvider(), userLocProvider(), isDark)
        onStyleReady()
        extractViewportSnapshot(mapView, map, userInitiated = false)?.let(onViewport)
    }

    map.addOnCameraMoveStartedListener { reason ->
        userGestureFlag[0] = reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE
    }

    map.addOnCameraIdleListener {
        val userMoved = userGestureFlag[0]
        userGestureFlag[0] = false
        extractViewportSnapshot(mapView, map, userInitiated = userMoved)?.let(onViewport)
    }

    map.addOnMapClickListener { latLng ->
        val screenPoint = map.projection.toScreenLocation(latLng)
        val features =
            map.queryRenderedFeatures(
                screenPoint,
                LAYER_VENUE_LABEL,
                LAYER_VENUE_CIRCLE,
                LAYER_CLUSTER_LABEL,
                LAYER_CLUSTER_CIRCLE,
            )
        val clickedId =
            features.firstOrNull()?.takeIf { it.hasProperty("id") }?.getStringProperty("id")
        val matched = clickedId?.let { id -> markersProvider().firstOrNull { it.id == id } }
        if (matched != null) {
            onSelect(matched)
            true
        } else {
            false
        }
    }
}

private fun installMarkerLayers(
    style: Style,
    markers: List<ClusterMarker>,
    selectedMarkerId: String?,
    userLocation: UserLocationFix?,
    isDark: Boolean,
) {
    val markersSource = GeoJsonSource(SOURCE_MARKERS, GeoJsonOptions().withCluster(false))
    markersSource.setGeoJson(
        VenueMarkersGeoJsonBuilder.buildFeatureCollectionJson(markers, selectedMarkerId, isDark),
    )
    style.addSource(markersSource)

    val locSource = GeoJsonSource(SOURCE_USER_LOC, GeoJsonOptions().withCluster(false))
    locSource.setGeoJson(buildUserLocationGeoJson(userLocation))
    style.addSource(locSource)

    addUserLocationLayers(style, isDark)
    addClusterLayers(style)
    addVenueLayers(style, isDark)
}

private fun addUserLocationLayers(
    style: Style,
    isDark: Boolean,
) {
    val accentHex = if (isDark) "#4D88FF" else "#1756D6"
    style.addLayer(
        CircleLayer(LAYER_USER_LOC_RING, SOURCE_USER_LOC).withProperties(
            PropertyFactory.circleRadius(14f),
            PropertyFactory.circleColor(Color.parseColor(accentHex)),
            PropertyFactory.circleOpacity(0.24f),
        ),
    )
    style.addLayer(
        CircleLayer(LAYER_USER_LOC_DOT, SOURCE_USER_LOC).withProperties(
            PropertyFactory.circleRadius(6f),
            PropertyFactory.circleColor(Color.parseColor(accentHex)),
            PropertyFactory.circleStrokeWidth(2f),
            PropertyFactory.circleStrokeColor(Color.WHITE),
        ),
    )
}

private fun addClusterLayers(style: Style) {
    val clusterFilter = Expression.eq(Expression.get("kind"), Expression.literal("cluster"))
    style.addLayer(
        CircleLayer(LAYER_CLUSTER_HALO, SOURCE_MARKERS)
            .withFilter(clusterFilter)
            .withProperties(
                PropertyFactory.circleRadius(Expression.get("haloRadius")),
                PropertyFactory.circleColor(Expression.get("haloColor")),
                PropertyFactory.circleOpacity(0.22f),
            ),
    )
    style.addLayer(
        CircleLayer(LAYER_CLUSTER_CIRCLE, SOURCE_MARKERS)
            .withFilter(clusterFilter)
            .withProperties(
                PropertyFactory.circleRadius(Expression.get("radius")),
                PropertyFactory.circleColor(Expression.get("fillColor")),
                PropertyFactory.circleStrokeWidth(Expression.get("strokeWidth")),
                PropertyFactory.circleStrokeColor(Expression.get("strokeColor")),
            ),
    )
    style.addLayer(
        SymbolLayer(LAYER_CLUSTER_LABEL, SOURCE_MARKERS)
            .withFilter(clusterFilter)
            .withProperties(
                PropertyFactory.textField(Expression.get("badgeLabel")),
                PropertyFactory.textFont(MARKER_TEXT_FONTS),
                PropertyFactory.textSize(Expression.get("textSize")),
                PropertyFactory.textColor(Expression.get("textColor")),
                PropertyFactory.textAllowOverlap(true),
                PropertyFactory.textIgnorePlacement(true),
            ),
    )
}

private fun addVenueLayers(
    style: Style,
    isDark: Boolean,
) {
    val venueFilter = Expression.eq(Expression.get("kind"), Expression.literal("venue"))
    val warningFilter =
        Expression.all(
            venueFilter,
            Expression.gt(Expression.get("openReportsCount"), Expression.literal(0)),
        )
    val warnColor = if (isDark) "#FBBF24" else "#9A5B00"
    style.addLayer(
        CircleLayer(LAYER_VENUE_WARNING, SOURCE_MARKERS)
            .withFilter(warningFilter)
            .withProperties(
                PropertyFactory.circleRadius(Expression.get("warningRadius")),
                PropertyFactory.circleColor(Color.parseColor(warnColor)),
                PropertyFactory.circleOpacity(0.22f),
                PropertyFactory.circleStrokeWidth(2f),
                PropertyFactory.circleStrokeColor(Color.parseColor(warnColor)),
            ),
    )
    style.addLayer(
        CircleLayer(LAYER_VENUE_CIRCLE, SOURCE_MARKERS)
            .withFilter(venueFilter)
            .withProperties(
                PropertyFactory.circleRadius(Expression.get("radius")),
                PropertyFactory.circleColor(Expression.get("fillColor")),
                PropertyFactory.circleStrokeWidth(Expression.get("strokeWidth")),
                PropertyFactory.circleStrokeColor(Expression.get("strokeColor")),
            ),
    )
    style.addLayer(
        SymbolLayer(LAYER_VENUE_LABEL, SOURCE_MARKERS)
            .withFilter(venueFilter)
            .withProperties(
                PropertyFactory.textField(Expression.get("badgeLabel")),
                PropertyFactory.textFont(MARKER_TEXT_FONTS),
                PropertyFactory.textSize(Expression.get("textSize")),
                PropertyFactory.textColor(Expression.get("textColor")),
                PropertyFactory.textAllowOverlap(true),
                PropertyFactory.textIgnorePlacement(true),
            ),
    )
}

private fun applyCameraCommand(
    map: MapLibreMap,
    command: MapCameraCommand,
) {
    val b = command.bounds
    if (b != null && b.minLng <= b.maxLng && b.minLat < b.maxLat) {
        val latLngBounds =
            LatLngBounds
                .Builder()
                .include(LatLng(b.minLat, b.minLng))
                .include(LatLng(b.maxLat, b.maxLng))
                .build()
        map.animateCamera(CameraUpdateFactory.newLatLngBounds(latLngBounds, CAMERA_BOUNDS_PADDING_PX))
    } else {
        map.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(command.lat, command.lng), command.zoom))
    }
}

private fun extractViewportSnapshot(
    mapView: MapView,
    map: MapLibreMap,
    userInitiated: Boolean,
): MapViewportSnapshot? {
    if (mapView.width <= 0 || mapView.height <= 0) return null
    val region = map.projection.visibleRegion.latLngBounds
    val minLat = region.latitudeSouth.coerceIn(-90.0, 90.0)
    val maxLat = region.latitudeNorth.coerceIn(-90.0, 90.0)
    val rawMinLng = region.longitudeWest
    val rawMaxLng = region.longitudeEast
    if (minLat >= maxLat || rawMaxLng <= rawMinLng) return null
    val bounds =
        if (rawMaxLng - rawMinLng >= 360.0) {
            ViewportBounds(minLat, -180.0, maxLat, 180.0)
        } else {
            ViewportBounds(
                minLat = minLat,
                minLng = VenueDiscoveryGeometry.wrapLongitude(rawMinLng),
                maxLat = maxLat,
                maxLng = VenueDiscoveryGeometry.wrapLongitude(rawMaxLng),
            )
        }
    return MapViewportSnapshot(
        bounds = bounds,
        zoom = map.cameraPosition.zoom,
        userInitiated = userInitiated,
    )
}

private fun buildUserLocationGeoJson(location: UserLocationFix?): String {
    if (location == null || !location.lat.isFinite() || !location.lng.isFinite()) {
        return """{"type":"FeatureCollection","features":[]}"""
    }
    return """{"type":"FeatureCollection","features":[{"type":"Feature","geometry":""" +
        """{"type":"Point","coordinates":[${location.lng},${location.lat}]},"properties":{}}]}"""
}
