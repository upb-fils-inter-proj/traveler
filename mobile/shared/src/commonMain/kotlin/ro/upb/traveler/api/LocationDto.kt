package ro.upb.traveler.api

import kotlinx.serialization.Serializable

/** Body of `POST /me/location`. [recordedAt] is the time of the fix on the phone, ISO-8601 in UTC. */
@Serializable
data class LocationReport(val lat: Double, val lon: Double, val accuracyM: Float, val recordedAt: String)

/** What the backend did with a position. A failure (5xx, no network) is thrown instead. */
enum class LocationReportResult {
    /** 204: stored. */
    Accepted,

    /** 400: the position is not valid any more (`recordedAt` more than 2 minutes ahead or more than 10 minutes old). It is dropped. */
    Rejected,

    /** 429: more than 2 per second. The sender backs off. */
    RateLimited,
}
