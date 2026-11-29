package ro.upb.traveler.api

import io.ktor.client.HttpClient
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.url
import io.ktor.client.statement.HttpResponse
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import ro.upb.traveler.auth.SessionExpiredException
import ro.upb.traveler.auth.TokenManager

/**
 * Calls to the tourist backend with `Authorization: Bearer`. Other features add their calls on top of
 * [request]: `api.request("/attractions")`.
 *
 * On 401 the access token is refreshed once and the call is repeated. If that fails too, the stored
 * session is deleted, [sessionExpired] emits (the app then shows the login screen) and
 * [SessionExpiredException] is thrown.
 */
class ApiClient(
    private val http: HttpClient,
    private val baseUrl: String,
    private val tokens: TokenManager,
) {
    private val expired = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** Emits when the user has to sign in again. */
    val sessionExpired: SharedFlow<Unit> = expired.asSharedFlow()

    /** [path] starts with `/`. Network errors are thrown as [NetworkException]. */
    suspend fun request(path: String, block: HttpRequestBuilder.() -> Unit = {}): HttpResponse {
        try {
            val token = tokens.validAccessToken()
            val response = send(path, token, block)
            if (response.status != HttpStatusCode.Unauthorized) return response
            // The backend does not accept the token (revoked, or the clock of the phone is off): refresh once.
            val retry = send(path, tokens.refreshAfterRejection(token), block)
            if (retry.status != HttpStatusCode.Unauthorized) return retry
            tokens.clear()
            throw SessionExpiredException("The backend rejected a fresh token")
        } catch (e: SessionExpiredException) {
            expired.tryEmit(Unit)
            throw e
        }
    }

    private suspend fun send(path: String, accessToken: String, block: HttpRequestBuilder.() -> Unit): HttpResponse =
        try {
            http.request {
                url(baseUrl.trimEnd('/') + path)
                header(HttpHeaders.Authorization, "Bearer $accessToken")
                block()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            throw NetworkException(e)
        }
}

/** The backend did not answer: no connection, DNS, TLS or timeout. */
class NetworkException(cause: Throwable) : Exception("No answer from the backend", cause)
