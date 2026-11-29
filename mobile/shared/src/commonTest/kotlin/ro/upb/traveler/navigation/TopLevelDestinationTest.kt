package ro.upb.traveler.navigation

import kotlin.test.Test
import kotlin.test.assertEquals

class TopLevelDestinationTest {
    @Test
    fun bottomBarOrderAndStartScreen() {
        assertEquals(
            listOf("map", "marketplace", "vouchers", "profile"),
            TopLevelDestination.entries.map { it.route },
        )
        assertEquals(TopLevelDestination.Map, TopLevelDestination.start)
    }

    @Test
    fun routesAreUnique() {
        val routes = TopLevelDestination.entries.map { it.route } + SCAN_ROUTE
        assertEquals(routes.size, routes.toSet().size)
    }

    @Test
    fun theScanRouteCarriesTheAttractionOfTheShortcut() {
        assertEquals("scan", scanRoute())
        assertEquals("scan?attractionId=2f1c", scanRoute("2f1c"))
        assertEquals("scan?attractionId={attractionId}", SCAN_ROUTE_PATTERN)
    }
}
