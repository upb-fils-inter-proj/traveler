package ro.upb.traveler.api

import kotlinx.serialization.Serializable

/** Body of `POST /routes`: the position of the phone and the wanted duration (30, 60 or 120 minutes). */
@Serializable
data class RouteRequestDto(val lat: Double, val lon: Double, val durationMinutes: Int)

@Serializable
data class RouteLocationDto(val lat: Double, val lon: Double)

/**
 * One stop of a route. [pinnedPoints] are the points of the stop when the route was made: they do not follow later
 * edits of the attraction. [location] can be missing in routes that the backend stored without it.
 */
@Serializable
data class RouteStopDto(
    val attractionId: String,
    val order: Int,
    val pinnedPoints: Int,
    val location: RouteLocationDto? = null,
    val name: String = "",
    val claimed: Boolean = false,
)

/**
 * A route as `POST /routes` and `GET /routes/current` answer. [expiresAt] is an ISO date-time with an offset (the end of
 * the local day). [totalMinutes] is null for routes made before the backend stored it. [reason] is only set when no
 * route could be made.
 */
@Serializable
data class RouteDto(
    val id: String? = null,
    val durationMinutes: Int,
    val totalMinutes: Int? = null,
    val expiresAt: String? = null,
    val stopsLeft: Int = 0,
    val stops: List<RouteStopDto> = emptyList(),
    val reason: String? = null,
)

/** Result of `POST /routes`. */
sealed interface RouteGeneration {
    /** 201: a new route (the previous one has ended). */
    data class Created(val route: RouteDto) : RouteGeneration

    /** 200 with no stops: nothing open and unclaimed is in reach. The previous route has ended too. */
    data class NothingInReach(val reason: String?) : RouteGeneration
}

/** Result of `GET /routes/current`. */
sealed interface CurrentRoute {
    data class Active(val route: RouteDto) : CurrentRoute

    /** 204: the user has no active route (dismissed, completed or expired). */
    data object None : CurrentRoute
}

const val REASON_NO_ATTRACTIONS_IN_REACH = "NO_ATTRACTIONS_IN_REACH"
