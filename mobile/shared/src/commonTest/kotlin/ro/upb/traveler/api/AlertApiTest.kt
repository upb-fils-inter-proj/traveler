package ro.upb.traveler.api

import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import ro.upb.traveler.auth.FakeClock
import ro.upb.traveler.auth.InMemoryTokenStore
import ro.upb.traveler.auth.OidcClient
import ro.upb.traveler.auth.Recorder
import ro.upb.traveler.auth.StoredTokens
import ro.upb.traveler.auth.TEST_CONFIG
import ro.upb.traveler.auth.TokenManager
import ro.upb.traveler.auth.json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull

/** The danger alert and device token calls of [TouristApi] through [ApiClient] with a mock engine. */
class AlertApiTest {
    private val clock = FakeClock()

    private fun setup(handler: MockRequestHandleScope.(HttpRequestData) -> HttpResponseData): Pair<Recorder, TouristApi> {
        val rec = Recorder(handler)
        val tokens = TokenManager(InMemoryTokenStore(StoredTokens("tok", clock.now + 600_000, "r1", clock.now)), OidcClient(rec.client, TEST_CONFIG), clock)
        return rec to TouristApi(ApiClient(rec.client, "https://api.test", tokens), rec.client, "https://api.test")
    }

    private val alertsJson = """{"alerts":[
        {"attractionId":"a1","name":"Cascada Urlătoarea","dangerMessage":"Drum închis din cauza unei alunecări de teren","dangerRadiusM":150,
         "location":{"lat":45.38,"lon":25.52},"flaggedAt":"2026-11-29T10:00:00Z","pointsAwarded":25},
        {"attractionId":"a2","name":"Peleș","dangerMessage":"Zonă blocată","dangerRadiusM":50,"location":{"lat":45.36,"lon":25.54},
         "flaggedAt":"2026-11-29T10:00:05Z","pointsAwarded":0,"extra":"ignored"}],
        "serverTime":"2026-11-29T10:00:10Z"}"""

    @Test
    fun alertsAreReadWithTheBearerTokenAndMapped() = runTest {
        val (rec, api) = setup { json(alertsJson) }
        val answer = assertIs<AlertsResponse.Alerts>(api.alerts("2026-11-29T09:59:55Z"))
        val request = rec.to("/routes/current/alerts").single()
        assertEquals(HttpMethod.Get, request.method)
        assertEquals("2026-11-29T09:59:55Z", request.url.parameters["since"])
        assertEquals("Bearer tok", request.headers[HttpHeaders.Authorization])
        assertEquals("2026-11-29T10:00:10Z", answer.alerts.serverTime)
        val first = answer.alerts.alerts[0]
        assertEquals("a1", first.attractionId)
        assertEquals("Cascada Urlătoarea", first.name)
        assertEquals("Drum închis din cauza unei alunecări de teren", first.dangerMessage)
        assertEquals(150, first.dangerRadiusM)
        assertEquals(45.38, first.location?.lat)
        assertEquals("2026-11-29T10:00:00Z", first.flaggedAt)
        assertEquals(25, first.pointsAwarded)
        assertEquals(0, answer.alerts.alerts[1].pointsAwarded)
    }

    @Test
    fun theFirstPollSendsNoSince() = runTest {
        val (rec, api) = setup { json("""{"alerts":[],"serverTime":"T"}""") }
        assertEquals(emptyList(), assertIs<AlertsResponse.Alerts>(api.alerts(null)).alerts.alerts)
        assertNull(rec.to("/routes/current/alerts").single().url.parameters["since"])
    }

    @Test
    fun a204MeansNoRoute() = runTest {
        val (_, api) = setup { respond("", HttpStatusCode.NoContent) }
        assertIs<AlertsResponse.NoRoute>(api.alerts("T"))
    }

    @Test
    fun otherStatusesAreErrors() = runTest {
        val (_, api) = setup { respond("", HttpStatusCode.ServiceUnavailable) }
        assertEquals(503, assertFailsWith<ApiException> { api.alerts(null) }.status)
    }

    @Test
    fun theDeviceTokenIsPutWithPlatformAndToken() = runTest {
        val (rec, api) = setup { respond("", HttpStatusCode.NoContent) }
        api.registerDeviceToken("android", "fcm-token")
        val request = rec.to("/me/device-token").single()
        assertEquals(HttpMethod.Put, request.method)
        assertEquals("Bearer tok", request.headers[HttpHeaders.Authorization])
        val body = Json.parseToJsonElement((request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()).jsonObject
        assertEquals("android", body["platform"]!!.jsonPrimitive.content)
        assertEquals("fcm-token", body["token"]!!.jsonPrimitive.content)
    }

    @Test
    fun theDeviceTokenIsDeletedByQueryParameter() = runTest {
        val (rec, api) = setup { respond("", HttpStatusCode.NoContent) }
        api.unregisterDeviceToken("a b+c")
        val request = rec.to("/me/device-token").single()
        assertEquals(HttpMethod.Delete, request.method)
        assertEquals("a b+c", request.url.parameters["token"])
    }

    @Test
    fun aFailedTokenCallIsAnError() = runTest {
        val (_, api) = setup { respond("", HttpStatusCode.BadRequest) }
        assertEquals(400, assertFailsWith<ApiException> { api.registerDeviceToken("ios", "t") }.status)
        assertEquals(400, assertFailsWith<ApiException> { api.unregisterDeviceToken("t") }.status)
    }
}
