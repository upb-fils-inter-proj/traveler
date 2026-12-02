package ro.upb.traveler.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.intl.Locale
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import org.jetbrains.compose.resources.stringResource
import org.maplibre.compose.camera.CameraPosition
import org.maplibre.compose.map.MaplibreMap
import org.maplibre.compose.map.rememberMapState
import org.maplibre.compose.style.BaseStyle
import org.maplibre.spatialk.geojson.Position
import ro.upb.traveler.data.FirstRunState
import ro.upb.traveler.location.MAX_USABLE_ACCURACY_M
import ro.upb.traveler.map.GeoMath
import ro.upb.traveler.map.GeoPoint
import ro.upb.traveler.map.MapConfig
import ro.upb.traveler.map.MapModule
import ro.upb.traveler.map.toMapAttraction
import ro.upb.traveler.resources.Res
import ro.upb.traveler.resources.feature_checkin_unavailable
import ro.upb.traveler.resources.feature_scan_unavailable
import ro.upb.traveler.resources.map_attribution
import ro.upb.traveler.resources.map_checkin_shortcut
import ro.upb.traveler.resources.map_scan_button

/**
 * First screen of the app. On the first start it shows the download progress; after that it opens the map with
 * all the attractions straight from the local cache, and keeps them up to date in the background.
 */
@Composable
fun MapScreen(
    module: MapModule,
    onCheckIn: (attractionId: String) -> Unit,
    onScanClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val firstRun by module.firstRun.state.collectAsState()
    LaunchedEffect(module) { if (module.firstRunNeeded) module.firstRun.start() }

    if (module.firstRunNeeded && firstRun != FirstRunState.Done) {
        FirstRunScreen(state = firstRun, onRetry = module.firstRun::start, modifier = modifier)
    } else {
        MapContent(module, onCheckIn, onScanClick, modifier)
    }
}

@Composable
private fun MapContent(module: MapModule, onCheckIn: (String) -> Unit, onScanClick: () -> Unit, modifier: Modifier) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val tracker = module.tracker

    // Foreground only: the catalogue is polled while the map is on screen. The position is read by the app (MapModule.runLocation).
    LaunchedEffect(module, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { module.pollCatalogue() }
    }
    // The active route is read from the backend when the map comes to the foreground (it was restored from the database).
    LaunchedEffect(module, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { module.routes.sync() }
    }

    val lang = if (Locale.current.language == "en") "en" else "ro"
    val rows by module.cache.observeAttractions().collectAsState(initial = remember(module) { module.cache.attractions() })
    val attractions = remember(rows, lang) { rows.map { it.toMapAttraction(lang) } }

    val location by tracker.location.collectAsState()
    val permission by tracker.permission.collectAsState()
    val userPosition = location?.let { GeoPoint(it.latitude, it.longitude) }
    val checkInAllowed by tracker.checkInAllowed.collectAsState()
    val banner by module.feedback.banner.collectAsState()
    val dimmed by module.feedback.dimmed.collectAsState()
    // The last known position is drawn, but it must not highlight an attraction: that needs a fresh, accurate fix.
    val usablePosition = location
        ?.takeIf { checkInAllowed && (it.accuracyM ?: 0f) <= MAX_USABLE_ACCURACY_M }
        ?.let { GeoPoint(it.latitude, it.longitude) }

    LaunchedEffect(usablePosition, attractions) { module.proximity.update(usablePosition, attractions) }
    val nearby by module.proximity.nearby.collectAsState()

    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var promptDismissed by rememberSaveable { mutableStateOf(false) }
    val routeState by module.routes.state.collectAsState()
    // Only the actions follow the flags: the map, the markers and the route on screen come from the phone.
    val entryPoints = rememberEntryPoints()
    val checkInOn = entryPoints.checkIn
    val routesOn = entryPoints.routes
    val activeRoute = routeState.route
    // The points of a stop stay as they were when the route was made, even if the catalogue changed since.
    val selected = attractions.firstOrNull { it.id == selectedId }
        ?.let { stop -> activeRoute?.pinnedPoints(stop.id)?.let { stop.copy(pointValue = it.toLong()) } ?: stop }
    val accent = MaterialTheme.colorScheme.tertiary

    val mapState = rememberMapState(
        baseStyle = BaseStyle.Uri(MapConfig.styleUrl),
        initialCameraPosition = CameraPosition(
            center = Position(latitude = MapConfig.SINAIA_LATITUDE, longitude = MapConfig.SINAIA_LONGITUDE),
            zoom = MapConfig.INITIAL_ZOOM,
        ),
    ) {
        RouteLineLayer(route = activeRoute, userPosition = userPosition)
        AttractionLayers(
            attractions = attractions,
            highlightedId = nearby?.attraction?.id,
            userPosition = userPosition,
            accent = accent,
            userDimmed = dimmed,
            onMarkerClick = { selectedId = it },
        )
        RouteBadgeLayers(route = activeRoute)
    }

    Box(modifier = modifier.fillMaxSize()) {
        // The default overlay of the map also shows the attribution button of the style.
        MaplibreMap(state = mapState, modifier = Modifier.fillMaxSize())

        // OpenStreetMap data is licensed under the ODbL, which asks for a visible credit.
        Surface(
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.8f),
            shape = MaterialTheme.shapes.small,
            modifier = Modifier.align(Alignment.TopStart).padding(8.dp),
        ) {
            Text(
                text = stringResource(Res.string.map_attribution),
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }

        Column(
            modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(top = 40.dp, start = 16.dp, end = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LocationBannerView(banner = banner)
            if (!promptDismissed) {
                LocationPrompt(
                    permission = permission,
                    onAllow = tracker::requestPermission,
                    onOpenSettings = tracker::openSettings,
                    onDismiss = { promptDismissed = true },
                )
            }
        }

        PushPermissionDialog(module.pushPrompt)

        Column(
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(16.dp),
            horizontalAlignment = Alignment.End,
        ) {
            RouteControls(
                controller = module.routes,
                state = routeState,
                available = routesOn,
                onStart = {
                    // Only a tourist on a route gets danger notifications: this is where the permission is explained.
                    module.pushPrompt.onRouteStarted()
                    module.routes.start()
                },
            )
            Spacer(Modifier.height(12.dp))
            if (checkInOn) {
                FloatingActionButton(onClick = onScanClick) {
                    Icon(imageVector = CameraIcon, contentDescription = stringResource(Res.string.map_scan_button))
                }
            } else {
                UnavailableFab(CameraIcon, stringResource(Res.string.feature_scan_unavailable))
            }
            Spacer(Modifier.height(12.dp))
            AnimatedVisibility(visible = nearby != null && selected == null) {
                nearby?.let { near ->
                    if (checkInOn) {
                        ExtendedFloatingActionButton(
                            onClick = { onCheckIn(near.attraction.id) },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(stringResource(Res.string.map_checkin_shortcut, near.attraction.name))
                        }
                    } else {
                        UnavailableButton(stringResource(Res.string.feature_checkin_unavailable))
                    }
                }
            }
            if (selected != null) {
                val distance = userPosition?.let { GeoMath.distanceM(it, selected.position) }
                AttractionCard(
                    attraction = selected,
                    distanceM = distance,
                    lang = lang,
                    photos = module.photos,
                    canCheckIn = nearby?.attraction?.id == selected.id,
                    checkInAvailable = checkInOn,
                    onCheckIn = { onCheckIn(selected.id) },
                    onClose = { selectedId = null },
                )
            }
        }

        RouteCompletionDialog(state = routeState, onDismiss = module.routes::dismissCompletion)
    }
}
