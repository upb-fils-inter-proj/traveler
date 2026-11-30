package ro.upb.traveler.data

import ro.upb.traveler.db.TravelerDatabase
import ro.upb.traveler.route.ActiveRoute
import ro.upb.traveler.route.RoutePersistence
import ro.upb.traveler.route.RouteStop

/**
 * The active route in the local database, so that it survives an app restart. It holds at most one route, of one user.
 * The route is deleted when it expires, is dismissed or completed, or the user signs out ([clear]).
 */
class RouteStore(private val database: TravelerDatabase) : RoutePersistence {
    private val queries get() = database.routeQueries

    /** Replaces the stored route with [route] (of [userId]) in one transaction. */
    override fun save(userId: String, route: ActiveRoute) {
        database.transaction {
            queries.deleteStops()
            queries.insertRoute(route.id, userId, route.durationMinutes.toLong(), route.totalMinutes?.toLong(), route.expiresAtMillis)
            route.stops.forEach { stop ->
                queries.insertStop(stop.order.toLong(), stop.attractionId, stop.pinnedPoints.toLong(), stop.latitude, stop.longitude, stop.name, stop.claimed)
            }
        }
    }

    /**
     * The stored route of [userId], or null. A route of another user, or one that is past its `expiresAt` at [nowMillis],
     * is deleted instead of returned.
     */
    override fun load(userId: String, nowMillis: Long): ActiveRoute? {
        val header = queries.selectRoute().executeAsOneOrNull() ?: return null
        if (header.user_id != userId || nowMillis >= header.expires_at) {
            clear()
            return null
        }
        val stops = queries.selectStops().executeAsList().map { row ->
            RouteStop(row.attraction_id, row.position.toInt(), row.pinned_points.toInt(), row.latitude, row.longitude, row.name, row.claimed)
        }
        if (stops.isEmpty()) {
            clear()
            return null
        }
        return ActiveRoute(header.route_id, header.duration_minutes.toInt(), header.total_minutes?.toInt(), header.expires_at, stops)
    }

    /** Marks the stop of [attractionId] as claimed. An attraction that is not a stop changes nothing. */
    override fun markClaimed(attractionId: String) {
        queries.markStopClaimed(attractionId)
    }

    override fun clear() {
        database.transaction {
            queries.deleteStops()
            queries.deleteRoute()
        }
    }
}
