package ro.upb.traveler.api

import kotlinx.serialization.Serializable

/**
 * A danger alert of `GET /routes/current/alerts`: an attraction of the active route that the administrators flagged.
 * [pointsAwarded] is what the user received for the stop that the flag completed (0 when nothing was awarded).
 * [flaggedAt] is an ISO instant.
 */
@Serializable
data class AlertDto(
    val attractionId: String,
    val name: String = "",
    val dangerMessage: String = "",
    val dangerRadiusM: Int = 0,
    val location: RouteLocationDto? = null,
    val flaggedAt: String = "",
    val pointsAwarded: Int = 0,
)

/** Answer 200 of `GET /routes/current/alerts`. [serverTime] is the `since` of the next call. */
@Serializable
data class AlertsDto(val alerts: List<AlertDto> = emptyList(), val serverTime: String)

/** Body of `PUT /me/device-token`. [platform] is `android` or `ios`. */
@Serializable
data class DeviceTokenDto(val platform: String, val token: String)

/** Result of `GET /routes/current/alerts`. */
sealed interface AlertsResponse {
    data class Alerts(val alerts: AlertsDto) : AlertsResponse

    /** 204: the user has no active route, so there is nothing to poll. */
    data object NoRoute : AlertsResponse
}
