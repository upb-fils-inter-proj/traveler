package ro.upb.traveler.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource
import ro.upb.traveler.auth.SystemEpochClock
import ro.upb.traveler.location.LocationPermission
import ro.upb.traveler.map.DistanceFormat
import ro.upb.traveler.map.MapModule
import ro.upb.traveler.map.apiLanguage
import ro.upb.traveler.resources.Res
import ro.upb.traveler.resources.back
import ro.upb.traveler.resources.scan_already_message
import ro.upb.traveler.resources.scan_already_title
import ro.upb.traveler.resources.scan_attraction
import ro.upb.traveler.resources.scan_camera_asking
import ro.upb.traveler.resources.scan_camera_description
import ro.upb.traveler.resources.scan_camera_error
import ro.upb.traveler.resources.scan_checking
import ro.upb.traveler.resources.scan_dismiss
import ro.upb.traveler.resources.scan_error_too_far_distance
import ro.upb.traveler.resources.scan_hint
import ro.upb.traveler.resources.scan_permission_message
import ro.upb.traveler.resources.scan_permission_settings
import ro.upb.traveler.resources.scan_permission_title
import ro.upb.traveler.resources.scan_retry
import ro.upb.traveler.resources.scan_success_balance
import ro.upb.traveler.resources.scan_success_points
import ro.upb.traveler.resources.scan_success_title
import ro.upb.traveler.resources.scan_title
import ro.upb.traveler.resources.scan_to_map
import ro.upb.traveler.resources.scan_wait_location
import ro.upb.traveler.scan.CameraPermission
import ro.upb.traveler.scan.QrScannerView
import ro.upb.traveler.scan.ScanController
import ro.upb.traveler.scan.ScanFailure
import ro.upb.traveler.scan.ScanState
import ro.upb.traveler.scan.messageRes
import ro.upb.traveler.scan.rememberCameraAccess
import ro.upb.traveler.scan.shouldAskNow

/** How often the screen looks at the age of the last fix. */
private const val GATE_TICK_MS = 1_000L

/**
 * A fix is old after 10 s, and the tracker only reports a fix after 10 m of movement, so a user who stands still at the
 * attraction would soon have no usable fix. While there is none, the tracker is restarted this often to get one. This
 * is a workaround until US-03 gives the tracker its own GPS states.
 */
private const val LOCATION_POKE_MS = 3_000L

/**
 * The scan screen: the camera, a hint, and what happened to the last code. [preselectedId] is the attraction that the
 * check-in shortcut chose; it is only a hint, the attraction of the scanned code is the one that is claimed.
 */
