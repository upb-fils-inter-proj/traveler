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
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import ro.upb.traveler.api.ApiClient
import ro.upb.traveler.api.ApiException
import ro.upb.traveler.api.NetworkException
import ro.upb.traveler.api.SessionResult
import ro.upb.traveler.api.SessionStatus
import ro.upb.traveler.api.CancelDeletionResult
import ro.upb.traveler.api.TouristApi
import ro.upb.traveler.api.cancelDeletion
import ro.upb.traveler.api.createHttpClient
import ro.upb.traveler.privacy.FileSaver
import ro.upb.traveler.privacy.NoFileSaver
import ro.upb.traveler.privacy.PrivacyModel
import ro.upb.traveler.privacy.TouristPrivacyBackend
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
    val api: TouristApi,
    private val gate: ConnectivityGate,
    private val browser: BrowserSession,
    private val connectivity: ConnectivityMonitor,
    sessionExpired: Flow<Unit>,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val logoutTimeoutMs: Long = LOGOUT_TIMEOUT_MS,
    fileSaver: FileSaver = NoFileSaver,
    clock: EpochClock = SystemEpochClock,
    accountDeactivated: Flow<Unit> = emptyFlow(),
) {
    private val mutableState = MutableStateFlow<AuthState>(AuthState.Restoring)
    val state: StateFlow<AuthState> = mutableState.asStateFlow()
    private var started = false

    /** The profile form. It is kept here so that it survives the rotation of the screen and every error. */
    val profileSetup = ProfileSetupModel(TouristProfileBackend(api), scope, onSaved = { refreshSession() })

    /** The data of the Profile tab. */
    val profileTab = ProfileTabModel(TouristProfileBackend(api), scope)

    /** "Your data" in the Profile tab: the export of the personal data and the deletion of the account. */
    val privacy = PrivacyModel(TouristPrivacyBackend(api), fileSaver, scope, onAccountDeleted = ::accountDeleted, clock = clock)

    private val mutableCancelOffer = MutableStateFlow(CancelDeletionOffer.None)

    /** The option "cancel the deletion" of the login screen. */
    val cancelOffer: StateFlow<CancelDeletionOffer> = mutableCancelOffer.asStateFlow()

    /** The access token of a sign-in that ended with "account deactivated", kept in memory only for the cancel call. */
    private var pendingCancelToken: String? = null

    /** False once the backend answered 404 or 501 to the cancellation: the option stays hidden. */
    private var cancelSupported = true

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
        // The backend says that the account is deactivated or deleted: back to the login screen with that message.
        scope.launch {
            accountDeactivated.collect {
                if (mutableState.value is AuthState.SignedIn) {
                    clearProfileState()
                    mutableState.value = AuthState.SignedOut(AuthError.AccountDeactivated)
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
        dropCancelOffer()
        mutableState.value = AuthState.SigningIn
        scope.launch { mutableState.value = runLogin() }
    }

    /**
     * Revokes the refresh token and ends the session on the backend (both best effort, together at most
     * [logoutTimeoutMs]; [beforeSignOut] runs first, while the session is still valid), deletes the stored tokens and shows the login screen.
     */
    fun logout(beforeSignOut: suspend () -> Unit = {}) = signOut(AuthState.SignedOut(), beforeSignOut)

    /**
     * After `DELETE /me`: the account is deactivated and the backend revoked the sessions. The local sign-out is the
     * same as [logout] (tokens and screens' data are wiped), and the app shows the final screen with the date.
     */
    private fun accountDeleted(scheduledFor: String) = signOut(AuthState.AccountDeleted(scheduledFor))

    /** The final screen was read: back to the login. */
    fun finishDeletion() {
        if (mutableState.value is AuthState.AccountDeleted) mutableState.value = AuthState.SignedOut()
    }

    private fun signOut(next: AuthState, beforeSignOut: suspend () -> Unit = {}) {
        val current = mutableState.value as? AuthState.SignedIn ?: return
        if (current.signingOut) return
        mutableState.value = current.copy(signingOut = true)
        scope.launch {
            try {
                val stored = tokens.current()
                if (stored != null) {
                    withTimeoutOrNull(logoutTimeoutMs) {
                        // First, because it needs the session that the next call ends (it deletes the push token).
                        bestEffort { withTimeoutOrNull(BEFORE_SIGN_OUT_TIMEOUT_MS) { beforeSignOut() } }
                        coroutineScope {
                            launch { bestEffort { stored.refreshToken?.let { oidc.revoke(it) } } }
                            launch { bestEffort { api.logout(stored.accessToken) } }
                        }
                    }
                }
            } finally {
                withContext(NonCancellable) { tokens.clear() }
                clearProfileState()
                mutableState.value = next
            }
        }
    }

    private fun clearProfileState() {
        profileSetup.reset()
        profileTab.reset()
        privacy.reset()
    }

    private fun dropCancelOffer() {
        pendingCancelToken = null
        mutableCancelOffer.value = CancelDeletionOffer.None
    }

    /**
     * The login screen after "account deactivated": asks the backend to cancel the deletion with the token of the
     * sign-in that just ended. If the backend has no such call (404, 501) or refuses, the option disappears.
     * On success the user signs in again (the tokens were deleted, as for every deactivated account).
     */
    fun cancelDeletion() {
        val token = pendingCancelToken ?: return
        if (mutableCancelOffer.value != CancelDeletionOffer.Available && mutableCancelOffer.value != CancelDeletionOffer.NoInternet) return
        mutableCancelOffer.value = CancelDeletionOffer.Working
        scope.launch {
            try {
                when (api.cancelDeletion(token)) {
                    CancelDeletionResult.Cancelled -> {
                        pendingCancelToken = null
                        mutableCancelOffer.value = CancelDeletionOffer.Done
                        mutableState.value = AuthState.SignedOut()
                    }
                    CancelDeletionResult.Unsupported -> {
                        cancelSupported = false
                        dropCancelOffer()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: NetworkException) {
                mutableCancelOffer.value = CancelDeletionOffer.NoInternet
            } catch (e: Exception) {
                dropCancelOffer()
            }
        }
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
            // 403: the account is deactivated, maybe by a deletion that can still be cancelled. The token is kept
            // in memory for that one call only; the stored tokens are deleted as always.
            pendingCancelToken = if (route.error == AuthError.AccountDeactivated && cancelSupported) tokens.current()?.accessToken else null
            mutableCancelOffer.value = if (pendingCancelToken != null) CancelDeletionOffer.Available else CancelDeletionOffer.None
            tokens.clear()
            return AuthState.SignedOut(route.error)
        }
        return AuthState.SignedIn((result as SessionResult.Started).session)
    }

    private fun errorFor(e: Exception): AuthError =
        when {
            e is AccountDeactivatedException -> AuthError.AccountDeactivated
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

        /** The share of it that [AuthManager.logout] gives to its `beforeSignOut` step. */
        const val BEFORE_SIGN_OUT_TIMEOUT_MS = 600L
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
        fileSaver = platform.fileSaver,
        accountDeactivated = client.accountDeactivated,
    )
}
