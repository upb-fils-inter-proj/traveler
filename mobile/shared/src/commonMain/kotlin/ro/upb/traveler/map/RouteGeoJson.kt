package ro.upb.traveler.map

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import ro.upb.traveler.route.RouteStop

/** Name of the property of a badge feature with the number written in it (the order of the stop, from 1). */
const val PROP_LABEL = "label"

/** Name of the property of a badge feature with the state of the stop: [STOP_PENDING] or [STOP_CLAIMED]. */
const val PROP_STOP_STATE = "state"

const val STOP_PENDING = "pending"
const val STOP_CLAIMED = "claimed"

/**
 * The GeoJSON of a recommended route, built as text like [MapGeoJson], so that it can be tested without a map. The route
 * is a straight line through the stops in order (there is no navigation along streets), with a numbered badge on
 * each stop.
 */
object RouteGeoJson {
    /**
     * One LineString: the position of the user (when it is known), then stop 1, 2, ... n. Stops without a position are
     * left out. A line needs two points, so with fewer the collection is empty.
     */
    fun line(user: GeoPoint?, stops: List<RouteStop>): String {
        val points = listOfNotNull(user) + stops.sortedBy { it.order }.mapNotNull { it.position }
        val features = if (points.size < 2) {
            emptyList()
        } else {
            listOf(
                feature(
                    geometry = buildJsonObject {
                        put("type", "LineString")
                        put("coordinates", JsonArray(points.map { coordinates(it.latitude, it.longitude) }))
                    },
                    properties = JsonObject(emptyMap()),
                ),
            )
        }
        return collection(features)
    }

    /** One point per stop, in order, with the label `1`, `2`, ... (the order of the stop) and its state (pending or claimed). */
    fun badges(stops: List<RouteStop>): String =
        collection(
            stops.sortedBy { it.order }.mapNotNull { stop ->
                val position = stop.position ?: return@mapNotNull null
                feature(
                    geometry = buildJsonObject {
                        put("type", "Point")
                        put("coordinates", coordinates(position.latitude, position.longitude))
                    },
                    properties = buildJsonObject {
                        put(PROP_ID, stop.attractionId)
                        put(PROP_LABEL, stop.order.toString())
                        put(PROP_STOP_STATE, if (stop.claimed) STOP_CLAIMED else STOP_PENDING)
                    },
                )
            },
        )

    private fun coordinates(latitude: Double, longitude: Double): JsonElement =
        JsonArray(listOf(JsonPrimitive(longitude), JsonPrimitive(latitude)))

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
