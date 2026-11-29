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
     * `POST /claims`: checks in with the scanned QR text and the position. 201 is a claim; 409 (with a `code`),
     * 403 and 503 are refusals that the caller shows to the user. Other statuses are refusals too
     * ([ClaimRefusal.Unexpected]), so the screen can always say something. The session errors of [ApiClient] and the
     * [NetworkException] pass through.
     */
    suspend fun claim(request: ClaimRequestDto): ClaimResponse {
        val response = api.request("/claims") {
            method = HttpMethod.Post
            contentType(ContentType.Application.Json)
            setBody(request)
        }
        if (response.status.isSuccess()) return ClaimResponse.Claimed(response.body<ClaimDto>())
        val code = try {
            response.body<ClaimProblemDto>().code
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        return ClaimResponse.Refused(ClaimRefusal.fromCode(code), response.status.value)
    }

    /**
     * `POST /routes?lang=`: makes a route of up to 7 stops for the given position and duration. It replaces the active
     * route. 201 is a route, 200 without stops is [RouteGeneration.NothingInReach]; any other status is an
     * [ApiException] (400, 503, ...). The session errors of [ApiClient] and the [NetworkException] pass through.
     */
    suspend fun generateRoute(request: RouteRequestDto, lang: String): RouteGeneration {
        val response = api.request("/routes") {
            method = HttpMethod.Post
            parameter("lang", lang)
            contentType(ContentType.Application.Json)
            setBody(request)
        }
        if (!response.status.isSuccess()) throw ApiException(response.status.value)
        val route = response.body<RouteDto>()
        return if (route.stops.isEmpty()) RouteGeneration.NothingInReach(route.reason) else RouteGeneration.Created(route)
    }

    /** `GET /routes/current?lang=`: the active route with the claimed state of each stop, or [CurrentRoute.None] for 204. */
    suspend fun currentRoute(lang: String): CurrentRoute {
        val response = api.request("/routes/current") {
            method = HttpMethod.Get
            parameter("lang", lang)
        }
        return when {
            response.status == HttpStatusCode.NoContent -> CurrentRoute.None
            response.status.isSuccess() -> {
                val route = response.body<RouteDto>()
                if (route.stops.isEmpty()) CurrentRoute.None else CurrentRoute.Active(route)
            }
            else -> throw ApiException(response.status.value)
        }
    }

    /** `DELETE /routes/current`: ends the active route without penalty (204, also when there was none). */
    suspend fun dismissRoute() {
        val response = api.request("/routes/current") { method = HttpMethod.Delete }
        if (!response.status.isSuccess()) throw ApiException(response.status.value)
    }

    /**
     * `GET /routes/current/alerts?since=`: the danger flags on the active route since the instant [since] (the
     * `serverTime` of the last answer; null the first time). 204 is [AlertsResponse.NoRoute]; any other status is an
     * [ApiException].
     */
    suspend fun alerts(since: String?): AlertsResponse {
        val response = api.request("/routes/current/alerts") {
            method = HttpMethod.Get
            if (since != null) parameter("since", since)
        }
        return when {
            response.status == HttpStatusCode.NoContent -> AlertsResponse.NoRoute
            response.status.isSuccess() -> AlertsResponse.Alerts(response.body<AlertsDto>())
            else -> throw ApiException(response.status.value)
        }
    }

    /** `GET /features` (also for an account whose profile is pending): which features work. */
    suspend fun features(): FeaturesDto {
        val response = api.request("/features") { method = HttpMethod.Get }
        if (!response.status.isSuccess()) throw ApiException(response.status.value)
        return response.body<FeaturesDto>()
    }

    /** Gives the calls of this client to [reporter], which learns from them which features work. */
    fun reportFeaturesTo(reporter: ro.upb.traveler.features.FeatureReporter?) {
        api.featureReporter = reporter
    }

    /** `PUT /me/device-token` (204): registers the push token of this phone. [platform] is `android` or `ios`. */
    suspend fun registerDeviceToken(platform: String, token: String) {
        val response = api.request("/me/device-token") {
            method = HttpMethod.Put
            contentType(ContentType.Application.Json)
            setBody(DeviceTokenDto(platform, token))
        }
        if (!response.status.isSuccess()) throw ApiException(response.status.value)
    }

    /** `DELETE /me/device-token?token=` (204): the phone no longer gets pushes. Called on sign-out. */
    suspend fun unregisterDeviceToken(token: String) {
        val response = api.request("/me/device-token") {
            method = HttpMethod.Delete
            parameter("token", token)
        }
        if (!response.status.isSuccess()) throw ApiException(response.status.value)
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
