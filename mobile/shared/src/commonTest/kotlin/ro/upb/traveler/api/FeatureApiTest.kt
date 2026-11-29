@file:OptIn(ExperimentalCoroutinesApi::class)

package ro.upb.traveler.api

import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import ro.upb.traveler.auth.FakeClock
import ro.upb.traveler.auth.InMemoryTokenStore
import ro.upb.traveler.auth.OidcClient
import ro.upb.traveler.auth.Recorder
import ro.upb.traveler.auth.StoredTokens
import ro.upb.traveler.auth.TEST_CONFIG
import ro.upb.traveler.auth.TokenManager
import ro.upb.traveler.auth.json
import ro.upb.traveler.features.FeatureKey
import ro.upb.traveler.features.FeatureReporter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private class RecordingReporter : FeatureReporter {
    val events = mutableListOf<String>()

    override fun featureUnavailable(feature: String?, retryAfterSeconds: Long?) {
        events += "unavailable:$feature:$retryAfterSeconds"
    }

    override fun callFailed(path: String) {
        events += "failed:$path"
    }

    override fun callSucceeded(path: String) {
        events += "ok:$path"
    }
}

/** `GET /features` and the 503 `FEATURE_UNAVAILABLE` answers of the gated calls, through [ApiClient] with a mock engine. */
class FeatureApiTest {
    private val clock = FakeClock()
    private val store = InMemoryTokenStore(StoredTokens("tok", clock.now + 600_000, "r1", clock.now))
    private val reporter = RecordingReporter()

    private fun MockRequestHandleScope.problem(status: HttpStatusCode, body: String, retryAfter: String? = null): HttpResponseData =
        respond(
            body,
            status,
            buildList {
                add(HttpHeaders.ContentType to listOf("application/problem+json"))
                if (retryAfter != null) add(HttpHeaders.RetryAfter to listOf(retryAfter))
            }.let { headersOf(*it.toTypedArray()) },
        )

    private fun setup(handler: MockRequestHandleScope.(HttpRequestData) -> HttpResponseData): Triple<Recorder, ApiClient, TouristApi> {
        val rec = Recorder(handler)
        val tokens = TokenManager(store, OidcClient(rec.client, TEST_CONFIG), clock)
        val client = ApiClient(rec.client, "https://api.test", tokens).also { it.featureReporter = reporter }
        return Triple(rec, client, TouristApi(client, rec.client, "https://api.test"))
    }

    private val gated = """{"type":"about:blank","status":503,"code":"FEATURE_UNAVAILABLE","feature":"checkin","detail":"Check-in is off"}"""

    @Test
    fun featuresAreReadWithTheBearerTokenAndMapped() = runTest {
        val (rec, _, api) = setup {
            json(
                """{"flags":[{"key":"checkin","enabled":true,"reason":null},{"key":"marketplace","enabled":false,"reason":"maintenance"},
                   {"key":"alerts","enabled":false,"reason":"unavailable","extra":1},{"key":"teleport","enabled":true}],"updatedAt":"2026-11-29T10:00:00Z"}""",
            )
        }
        val answer = api.features()
        val request = rec.to("/features").single()
        assertEquals(HttpMethod.Get, request.method)
        assertEquals("Bearer tok", request.headers[HttpHeaders.Authorization])
        assertEquals(4, answer.flags.size)
        assertEquals(FeatureFlagDto("marketplace", false, "maintenance"), answer.flags[1])
        assertNull(answer.flags[0].reason)
        assertEquals("2026-11-29T10:00:00Z", answer.updatedAt)
    }

    @Test
    fun aFailedFeaturesCallIsAnApiException() = runTest {
        val (_, _, api) = setup { json("{}", HttpStatusCode.InternalServerError) }
        assertEquals(500, assertFailsWith<ApiException> { api.features() }.status)
    }

