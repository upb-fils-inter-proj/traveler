package ro.upb.traveler.map

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import ro.upb.traveler.map.MapFixtures.attraction
import kotlin.test.Test
import kotlin.test.assertEquals

class MapGeoJsonTest {
    private fun features(json: String): JsonArray = Json.parseToJsonElement(json).jsonObject["features"]!!.jsonArray

    private fun JsonObject.property(name: String) = getValue("properties").jsonObject.getValue(name).jsonPrimitive.content

    @Test
    fun markersCarryTheIdAndTheKindAndLongitudeComesFirst() {
        val items = features(
            MapGeoJson.markers(
                listOf(attraction("a"), attraction("b", claimed = true), attraction("c", danger = true), attraction("d")),
                highlightedId = "d",
            ),
        ).map { it.jsonObject }

        assertEquals(listOf("a", "b", "c", "d"), items.map { it.property(PROP_ID) })
        assertEquals(listOf("unclaimed", "claimed", "dangerous", "highlighted"), items.map { it.property(PROP_KIND) })
        val coordinates = items.first().getValue("geometry").jsonObject.getValue("coordinates").jsonArray
        assertEquals(MapFixtures.PELES_LON, coordinates[0].jsonPrimitive.double)
        assertEquals(MapFixtures.PELES_LAT, coordinates[1].jsonPrimitive.double)
    }

    @Test
    fun theHaloIsOnlyForTheHighlightedAttraction() {
        val items = listOf(attraction("a"), attraction("b"))
        assertEquals(1, features(MapGeoJson.halo(items, "b")).size)
        assertEquals(0, features(MapGeoJson.halo(items, null)).size)
        assertEquals(0, features(MapGeoJson.halo(listOf(attraction("a", danger = true)), "a")).size)
    }

    @Test
    fun dangerAreasAreClosedCirclesOfTheDangerRadius() {
        val items = features(MapGeoJson.dangerAreas(listOf(attraction("ok"), attraction("bad", danger = true, dangerRadiusM = 150)))).map { it.jsonObject }

        assertEquals(1, items.size)
        assertEquals("bad", items.single().property(PROP_ID))
        val geometry = items.single().getValue("geometry").jsonObject
        assertEquals("Polygon", geometry.getValue("type").jsonPrimitive.content)
        val ring = geometry.getValue("coordinates").jsonArray.single().jsonArray
        assertEquals(ring.first(), ring.last())
        val center = GeoPoint(MapFixtures.PELES_LAT, MapFixtures.PELES_LON)
        ring.forEach {
            val lonLat = it.jsonArray
            val d = GeoMath.distanceM(center, GeoPoint(lonLat[1].jsonPrimitive.double, lonLat[0].jsonPrimitive.double))
            assertEquals(150.0, d, 0.01)
        }
    }

    @Test
    fun aDangerFlagWithoutRadiusHasNoArea() {
        assertEquals(0, features(MapGeoJson.dangerAreas(listOf(attraction("bad", danger = true, dangerRadiusM = 0)))).size)
    }

    @Test
    fun theUserPointIsEmptyUntilThereIsAFix() {
        assertEquals(0, features(MapGeoJson.user(null)).size)
        assertEquals(1, features(MapGeoJson.user(GeoPoint(45.35, 25.55))).size)
    }
}
