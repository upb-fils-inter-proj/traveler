package ro.upb.traveler.map

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import ro.upb.traveler.route.RouteStop
import kotlin.test.Test
import kotlin.test.assertEquals

class RouteGeoJsonTest {
    private fun features(json: String): JsonArray = Json.parseToJsonElement(json).jsonObject["features"]!!.jsonArray

    private fun stop(order: Int, lat: Double, lon: Double, claimed: Boolean = false, id: String = "s$order") =
        RouteStop(id, order, 10 * order, lat, lon, "Stop $order", claimed)

    private val stops = listOf(stop(1, 45.01, 25.01), stop(2, 45.02, 25.02, claimed = true), stop(3, 45.03, 25.03))

    /** The [longitude, latitude] pairs of the line. */
    private fun linePoints(json: String): List<Pair<Double, Double>> {
        val line = features(json).single().jsonObject
        assertEquals("LineString", line.getValue("geometry").jsonObject.getValue("type").jsonPrimitive.content)
        return line.getValue("geometry").jsonObject.getValue("coordinates").jsonArray.map {
            it.jsonArray[0].jsonPrimitive.double to it.jsonArray[1].jsonPrimitive.double
        }
    }

    @Test
    fun theLineStartsAtTheUserThenGoesThroughTheStopsInOrder() {
        val points = linePoints(RouteGeoJson.line(GeoPoint(45.0, 25.0), stops))
        // GeoJSON has the longitude first.
        assertEquals(listOf(25.0 to 45.0, 25.01 to 45.01, 25.02 to 45.02, 25.03 to 45.03), points)
    }

    @Test
    fun theStopsAreOrderedByTheirOrderNotByTheirPlaceInTheList() {
        val points = linePoints(RouteGeoJson.line(GeoPoint(45.0, 25.0), stops.reversed()))
        assertEquals(listOf(45.0, 45.01, 45.02, 45.03), points.map { it.second })
    }

    @Test
    fun withoutAPositionTheLineStartsAtTheFirstStop() {
        val points = linePoints(RouteGeoJson.line(null, stops))
        assertEquals(listOf(45.01, 45.02, 45.03), points.map { it.second })
    }

    @Test
    fun aLineNeedsTwoPoints() {
        assertEquals(0, features(RouteGeoJson.line(null, listOf(stop(1, 45.01, 25.01)))).size)
        assertEquals(0, features(RouteGeoJson.line(null, emptyList())).size)
        assertEquals(1, features(RouteGeoJson.line(GeoPoint(45.0, 25.0), listOf(stop(1, 45.01, 25.01)))).size)
    }

    @Test
    fun aStopWithoutAPositionIsLeftOutOfTheLine() {
        val broken = RouteStop("x", 2, 5, null, null, "x", false)
        val points = linePoints(RouteGeoJson.line(GeoPoint(45.0, 25.0), listOf(stop(1, 45.01, 25.01), broken, stop(3, 45.03, 25.03))))
        assertEquals(listOf(45.0, 45.01, 45.03), points.map { it.second })
    }

    @Test
    fun theBadgesAreNumberedFromOneInOrderWithTheClaimedState() {
        val items = features(RouteGeoJson.badges(stops.reversed())).map { it.jsonObject }
        fun JsonObject.prop(name: String) = getValue("properties").jsonObject.getValue(name).jsonPrimitive
        assertEquals(listOf("1", "2", "3"), items.map { it.prop(PROP_LABEL).content })
        assertEquals(listOf("s1", "s2", "s3"), items.map { it.prop(PROP_ID).content })
        assertEquals(listOf(false, true, false), items.map { it.prop(PROP_STOP_CLAIMED).boolean })
        val first = items.first().getValue("geometry").jsonObject
        assertEquals("Point", first.getValue("type").jsonPrimitive.content)
        assertEquals(25.01, first.getValue("coordinates").jsonArray[0].jsonPrimitive.double)
    }

    @Test
    fun noRouteGivesEmptyCollections() {
        assertEquals(0, features(RouteGeoJson.badges(emptyList())).size)
        assertEquals(0, features(RouteGeoJson.line(GeoPoint(45.0, 25.0), emptyList())).size)
    }
}