    @Test
    fun a503FeatureUnavailableBecomesATypedErrorAndIsReported() = runTest {
        val (rec, client, _) = setup { problem(HttpStatusCode.ServiceUnavailable, gated, retryAfter = "45") }
        val error = assertFailsWith<FeatureUnavailableException> { client.request("/claims") }
        assertEquals("checkin", error.feature)
        assertEquals(FeatureKey.Checkin, error.key)
        assertEquals(45L, error.retryAfterSeconds)
        assertEquals(listOf("unavailable:checkin:45"), reporter.events)
        // One request: no token refresh, no second try.
        assertEquals(1, rec.requests.size)
    }

    @Test
    fun aMissingOrBadRetryAfterIsNull() = runTest {
        val (_, client, _) = setup { problem(HttpStatusCode.ServiceUnavailable, gated, retryAfter = "Wed, 21 Oct 2026 07:28:00 GMT") }
        assertNull(assertFailsWith<FeatureUnavailableException> { client.request("/claims") }.retryAfterSeconds)
        val (_, other, _) = setup { problem(HttpStatusCode.ServiceUnavailable, gated) }
        assertNull(assertFailsWith<FeatureUnavailableException> { other.request("/claims") }.retryAfterSeconds)
    }

    @Test
    fun neverSignsOutOnAFeatureUnavailable() = runTest(UnconfinedTestDispatcher()) {
        val (_, client, _) = setup { problem(HttpStatusCode.ServiceUnavailable, gated, retryAfter = "30") }
        var expired = false
        val watcher = launch { client.sessionExpired.first(); expired = true }
        repeat(3) { assertFailsWith<FeatureUnavailableException> { client.request("/claims") } }
        assertTrue(!expired, "no sign-out")
        assertNotNull(store.tokens, "the stored session is still there")
        watcher.cancel()
    }

    @Test
    fun a503WithoutTheCodeIsAnOrdinaryFailedCall() = runTest {
        val (_, client, _) = setup { problem(HttpStatusCode.ServiceUnavailable, """{"status":503,"code":"OTHER"}""") }
        assertEquals(HttpStatusCode.ServiceUnavailable, client.request("/routes").status)
        val (_, empty, _) = setup { json("", HttpStatusCode.ServiceUnavailable) }
        assertEquals(HttpStatusCode.ServiceUnavailable, empty.request("/routes").status)
        assertEquals(listOf("failed:/routes", "failed:/routes"), reporter.events)
    }

    @Test
    fun otherServerErrorsAndNetworkErrorsAreFailedCalls() = runTest {
        val (_, client, _) = setup { json("{}", HttpStatusCode.BadGateway) }
        client.request("/attractions")
        assertEquals(listOf("failed:/attractions"), reporter.events)

        val rec = Recorder { throw RuntimeException("offline") }
        val down = ApiClient(rec.client, "https://api.test", TokenManager(store, OidcClient(rec.client, TEST_CONFIG), clock))
        down.featureReporter = reporter
        assertFailsWith<NetworkException> { down.request("/claims") }
        assertEquals("failed:/claims", reporter.events.last())
    }

    @Test
    fun anAnswerOfAWorkingServiceIsAGoodCallEvenForA4xx() = runTest {
        val (_, client, _) = setup { req ->
            if (req.url.encodedPath == "/claims") problem(HttpStatusCode.Conflict, """{"code":"TOO_FAR"}""") else json("{}")
        }
        client.request("/claims")
        client.request("/attractions")
        assertEquals(listOf("ok:/claims", "ok:/attractions"), reporter.events)
    }

    @Test
    fun theClaimAndTheRouteCallsThrowTheTypedErrorToo() = runTest {
        val (_, _, api) = setup { problem(HttpStatusCode.ServiceUnavailable, gated.replace("checkin", "routes")) }
        val claim = assertFailsWith<FeatureUnavailableException> {
            api.claim(ClaimRequestDto("TRV1.a.b", 45.0, 25.0, 5.0))
        }
        assertEquals("routes", claim.feature)
        assertFailsWith<FeatureUnavailableException> { api.generateRoute(RouteRequestDto(45.0, 25.0, 60), "ro") }
        assertFailsWith<FeatureUnavailableException> { api.alerts(null) }
    }
}
