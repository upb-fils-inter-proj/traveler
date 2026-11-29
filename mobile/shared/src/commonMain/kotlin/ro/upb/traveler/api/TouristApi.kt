package ro.upb.traveler.api

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.request.url
import io.ktor.http.ContentType
import io.ktor.client.statement.HttpResponse
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Account status in the answer of `POST /auth/session`. */
@Serializable
enum class SessionStatus {
    @SerialName("profile_pending") ProfilePending,

    @SerialName("active") Active,

    @SerialName("deactivated") Deactivated,
}

/** Answer of `POST /auth/session`. */
@Serializable
data class SessionDto(val userId: String, val status: SessionStatus, val profileComplete: Boolean)

/** Result of starting the session on the backend. */
sealed interface SessionResult {
    data class Started(val session: SessionDto) : SessionResult

    /** 403: the account was deactivated. */
    data object Deactivated : SessionResult
}

/** The backend calls of the app: authentication, catalogue, photos and the position of the user. */
class TouristApi(private val api: ApiClient, private val http: HttpClient, private val baseUrl: String) {
    /**
     * `POST /auth/session`. Must be the first call after every login: until then the backend answers 403
     * ("No session for this account") to all other calls.
     */
    suspend fun startSession(): SessionResult {
        val response = api.request("/auth/session") { method = HttpMethod.Post }
        return when {
            response.status == HttpStatusCode.Forbidden -> SessionResult.Deactivated
            response.status.isSuccess() -> SessionResult.Started(response.body<SessionDto>())
            else -> throw ApiException(response.status.value)
        }
    }

    /** A call to the backend with the Bearer token. The profile calls in `ProfileApi.kt` are built on it. */
    internal suspend fun request(path: String, block: HttpRequestBuilder.() -> Unit = {}): HttpResponse = api.request(path, block)

