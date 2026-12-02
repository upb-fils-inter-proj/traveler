@file:OptIn(ExperimentalCoroutinesApi::class)

package ro.upb.traveler.auth

import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import io.ktor.client.engine.mock.respond
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import ro.upb.traveler.api.ApiClient
import ro.upb.traveler.api.SessionDto
import ro.upb.traveler.api.SessionStatus
import ro.upb.traveler.api.TouristApi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val SESSION_ACTIVE = """{"userId":"u1","status":"active","profileComplete":true}"""
private const val SESSION_PENDING = """{"userId":"u1","status":"profile_pending","profileComplete":false}"""
private const val DAY = 24L * 60 * 60 * 1000

class FakeBrowser(var answer: (Url) -> String? = { null }) : BrowserSession {
    val opened = mutableListOf<Url>()

    override suspend fun authorize(authorizationUrl: String, redirectScheme: String): String? {
        val url = Url(authorizationUrl)
        opened += url
        return answer(url)
    }

    companion object {
        /** The user signs in: the provider redirects with a code and the state of the request. */
        fun signsIn() = FakeBrowser { "ro.upb.traveler:/oauth2redirect?code=the-code&state=${it.parameters["state"]}" }
    }
}

class AuthManagerTest {
    private val clock = FakeClock()
    private val store = InMemoryTokenStore()
    private var online = true
    private var sessionAnswer: Pair<HttpStatusCode, String> = HttpStatusCode.OK to SESSION_ACTIVE
    private var tokenAnswer: Pair<HttpStatusCode, String> = HttpStatusCode.OK to tokenJson("login-access", "login-refresh")
    private var hang = false
    private var attractionsAnswer: Pair<HttpStatusCode, String> = HttpStatusCode.Unauthorized to "{}"
    private val browser = FakeBrowser.signsIn()

    private val handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData = { req ->
        if (hang && req.url.encodedPath in setOf("/auth/logout", "/application/o/revoke/")) awaitCancellation()
        when (req.url.encodedPath) {
            "/application/o/token/" -> json(tokenAnswer.second, tokenAnswer.first)
            "/auth/session" -> json(sessionAnswer.second, sessionAnswer.first)
            "/auth/logout" -> respond("", HttpStatusCode.NoContent)
            "/application/o/revoke/" -> json("{}")
            "/attractions" -> json(attractionsAnswer.second, attractionsAnswer.first)
            else -> json("{}", HttpStatusCode.NotFound)
        }
    }
    private val rec = Recorder { req -> handler(req) }

    /**
     * The discovery document is read here, with the real clock. The gate then answers from this result: its
     * 1.5 s timeout runs on virtual time, which would fire before a mock answer arrives (the timeout itself is
     * tested in ConnectivityGateTest).
     */
    private fun TestScope.manager(scope: CoroutineScope = CoroutineScope(backgroundScope.coroutineContext)): AuthManager {
        val oidc = OidcClient(rec.client, TEST_CONFIG)
        val providerUp = runBlocking { runCatching { oidc.discover() }.isSuccess }
        val tokens = TokenManager(store, oidc, clock)
        val api = ApiClient(rec.client, TEST_CONFIG.apiBaseUrl, tokens)
        val connectivity = ConnectivityMonitor { online }
        val gate = ConnectivityGate(connectivity, ProviderProbe { providerUp })
        return AuthManager(
            TEST_CONFIG, oidc, tokens, TouristApi(api, rec.client, TEST_CONFIG.apiBaseUrl), gate, browser, connectivity,
            api.sessionExpired, scope,
        )
    }

    /**
     * For the sign-out tests that check the calls that were sent. The mock server answers on a real thread, while the
     * time limits of the sign-out would run on virtual time, which jumps ahead while the test only waits: a limit could
     * end a call before it was sent (flaky failures with 0 requests). These tests run the manager on a real dispatcher;
     * the limits themselves are tested with a server that never answers.
     */
    private suspend fun onRealDispatcher(block: suspend (CoroutineScope) -> Unit) {
        val real = CoroutineScope(Dispatchers.Default + SupervisorJob())
        try {
            block(real)
        } finally {
            real.cancel()
        }
    }

