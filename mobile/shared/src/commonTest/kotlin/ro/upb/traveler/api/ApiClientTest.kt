@file:OptIn(ExperimentalCoroutinesApi::class)

package ro.upb.traveler.api

import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import ro.upb.traveler.auth.AccountDeactivatedException
import ro.upb.traveler.auth.FakeClock
import ro.upb.traveler.auth.InMemoryTokenStore
import ro.upb.traveler.auth.OidcClient
import ro.upb.traveler.auth.Recorder
import ro.upb.traveler.auth.SessionExpiredException
import ro.upb.traveler.auth.StoredTokens
import ro.upb.traveler.auth.TEST_CONFIG
import ro.upb.traveler.auth.TokenManager
import ro.upb.traveler.auth.json
import ro.upb.traveler.auth.tokenJson
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ApiClientTest {
    private val clock = FakeClock()
    private val store = InMemoryTokenStore(StoredTokens("old", clock.now + 600_000, "r1", clock.now))

    private fun setup(handler: MockRequestHandleScope.(HttpRequestData) -> HttpResponseData): Pair<Recorder, ApiClient> {
        val rec = Recorder(handler)
        val tokens = TokenManager(store, OidcClient(rec.client, TEST_CONFIG), clock)
        return rec to ApiClient(rec.client, "https://api.test", tokens)
    }

    private fun HttpRequestData.bearer() = headers[HttpHeaders.Authorization]

    @Test
    fun addsTheBearerToken() = runTest {
        val (rec, api) = setup { json("{}") }
        api.request("/attractions")
        assertEquals("Bearer old", rec.to("/attractions").single().bearer())
    }

    @Test
    fun refreshesOnceOn401AndRepeats() = runTest {
        val (rec, api) = setup { req ->
            when {
                req.url.encodedPath == "/application/o/token/" -> json(tokenJson("new", "r2"))
                req.bearer() == "Bearer new" -> json("{}")
                else -> json("{}", HttpStatusCode.Unauthorized)
            }
        }
        val response = api.request("/attractions")
        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals(listOf("Bearer old", "Bearer new"), rec.to("/attractions").map { it.bearer() })
        assertEquals(1, rec.to("/application/o/token/").size)
        assertEquals("new", store.tokens?.accessToken)
    }

    @Test
    fun goesToLoginWhenTheRetryIsRejectedToo() = runTest(UnconfinedTestDispatcher()) {
        val (rec, api) = setup { req ->
            if (req.url.encodedPath == "/application/o/token/") json(tokenJson("new", "r2")) else json("{}", HttpStatusCode.Unauthorized)
        }
        var signal = false
        val job = launch { api.sessionExpired.first(); signal = true }
        assertFailsWith<SessionExpiredException> { api.request("/attractions") }
        // Refreshed once, repeated once, no more.
        assertEquals(2, rec.to("/attractions").size)
        assertEquals(1, rec.to("/application/o/token/").size)
        assertNull(store.tokens)
        job.join()
        assertTrue(signal)
    }

    @Test
    fun goesToLoginWhenTheRefreshFails() = runTest(UnconfinedTestDispatcher()) {
        val (rec, api) = setup { req ->
            if (req.url.encodedPath == "/application/o/token/") json("""{"error":"invalid_grant"}""", HttpStatusCode.BadRequest)
            else json("{}", HttpStatusCode.Unauthorized)
        }
        var signal = false
        val job = launch { api.sessionExpired.first(); signal = true }
        assertFailsWith<SessionExpiredException> { api.request("/attractions") }
        assertEquals(1, rec.to("/attractions").size)
        assertNull(store.tokens)
        job.join()
        assertTrue(signal)
    }

    @Test
    fun otherStatusesPassThrough() = runTest {
        val (_, api) = setup { json("{}", HttpStatusCode.Forbidden) }
        assertEquals(HttpStatusCode.Forbidden, api.request("/x").status)
    }

    private fun forbidden(code: String?) = if (code == null) "{}" else """{"type":"about:blank","status":403,"code":"$code"}"""

    @Test
    fun aDeactivatedAccountEndsTheSessionLikeA401() = runTest(UnconfinedTestDispatcher()) {
        for (code in listOf("ACCOUNT_DEACTIVATED", "ACCOUNT_UNKNOWN")) {
            store.tokens = StoredTokens("old", clock.now + 600_000, "r1", clock.now)
            val (rec, api) = setup { json(forbidden(code), HttpStatusCode.Forbidden) }
            var deactivated = false
            var expired = false
            val job = launch { api.accountDeactivated.first(); deactivated = true }
            val other = launch { api.sessionExpired.first(); expired = true }
            assertFailsWith<AccountDeactivatedException> { api.request("/attractions") }
            // No refresh is tried: the token is fine, the account is not.
            assertEquals(1, rec.to("/attractions").size)
            assertEquals(0, rec.to("/application/o/token/").size)
            assertNull(store.tokens)
            job.join()
            assertTrue(deactivated)
            // The session ends through the account flow only, so the screen shows one message.
            assertTrue(!expired)
            other.cancel()
        }
    }

    @Test
    fun aDeactivatedAccountIsAlsoASessionExpiredException() = runTest {
        val (_, api) = setup { json(forbidden("ACCOUNT_DEACTIVATED"), HttpStatusCode.Forbidden) }
        assertFailsWith<SessionExpiredException> { api.request("/me") }
    }

    @Test
    fun otherForbiddenAnswersDoNotSignOut() = runTest {
        for (body in listOf("{}", "", "not json", forbidden("NOT_ALLOWED"), forbidden(null), """{"code":null}""")) {
            val (_, api) = setup { json(body, HttpStatusCode.Forbidden) }
            assertEquals(HttpStatusCode.Forbidden, api.request("/attractions").status)
            assertEquals("old", store.tokens?.accessToken)
        }
    }

    @Test
    fun theLoginSessionCallStillAnswersTheDeactivatedAccountAsAResponse() = runTest {
        val (_, api) = setup { json(forbidden("ACCOUNT_DEACTIVATED"), HttpStatusCode.Forbidden) }
        assertEquals(HttpStatusCode.Forbidden, api.request("/auth/session").status)
        assertEquals("old", store.tokens?.accessToken)
    }

    @Test
    fun noConnectionIsANetworkException() = runTest {
        val engine = io.ktor.client.engine.mock.MockEngine { throw RuntimeException("down") }
        val http = createHttpClient(engine)
        val tokens = TokenManager(store, OidcClient(http, TEST_CONFIG), clock)
        assertFailsWith<NetworkException> { ApiClient(http, "https://api.test", tokens).request("/x") }
    }

    @Test
    fun sessionDtoParsesEveryStatus() {
        for ((text, status) in listOf("profile_pending" to SessionStatus.ProfilePending, "active" to SessionStatus.Active, "deactivated" to SessionStatus.Deactivated)) {
            val dto = AppJson.decodeFromString<SessionDto>("""{"userId":"u1","status":"$text","profileComplete":true,"extra":1}""")
            assertEquals(SessionDto("u1", status, true), dto)
        }
    }
}
