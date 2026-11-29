package ro.upb.traveler.auth

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.get
import io.ktor.client.statement.HttpResponse
import io.ktor.http.Parameters
import io.ktor.http.URLBuilder
import io.ktor.http.decodeURLQueryComponent
import io.ktor.http.isSuccess
import io.ktor.http.parameters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** The parts of the discovery document (`.well-known/openid-configuration`) that the app needs. */
@Serializable
data class OidcMetadata(
    val issuer: String,
    @SerialName("authorization_endpoint") val authorizationEndpoint: String,
    @SerialName("token_endpoint") val tokenEndpoint: String,
    @SerialName("revocation_endpoint") val revocationEndpoint: String? = null,
)

/** What the token endpoint answers. The ID token is ignored: the backend checks the access token itself. */
@Serializable
internal data class TokenResponse(
    @SerialName("access_token") val accessToken: String,
    @SerialName("refresh_token") val refreshToken: String? = null,
    @SerialName("expires_in") val expiresIn: Long? = null,
)

@Serializable
internal data class OAuthErrorBody(val error: String? = null, @SerialName("error_description") val errorDescription: String? = null)

/** The tokens of one grant. [refreshToken] is null when the provider keeps the previous one valid. */
data class TokenGrant(val accessToken: String, val refreshToken: String?, val expiresInSeconds: Long)

/** An authorization request that was sent to the browser: the URL, plus what is needed to finish it. */
class AuthorizationRequest(val url: String, val state: String, val codeVerifier: String)

/** What the browser brought back to the redirect URI. */
sealed interface RedirectResult {
    data class Code(val code: String) : RedirectResult

    /** The provider answered with an `error`, for example `access_denied` when the user says no. */
    data class Denied(val error: String, val description: String?) : RedirectResult

    /** The `state` differs from the one that was sent: the answer does not belong to this request. */
    data object StateMismatch : RedirectResult

    /** Not the redirect URI of the app, or no code in it. */
    data object Invalid : RedirectResult
}

/** A failure of a call to the provider. */
class OidcException(val kind: Kind, message: String, cause: Throwable? = null) : Exception(message, cause) {
    enum class Kind {
        /** No answer: no connection, DNS, TLS or timeout. */
        Network,

        /** The provider refused the refresh token or the code (`invalid_grant`): the user has to sign in again. */
        InvalidGrant,

        /** Another error answer (4xx) or a document that cannot be used. */
        Rejected,

        /** The provider answers with a server error (5xx). */
        Unavailable,
    }
}

/**
 * The OpenID Connect client for the Traveler app provider: discovery, authorization code with PKCE (S256),
 * code exchange, refresh and revocation. It is a public client, so there is no client secret.
 */
