package ro.upb.traveler.api

import io.ktor.client.HttpClient
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.url
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import ro.upb.traveler.auth.AccountDeactivatedException
import ro.upb.traveler.auth.SessionExpiredException
import ro.upb.traveler.auth.TokenManager
import ro.upb.traveler.features.FeatureKey
import ro.upb.traveler.features.FeatureReporter

/**
 * Calls to the tourist backend with `Authorization: Bearer`. Other features add their calls on top of
 * [request]: `api.request("/attractions")`.
 *
 * On 401 the access token is refreshed once and the call is repeated. If that fails too, the stored
 * session is deleted, [sessionExpired] emits (the app then shows the login screen) and
 * [SessionExpiredException] is thrown.
 *
 * The account check of the backend answers 403 with the `code` `ACCOUNT_DEACTIVATED` (deactivated by an administrator or
 * by the deletion of the account) or `ACCOUNT_UNKNOWN` (no such account any more). The session ends like after a 401:
 * the stored session is deleted, [accountDeactivated] emits (the app shows "account deactivated" on the login screen) and
 * [AccountDeactivatedException], a [SessionExpiredException], is thrown. Every other 403 passes through and does not sign out.
 *
 * A gated call that the backend switched off answers 503 `FEATURE_UNAVAILABLE`: it is reported to [featureReporter] and
 * thrown as [FeatureUnavailableException]. That is never a reason to sign out. Network errors and other 5xx answers are
 * reported as failed calls, every other answer as a good one.
 */
class ApiClient(
    private val http: HttpClient,
    private val baseUrl: String,
    private val tokens: TokenManager,
) {
    private val expired = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** Emits when the user has to sign in again. */
    val sessionExpired: SharedFlow<Unit> = expired.asSharedFlow()

    private val deactivated = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** Emits when the backend says that the account is deactivated or deleted. The session is already deleted. */
    val accountDeactivated: SharedFlow<Unit> = deactivated.asSharedFlow()

    /** Gets what the calls found out about the features (set by the signed-in user's [ro.upb.traveler.features.FeatureFlags]). */
    @kotlin.concurrent.Volatile
    var featureReporter: FeatureReporter? = null

    /** [path] starts with `/`. Network errors are thrown as [NetworkException], a switched-off feature as [FeatureUnavailableException]. */
    suspend fun request(path: String, block: HttpRequestBuilder.() -> Unit = {}): HttpResponse {
        val response = try {
            authorized(path, block)
        } catch (e: SessionExpiredException) {
            expired.tryEmit(Unit)
            throw e
        } catch (e: NetworkException) {
            featureReporter?.callFailed(path)
            throw e
        }
        // POST /auth/session answers the same 403 at login, where TouristApi turns it into SessionResult.Deactivated.
        if (path != SESSION_PATH && isAccountEnded(response)) {
            tokens.clear()
            deactivated.tryEmit(Unit)
            throw AccountDeactivatedException()
        }
        return screen(path, response)
    }

    /** True for the 403 of the account check of the backend, and only for it. */
    private suspend fun isAccountEnded(response: HttpResponse): Boolean {
        if (response.status != HttpStatusCode.Forbidden) return false
        val code = try {
            AppJson.decodeFromString<AccountProblemDto>(response.bodyAsText()).code
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        return code == ACCOUNT_DEACTIVATED_CODE || code == ACCOUNT_UNKNOWN_CODE
    }

    private suspend fun authorized(path: String, block: HttpRequestBuilder.() -> Unit): HttpResponse {
        val token = tokens.validAccessToken()
        val response = send(path, token, block)
        if (response.status != HttpStatusCode.Unauthorized) return response
        // The backend does not accept the token (revoked, or the clock of the phone is off): refresh once.
        val retry = send(path, tokens.refreshAfterRejection(token), block)
        if (retry.status != HttpStatusCode.Unauthorized) return retry
        tokens.clear()
        throw SessionExpiredException("The backend rejected a fresh token")
    }

    /** Tells [featureReporter] what the answer says about the feature, and turns a switched-off feature into an exception. */
    private suspend fun screen(path: String, response: HttpResponse): HttpResponse {
        val reporter = featureReporter
        val status = response.status.value
        if (status == HttpStatusCode.ServiceUnavailable.value) {
            val problem = try {
                AppJson.decodeFromString<FeatureProblemDto>(response.bodyAsText())
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (problem?.code == FEATURE_UNAVAILABLE_CODE) {
                val retryAfter = response.headers[HttpHeaders.RetryAfter]?.trim()?.toLongOrNull()?.takeIf { it >= 0 }
                reporter?.featureUnavailable(problem.feature, retryAfter)
                throw FeatureUnavailableException(problem.feature, retryAfter)
            }
        }
        if (status >= 500) reporter?.callFailed(path) else reporter?.callSucceeded(path)
        return response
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

private const val SESSION_PATH = "/auth/session"

/** `code` of the 403 for a deactivated account. */
const val ACCOUNT_DEACTIVATED_CODE = "ACCOUNT_DEACTIVATED"

/** `code` of the 403 for an account that does not exist (for example erased). */
const val ACCOUNT_UNKNOWN_CODE = "ACCOUNT_UNKNOWN"

/** The `code` of the 503 answer of a feature that the backend switched off. */
const val FEATURE_UNAVAILABLE_CODE = "FEATURE_UNAVAILABLE"

/**
 * The call belongs to a feature that is switched off (503 `FEATURE_UNAVAILABLE`). [feature] is the key of the answer and
 * [retryAfterSeconds] its `Retry-After`, when it had one. The session is fine.
 */
class FeatureUnavailableException(val feature: String?, val retryAfterSeconds: Long?) :
    Exception("The feature ${feature ?: "of this call"} is temporarily unavailable") {
    val key: FeatureKey? get() = FeatureKey.fromWire(feature)
}
