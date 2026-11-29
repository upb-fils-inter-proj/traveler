package ro.upb.traveler.map

import ro.upb.traveler.db.Attraction

/** How an attraction is drawn on the map. */
enum class MarkerKind {
    /** Open, not visited by the user yet. */
    Unclaimed,

    /** The user has checked in here. */
    Claimed,

    /** Closed by the administrators (and not visited). */
    Closed,

    /** Flagged as dangerous: red, with its danger radius as a red circle. */
    Dangerous,

    /** The user is within 50 m of it and can check in. */
    Highlighted,
}

/** An attraction as the map and the cards need it, with the texts in the language of the cache. */
data class MapAttraction(
    val id: String,
    val name: String,
    val description: String,
    val history: String,
    val latitude: Double,
    val longitude: Double,
    val pointValue: Long,
    val open: Boolean,
    val claimed: Boolean,
    val dangerFlag: Boolean,
    val dangerMessage: String?,
    val dangerRadiusM: Long,
    /** Path of the photo on the API, null when the attraction has none. */
    val photoPath: String?,
) {
    val position: GeoPoint get() = GeoPoint(latitude, longitude)

    /** The attractions that the check-in shortcut can offer: open, not visited and not dangerous. */
    val canCheckIn: Boolean get() = open && !claimed && !dangerFlag
}

const val STATUS_OPEN = "open"

/** Marker of [attraction]. Danger wins over everything, then the highlight, then claimed, then closed. */
fun markerKind(attraction: MapAttraction, highlightedId: String?): MarkerKind = when {
    attraction.dangerFlag -> MarkerKind.Dangerous
    attraction.id == highlightedId -> MarkerKind.Highlighted
    attraction.claimed -> MarkerKind.Claimed
    !attraction.open -> MarkerKind.Closed
    else -> MarkerKind.Unclaimed
}

/** [lang] is `ro` or `en`. A text that is missing in that language falls back to the other one. */
fun Attraction.toMapAttraction(lang: String): MapAttraction {
    val english = lang == "en"
    fun pick(ro: String, en: String) = (if (english) en.ifEmpty { ro } else ro.ifEmpty { en })
    return MapAttraction(
        id = id,
        name = pick(name_ro, name_en),
        description = pick(description_ro, description_en),
        history = pick(history_ro, history_en),
        latitude = latitude,
        longitude = longitude,
        pointValue = point_value,
        open = status == STATUS_OPEN,
        claimed = claimed,
        dangerFlag = danger_flag,
        dangerMessage = danger_message,
        dangerRadiusM = danger_radius_m,
        photoPath = photo_key,
    )
}
