@file:OptIn(ExperimentalCoroutinesApi::class)

package ro.upb.traveler.auth

import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import ro.upb.traveler.api.ApiClient
import ro.upb.traveler.api.TouristApi
import ro.upb.traveler.privacy.FakeFileSaver
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val ACTIVE = """{"userId":"u1","status":"active","profileComplete":true}"""
private const val DELETION = """{"deletionScheduledFor":"2026-12-29T10:00:00Z"}"""

/** The deletion of the account and its cancellation, through `AuthManager` and a mock backend. */
class AccountDeletionTest {
    private val clock = FakeClock()
    private val store = InMemoryTokenStore()
    private val saver = FakeFileSaver()
    private var sessionStatus = HttpStatusCode.OK
    private var cancelStatus = HttpStatusCode.OK
    private var deleteStatus = HttpStatusCode.Accepted
    private val browser = FakeBrowser.signsIn()

    private val rec = Recorder { req ->
        when (req.url.encodedPath) {
            "/application/o/token/" -> json(tokenJson("login-access", "login-refresh"))
            "/auth/session" -> json(if (sessionStatus == HttpStatusCode.OK) ACTIVE else "{}", sessionStatus)
            "/auth/logout" -> respond("", HttpStatusCode.NoContent)
            "/application/o/revoke/" -> json("{}")
            "/me" -> if (req.method == HttpMethod.Delete) json(if (deleteStatus == HttpStatusCode.Accepted) DELETION else "{}", deleteStatus) else json("{}", HttpStatusCode.NotFound)
            "/me/deletion/cancel" -> json("{}", cancelStatus)
            "/me/profile" -> json("""{"userId":"u1","firstName":"Ana","lastName":"Pop","phone":"+40721234567","pointsBalance":5}""")
            else -> json("{}", HttpStatusCode.NotFound)
        }
    }

    private fun stored() = StoredTokens("stored-access", clock.now + 600_000, "stored-refresh", clock.now)

    private fun TestScope.manager(): AuthManager {
        val oidc = OidcClient(rec.client, TEST_CONFIG)
        val providerUp = runBlocking { runCatching { oidc.discover() }.isSuccess }
        val tokens = TokenManager(store, oidc, clock)
        val api = ApiClient(rec.client, TEST_CONFIG.apiBaseUrl, tokens)
        val connectivity = ConnectivityMonitor { true }
        return AuthManager(
            TEST_CONFIG, oidc, tokens, TouristApi(api, rec.client, TEST_CONFIG.apiBaseUrl),
            ConnectivityGate(connectivity, ProviderProbe { providerUp }), browser, connectivity,
            api.sessionExpired, CoroutineScope(backgroundScope.coroutineContext),
            fileSaver = saver, clock = clock,
        )
    }

    private suspend fun AuthManager.settled(): AuthState = state.first { it !is AuthState.Restoring && it !is AuthState.SigningIn }

    private suspend fun signedIn(m: AuthManager) {
        m.start()
        assertIs<AuthState.SignedIn>(m.settled())
    }

    // ---- the deletion flow

    @Test
    fun deletionNeedsTheWordThenCallsDeleteAndSignsOutLocally() = runTest {
        store.tokens = stored()
        val m = manager()
        signedIn(m)
        m.privacy.openDeleteDialog("DELETE")
        m.privacy.confirmDelete()
        runCurrent()
        assertTrue(rec.to("/me").isEmpty(), "no DELETE without the word")
        assertIs<AuthState.SignedIn>(m.state.value)

        m.privacy.onConfirmText("delete")
        m.privacy.confirmDelete()
        val final = m.state.first { it is AuthState.AccountDeleted }
        assertEquals(AuthState.AccountDeleted("2026-12-29T10:00:00Z"), final)
        val call = rec.to("/me").single()
        assertEquals(HttpMethod.Delete, call.method)
        assertEquals("Bearer stored-access", call.headers[HttpHeaders.Authorization])
        // The local sign-out is the normal one: the refresh token is revoked and the stored tokens are gone.
        assertNull(store.tokens)
        assertEquals("stored-refresh", rec.to("/application/o/revoke/").single().formBody()["token"])
    }