    private fun stored(ageDays: Long = 1, accessValidMs: Long = 600_000) =
        StoredTokens("stored-access", clock.now + accessValidMs, "stored-refresh", clock.now - ageDays * DAY)

    private suspend fun AuthManager.settled(): AuthState = state.first { it !is AuthState.Restoring && it !is AuthState.SigningIn }

    // ---- cold start (auto-login)

    @Test
    fun coldStartWithoutTokensShowsLogin() = runTest {
        val m = manager().also { it.start() }
        assertEquals(AuthState.SignedOut(), m.settled())
        assertTrue(browser.opened.isEmpty())
    }

    @Test
    fun coldStartWithAValidAccessTokenGoesStraightToTheApp() = runTest {
        store.tokens = stored()
        val m = manager().also { it.start() }
        assertEquals(AuthState.SignedIn(SessionDto("u1", SessionStatus.Active, true)), m.settled())
        assertEquals("Bearer stored-access", rec.to("/auth/session").single().headers[HttpHeaders.Authorization])
        assertTrue(rec.to("/application/o/token/").isEmpty())
        assertTrue(browser.opened.isEmpty())
    }

    @Test
    fun coldStartWithAnExpiredAccessTokenRefreshesFirst() = runTest {
        store.tokens = stored(ageDays = 29, accessValidMs = -1)
        tokenAnswer = HttpStatusCode.OK to tokenJson("refreshed", "rotated")
        val m = manager().also { it.start() }
        assertIs<AuthState.SignedIn>(m.settled())
        assertEquals("Bearer refreshed", rec.to("/auth/session").single().headers[HttpHeaders.Authorization])
    }

    @Test
    fun coldStartAfter30DaysShowsLoginAndDeletesTheTokens() = runTest {
        store.tokens = stored(ageDays = 30)
        val m = manager().also { it.start() }
        assertEquals(AuthState.SignedOut(), m.settled())
        assertNull(store.tokens)
        assertTrue(rec.to("/application/o/token/").isEmpty() && rec.to("/auth/session").isEmpty())
    }

    @Test
    fun coldStartWithARefusedRefreshTokenAsksToSignInAgain() = runTest {
        store.tokens = stored(accessValidMs = -1)
        tokenAnswer = HttpStatusCode.BadRequest to """{"error":"invalid_grant"}"""
        val m = manager().also { it.start() }
        assertEquals(AuthState.SignedOut(AuthError.SessionExpired), m.settled())
        assertNull(store.tokens)
    }

    @Test
    fun coldStartOfflineKeepsTheTokens() = runTest {
        store.tokens = stored(accessValidMs = -1)
        online = false
        tokenAnswer = HttpStatusCode.ServiceUnavailable to "{}"
        val m = manager().also { it.start() }
        assertEquals(AuthState.SignedOut(AuthError.NoInternet), m.settled())
        assertEquals("stored-refresh", store.tokens?.refreshToken)
    }

    @Test
    fun newAccountOnColdStartGoesToTheProfileForm() = runTest {
        store.tokens = stored()
        sessionAnswer = HttpStatusCode.OK to SESSION_PENDING
        val state = manager().also { it.start() }.settled()
        assertEquals(false, (state as AuthState.SignedIn).session.profileComplete)
    }

    // ---- login

    @Test
    fun loginRunsTheFlowStoresTheTokensAndStartsTheSession() = runTest {
        val m = manager().also { it.start() }
        m.settled()
        m.login()
        assertEquals(AuthState.SignedIn(SessionDto("u1", SessionStatus.Active, true)), m.settled())
        val tokenRequest = rec.to("/application/o/token/").single().formBody()
        assertEquals("the-code", tokenRequest["code"])
        // The verifier of the token request belongs to the challenge of the authorization URL.
        assertEquals(browser.opened.single().parameters["code_challenge"], Pkce.challenge(tokenRequest.getValue("code_verifier")))
        assertEquals("login-refresh", store.tokens?.refreshToken)
        assertEquals(clock.now, store.tokens?.signedInAt)
        assertEquals("Bearer login-access", rec.to("/auth/session").single().headers[HttpHeaders.Authorization])
    }