@Composable
fun ScanScreen(module: MapModule, preselectedId: String?, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val access = rememberCameraAccess()
    var asked by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(access.permission) {
        if (shouldAskNow(access.permission, asked)) {
            asked = true
            access.request()
        }
    }

    val scope = rememberCoroutineScope()
    val tracker = module.tracker
    val controller = remember(module) {
        ScanController(
            scope = scope,
            clock = SystemEpochClock,
            location = { tracker.location.value },
            lookup = module::attraction,
            claim = module.checkIn::claim,
        )
    }

    // The map stops the tracker when it leaves the screen, which can happen after this screen has started it.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(controller, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            tracker.start()
            var lastPoke = 0L
            while (true) {
                val ready = controller.refreshGate().ready
                val now = SystemEpochClock.nowMillis()
                if (!ready && now - lastPoke >= LOCATION_POKE_MS) {
                    lastPoke = now
                    tracker.stop()
                    tracker.start()
                }
                delay(GATE_TICK_MS)
            }
        }
    }
    val location by tracker.location.collectAsState()
    LaunchedEffect(location) { controller.refreshGate() }

    val state by controller.state.collectAsState()
    val gate by controller.gate.collectAsState()
    val locationPermission by tracker.permission.collectAsState()
    var cameraFailed by remember { mutableStateOf(false) }
    val preselected = preselectedId?.let(module::attraction)?.name

    Box(modifier = modifier.fillMaxSize()) {
        when {
            access.permission == CameraPermission.Granted && !cameraFailed ->
                QrScannerView(
                    onCode = controller::onCode,
                    onError = { cameraFailed = true },
                    contentDescription = stringResource(Res.string.scan_camera_description),
                    modifier = Modifier.fillMaxSize(),
                )
            access.permission == CameraPermission.NotAsked ->
                CenterMessage(stringResource(Res.string.scan_camera_asking), onBack)
            cameraFailed -> CenterMessage(stringResource(Res.string.scan_camera_error), onBack)
        }

        Column(modifier = Modifier.fillMaxSize().safeDrawingPadding(), verticalArrangement = Arrangement.SpaceBetween) {
            Column(modifier = Modifier.fillMaxWidth().padding(8.dp), horizontalAlignment = Alignment.Start) {
                Surface(color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f), shape = MaterialTheme.shapes.medium) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = onBack) { Text(stringResource(Res.string.back)) }
                        Column(modifier = Modifier.padding(end = 16.dp)) {
                            Text(stringResource(Res.string.scan_title), style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = if (preselected != null) stringResource(Res.string.scan_attraction, preselected) else stringResource(Res.string.scan_hint),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
                if (locationPermission != LocationPermission.Granted) {
                    LocationPrompt(
                        permission = locationPermission,
                        onAllow = tracker::requestPermission,
                        onOpenSettings = tracker::openSettings,
                        onDismiss = {},
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }

            Box(modifier = Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.BottomCenter) {
                ScanStatus(
                    state = state,
                    waiting = !gate.ready && state !is ScanState.Success && state !is ScanState.AlreadyYours,
                    onRetry = controller::retry,
                    onDismiss = controller::dismiss,
                    onToMap = onBack,
                )
            }
        }

        // A claim of the last stop of the route shows the completion here, without waiting for the way back to the map.
        val routeState by module.routes.state.collectAsState()
        RouteCompletionDialog(state = routeState, onDismiss = module.routes::dismissCompletion)

        if (access.permission == CameraPermission.Denied) {
            // Without the camera there is nothing to scan: explain, and lead the user to the settings (AC-24).
            AlertDialog(
                onDismissRequest = onBack,
                title = { Text(stringResource(Res.string.scan_permission_title)) },
                text = { Text(stringResource(Res.string.scan_permission_message)) },
                confirmButton = { Button(onClick = access::openSettings) { Text(stringResource(Res.string.scan_permission_settings)) } },
                dismissButton = { TextButton(onClick = onBack) { Text(stringResource(Res.string.back)) } },
            )
        }
    }
}

@Composable
private fun CenterMessage(text: String, onBack: () -> Unit) {
    Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Card(modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
            Column(modifier = Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(text, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
                TextButton(onClick = onBack) { Text(stringResource(Res.string.back)) }
            }
        }
    }
}

/** The message at the bottom: the wait for the location, the request, the confirmation or the error. */
@Composable
private fun ScanStatus(state: ScanState, waiting: Boolean, onRetry: () -> Unit, onDismiss: () -> Unit, onToMap: () -> Unit) {
    when {
        state is ScanState.Success -> ResultCard(live = LiveRegionMode.Polite) {
            Text(stringResource(Res.string.scan_success_title), style = MaterialTheme.typography.titleLarge)
            state.attractionName?.let { Text(it, style = MaterialTheme.typography.titleMedium) }
            Text(stringResource(Res.string.scan_success_points, state.pointsAwarded), style = MaterialTheme.typography.headlineSmall)
            Text(stringResource(Res.string.scan_success_balance, state.pointsBalance), style = MaterialTheme.typography.bodyLarge)
            Button(onClick = onToMap) { Text(stringResource(Res.string.scan_to_map)) }
        }
        state is ScanState.AlreadyYours -> ResultCard(live = LiveRegionMode.Polite) {
            Text(stringResource(Res.string.scan_already_title), style = MaterialTheme.typography.titleLarge)
            state.attractionName?.let { Text(it, style = MaterialTheme.typography.titleMedium) }
            Text(stringResource(Res.string.scan_already_message), style = MaterialTheme.typography.bodyLarge)
            Button(onClick = onToMap) { Text(stringResource(Res.string.scan_to_map)) }
        }
        state is ScanState.Error -> ResultCard(live = LiveRegionMode.Assertive) {
            val failure = state.failure
            when (failure) {
                is ScanFailure.Closed -> failure.attractionName
                is ScanFailure.Dangerous -> failure.attractionName
                is ScanFailure.TooFar -> failure.attractionName
                else -> null
            }?.let { Text(it, style = MaterialTheme.typography.titleMedium) }
            val distance = (failure as? ScanFailure.TooFar)?.distanceM
            Text(
                text = if (distance != null) {
                    stringResource(Res.string.scan_error_too_far_distance, DistanceFormat.format(distance.toDouble(), apiLanguage()))
                } else {
                    stringResource(failure.messageRes())
                },
                style = MaterialTheme.typography.bodyLarge,
            )
            (failure as? ScanFailure.Dangerous)?.warning?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), modifier = Modifier.fillMaxWidth()) {
                TextButton(onClick = onDismiss) { Text(stringResource(Res.string.scan_dismiss)) }
                if (failure.canRetry) Button(onClick = onRetry) { Text(stringResource(Res.string.scan_retry)) }
            }
        }
        state is ScanState.Decoding || state is ScanState.Claiming -> ResultCard(live = LiveRegionMode.Polite) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 3.dp)
                Text(stringResource(Res.string.scan_checking), style = MaterialTheme.typography.bodyLarge)
            }
        }
        waiting -> ResultCard(live = LiveRegionMode.Polite) {
            Text(stringResource(Res.string.scan_wait_location), style = MaterialTheme.typography.bodyLarge)
        }
    }
}

/** A card that screen readers announce when it appears. */
@Composable
private fun ResultCard(live: LiveRegionMode, content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().semantics { liveRegion = live },
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shape = RoundedCornerShape(16.dp),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
    }
}
