package ro.upb.traveler.api

import io.ktor.client.call.body
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.serialization.Serializable

/** Body of `PUT /me/profile`. [phone] is in E.164 form and [code] is the SMS code sent to it. */
@Serializable
data class ProfileRequest(
    val firstName: String,
    val lastName: String,
    val phone: String,
    val code: String,
    val ageConfirmed: Boolean,
    val language: String,
)

/** Answer of `GET` and `PUT /me/profile`. */
@Serializable
data class ProfileDto(
    val userId: String,
    val firstName: String,
    val lastName: String,
    val phone: String,
    val language: String? = null,
    val pointsBalance: Long = 0,
    val status: String? = null,
)

@Serializable
private data class SendCodeBody(val phone: String)

@Serializable
private data class FieldErrorBody(val field: String? = null, val code: String? = null)

/** The parts of the backend's ProblemDetail the app uses. */
@Serializable
private data class ProblemBody(val code: String? = null, val errors: List<FieldErrorBody> = emptyList())

/** Answer of `POST /me/phone/send-code`. */
sealed interface SendCodeResult {
    /** 202: the SMS is on its way. */
    data object Sent : SendCodeResult

    /** 400: the backend does not accept the number. */
    data object PhoneInvalid : SendCodeResult

    /** 409: another account has this number. */
    data object PhoneAlreadyUsed : SendCodeResult

    /** 429: too many codes. [retryAfterSeconds] is the `Retry-After` header. */
    data class RateLimited(val retryAfterSeconds: Int) : SendCodeResult
}

/** Answer of `PUT /me/profile`. */
sealed interface SaveProfileResult {
    data class Saved(val profile: ProfileDto) : SaveProfileResult

    /** 400 `VALIDATION_FAILED` with the field `ageConfirmed`. */
    data object AgeNotConfirmed : SaveProfileResult

    /** 400 `VALIDATION_FAILED` for other fields: field name to error code (`REQUIRED`, `TOO_LONG`, ...). */
    data class FieldErrors(val errors: Map<String, String>) : SaveProfileResult

    data object CodeInvalid : SaveProfileResult

    data object CodeExpired : SaveProfileResult

    data object TooManyAttempts : SaveProfileResult

    data object PhoneAlreadyUsed : SaveProfileResult

    /** 429 on this call, with the `Retry-After` header. */
    data class RateLimited(val retryAfterSeconds: Int) : SaveProfileResult
}

/** Answer of `GET /me/profile`. */
sealed interface ProfileResult {
    data class Found(val profile: ProfileDto) : ProfileResult

    /** 404 `PROFILE_NOT_FOUND`: the profile is not completed yet. */
    data object NotFound : ProfileResult
}

/** Used when a 429 has no usable `Retry-After`. */
const val DEFAULT_RETRY_AFTER_SECONDS = 60

private suspend fun io.ktor.client.statement.HttpResponse.problem(): ProblemBody =
    try {
        body<ProblemBody>()
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        ProblemBody()
    }

private fun io.ktor.client.statement.HttpResponse.retryAfter(): Int =
    headers[HttpHeaders.RetryAfter]?.trim()?.toIntOrNull()?.takeIf { it > 0 } ?: DEFAULT_RETRY_AFTER_SECONDS

/** `POST /me/phone/send-code`. Other statuses throw [ApiException]. */
suspend fun TouristApi.sendPhoneCode(phone: String): SendCodeResult {
    val response = request("/me/phone/send-code") {
        method = HttpMethod.Post
        contentType(ContentType.Application.Json)
        setBody(SendCodeBody(phone))
    }
    return when {
        response.status == HttpStatusCode.Accepted || response.status.isSuccess() -> SendCodeResult.Sent
        response.status == HttpStatusCode.TooManyRequests -> SendCodeResult.RateLimited(response.retryAfter())
        response.status == HttpStatusCode.Conflict -> SendCodeResult.PhoneAlreadyUsed
        response.status == HttpStatusCode.BadRequest -> SendCodeResult.PhoneInvalid
        else -> throw ApiException(response.status.value)
    }
}

/** `PUT /me/profile`. Other statuses throw [ApiException]. */
suspend fun TouristApi.saveProfile(profile: ProfileRequest): SaveProfileResult {
    val response = request("/me/profile") {
        method = HttpMethod.Put
        contentType(ContentType.Application.Json)
        setBody(profile)
    }
    if (response.status.isSuccess()) return SaveProfileResult.Saved(response.body<ProfileDto>())
    return when (response.status) {
        HttpStatusCode.TooManyRequests -> SaveProfileResult.RateLimited(response.retryAfter())
        HttpStatusCode.Conflict -> SaveProfileResult.PhoneAlreadyUsed
        HttpStatusCode.BadRequest -> {
            val problem = response.problem()
            when (problem.code) {
                "CODE_INVALID" -> SaveProfileResult.CodeInvalid
                "CODE_EXPIRED" -> SaveProfileResult.CodeExpired
                "TOO_MANY_ATTEMPTS" -> SaveProfileResult.TooManyAttempts
                "VALIDATION_FAILED" -> {
                    val errors = problem.errors.mapNotNull { e -> e.field?.let { it to (e.code ?: "INVALID") } }.toMap()
                    when {
                        errors["ageConfirmed"] == "AGE_NOT_CONFIRMED" -> SaveProfileResult.AgeNotConfirmed
                        // The backend checks the length of the code with the message CODE_INVALID.
                        errors["code"] == "CODE_INVALID" -> SaveProfileResult.CodeInvalid
                        else -> SaveProfileResult.FieldErrors(errors)
                    }
                }
                else -> throw ApiException(response.status.value)
            }
        }
        else -> throw ApiException(response.status.value)
    }
}

/** `GET /me/profile`. */
suspend fun TouristApi.loadProfile(): ProfileResult {
    val response = request("/me/profile") { method = HttpMethod.Get }
    return when {
        response.status.isSuccess() -> ProfileResult.Found(response.body<ProfileDto>())
        response.status == HttpStatusCode.NotFound -> ProfileResult.NotFound
        else -> throw ApiException(response.status.value)
    }
}