    /** A call with the headers of [block] only (the caller sets the token); it does not refresh. Network errors are [NetworkException]. */
    internal suspend fun rawRequest(path: String, block: HttpRequestBuilder.() -> Unit): HttpResponse =
        try {
            http.request {
                url(baseUrl.trimEnd('/') + path)
                block()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            throw NetworkException(e)
        }

    /**
     * `GET /attractions?lang=&version=`. With [version] of the cache, the answer is 304 ([CatalogueResponse.NotModified])
     * when nothing changed for this user, otherwise the full catalogue. Pass null to get everything.
     */
    suspend fun catalogue(lang: String, version: Long?): CatalogueResponse {
        val response = api.request("/attractions") {
            method = HttpMethod.Get
            parameter("lang", lang)
            if (version != null) parameter("version", version)
        }
        return when {
            response.status == HttpStatusCode.NotModified -> CatalogueResponse.NotModified
            response.status.isSuccess() -> CatalogueResponse.Updated(response.body<CatalogueDto>())
            else -> throw ApiException(response.status.value)
        }
    }

    /** `GET` of a photo path of the catalogue (`photoUrl`): the bytes of the WebP image, or null for 404. */
    suspend fun photo(path: String): ByteArray? {
        val response = api.request(path)
        return when {
            response.status == HttpStatusCode.NotFound -> null
            response.status.isSuccess() -> response.body<ByteArray>()
            else -> throw ApiException(response.status.value)
        }
    }

    /**
     * `POST /me/location` with the position of the phone. 204 is [LocationReportResult.Accepted], 400 (a `recordedAt`
     * that is too old or too far ahead) is [LocationReportResult.Rejected] and 429 is [LocationReportResult.RateLimited].
     * Anything else (5xx, a lost connection) is thrown as [ApiException] or [NetworkException]: the caller shows it.
     */
    suspend fun reportLocation(fix: LocationReport): LocationReportResult {
        val response = api.request("/me/location") {
            method = HttpMethod.Post
            contentType(ContentType.Application.Json)
            setBody(fix)
        }
        return when {
            response.status.isSuccess() -> LocationReportResult.Accepted
            response.status == HttpStatusCode.BadRequest -> LocationReportResult.Rejected
            response.status == HttpStatusCode.TooManyRequests -> LocationReportResult.RateLimited
            else -> throw ApiException(response.status.value)
        }
    }

    /**
     * `GET /rewards`: the balance and the rewards, cheapest first. Any failure status is an [ApiException] (503 when the
     * rewards of the partners cannot be read), connection errors are a [NetworkException].
     */
    suspend fun rewards(): RewardCatalogueDto {
        val response = api.request("/rewards") { method = HttpMethod.Get }
        if (!response.status.isSuccess()) throw ApiException(response.status.value)
        return response.body<RewardCatalogueDto>()
    }

    /**
     * `POST /vouchers`. The [idempotencyKey] makes a retry safe: the backend answers 201 with the same voucher and takes
     * the points only once. The caller must send the same key again after a failure whose outcome it cannot know
     * (no answer, 5xx). 409, 400 and 403 are refusals ([RedeemResponse.Refused]); the session errors of [ApiClient] and the
     * [NetworkException] pass through.
     */
    suspend fun redeem(rewardId: String, partnerId: String?, idempotencyKey: String): RedeemResponse {
        val response = api.request("/vouchers") {
            method = HttpMethod.Post
            header(IDEMPOTENCY_KEY_HEADER, idempotencyKey)
            contentType(ContentType.Application.Json)
            setBody(RedeemRequestDto(rewardId, partnerId))
        }
        if (response.status.isSuccess()) return RedeemResponse.Issued(response.body<VoucherDto>())
        val problem = try {
            response.body<RedeemProblemDto>()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            RedeemProblemDto()
        }
        val status = response.status.value
        val reason = when {
            status == 409 && problem.code == "NOT_ENOUGH_POINTS" ->
                RedeemRefusal.NotEnoughPoints(problem.missingPoints, problem.pointCost, problem.pointsBalance)
            status == 409 && problem.code == "REWARD_UNAVAILABLE" -> RedeemRefusal.RewardUnavailable
            status == 409 && problem.code == "IDEMPOTENCY_KEY_REUSED" -> RedeemRefusal.KeyReused
            status == 400 && problem.code == "PARTNER_REQUIRED" -> RedeemRefusal.PartnerRequired
            status == 403 && problem.code == "PROFILE_INCOMPLETE" -> RedeemRefusal.ProfileIncomplete
            status == 503 && problem.code == "VOUCHERS_NOT_CONFIGURED" -> RedeemRefusal.NotConfigured
            else -> RedeemRefusal.Unexpected(status)
        }
        return RedeemResponse.Refused(reason)
    }

    /** `GET /me/vouchers`: the vouchers of the user, newest first. */
    suspend fun myVouchers(): List<VoucherDto> {
        val response = api.request("/me/vouchers") { method = HttpMethod.Get }
        if (!response.status.isSuccess()) throw ApiException(response.status.value)
        return response.body<List<VoucherDto>>()
    }

    /**
     * `POST /auth/logout` (204) with the given access token. It does not refresh: the logout is best effort,
     * and an expired token only means that the server session ends by itself.
     */
    suspend fun logout(accessToken: String) {
        val response = try {
            http.request {
                method = HttpMethod.Post
                url(baseUrl.trimEnd('/') + "/auth/logout")
                header(HttpHeaders.Authorization, "Bearer $accessToken")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            throw NetworkException(e)
        }
        if (!response.status.isSuccess()) throw ApiException(response.status.value)
    }
}

/** The backend answered with an unexpected status. */
class ApiException(val status: Int) : Exception("The backend answered with HTTP $status")

/** Header that makes `POST /vouchers` safe to repeat. */
const val IDEMPOTENCY_KEY_HEADER = "Idempotency-Key"