class OidcClient(
    private val http: HttpClient,
    private val config: AuthConfig,
    private val random: (Int) -> ByteArray = ::secureRandomBytes,
) {
    private val discoveryLock = Mutex()
    private var cached: OidcMetadata? = null

    /** Reads the discovery document. The answer is kept, so the second call is free. */
    suspend fun discover(): OidcMetadata = discoveryLock.withLock {
        cached ?: fetchMetadata().also { cached = it }
    }

    private suspend fun fetchMetadata(): OidcMetadata {
        val response = call { http.get(config.discoveryUrl) }
        if (!response.status.isSuccess()) throw failure(response, "Discovery")
        val metadata = decode<OidcMetadata>(response)
        // The issuer must be the one that the app was built for (RFC 8414, section 3.3), and every
        // endpoint must use https, so that tokens never travel in clear text.
        if (metadata.issuer.trimEnd('/') != config.issuer.trimEnd('/')) {
            throw OidcException(OidcException.Kind.Rejected, "The discovery document belongs to ${metadata.issuer}")
        }
        listOfNotNull(metadata.authorizationEndpoint, metadata.tokenEndpoint, metadata.revocationEndpoint).forEach {
            if (!it.startsWith("https://")) throw OidcException(OidcException.Kind.Rejected, "Endpoint is not https: $it")
        }
        return metadata
    }

    /** Builds the URL that the browser opens, with a fresh PKCE verifier and a fresh state. */
    fun createAuthorizationRequest(metadata: OidcMetadata): AuthorizationRequest {
        val verifier = Pkce.newVerifier(random)
        val state = Pkce.newState(random)
        val url = URLBuilder(metadata.authorizationEndpoint).apply {
            parameters.append("response_type", "code")
            parameters.append("client_id", config.clientId)
            parameters.append("redirect_uri", config.redirectUri)
            parameters.append("scope", config.scopes.joinToString(" "))
            parameters.append("state", state)
            parameters.append("code_challenge", Pkce.challenge(verifier))
            parameters.append("code_challenge_method", "S256")
        }.buildString()
        return AuthorizationRequest(url, state, verifier)
    }

    /** Reads the URL that the browser returned to the app. [expectedState] is the one of the request. */
    fun parseRedirect(redirectUrl: String, expectedState: String): RedirectResult {
        val rest = redirectUrl.removePrefix(config.redirectUri)
        if (rest.length == redirectUrl.length || !(rest.isEmpty() || rest[0] == '?' || rest[0] == '#')) return RedirectResult.Invalid
        val query = rest.substringBefore('#').removePrefix("?")
        val params = query.split('&').filter { it.isNotEmpty() }.associate {
            it.substringBefore('=').decodeURLQueryComponent(plusIsSpace = true) to
                it.substringAfter('=', "").decodeURLQueryComponent(plusIsSpace = true)
        }
        if (params["state"] != expectedState) return RedirectResult.StateMismatch
        params["error"]?.let { return RedirectResult.Denied(it, params["error_description"]) }
        val code = params["code"]?.takeIf { it.isNotEmpty() } ?: return RedirectResult.Invalid
        return RedirectResult.Code(code)
    }

    suspend fun exchangeCode(metadata: OidcMetadata, code: String, codeVerifier: String): TokenGrant =
        tokenRequest(
            metadata,
            parameters {
                append("grant_type", "authorization_code")
                append("code", code)
                append("redirect_uri", config.redirectUri)
                append("client_id", config.clientId)
                append("code_verifier", codeVerifier)
            },
        )

    suspend fun refresh(refreshToken: String): TokenGrant =
        tokenRequest(
            discover(),
            parameters {
                append("grant_type", "refresh_token")
                append("refresh_token", refreshToken)
                append("client_id", config.clientId)
            },
        )

    /** Revokes the refresh token (RFC 7009). The caller treats a failure as non-fatal. */
    suspend fun revoke(refreshToken: String) {
        val endpoint = discover().revocationEndpoint ?: return
        val response = call {
            http.submitForm(
                url = endpoint,
                formParameters = parameters {
                    append("token", refreshToken)
                    append("token_type_hint", "refresh_token")
                    append("client_id", config.clientId)
                },
            )
        }
        if (!response.status.isSuccess()) throw failure(response, "Revocation")
    }

    private suspend fun tokenRequest(metadata: OidcMetadata, form: Parameters): TokenGrant {
        val response = call { http.submitForm(url = metadata.tokenEndpoint, formParameters = form) }
        if (!response.status.isSuccess()) throw failure(response, "Token request")
        val body = decode<TokenResponse>(response)
        return TokenGrant(body.accessToken, body.refreshToken, body.expiresIn ?: DEFAULT_EXPIRES_IN_SECONDS)
    }

    private suspend fun call(block: suspend () -> HttpResponse): HttpResponse =
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            throw OidcException(OidcException.Kind.Network, "No answer from the provider", e)
        }

    private suspend inline fun <reified T> decode(response: HttpResponse): T =
        try {
            response.body<T>()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            throw OidcException(OidcException.Kind.Rejected, "The provider answer cannot be read", e)
        }

    private suspend fun failure(response: HttpResponse, what: String): OidcException {
        val status = response.status.value
        if (status >= 500) return OidcException(OidcException.Kind.Unavailable, "$what failed with HTTP $status")
        val error = runCatching { response.body<OAuthErrorBody>().error }.getOrNull()
        val kind = if (error == "invalid_grant") OidcException.Kind.InvalidGrant else OidcException.Kind.Rejected
        return OidcException(kind, "$what failed with HTTP $status${error?.let { " ($it)" } ?: ""}")
    }

    private companion object {
        /** Used when the provider does not say how long the access token lives. The provider sets 15 minutes. */
        const val DEFAULT_EXPIRES_IN_SECONDS = 15 * 60L
    }
}
