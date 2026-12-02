package ro.upb.traveler.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource
import ro.upb.traveler.map.DistanceFormat
import ro.upb.traveler.map.apiLanguage
import ro.upb.traveler.resources.Res
import ro.upb.traveler.resources.card_close
import ro.upb.traveler.resources.feature_banner_routes
import ro.upb.traveler.resources.feature_route_unavailable
import ro.upb.traveler.resources.route_button
import ro.upb.traveler.resources.route_dismiss
import ro.upb.traveler.resources.route_done_bonus
import ro.upb.traveler.resources.route_done_message
import ro.upb.traveler.resources.route_done_ok
import ro.upb.traveler.resources.route_done_title
import ro.upb.traveler.resources.route_duration_description
import ro.upb.traveler.resources.route_duration_option
import ro.upb.traveler.resources.route_hide_stops
import ro.upb.traveler.resources.route_loading
import ro.upb.traveler.resources.route_nothing
import ro.upb.traveler.resources.route_panel_title
import ro.upb.traveler.resources.route_problem_network
import ro.upb.traveler.resources.route_problem_no_location
import ro.upb.traveler.resources.route_problem_unavailable
import ro.upb.traveler.resources.route_problem_unexpected
import ro.upb.traveler.resources.route_refresh
import ro.upb.traveler.resources.route_refresh_description
import ro.upb.traveler.resources.route_show_stops
import ro.upb.traveler.resources.route_stop_description
import ro.upb.traveler.resources.route_stop_description_visited
import ro.upb.traveler.resources.route_stop_points
import ro.upb.traveler.resources.route_stop_row
import ro.upb.traveler.resources.route_stop_visited
import ro.upb.traveler.resources.route_stops_left
import ro.upb.traveler.resources.route_summary
import ro.upb.traveler.resources.route_summary_no_time
import ro.upb.traveler.route.ActiveRoute
import ro.upb.traveler.route.RouteController
import ro.upb.traveler.route.RouteDuration
import ro.upb.traveler.route.RouteProblem
import ro.upb.traveler.route.RouteUiState

/** What the route controls show. */
enum class RouteEntry {
    /** The route button. */
    Button,

    /** The panel, with all its actions. */
    Panel,

    /** The panel of a route that is already on screen, with the duration choice and the refresh disabled (the routes are off). */
    FrozenPanel,

    /** A disabled control with its explanation: the routes are off and there is no route to show. */
    Unavailable,
}

/** Which of the route controls to show; plain state, so that it can be tested. */
fun routeEntry(available: Boolean, state: RouteUiState): RouteEntry = when {
    available -> if (state.panelOpen) RouteEntry.Panel else RouteEntry.Button
    state.panelOpen && state.route != null -> RouteEntry.FrozenPanel
    else -> RouteEntry.Unavailable
}

/** The route button of the map. */
@Composable
fun RouteButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    FloatingActionButton(onClick = onClick, modifier = modifier) {
        Icon(imageVector = RouteIcon, contentDescription = stringResource(Res.string.route_button))
    }
}

/**
 * The route controls above the buttons of the map: the route button, or, once a route is asked for, the panel with the
 * duration choice, the stops left, refresh and dismiss. The route itself is drawn by [RouteLineLayer] and
 * [RouteBadgeLayers]. While the answer is awaited a progress indicator shows. While the routes are switched off
 * ([available] false) the route button is a disabled control with its explanation, and a route that is already on screen
 * stays visible with its duration choice and refresh disabled; ending it is still possible, because that is done on the phone first.
 */
@Composable
fun RouteControls(
    controller: RouteController,
    state: RouteUiState,
    modifier: Modifier = Modifier,
    available: Boolean = true,
    onStart: () -> Unit = controller::start,
) {
    // A route that outlives its day disappears by itself, also while the app stays open.
    LaunchedEffect(state.route?.id, controller) {
        val wait = controller.millisToExpiry() ?: return@LaunchedEffect
        delay(wait)
        controller.dropIfExpired()
    }
    val entry = routeEntry(available, state)
    if (entry == RouteEntry.Unavailable) {
        UnavailableFab(RouteIcon, stringResource(Res.string.feature_route_unavailable), modifier)
    } else if (entry == RouteEntry.Button) {
        RouteButton(onClick = onStart, modifier = modifier)
    } else {
        RoutePanel(
            state = state,
            onDuration = controller::selectDuration,
            onRefresh = controller::refresh,
            onDismiss = controller::dismiss,
            onClose = controller::closePanel,
            modifier = modifier,
            actionsEnabled = entry == RouteEntry.Panel,
        )
    }
}

