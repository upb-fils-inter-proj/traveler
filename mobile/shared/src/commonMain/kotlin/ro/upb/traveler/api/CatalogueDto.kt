package ro.upb.traveler.api

import kotlinx.serialization.Serializable

/** Answer of `GET /attractions`: the whole catalogue of the user, in one language. Removed attractions are absent. */
@Serializable
data class CatalogueDto(val version: Long, val attractions: List<AttractionDto> = emptyList())

@Serializable
data class LocationDto(val lat: Double, val lon: Double)

/** One attraction of the catalogue. [photoUrl] is a path of the API (for example `/attractions/{id}/photo?v=3`). */
@Serializable
data class AttractionDto(
    val id: String,
    val status: String,
    val location: LocationDto,
    val pointValue: Long = 0,
    val visitMinutes: Long = 0,
    val dangerFlag: Boolean = false,
    val dangerMessage: String? = null,
    val dangerRadiusM: Long = 0,
    val name: String = "",
    val description: String = "",
    val history: String = "",
    val photoUrl: String? = null,
    val claimed: Boolean = false,
    val distanceM: Double? = null,
)

/** Result of asking for the catalogue. */
sealed interface CatalogueResponse {
    /** 304: the version of the app is the current one. */
    data object NotModified : CatalogueResponse

    /** 200: the full catalogue. */
    data class Updated(val catalogue: CatalogueDto) : CatalogueResponse
}
