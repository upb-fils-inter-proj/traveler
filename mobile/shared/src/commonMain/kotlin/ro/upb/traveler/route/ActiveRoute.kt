package ro.upb.traveler.route

import ro.upb.traveler.api.RouteDto
import ro.upb.traveler.map.GeoMath
import ro.upb.traveler.map.GeoPoint
import kotlin.time.Instant

/** The durations the user can choose for a route, in minutes. [Hour] is the default. */
enum class RouteDuration(val minutes: Int) {
    HalfHour(30),
    Hour(60),
    TwoHours(120),
    ;

    companion object {
        val Default = Hour

        fun fromMinutes(minutes: Int): RouteDuration? = entries.firstOrNull { it.minutes == minutes }
    }
}

/** One stop of the active route. [pinnedPoints] are the points it had when the route was made. */
data class RouteStop(
    val attractionId: String,
    val order: Int,
    val pinnedPoints: Int,
    val latitude: Double?,
    val longitude: Double?,
    val name: String,
    val claimed: Boolean,
) {
    val position: GeoPoint? get() = if (latitude != null && longitude != null) GeoPoint(latitude, longitude) else null
}

/**
 * The active recommended route as the app keeps it. [expiresAtMillis] is the end of the local day of the route. The
 * number of stops left is counted from the stops, so it is always right after the app has marked a stop claimed.
 */
data class ActiveRoute(
    val id: String,
    val durationMinutes: Int,
    val totalMinutes: Int?,
    val expiresAtMillis: Long,
    val stops: List<RouteStop>,
) {
    val stopsLeft: Int get() = stops.count { !it.claimed }
    val stopCount: Int get() = stops.size

    fun hasStop(attractionId: String): Boolean = stops.any { it.attractionId == attractionId }

    fun isExpired(nowMillis: Long): Boolean = nowMillis >= expiresAtMillis

    /** The pinned points of [attractionId] when it is a stop of this route. */
    fun pinnedPoints(attractionId: String): Int? = stops.firstOrNull { it.attractionId == attractionId }?.pinnedPoints

    /** The same route with the stop of [attractionId] claimed (unchanged when it is not on the route). */
    fun withClaimed(attractionId: String): ActiveRoute =
        if (hasStop(attractionId)) copy(stops = stops.map { if (it.attractionId == attractionId) it.copy(claimed = true) else it }) else this

    /** Straight-line length of the route from the first stop to the last, in metres (the backend sends no distance). */
    fun distanceM(): Double =
        stops.mapNotNull { it.position }.zipWithNext { a, b -> GeoMath.distanceM(a, b) }.sum()
}

/**
 * The route of an answer of the backend, with the stops in their order. Null when the answer is not usable: it has no
 * id, no stops, or an `expiresAt` that cannot be read.
 */
fun RouteDto.toActiveRoute(): ActiveRoute? {
    val routeId = id ?: return null
    val expires = expiresAt?.let { runCatching { Instant.parse(it).toEpochMilliseconds() }.getOrNull() } ?: return null
    if (stops.isEmpty()) return null
    return ActiveRoute(
        id = routeId,
        durationMinutes = durationMinutes,
        totalMinutes = totalMinutes,
        expiresAtMillis = expires,
        stops = stops.sortedBy { it.order }.map {
            RouteStop(it.attractionId, it.order, it.pinnedPoints, it.location?.lat, it.location?.lon, it.name, it.claimed)
        },
    )
}
