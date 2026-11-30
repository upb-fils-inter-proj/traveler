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
import kotlin.test.assertTrue

/** The route calls of [TouristApi] through [ApiClient] with a mock engine: every answer of the backend. */
class RouteApiTest {
    private val clock = FakeClock()

    private fun setup(handler: MockRequestHandleScope.(HttpRequestData) -> HttpResponseData): Pair<Recorder, TouristApi> {
        val rec = Recorder(handler)
        val tokens = TokenManager(InMemoryTokenStore(StoredTokens("tok", clock.now + 600_000, "r1", clock.now)), OidcClient(rec.client, TEST_CONFIG), clock)
        return rec to TouristApi(ApiClient(rec.client, "https://api.test", tokens), rec.client, "https://api.test")
    }

    private val routeJson = """{"id":"11111111-1111-1111-1111-111111111111","durationMinutes":60,"totalMinutes":55,
        "expiresAt":"2026-12-02T00:00:00+02:00","stopsLeft":2,"stops":[
        {"attractionId":"b","order":2,"pinnedPoints":25,"location":{"lat":45.35,"lon":25.55},"name":"Pelișor","claimed":true},
        {"attractionId":"a","order":1,"pinnedPoints":40,"location":{"lat":45.36,"lon":25.54},"name":"Peleș","claimed":false}]}"""

