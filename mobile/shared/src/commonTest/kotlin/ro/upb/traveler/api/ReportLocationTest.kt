@file:OptIn(ExperimentalCoroutinesApi::class)

package ro.upb.traveler.api

import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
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
import ro.upb.traveler.location.BASE_TIME_MS
import ro.upb.traveler.location.LocationSettings
import ro.upb.traveler.location.LocationUploader
import ro.upb.traveler.location.UserLocation
import ro.upb.traveler.location.advance
import ro.upb.traveler.location.testClock
import ro.upb.traveler.location.toReport
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** `POST /me/location` through TouristApi and ApiClient, on a mock backend. */
class ReportLocationTest {
    private val authClock = FakeClock()
    private val report = UserLocation(45.3599, 25.5427, 8f, 1_700_000_000_000L).toReport()

    private fun setup(
        dispatcher: CoroutineDispatcher? = null,
        handler: MockRequestHandleScope.(HttpRequestData) -> HttpResponseData,
    ): Pair<Recorder, TouristApi> {
        val rec = Recorder(dispatcher, handler)
        val tokens = TokenManager(InMemoryTokenStore(StoredTokens("tok", authClock.now + 600_000, "r1", authClock.now)), OidcClient(rec.client, TEST_CONFIG), authClock)
        return rec to TouristApi(ApiClient(rec.client, "https://api.test", tokens), rec.client, "https://api.test")
    }

    private fun status(code: HttpStatusCode): MockRequestHandleScope.(HttpRequestData) -> HttpResponseData = { respond("", code) }

    @Test
    fun postsTheFixAsJsonWithTheBearerToken() = runTest {
        val (rec, api) = setup(handler = status(HttpStatusCode.NoContent))
        assertEquals(LocationReportResult.Accepted, api.reportLocation(report))
        val request = rec.to("/me/location").single()
        assertEquals(HttpMethod.Post, request.method)
        assertEquals("Bearer tok", request.headers[HttpHeaders.Authorization])
        val body = Json.parseToJsonElement((request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()).jsonObject
        assertEquals(setOf("lat", "lon", "accuracyM", "recordedAt"), body.keys)
        assertEquals("45.3599", body.getValue("lat").jsonPrimitive.content)
        assertEquals("25.5427", body.getValue("lon").jsonPrimitive.content)
        assertEquals("8.0", body.getValue("accuracyM").jsonPrimitive.content)
        assertEquals("2023-11-14T22:13:20Z", body.getValue("recordedAt").jsonPrimitive.content)
    }

    @Test
    fun mapsTheStatusesOfTheBackend() = runTest {
        assertEquals(LocationReportResult.Rejected, setup(handler = status(HttpStatusCode.BadRequest)).second.reportLocation(report))
        assertEquals(LocationReportResult.RateLimited, setup(handler = status(HttpStatusCode.TooManyRequests)).second.reportLocation(report))
        assertEquals(503, assertFailsWith<ApiException> { setup(handler = status(HttpStatusCode.ServiceUnavailable)).second.reportLocation(report) }.status)
        assertEquals(500, assertFailsWith<ApiException> { setup(handler = status(HttpStatusCode.InternalServerError)).second.reportLocation(report) }.status)
    }

    @Test
    fun aLostConnectionIsANetworkException() = runTest {
        val (_, api) = setup { throw RuntimeException("down") }
        assertFailsWith<NetworkException> { api.reportLocation(report) }
    }

    // The same, end to end with the uploader.

    private fun TestScope.testDispatcher() = coroutineContext[kotlin.coroutines.ContinuationInterceptor] as CoroutineDispatcher

    private fun fixNow(testNow: Long, lat: Double = 45.3599) = UserLocation(lat, 25.5427, 8f, testNow)

    @Test
    fun aServerErrorShowsAndTheNextSuccessClearsIt() = runTest(UnconfinedTestDispatcher()) {
        var failing = true
        val (rec, api) = setup(dispatcher = testDispatcher()) { if (failing) respond("", HttpStatusCode.BadGateway) else respond("", HttpStatusCode.NoContent) }
        val uploader = LocationUploader(api::reportLocation, testClock(), LocationSettings())
        backgroundScope.launch { uploader.run() }
        runCurrent()
        uploader.offer(fixNow(BASE_TIME_MS))
        runCurrent()
        assertTrue(uploader.serverFailing.value)
        failing = false
        advance(5_000)
        assertFalse(uploader.serverFailing.value)
        assertEquals(2, rec.to("/me/location").size)
    }

    @Test
    fun aNetworkFailureShowsToo() = runTest(UnconfinedTestDispatcher()) {
        val (rec, api) = setup(dispatcher = testDispatcher()) { throw RuntimeException("no route") }
        val uploader = LocationUploader(api::reportLocation, testClock(), LocationSettings())
        backgroundScope.launch { uploader.run() }
        runCurrent()
        uploader.offer(fixNow(BASE_TIME_MS))
        runCurrent()
        assertTrue(uploader.serverFailing.value)
        advance(5_000)
        assertEquals(2, rec.to("/me/location").size, "retried on the next tick")
    }

    @Test
    fun a400IsDroppedWithoutBannerOrRetry() = runTest(UnconfinedTestDispatcher()) {
        val (rec, api) = setup(dispatcher = testDispatcher(), handler = status(HttpStatusCode.BadRequest))
        val uploader = LocationUploader(api::reportLocation, testClock(), LocationSettings())
        backgroundScope.launch { uploader.run() }
        runCurrent()
        uploader.offer(fixNow(BASE_TIME_MS - 20 * 60_000))
        advance(60_000)
        assertFalse(uploader.serverFailing.value)
        assertEquals(1, rec.to("/me/location").size)
    }

    @Test
    fun a429BacksOffForTenSecondsWithoutBanner() = runTest(UnconfinedTestDispatcher()) {
        var limited = true
        val (rec, api) = setup(dispatcher = testDispatcher()) { if (limited) respond("", HttpStatusCode.TooManyRequests) else respond("", HttpStatusCode.NoContent) }
        val uploader = LocationUploader(api::reportLocation, testClock(), LocationSettings())
        backgroundScope.launch { uploader.run() }
        runCurrent()
        uploader.offer(fixNow(BASE_TIME_MS))
        runCurrent()
        assertFalse(uploader.serverFailing.value)
        limited = false
        advance(9_999)
        assertEquals(1, rec.to("/me/location").size)
        advance(1)
        assertEquals(2, rec.to("/me/location").size)
        assertFalse(uploader.serverFailing.value)
    }
}
