package ro.upb.traveler.api

import kotlinx.serialization.Serializable

/** Body of `POST /claims`: the scanned text and the position of the phone. */
@Serializable
data class ClaimRequestDto(val qrToken: String, val lat: Double, val lon: Double, val accuracyM: Double)

/** Answer of `POST /claims` (201). */
@Serializable
data class ClaimDto(val attractionId: String, val pointsAwarded: Int, val pointsBalance: Int, val claimedAt: String)

/** The `code` of an error answer of `POST /claims` (a ProblemDetail with this extra property). */
@Serializable
internal data class ClaimProblemDto(val code: String? = null)

/** Why the backend refused a check-in. [Unexpected] covers every answer that has no known code. */
enum class ClaimRefusal {
    InvalidCode,
    AlreadyClaimed,
    Closed,
    Dangerous,
    WeakGps,
    TooFar,
    ProfileIncomplete,
    QrNotConfigured,
    Unexpected,
    ;

    companion object {
        fun fromCode(code: String?): ClaimRefusal = when (code) {
            "INVALID_CODE" -> InvalidCode
            "ALREADY_CLAIMED" -> AlreadyClaimed
            "CLOSED" -> Closed
            "DANGEROUS" -> Dangerous
            "WEAK_GPS" -> WeakGps
            "TOO_FAR" -> TooFar
            "PROFILE_INCOMPLETE" -> ProfileIncomplete
            "QR_NOT_CONFIGURED" -> QrNotConfigured
            else -> Unexpected
        }
    }
}

/** Result of `POST /claims`. Connection errors are thrown as [NetworkException] instead. */
sealed interface ClaimResponse {
    data class Claimed(val claim: ClaimDto) : ClaimResponse

    data class Refused(val reason: ClaimRefusal, val status: Int) : ClaimResponse
}
