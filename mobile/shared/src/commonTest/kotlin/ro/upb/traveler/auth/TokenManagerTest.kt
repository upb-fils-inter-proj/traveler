package ro.upb.traveler.auth

import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TokenManagerTest {
    private val clock = FakeClock()
    private val store = InMemoryTokenStore()
    private val day = 24L * 60 * 60 * 1000

    private fun manager(handler: io.ktor.client.engine.mock.MockRequestHandleScope.(io.ktor.client.request.HttpRequestData) -> io.ktor.client.request.HttpResponseData = { json(tokenJson("new-access", "new-refresh")) }): Pair<Recorder, TokenManager> {
        val rec = Recorder(handler)
        return rec to TokenManager(store, OidcClient(rec.client, TEST_CONFIG), clock)
    }

    private fun stored(ageDays: Long, expiresInMs: Long = -1000, refresh: String? = "r1") =
        StoredTokens("old-access", clock.now + expiresInMs, refresh, clock.now - ageDays * day)

    @Test
    fun loginTimeAndExpiryAreStored() = runTest {
        val (_, m) = manager()
        m.saveLogin(TokenGrant("a", "r", 900))
        assertEquals(StoredTokens("a", clock.now + 900_000, "r", clock.now), store.tokens)
    }

    @Test
    fun refreshTokenUnder30DaysIsRestorable() = runTest {
        store.tokens = stored(ageDays = 29)
        assertTrue(manager().second.hasRestorableSession())
    }

    @Test
    fun refreshTokenOf30DaysIsNotRestorableAndIsDeleted() = runTest {
        store.tokens = stored(ageDays = 30)
        assertFalse(manager().second.hasRestorableSession())
        assertNull(store.tokens)
    }

    @Test
    fun noTokensIsNotRestorable() = runTest { assertFalse(manager().second.hasRestorableSession()) }

    @Test
    fun validAccessTokenIsUsedWithoutRefresh() = runTest {
        store.tokens = stored(1, expiresInMs = 600_000)
        val (rec, m) = manager()
        assertEquals("old-access", m.validAccessToken())
        assertTrue(rec.requests.isEmpty())
    }

    @Test
    fun expiredAccessTokenIsRefreshedAndRotated() = runTest {
        store.tokens = stored(10)
        val (_, m) = manager()
        assertEquals("new-access", m.validAccessToken())
        // A new refresh token starts the 30 days again.
        assertEquals(StoredTokens("new-access", clock.now + 900_000, "new-refresh", clock.now), store.tokens)
    }

    @Test
    fun refreshWithoutNewRefreshTokenKeepsTheAgeOfTheOldOne() = runTest {
        store.tokens = stored(10)
        val (_, m) = manager { json(tokenJson("new-access", null)) }
        m.validAccessToken()
        assertEquals("r1", store.tokens?.refreshToken)
        assertEquals(clock.now - 10 * day, store.tokens?.signedInAt)
    }

    @Test
    fun oldRefreshTokenIsNotUsed() = runTest {
        store.tokens = stored(31)
        val (rec, m) = manager()
        assertFailsWith<SessionExpiredException> { m.validAccessToken() }
        assertTrue(rec.requests.isEmpty())
        assertNull(store.tokens)
    }

    @Test
    fun refusedRefreshTokenEndsTheSession() = runTest {
        store.tokens = stored(1)
        val (_, m) = manager { json("""{"error":"invalid_grant"}""", HttpStatusCode.BadRequest) }
        assertFailsWith<SessionExpiredException> { m.validAccessToken() }
        assertNull(store.tokens)
    }

    @Test
    fun networkErrorKeepsTheTokens() = runTest {
        store.tokens = stored(1)
        val (_, m) = manager { json("{}", HttpStatusCode.ServiceUnavailable) }
        assertFailsWith<OidcException> { m.validAccessToken() }
        assertEquals("r1", store.tokens?.refreshToken)
    }

    @Test
    fun rejectedTokenAlreadyReplacedIsNotRefreshedAgain() = runTest {
        store.tokens = stored(1, expiresInMs = 600_000).copy(accessToken = "fresh")
        val (rec, m) = manager()
        assertEquals("fresh", m.refreshAfterRejection("stale"))
        assertTrue(rec.requests.isEmpty())
    }
}
