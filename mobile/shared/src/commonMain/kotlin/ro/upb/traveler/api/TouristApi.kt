package ro.upb.traveler.api

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.request.url
import io.ktor.http.ContentType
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

/** The backend calls of the authentication. Calls of the other features are added next to these. */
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