    private fun bodyOf(request: HttpRequestData) =
        Json.parseToJsonElement((request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()).jsonObject

    @Test
    fun generatePostsThePositionAndTheDurationWithTheLanguage() = runTest {
        val (rec, api) = setup { json(routeJson, HttpStatusCode.Created) }
        api.generateRoute(RouteRequestDto(45.36, 25.54, 120), "en")
        val request = rec.to("/routes").single()
        assertEquals(HttpMethod.Post, request.method)
        assertEquals("en", request.url.parameters["lang"])
        assertEquals("Bearer tok", request.headers[HttpHeaders.Authorization])
        assertTrue(request.body.contentType.toString().startsWith("application/json"))
        val body = bodyOf(request)
        assertEquals(45.36, body["lat"]!!.jsonPrimitive.content.toDouble())
        assertEquals(25.54, body["lon"]!!.jsonPrimitive.content.toDouble())
        assertEquals(120, body["durationMinutes"]!!.jsonPrimitive.content.toInt())
    }

    @Test
    fun a201IsARouteWithItsStops() = runTest {
        val (_, api) = setup { json(routeJson, HttpStatusCode.Created) }
        val created = assertIs<RouteGeneration.Created>(api.generateRoute(RouteRequestDto(45.36, 25.54, 60), "ro"))
        val route = created.route
        assertEquals("11111111-1111-1111-1111-111111111111", route.id)
        assertEquals(55, route.totalMinutes)
        assertEquals(2, route.stopsLeft)
        assertEquals("2026-12-02T00:00:00+02:00", route.expiresAt)
        assertEquals(RouteStopDto("b", 2, 25, RouteLocationDto(45.35, 25.55), "Pelișor", true), route.stops.first())
    }

    @Test
    fun a200WithoutStopsIsNothingInReachWithItsReason() = runTest {
        val (_, api) = setup { json("""{"id":null,"durationMinutes":30,"totalMinutes":0,"expiresAt":null,"stopsLeft":0,"stops":[],"reason":"NO_ATTRACTIONS_IN_REACH"}""") }
        val result = api.generateRoute(RouteRequestDto(45.0, 25.0, 30), "ro")
        assertEquals(RouteGeneration.NothingInReach(REASON_NO_ATTRACTIONS_IN_REACH), result)
    }

    @Test
    fun anErrorStatusOfGenerateIsAnApiException() = runTest {
        for (status in listOf(HttpStatusCode.BadRequest, HttpStatusCode.ServiceUnavailable, HttpStatusCode.Forbidden)) {
            val (_, api) = setup { json("""{"status":${status.value}}""", status) }
            assertEquals(status.value, assertFailsWith<ApiException> { api.generateRoute(RouteRequestDto(45.0, 25.0, 60), "ro") }.status)
        }
    }

    @Test
    fun currentReturnsTheRouteWithTheClaimedStateOfEachStop() = runTest {
        val (rec, api) = setup { json(routeJson) }
        val active = assertIs<CurrentRoute.Active>(api.currentRoute("ro"))
        assertEquals(listOf(true, false), active.route.stops.map { it.claimed })
        val request = rec.to("/routes/current").single()
        assertEquals(HttpMethod.Get, request.method)
        assertEquals("ro", request.url.parameters["lang"])
    }

    @Test
    fun current204MeansThereIsNoRoute() = runTest {
        val (_, api) = setup { respond("", HttpStatusCode.NoContent) }
        assertEquals(CurrentRoute.None, api.currentRoute("ro"))
    }

    @Test
    fun currentWithoutStopsCountsAsNoRoute() = runTest {
        val (_, api) = setup { json("""{"durationMinutes":60,"stopsLeft":0,"stops":[]}""") }
        assertEquals(CurrentRoute.None, api.currentRoute("ro"))
    }

    @Test
    fun anErrorStatusOfCurrentIsAnApiException() = runTest {
        val (_, api) = setup { json("{}", HttpStatusCode.InternalServerError) }
        assertEquals(500, assertFailsWith<ApiException> { api.currentRoute("ro") }.status)
    }

    @Test
    fun dismissSendsDeleteAndAccepts204() = runTest {
        val (rec, api) = setup { respond("", HttpStatusCode.NoContent) }
        api.dismissRoute()
        val request = rec.to("/routes/current").single()
        assertEquals(HttpMethod.Delete, request.method)
        assertEquals("Bearer tok", request.headers[HttpHeaders.Authorization])
    }

    @Test
    fun dismissFailsWithAnApiExceptionOnAnErrorStatus() = runTest {
        val (_, api) = setup { json("{}", HttpStatusCode.ServiceUnavailable) }
        assertEquals(503, assertFailsWith<ApiException> { api.dismissRoute() }.status)
    }

    @Test
    fun noConnectionIsANetworkException() = runTest {
        val rec = Recorder { throw Exception("offline") }
        val tokens = TokenManager(InMemoryTokenStore(StoredTokens("tok", clock.now + 600_000, "r1", clock.now)), OidcClient(rec.client, TEST_CONFIG), clock)
        val api = TouristApi(ApiClient(rec.client, "https://api.test", tokens), rec.client, "https://api.test")
        assertFailsWith<NetworkException> { api.currentRoute("ro") }
    }

    @Test
    fun theClaimAnswerCarriesTheRouteCompletion() = runTest {
        val (_, api) = setup { json("""{"attractionId":"a","pointsAwarded":10,"pointsBalance":90,"claimedAt":"2026-12-01T10:00:00Z","routeCompleted":true,"bonusPoints":40}""", HttpStatusCode.Created) }
        val claimed = assertIs<ClaimResponse.Claimed>(api.claim(ClaimRequestDto("TRV1.x", 45.0, 25.0, 5.0)))
        assertTrue(claimed.claim.routeCompleted)
        assertEquals(40, claimed.claim.bonusPoints)
    }

    @Test
    fun anOlderClaimAnswerHasNoCompletion() = runTest {
        val (_, api) = setup { json("""{"attractionId":"a","pointsAwarded":10,"pointsBalance":50,"claimedAt":"2026-12-01T10:00:00Z"}""", HttpStatusCode.Created) }
        val claimed = assertIs<ClaimResponse.Claimed>(api.claim(ClaimRequestDto("TRV1.x", 45.0, 25.0, 5.0)))
        assertEquals(false, claimed.claim.routeCompleted)
        assertEquals(0, claimed.claim.bonusPoints)
    }
}
