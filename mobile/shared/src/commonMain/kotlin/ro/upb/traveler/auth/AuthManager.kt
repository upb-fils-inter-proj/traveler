package ro.upb.traveler.auth

import io.ktor.client.engine.HttpClientEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import ro.upb.traveler.api.ApiClient
import ro.upb.traveler.api.ApiException
import ro.upb.traveler.api.NetworkException
import ro.upb.traveler.api.SessionResult
import ro.upb.traveler.api.SessionStatus
import ro.upb.traveler.api.TouristApi
import ro.upb.traveler.api.createHttpClient
import ro.upb.traveler.profile.ProfileSetupModel
import ro.upb.traveler.profile.ProfileTabModel
import ro.upb.traveler.profile.TouristProfileBackend

/**
 * Runs the sign-in and keeps the session: [start] looks for a stored session (auto-login), [login] runs the
 * OIDC flow in the browser, [logout] ends the session. The screens only watch [state].
 *
 * Every login and every cold start ends with `POST /auth/session`, whose answer decides the screen.
 */
class AuthManager(
    private val config: AuthConfig,
    private val oidc: OidcClient,
    private val tokens: TokenManager,
    private val api: TouristApi,
    private val gate: ConnectivityGate,
    private val browser: BrowserSession,
    private val connectivity: ConnectivityMonitor,
    sessionExpired: Flow<Unit>,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val logoutTimeoutMs: Long = LOGOUT_TIMEOUT_MS,
) {
    private val mutableState = MutableStateFlow<AuthState>(AuthState.Restoring)
    val state: StateFlow<AuthState> = mutableState.asStateFlow()
    private var started = false

    /** The profile form. It is kept here so that it survives the rotation of the screen and every error. */
    val profileSetup = ProfileSetupModel(TouristProfileBackend(api), scope, onSaved = { refreshSession() })

    /** The data of the Profile tab. */
    val profileTab = ProfileTabModel(TouristProfileBackend(api), scope)

    init {
        // An API call found that the session cannot be renewed: back to the login screen.
        scope.launch {
            sessionExpired.collect {
                if (mutableState.value is AuthState.SignedIn) {
                    clearProfileState()
                    mutableState.value = AuthState.SignedOut(AuthError.SessionExpired)
                }
            }
        }
    }

    /** Cold start: if a refresh token under 30 days old is stored, the user goes straight to the app. Runs once. */
    fun start() {
        if (started) return
        started = true
        scope.launch {
            mutableState.value = when (val outcome = resume()) {
                is Resume.Done -> outcome.state
                Resume.Expired -> AuthState.SignedOut(AuthError.SessionExpired)
                Resume.NoSession -> AuthState.SignedOut()
            }
        }
    }

    /** The user taps the sign-in button. */
    fun login() {
        if (mutableState.value !is AuthState.SignedOut) return
        mutableState.value = AuthState.SigningIn
        scope.launch { mutableState.value = runLogin() }
    }

    /**
     * Revokes the refresh token and ends the session on the backend (both best effort, together at most
     * [logoutTimeoutMs]), deletes the stored tokens and shows the login screen.
     */
    fun logout() {
        val current = mutableState.value as? AuthState.SignedIn ?: return
        if (current.signingOut) return
        mutableState.value = current.copy(signingOut = true)
        scope.launch {
            try {
                val stored = tokens.current()
                if (stored != null) {
                    withTimeoutOrNull(logoutTimeoutMs) {
                        coroutineScope {
                            launch { bestEffort { stored.refreshToken?.let { oidc.revoke(it) } } }
                            launch { bestEffort { api.logout(stored.accessToken) } }
                        }
                    }
                }
            } finally {
                withContext(NonCancellable) { tokens.clear() }
                clearProfileState()
                mutableState.value = AuthState.SignedOut()
            }
        }
    }

    private fun clearProfileState() {
        profileSetup.reset()
        profileTab.reset()
    }

    /**
     * After `PUT /me/profile`: starts the session again, so that the state says `profileComplete=true` and the
     * app opens the map. If that call fails, the state is updated here: the profile is saved on the backend.
     */
    private suspend fun refreshSession() {
        val current = mutableState.value as? AuthState.SignedIn ?: return
        val next = try {
            sessionState()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AuthState.SignedIn(current.session.copy(status = SessionStatus.Active, profileComplete = true))
        }
        if (next is AuthState.SignedOut) clearProfileState()
        if (mutableState.value is AuthState.SignedIn) mutableState.value = next
    }

    private sealed interface Resume {
        data class Done(val state: AuthState) : Resume

        /** The provider refused the stored session. */
        data object Expired : Resume

        data object NoSession : Resume
    }

    /** Tries the stored session, without a browser. */
    private suspend fun resume(): Resume {
        if (!tokens.hasRestorableSession()) return Resume.NoSession
        return try {
            Resume.Done(sessionState())
        } catch (e: SessionExpiredException) {
            Resume.Expired
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Offline, or the service is down: the tokens stay, so a later try can still use them.
            Resume.Done(AuthState.SignedOut(errorFor(e)))
        }
    }

    private suspend fun runLogin(): AuthState {
        // A stored session that is still good needs no browser (for example after "no internet" at the start).
        when (val outcome = resume()) {
            is Resume.Done -> return outcome.state
            Resume.Expired, Resume.NoSession -> Unit
        }
        return when (gate.check()) {
            GateResult.NoInternet -> AuthState.SignedOut(AuthError.NoInternet)
            GateResult.ProviderUnavailable -> AuthState.SignedOut(AuthError.ProviderUnavailable)
            GateResult.Open -> try {
                browserLogin()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AuthState.SignedOut(errorFor(e))
            }
        }
    }

    private suspend fun browserLogin(): AuthState {
        val metadata = oidc.discover() // already read by the gate
        val request = oidc.createAuthorizationRequest(metadata)
        val redirect = browser.authorize(request.url, config.redirectScheme)
            ?: return AuthState.SignedOut(AuthError.Cancelled)
        val code = when (val parsed = oidc.parseRedirect(redirect, request.state)) {
            is RedirectResult.Code -> parsed.code
            is RedirectResult.Denied ->
                return AuthState.SignedOut(if (parsed.error == "access_denied") AuthError.Cancelled else AuthError.Unknown)
            RedirectResult.StateMismatch, RedirectResult.Invalid -> return AuthState.SignedOut(AuthError.Unknown)
        }
        tokens.saveLogin(oidc.exchangeCode(metadata, code, request.codeVerifier))
        return sessionState()
    }

    /** `POST /auth/session` and the routing of its answer. A deactivated account loses its tokens. */
    private suspend fun sessionState(): AuthState {
        val result = api.startSession()
        val route = routeFor(result)
        if (route is SessionRoute.Login) {
            tokens.clear()
            return AuthState.SignedOut(route.error)
        }
        return AuthState.SignedIn((result as SessionResult.Started).session)
    }

    private fun errorFor(e: Exception): AuthError =
        when {
            e is SessionExpiredException -> AuthError.SessionExpired
            e is NetworkException || e is OidcException && e.kind in NETWORK_KINDS || e is ApiException && e.status >= 500 ->
                if (connectivity.isOnline()) AuthError.ProviderUnavailable else AuthError.NoInternet
            else -> AuthError.Unknown
        }

    private suspend fun bestEffort(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Nothing to do: the tokens are deleted anyway.
        }
    }

    private companion object {
        /** The whole logout, with the revocation and the call to the backend, must end within 2 seconds. */
        const val LOGOUT_TIMEOUT_MS = 1_500L
        val NETWORK_KINDS = setOf(OidcException.Kind.Network, OidcException.Kind.Unavailable)
    }
}

/** Builds the authentication with the real HTTP client. Android and iOS call this once at startup. */
fun createAuthManager(
    platform: AuthPlatform,
    config: AuthConfig = AuthConfig.fromBuild(),
    engine: HttpClientEngine? = null,
): AuthManager {
    val http = createHttpClient(engine)
    val oidc = OidcClient(http, config)
    val tokens = TokenManager(platform.tokenStore, oidc)
    val client = ApiClient(http, config.apiBaseUrl, tokens)
    val gate = ConnectivityGate(platform.connectivity, ProviderProbe {
        try {
            oidc.discover()
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            false
        }
    })
    return AuthManager(
        config = config,
        oidc = oidc,
        tokens = tokens,
        api = TouristApi(client, http, config.apiBaseUrl),
        gate = gate,
        browser = platform.browser,
        connectivity = platform.connectivity,
        sessionExpired = client.sessionExpired,
    )
}
