@file:OptIn(ExperimentalCoroutinesApi::class)

package ro.upb.traveler.profile

import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import ro.upb.traveler.api.ApiClient
import ro.upb.traveler.api.SessionDto
import ro.upb.traveler.api.SessionStatus
import ro.upb.traveler.api.TouristApi
import ro.upb.traveler.auth.AuthManager
import ro.upb.traveler.auth.AuthState
import ro.upb.traveler.auth.ConnectivityGate
import ro.upb.traveler.auth.ConnectivityMonitor
import ro.upb.traveler.auth.FakeBrowser
import ro.upb.traveler.auth.FakeClock
import ro.upb.traveler.auth.InMemoryTokenStore
import ro.upb.traveler.auth.OidcClient
import ro.upb.traveler.auth.ProviderProbe
import ro.upb.traveler.auth.Recorder
import ro.upb.traveler.auth.SessionRoute
import ro.upb.traveler.auth.StoredTokens
import ro.upb.traveler.auth.TEST_CONFIG
import ro.upb.traveler.auth.TokenManager
import ro.upb.traveler.auth.json
import ro.upb.traveler.auth.routeFor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

private const val PENDING = """{"userId":"u1","status":"profile_pending","profileComplete":false}"""
private const val ACTIVE = """{"userId":"u1","status":"active","profileComplete":true}"""
private const val PROFILE = """{"userId":"u1","firstName":"Ana","lastName":"Pop","phone":"+40721234567","language":"ro","pointsBalance":0,"status":"active"}"""

/** The whole path with a mock backend: first login, the form, the code, the save and the new session state. */
class ProfileSessionTest {
    private val clock = FakeClock()
    private val store = InMemoryTokenStore(StoredTokens("tok", clock.now + 600_000, "refresh", clock.now))
    private var sessionAnswer: Pair<HttpStatusCode, String> = HttpStatusCode.OK to PENDING
    private var putAnswer: Pair<HttpStatusCode, String> = HttpStatusCode.OK to PROFILE
    private val order = mutableListOf<String>()

    private val handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData = { req ->
        order += "${req.method.value} ${req.url.encodedPath}"
        when {
            req.url.encodedPath == "/auth/session" -> json(sessionAnswer.second, sessionAnswer.first)
            req.url.encodedPath == "/me/phone/send-code" -> respond("", HttpStatusCode.Accepted)
            req.url.encodedPath == "/me/profile" && req.method == HttpMethod.Put -> {
                // The backend activates the account when the profile is saved.
                if (putAnswer.first == HttpStatusCode.OK) sessionAnswer = HttpStatusCode.OK to ACTIVE
                json(putAnswer.second, putAnswer.first)
            }
            req.url.encodedPath == "/auth/logout" -> respond("", HttpStatusCode.NoContent)
            req.url.encodedPath == "/application/o/revoke/" -> json("{}")
            else -> json("{}", HttpStatusCode.NotFound)
        }
    }
    private val rec = Recorder { req -> handler(req) }

    private fun TestScope.manager(): AuthManager {
        val oidc = OidcClient(rec.client, TEST_CONFIG)
        val providerUp = runBlocking { runCatching { oidc.discover() }.isSuccess }
        val tokens = TokenManager(store, oidc, clock)
        val api = ApiClient(rec.client, TEST_CONFIG.apiBaseUrl, tokens)
        val connectivity = ConnectivityMonitor { true }
        return AuthManager(
            TEST_CONFIG, oidc, tokens, TouristApi(api, rec.client, TEST_CONFIG.apiBaseUrl),
            ConnectivityGate(connectivity, ProviderProbe { providerUp }), FakeBrowser(), connectivity,
            api.sessionExpired, CoroutineScope(backgroundScope.coroutineContext),
        )
    }

    private suspend fun AuthManager.firstLogin() {
        start()
        val state = state.first { it is AuthState.SignedIn }
        assertEquals(SessionRoute.CompleteProfile, routeFor((state as AuthState.SignedIn).session))
    }

    private suspend fun AuthManager.fillAndSubmit(code: String = "123456") {
        profileSetup.onFirstName("Ana")
        profileSetup.onLastName("Pop")
        profileSetup.onPhone("0721 234 567")
        profileSetup.onAgeConfirmed(true)
        profileSetup.submitForm()
        profileSetup.state.first { it.step == ProfileStep.Code }
        profileSetup.onCode(code)
        profileSetup.submitCode()
    }

    @Test
    fun savingTheProfileRefreshesTheSessionAndRoutesToTheMap() = runTest {
        val m = manager()
        m.firstLogin()
        m.fillAndSubmit()
        val done = m.state.first { (it as? AuthState.SignedIn)?.session?.profileComplete == true }
        assertEquals(AuthState.SignedIn(SessionDto("u1", SessionStatus.Active, true)), done)
        assertEquals(SessionRoute.Map, routeFor((done as AuthState.SignedIn).session))
        // The session is started again after the save, not before.
        assertEquals(
            listOf("POST /auth/session", "POST /me/phone/send-code", "PUT /me/profile", "POST /auth/session"),
            order.filter { it.contains("/auth/session") || it.contains("/me/") },
        )
        assertTrue(m.profileSetup.state.value.saved)
    }

    @Test
    fun ifTheSessionCannotBeRefreshedTheStateIsStillUpdated() = runTest {
        val m = manager()
        m.firstLogin()
        m.profileSetup.onFirstName("Ana")
        m.profileSetup.onLastName("Pop")
        m.profileSetup.onPhone("+40721234567")
        m.profileSetup.onAgeConfirmed(true)
        m.profileSetup.submitForm()
        m.profileSetup.state.first { it.step == ProfileStep.Code }
        sessionAnswer = HttpStatusCode.InternalServerError to "{}"
        putAnswer = HttpStatusCode.OK to PROFILE
        m.profileSetup.onCode("123456")
        m.profileSetup.submitCode()
        val done = m.state.first { (it as? AuthState.SignedIn)?.session?.profileComplete == true }
        assertEquals(SessionStatus.Active, (done as AuthState.SignedIn).session.status)
    }

    @Test
    fun aWrongCodeLeavesTheSessionAndTheTypedDataAlone() = runTest {
        val m = manager()
        m.firstLogin()
        putAnswer = HttpStatusCode.BadRequest to """{"code":"CODE_INVALID"}"""
        m.fillAndSubmit("000000")
        val s = m.profileSetup.state.first { it.message != null }
        assertEquals(ProfileMessage.CodeInvalid, s.message)
        assertEquals("Ana", s.firstName)
        assertEquals("0721 234 567", s.phone)
        assertEquals(SessionDto("u1", SessionStatus.ProfilePending, false), (m.state.value as AuthState.SignedIn).session)
    }

    @Test
    fun signingOutClearsTheProfileForm() = runTest {
        val m = manager()
        m.firstLogin()
        m.profileSetup.onFirstName("Ana")
        m.logout()
        m.state.first { it is AuthState.SignedOut }
        assertEquals("", m.profileSetup.state.value.firstName)
        assertIs<ProfileTabState.Loading>(m.profileTab.state.value)
    }
}