    @Test
    fun loginWithoutInternetWarnsAndNeverOpensTheBrowser() = runTest {
        online = false
        val m = manager().also { it.start() }
        m.settled()
        m.login()
        assertEquals(AuthState.SignedOut(AuthError.NoInternet), m.settled())
        assertTrue(browser.opened.isEmpty())
        assertEquals(0, currentTime)
    }

    @Test
    fun loginWithTheProviderDownWarnsAndNeverOpensTheBrowser() = runTest {
        rec.discoveryStatus = HttpStatusCode.ServiceUnavailable
        val m = manager().also { it.start() }
        m.settled()
        m.login()
        assertEquals(AuthState.SignedOut(AuthError.ProviderUnavailable), m.settled())
        assertTrue(browser.opened.isEmpty())
    }

    @Test
    fun closingTheBrowserIsCancelledAndTheNextTryWorks() = runTest {
        browser.answer = { null }
        val m = manager().also { it.start() }
        m.settled()
        m.login()
        assertEquals(AuthState.SignedOut(AuthError.Cancelled), m.settled())
        browser.answer = FakeBrowser.signsIn().answer
        m.login()
        assertIs<AuthState.SignedIn>(m.settled())
    }

    @Test
    fun theUserRefusingAtTheProviderIsCancelled() = runTest {
        browser.answer = { "ro.upb.traveler:/oauth2redirect?error=access_denied&state=${it.parameters["state"]}" }
        val m = manager().also { it.start() }
        m.settled()
        m.login()
        assertEquals(AuthState.SignedOut(AuthError.Cancelled), m.settled())
    }

    @Test
    fun anotherStateIsRefusedAndNoCodeIsExchanged() = runTest {
        browser.answer = { "ro.upb.traveler:/oauth2redirect?code=stolen&state=forged" }
        val m = manager().also { it.start() }
        m.settled()
        m.login()
        assertEquals(AuthState.SignedOut(AuthError.Unknown), m.settled())
        assertTrue(rec.to("/application/o/token/").isEmpty())
    }

    @Test
    fun failedCodeExchangeIsUnknown() = runTest {
        tokenAnswer = HttpStatusCode.BadRequest to """{"error":"invalid_request"}"""
        val m = manager().also { it.start() }
        m.settled()
        m.login()
        assertEquals(AuthState.SignedOut(AuthError.Unknown), m.settled())
    }

    @Test
    fun deactivatedAccountIsBlockedWithAMessageAndKeepsNoTokens() = runTest {
        sessionAnswer = HttpStatusCode.Forbidden to """{"title":"Forbidden","status":403,"detail":"Account deactivated"}"""
        val m = manager().also { it.start() }
        m.settled()
        m.login()
        assertEquals(AuthState.SignedOut(AuthError.AccountDeactivated), m.settled())
        assertNull(store.tokens)
    }

    @Test
    fun newAccountAfterLoginGoesToTheProfileForm() = runTest {
        sessionAnswer = HttpStatusCode.OK to SESSION_PENDING
        val m = manager().also { it.start() }
        m.settled()
        m.login()
        assertEquals(false, (m.settled() as AuthState.SignedIn).session.profileComplete)
    }

    // ---- logout and expiry

    @Test
    fun logoutRevokesEndsTheSessionAndDeletesTheTokens() = runTest {
        onRealDispatcher { scope ->
            store.tokens = stored()
            val m = manager(scope).also { it.start() }
            assertIs<AuthState.SignedIn>(m.settled())
            m.logout()
            assertEquals(AuthState.SignedOut(), m.state.first { it is AuthState.SignedOut })
            assertEquals("stored-refresh", rec.to("/application/o/revoke/").single().formBody()["token"])
            assertEquals("Bearer stored-access", rec.to("/auth/logout").single().headers[HttpHeaders.Authorization])
            assertNull(store.tokens)
        }
    }

