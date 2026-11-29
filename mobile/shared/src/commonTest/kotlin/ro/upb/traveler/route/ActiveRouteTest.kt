package ro.upb.traveler.route

import ro.upb.traveler.api.RouteDto
import ro.upb.traveler.api.RouteLocationDto
import ro.upb.traveler.api.RouteStopDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ActiveRouteTest {
    private fun dto(expiresAt: String? = "2026-12-02T00:00:00+02:00") = RouteDto(
        id = "r1",
        durationMinutes = 60,
        totalMinutes = 50,
        expiresAt = expiresAt,
        stopsLeft = 2,
        stops = listOf(
            RouteStopDto("b", 2, 25, RouteLocationDto(45.02, 25.02), "B", true),
            RouteStopDto("a", 1, 40, RouteLocationDto(45.01, 25.01), "A", false),
        ),
    )

    @Test
    fun theDurationsAre30_60And120WithSixtyAsDefault() {
        assertEquals(listOf(30, 60, 120), RouteDuration.entries.map { it.minutes })
        assertEquals(60, RouteDuration.Default.minutes)
        assertNull(RouteDuration.fromMinutes(45))
        assertEquals(RouteDuration.TwoHours, RouteDuration.fromMinutes(120))
    }

    @Test
    fun theAnswerBecomesARouteWithOrderedStopsAndTheExpiryInMillis() {
        val route = dto().toActiveRoute()!!
        assertEquals(listOf("a", "b"), route.stops.map { it.attractionId })
        // Midnight of 2 December in Bucharest (UTC+2) is 22:00 UTC on 1 December.
        assertEquals(1_796_162_400_000L, route.expiresAtMillis)
        assertEquals(1, route.stopsLeft)
        assertEquals(40, route.pinnedPoints("a"))
        assertNull(route.pinnedPoints("zzz"))
    }

    @Test
    fun anUnusableAnswerGivesNoRoute() {
        assertNull(dto(expiresAt = null).toActiveRoute())
        assertNull(dto(expiresAt = "tomorrow").toActiveRoute())
        assertNull(dto().copy(id = null).toActiveRoute())
        assertNull(dto().copy(stops = emptyList()).toActiveRoute())
    }

    @Test
    fun claimingAStopLowersTheStopsLeftAndOtherAttractionsChangeNothing() {
        val route = dto().toActiveRoute()!!
        assertEquals(route, route.withClaimed("not-on-the-route"))
        val after = route.withClaimed("a")
        assertEquals(0, after.stopsLeft)
        assertEquals(2, after.stopCount)
        // A second claim of the same stop does not count twice.
        assertEquals(after, after.withClaimed("a"))
    }

    @Test
    fun theRouteExpiresAtItsExpiryTime() {
        val route = dto().toActiveRoute()!!
        assertFalse(route.isExpired(route.expiresAtMillis - 1))
        assertTrue(route.isExpired(route.expiresAtMillis))
    }

    @Test
    fun theDistanceAddsUpTheLegsBetweenTheStops() {
        val route = dto().toActiveRoute()!!
        // One leg of about 0.01 degrees north and east: roughly 1.4 km.
        assertTrue(route.distanceM() in 1_300.0..1_500.0, "was ${route.distanceM()}")
    }
}