    @Test
    fun theFinalScreenLeadsBackToTheLogin() = runTest {
        store.tokens = stored()
        val m = manager()
        signedIn(m)
        m.privacy.openDeleteDialog("DELETE")
        m.privacy.onConfirmText("DELETE")
        m.privacy.confirmDelete()
        m.state.first { it is AuthState.AccountDeleted }
        m.finishDeletion()
        assertEquals(AuthState.SignedOut(), m.state.value)
        // The profile and the privacy state of the deleted account are gone.
        assertEquals(ro.upb.traveler.privacy.PrivacyState(), m.privacy.state.value)
    }

    @Test
    fun aFailedDeleteSignsNobodyOut() = runTest {
        store.tokens = stored()
        deleteStatus = HttpStatusCode.InternalServerError
        val m = manager()
        signedIn(m)
        m.privacy.openDeleteDialog("DELETE")
        m.privacy.onConfirmText("DELETE")
        m.privacy.confirmDelete()
        runCurrent()
        assertIs<AuthState.SignedIn>(m.state.value)
        assertEquals("stored-access", store.tokens?.accessToken)
        assertTrue(m.privacy.state.value.delete.dialogOpen)
    }

    // ---- the cancellation, offered after a sign-in of a deactivated account

    private suspend fun deactivatedLogin(m: AuthManager) {
        sessionStatus = HttpStatusCode.Forbidden
        m.start()
        m.settled()
        m.login()
        assertEquals(AuthState.SignedOut(AuthError.AccountDeactivated), m.settled())
        assertNull(store.tokens, "the tokens are deleted as for every deactivated account")
    }

    @Test
    fun cancelIsOfferedAfterADeactivatedSignInAndWorks() = runTest {
        val m = manager()
        deactivatedLogin(m)
        assertEquals(CancelDeletionOffer.Available, m.cancelOffer.value)
        m.cancelDeletion()
        m.cancelOffer.first { it == CancelDeletionOffer.Done }
        val call = rec.to("/me/deletion/cancel").single()
        assertEquals(HttpMethod.Post, call.method)
        assertEquals("Bearer login-access", call.headers[HttpHeaders.Authorization])
        assertEquals(AuthState.SignedOut(), m.state.value)
        assertNull(store.tokens)
    }

    @Test
    fun cancelIsHiddenWhenTheBackendAnswers404() = runTest {
        cancelStatus = HttpStatusCode.NotFound
        val m = manager()
        deactivatedLogin(m)
        m.cancelDeletion()
        m.cancelOffer.first { it != CancelDeletionOffer.Working }
        assertEquals(CancelDeletionOffer.None, m.cancelOffer.value)
        // And it is not offered again at the next deactivated sign-in.
        m.login()
        m.settled()
        assertEquals(CancelDeletionOffer.None, m.cancelOffer.value)
        assertEquals(1, rec.to("/me/deletion/cancel").size)
    }

    @Test
    fun cancelIsHiddenWhenTheBackendAnswers501() = runTest {
        cancelStatus = HttpStatusCode.NotImplemented
        val m = manager()
        deactivatedLogin(m)
        m.cancelDeletion()
        m.cancelOffer.first { it != CancelDeletionOffer.Working }
        assertEquals(CancelDeletionOffer.None, m.cancelOffer.value)
    }

    @Test
    fun cancelRefusedWith403IsHiddenToo() = runTest {
        cancelStatus = HttpStatusCode.Forbidden
        val m = manager()
        deactivatedLogin(m)
        m.cancelDeletion()
        m.cancelOffer.first { it != CancelDeletionOffer.Working }
        assertEquals(CancelDeletionOffer.None, m.cancelOffer.value)
    }

    @Test
    fun noCancelOfferWithoutADeactivatedAccount() = runTest {
        val m = manager()
        m.start()
        m.settled()
        m.login()
        assertIs<AuthState.SignedIn>(m.settled())
        assertEquals(CancelDeletionOffer.None, m.cancelOffer.value)
    }
}