    @Test
    fun logoutRunsTheStepBeforeSignOutBeforeTheSessionIsEnded() = runTest {
        onRealDispatcher { scope ->
            store.tokens = stored()
            val m = manager(scope).also { it.start() }
            m.settled()
            var requestsSeenByTheStep = -1
            m.logout(beforeSignOut = { requestsSeenByTheStep = rec.to("/auth/logout").size })
            m.state.first { it is AuthState.SignedOut }
            assertEquals(0, requestsSeenByTheStep)
            assertEquals(1, rec.to("/auth/logout").size)
        }
    }

    @Test
    fun logoutEndsWithin2SecondsEvenIfTheServersDoNotAnswer() = runTest {
        store.tokens = stored()
        val m = manager().also { it.start() }
        m.settled()
        hang = true
        val before = currentTime
        m.logout()
        m.state.first { it is AuthState.SignedOut }
        assertTrue(currentTime - before < 2_000, "took ${currentTime - before} ms")
        assertNull(store.tokens)
    }

    @Test
    fun anApiCallThatCannotRenewTheSessionGoesBackToTheLogin() = runTest {
        store.tokens = stored()
        val oidc = OidcClient(rec.client, TEST_CONFIG)
        val tokens = TokenManager(store, oidc, clock)
        val api = ApiClient(rec.client, TEST_CONFIG.apiBaseUrl, tokens)
        val connectivity = ConnectivityMonitor { true }
        val m = AuthManager(
            TEST_CONFIG, oidc, tokens, TouristApi(api, rec.client, TEST_CONFIG.apiBaseUrl),
            ConnectivityGate(connectivity, ProviderProbe { true }), browser, connectivity, api.sessionExpired,
            CoroutineScope(backgroundScope.coroutineContext),
        )
        m.start()
        assertIs<AuthState.SignedIn>(m.settled())
        // From now on the backend refuses every token and the provider refuses the refresh.
        sessionAnswer = HttpStatusCode.Unauthorized to "{}"
        tokenAnswer = HttpStatusCode.BadRequest to """{"error":"invalid_grant"}"""
        runCatching { api.request("/attractions") }
        assertEquals(AuthState.SignedOut(AuthError.SessionExpired), m.state.first { it is AuthState.SignedOut })
    }

    private fun TestScope.signedInManager(): Pair<ApiClient, AuthManager> {
        store.tokens = stored()
        val oidc = OidcClient(rec.client, TEST_CONFIG)
        val tokens = TokenManager(store, oidc, clock)
        val api = ApiClient(rec.client, TEST_CONFIG.apiBaseUrl, tokens)
        val connectivity = ConnectivityMonitor { true }
        val m = AuthManager(
            TEST_CONFIG, oidc, tokens, TouristApi(api, rec.client, TEST_CONFIG.apiBaseUrl),
            ConnectivityGate(connectivity, ProviderProbe { true }), browser, connectivity, api.sessionExpired,
            CoroutineScope(backgroundScope.coroutineContext), accountDeactivated = api.accountDeactivated,
        )
        return api to m
    }

    @Test
    fun aDeactivatedAccountGoesBackToTheLoginWithTheDeactivatedMessage() = runTest {
        val (api, m) = signedInManager()
        m.start()
        assertIs<AuthState.SignedIn>(m.settled())
        attractionsAnswer = HttpStatusCode.Forbidden to """{"status":403,"code":"ACCOUNT_DEACTIVATED"}"""
        runCatching { api.request("/attractions") }
        assertEquals(AuthState.SignedOut(AuthError.AccountDeactivated), m.state.first { it is AuthState.SignedOut })
        assertNull(store.tokens)
    }

    @Test
    fun anotherForbiddenAnswerKeepsTheUserSignedIn() = runTest {
        val (api, m) = signedInManager()
        m.start()
        val signedIn = m.settled()
        attractionsAnswer = HttpStatusCode.Forbidden to """{"status":403,"code":"SOMETHING_ELSE"}"""
        assertEquals(HttpStatusCode.Forbidden, api.request("/attractions").status)
        assertEquals(signedIn, m.state.value)
        assertNotNull(store.tokens)
    }
}
