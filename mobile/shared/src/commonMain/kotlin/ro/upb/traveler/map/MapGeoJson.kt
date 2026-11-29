package ro.upb.traveler.map

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Name of the `kind` property of a marker feature (a [MarkerKind] in lower case), used by the style of the layers. */
const val PROP_KIND = "kind"

/** Name of the `id` property of a marker feature: the id of the attraction. */
const val PROP_ID = "id"

/** The GeoJSON of the map layers, built as text so that it can be tested without a map. */
object MapGeoJson {
    fun kindName(kind: MarkerKind): String = kind.name.lowercase()

    /** One point per attraction, with the id and the marker kind. */
    fun markers(attractions: List<MapAttraction>, highlightedId: String?): String =
        collection(
            attractions.map { attraction ->
                feature(
                    geometry = point(attraction.latitude, attraction.longitude),
                    properties = buildJsonObject {
                        put(PROP_ID, attraction.id)
                        put(PROP_KIND, kindName(markerKind(attraction, highlightedId)))
                    },
                )
            },
        )

    /** Only the highlighted attraction, for the halo behind its marker. */
    fun halo(attractions: List<MapAttraction>, highlightedId: String?): String =
        markers(attractions.filter { it.id == highlightedId && markerKind(it, highlightedId) == MarkerKind.Highlighted }, highlightedId)

    /** The danger area of each dangerous attraction: a circle of its danger radius. */
    fun dangerAreas(attractions: List<MapAttraction>): String =
        collection(
            attractions.filter { it.dangerFlag && it.dangerRadiusM > 0 }.map { attraction ->
                val ring = GeoMath.circleRing(attraction.position, attraction.dangerRadiusM.toDouble())
                feature(
                    geometry = buildJsonObject {
                        put("type", "Polygon")
                        put("coordinates", JsonArray(listOf(JsonArray(ring.map { coordinates(it.latitude, it.longitude) }))))
                    },
                    properties = buildJsonObject { put(PROP_ID, attraction.id) },
                )
            },
        )

    /** The position of the user, or an empty collection before the first fix. */
    fun user(position: GeoPoint?): String =
        collection(
            listOfNotNull(position?.let { feature(point(it.latitude, it.longitude), JsonObject(emptyMap())) }),
        )

    private fun coordinates(latitude: Double, longitude: Double): JsonElement =
        JsonArray(listOf(JsonPrimitive(longitude), JsonPrimitive(latitude)))

    private fun point(latitude: Double, longitude: Double): JsonObject = buildJsonObject {
        put("type", "Point")
        put("coordinates", coordinates(latitude, longitude))
    }

    private fun feature(geometry: JsonObject, properties: JsonObject): JsonObject = buildJsonObject {
        put("type", "Feature")
        put("geometry", geometry)
        put("properties", properties)
    }

    private fun collection(features: List<JsonObject>): String =
        buildJsonObject {
            put("type", "FeatureCollection")
            put("features", JsonArray(features))
        }.toString()
}