@Composable
fun RoutePanel(
    state: RouteUiState,
    onDuration: (RouteDuration) -> Unit,
    onRefresh: () -> Unit,
    onDismiss: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    actionsEnabled: Boolean = true,
) {
    var showStops by rememberSaveable { mutableStateOf(false) }
    val route = state.route
    Card(modifier = modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(Res.string.route_panel_title), style = MaterialTheme.typography.titleSmall)

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RouteDuration.entries.forEach { duration ->
                    val description = stringResource(Res.string.route_duration_description, duration.minutes)
                    FilterChip(
                        selected = state.duration == duration,
                        onClick = { onDuration(duration) },
                        enabled = actionsEnabled,
                        label = { Text(stringResource(Res.string.route_duration_option, duration.minutes)) },
                        modifier = Modifier.semantics { contentDescription = description },
                    )
                }
            }

            if (!actionsEnabled) {
                Text(
                    text = stringResource(Res.string.feature_banner_routes),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            if (state.loading) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 3.dp)
                    Text(stringResource(Res.string.route_loading), style = MaterialTheme.typography.bodyMedium)
                }
            }
            state.problem?.let { problem ->
                Text(
                    text = stringResource(problem.messageRes()),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
                )
            }
            if (state.nothingInReach && !state.loading) {
                Text(
                    text = stringResource(Res.string.route_nothing),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }

            if (route != null) {
                // Read out again by screen readers each time it changes, so a claim is heard as "2 of 5 stops left".
                Text(
                    text = stringResource(Res.string.route_stops_left, route.stopsLeft, route.stopCount),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
                Text(text = routeSummary(route), style = MaterialTheme.typography.bodySmall)
                if (showStops) RouteStopList(route)
            }

            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                val refreshDescription = stringResource(Res.string.route_refresh_description)
                TextButton(onClick = onRefresh, enabled = !state.loading && actionsEnabled, modifier = Modifier.semantics { contentDescription = refreshDescription }) {
                    Text(stringResource(Res.string.route_refresh))
                }
                if (route != null) {
                    TextButton(onClick = onDismiss) { Text(stringResource(Res.string.route_dismiss)) }
                    TextButton(onClick = { showStops = !showStops }) {
                        Text(stringResource(if (showStops) Res.string.route_hide_stops else Res.string.route_show_stops))
                    }
                } else {
                    TextButton(onClick = onClose) { Text(stringResource(Res.string.card_close)) }
                }
            }
        }
    }
}

@Composable
private fun routeSummary(route: ActiveRoute): String {
    val distance = DistanceFormat.format(route.distanceM(), apiLanguage())
    val minutes = route.totalMinutes
    return if (minutes != null && minutes > 0) {
        stringResource(Res.string.route_summary, distance, minutes)
    } else {
        stringResource(Res.string.route_summary_no_time, distance)
    }
}

/** The stops in order with the points they were pinned at when the route was made, not the points of the catalogue now. */
@Composable
private fun RouteStopList(route: ActiveRoute) {
    Column(modifier = Modifier.heightIn(max = 168.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        route.stops.forEach { stop ->
            val description = stringResource(
                if (stop.claimed) Res.string.route_stop_description_visited else Res.string.route_stop_description,
                stop.order,
                stop.name,
                stop.pinnedPoints,
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) { contentDescription = description },
            ) {
                Text(stringResource(Res.string.route_stop_row, stop.order, stop.name), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                Text(
                    text = stringResource(Res.string.route_stop_points, stop.pinnedPoints) + if (stop.claimed) " · " + stringResource(Res.string.route_stop_visited) else "",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

private fun RouteProblem.messageRes() = when (this) {
    RouteProblem.NoLocation -> Res.string.route_problem_no_location
    RouteProblem.Network -> Res.string.route_problem_network
    RouteProblem.Unavailable -> Res.string.route_problem_unavailable
    RouteProblem.Unexpected -> Res.string.route_problem_unexpected
}

/**
 * The completion screen of a route: shown as soon as the claim answer says the route is completed, with the bonus that was
 * added to the balance. It is a dialog that screen readers announce when it opens. Nothing is shown without a completion.
 */
@Composable
fun RouteCompletionDialog(state: RouteUiState, onDismiss: () -> Unit) {
    val completion = state.completion ?: return
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.route_done_title), modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive }) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
                Text(stringResource(Res.string.route_done_message), style = MaterialTheme.typography.bodyLarge)
                Text(stringResource(Res.string.route_done_bonus, completion.bonusPoints), style = MaterialTheme.typography.headlineSmall)
            }
        },
        confirmButton = { Button(onClick = onDismiss) { Text(stringResource(Res.string.route_done_ok)) } },
    )
}
