@file:OptIn(ExperimentalCoroutinesApi::class)

package ro.upb.traveler.scan

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.client.engine.mock.respondError
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import ro.upb.traveler.api.ApiClient
import ro.upb.traveler.api.ClaimRefusal
import ro.upb.traveler.api.TouristApi
import ro.upb.traveler.auth.FakeClock
import ro.upb.traveler.auth.InMemoryTokenStore
import ro.upb.traveler.auth.OidcClient
import ro.upb.traveler.auth.Recorder
import ro.upb.traveler.auth.StoredTokens
import ro.upb.traveler.auth.TEST_CONFIG
import ro.upb.traveler.auth.TokenManager
import ro.upb.traveler.auth.json
import ro.upb.traveler.auth.tokenJson
import ro.upb.traveler.data.AttractionCache
import ro.upb.traveler.data.CachedAttraction
import ro.upb.traveler.data.CatalogueSync
import ro.upb.traveler.db.TravelerDatabase
import ro.upb.traveler.location.UserLocation
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import io.ktor.client.engine.mock.respond

/** `POST /claims` through ApiClient with a mock engine, and what the check-in does to the cache. */
class CheckInTest {
    private lateinit var driver: JdbcSqliteDriver
    private lateinit var cache: AttractionCache
    private val clock = FakeClock()
    private val points = PointsBalance()
    private val fix = UserLocation(45.36009, 25.54273, 7.5f, clock.now)

    // The token of the id below, QR version 3.
    private val code = "TRV1.D4-tW9nLRp-hZXCGdyiVDgAAAAM.c2lnbmF0dXJl"
    private val id = "0f8fad5b-d9cb-469f-a165-70867728950e"

    @BeforeTest
    fun setUp() {
        driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        TravelerDatabase.Schema.create(driver)
        cache = AttractionCache(TravelerDatabase(driver))
        cache.replaceAll(5, "ro", "user-1", listOf(cached(id, claimed = false), cached("other", claimed = false)))
    }

    @AfterTest
    fun tearDown() = driver.close()

    private fun cached(id: String, claimed: Boolean) = CachedAttraction(
        id = id, status = "open", latitude = 45.36009, longitude = 25.54273, pointValue = 10, visitMinutes = 15,
        dangerRadiusM = 0, dangerFlag = false, dangerMessage = null, nameRo = "Peleș", claimed = claimed,
    )

    /** The sync runs in a child of the test scope and the mock engine answers on another thread: wait for it. */
    private suspend fun TestScope.joinSync() = coroutineContext.job.children.toList().joinAll()

    private fun MockRequestHandleScope.problem(status: HttpStatusCode, body: String): HttpResponseData =
        respond(body, status, headersOf(HttpHeaders.ContentType, "application/problem+json"))

    private fun TestScope.setup(handler: MockRequestHandleScope.(HttpRequestData) -> HttpResponseData): Pair<Recorder, CheckIn> =
        setupWithHook({ _, _, _ -> }, handler)

    private fun TestScope.setupWithHook(
        onClaimed: (String, Boolean, Int) -> Unit,
        handler: MockRequestHandleScope.(HttpRequestData) -> HttpResponseData,
    ): Pair<Recorder, CheckIn> {
        val rec = Recorder(handler)
        val tokens = TokenManager(InMemoryTokenStore(StoredTokens("tok", clock.now + 600_000, "r1", clock.now)), OidcClient(rec.client, TEST_CONFIG), clock)
        val api = TouristApi(ApiClient(rec.client, "https://api.test", tokens), rec.client, "https://api.test")
        val sync = CatalogueSync(api, cache, "user-1") { "ro" }
        return rec to CheckIn(api, cache, points, this, sync = { sync.sync() }, onClaimed = onClaimed)
    }

    private fun answer(status: HttpStatusCode, code: String?): MockRequestHandleScope.(HttpRequestData) -> HttpResponseData = { req ->
        when (req.url.encodedPath) {
            "/claims" -> problem(status, """{"type":"about:blank","status":${status.value},"detail":"x"${code?.let { ",\"code\":\"$it\"" } ?: ""}}""")
            else -> json("""{"version":6,"attractions":[]}""")
        }
    }

    private val catalogueAfterClaim = """{"version":6,"attractions":[{"id":"$id","status":"open","location":{"lat":45.36009,"lon":25.54273},
        "pointValue":10,"visitMinutes":15,"dangerFlag":false,"dangerMessage":null,"dangerRadiusM":0,"name":"Peleș","description":"d","history":"h",
        "photoUrl":null,"claimed":true}]}"""

    @Test
    fun aSwitchedOffCheckInIsItsOwnOutcomeAndChangesNothing() = runTest {
        val (rec, checkIn) = setup { problem(HttpStatusCode.ServiceUnavailable, """{"status":503,"code":"FEATURE_UNAVAILABLE","feature":"checkin"}""") }

        assertEquals(CheckInOutcome.FeatureUnavailable, checkIn.claim(code, fix))

        assertFalse(cache.attraction(id)!!.claimed)
        assertNull(points.balance.value)
        // No catalogue sync follows: the claim did not happen.
        assertEquals(0, rec.to("/attractions").size)
    }

    @Test
    fun postsTheCodeAndThePositionAsJson() = runTest {
        val (rec, checkIn) = setup { req ->
            if (req.url.encodedPath == "/claims") json("""{"attractionId":"$id","pointsAwarded":10,"pointsBalance":30,"claimedAt":"2026-12-01T10:00:00Z"}""", HttpStatusCode.Created)
            else json(catalogueAfterClaim)
        }
        checkIn.claim(code, fix)
        val request = rec.to("/claims").single()
        assertEquals(HttpMethod.Post, request.method)
        assertEquals("Bearer tok", request.headers[HttpHeaders.Authorization])
        assertTrue(request.body.contentType.toString().startsWith("application/json"))
        val body = Json.parseToJsonElement((request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()).jsonObject
        assertEquals(code, body["qrToken"]!!.jsonPrimitive.content)
        assertEquals(45.36009, body["lat"]!!.jsonPrimitive.content.toDouble())
        assertEquals(25.54273, body["lon"]!!.jsonPrimitive.content.toDouble())
        assertEquals(7.5, body["accuracyM"]!!.jsonPrimitive.content.toDouble())
    }

    @Test
    fun aClaimMarksTheCacheUpdatesTheBalanceAndSyncs() = runTest {
        val (rec, checkIn) = setup { req ->
            if (req.url.encodedPath == "/claims") json("""{"attractionId":"$id","pointsAwarded":10,"pointsBalance":30,"claimedAt":"2026-12-01T10:00:00Z"}""", HttpStatusCode.Created)
            else json(catalogueAfterClaim)
        }
        assertNull(points.balance.value)

        val outcome = checkIn.claim(code, fix)

        assertEquals(CheckInOutcome.Claimed(id, 10, 30), outcome)
        // Marked at once, before the sync has even started.
        assertTrue(cache.attraction(id)!!.claimed)
        assertFalse(cache.attraction("other")!!.claimed)
        assertEquals(30, points.balance.value)
        assertTrue(rec.to("/attractions").isEmpty())

        joinSync()

        // The sync sent the stored version and got the 200 with the claim in it.
        assertEquals("5", rec.to("/attractions").single().url.parameters["version"])
        assertEquals(6, cache.catalogueState()!!.version)
        assertTrue(cache.attraction(id)!!.claimed)
    }

    @Test
    fun alreadyClaimedIsDoneAndTheCacheLearnsIt() = runTest {
        val (rec, checkIn) = setup(answer(HttpStatusCode.Conflict, "ALREADY_CLAIMED"))
        val outcome = checkIn.claim(code, fix)
        assertEquals(CheckInOutcome.AlreadyClaimed(id), outcome)
        assertTrue(cache.attraction(id)!!.claimed)
        assertNull(points.balance.value)
        joinSync()
        assertEquals(1, rec.to("/attractions").size)
    }

    @Test
    fun everyRefusalOfTheBackendIsMapped() = runTest {
        val cases = listOf(
            Triple(HttpStatusCode.Conflict, "INVALID_CODE", ClaimRefusal.InvalidCode),
            Triple(HttpStatusCode.Conflict, "CLOSED", ClaimRefusal.Closed),
            Triple(HttpStatusCode.Conflict, "DANGEROUS", ClaimRefusal.Dangerous),
            Triple(HttpStatusCode.Conflict, "WEAK_GPS", ClaimRefusal.WeakGps),
            Triple(HttpStatusCode.Conflict, "TOO_FAR", ClaimRefusal.TooFar),
            Triple(HttpStatusCode.Forbidden, "PROFILE_INCOMPLETE", ClaimRefusal.ProfileIncomplete),
            Triple(HttpStatusCode.ServiceUnavailable, "QR_NOT_CONFIGURED", ClaimRefusal.QrNotConfigured),
            // No code, or one that this version does not know: still a message, never a crash.
            Triple(HttpStatusCode.Forbidden, null, ClaimRefusal.Unexpected),
            Triple(HttpStatusCode.BadRequest, null, ClaimRefusal.Unexpected),
            Triple(HttpStatusCode.Conflict, "SOMETHING_NEW", ClaimRefusal.Unexpected),
            Triple(HttpStatusCode.InternalServerError, null, ClaimRefusal.Unexpected),
        )
        for ((status, backendCode, expected) in cases) {
            val (_, checkIn) = setup(answer(status, backendCode))
            val outcome = checkIn.claim(code, fix)
            assertEquals(CheckInOutcome.Refused(expected, id), outcome, "$status $backendCode")
        }
        // Nothing was claimed by a refusal.
        assertFalse(cache.attraction(id)!!.claimed)
        assertNull(points.balance.value)
    }

    @Test
    fun aBodyThatIsNotJsonIsStillARefusal() = runTest {
        val (_, checkIn) = setup { respondError(HttpStatusCode.BadGateway, "<html>bad gateway</html>") }
        assertEquals(CheckInOutcome.Refused(ClaimRefusal.Unexpected, id), checkIn.claim(code, fix))
    }

    @Test
    fun aRefusalDoesNotSyncOrMarkAnything() = runTest {
        val (rec, checkIn) = setup(answer(HttpStatusCode.Conflict, "TOO_FAR"))
        checkIn.claim(code, fix)
        joinSync()
        assertTrue(rec.to("/attractions").isEmpty())
    }

    @Test
    fun noConnectionAllowsARetry() = runTest {
        val (_, checkIn) = setup { throw java.io.IOException("offline") }
        assertEquals(CheckInOutcome.NoConnection, checkIn.claim(code, fix))
        assertFalse(cache.attraction(id)!!.claimed)
    }

    @Test
    fun aRejectedSessionEndsTheCheckIn() = runTest {
        val (_, checkIn) = setup { req ->
            if (req.url.encodedPath == "/application/o/token/") json(tokenJson("new", "r2")) else json("{}", HttpStatusCode.Unauthorized)
        }
        assertEquals(CheckInOutcome.SessionEnded, checkIn.claim(code, fix))
    }

    @Test
    fun aFailedTokenRefreshAllowsARetry() = runTest {
        val (_, checkIn) = setup { req ->
            if (req.url.encodedPath == "/application/o/token/") respondError(HttpStatusCode.BadGateway) else json("{}", HttpStatusCode.Unauthorized)
        }
        assertEquals(CheckInOutcome.NoConnection, checkIn.claim(code, fix))
    }

    @Test
    fun aCodeThatCannotBeReadStillGoesToTheBackend() = runTest {
        val (rec, checkIn) = setup(answer(HttpStatusCode.Conflict, "INVALID_CODE"))
        val outcome = checkIn.claim("TRV1.!!.sig", fix)
        assertEquals(CheckInOutcome.Refused(ClaimRefusal.InvalidCode, null), outcome)
        assertEquals(1, rec.to("/claims").size)
    }

    @Test
    fun theClaimAnswerTellsTheRouteWhenTheLastStopWasClaimed() = runTest {
        val told = mutableListOf<Triple<String, Boolean, Int>>()
        val (_, checkIn) = setupWithHook({ a, done, bonus -> told += Triple(a, done, bonus) }, { req ->
            if (req.url.encodedPath == "/claims") {
                json("""{"attractionId":"$id","pointsAwarded":10,"pointsBalance":80,"claimedAt":"2026-12-01T10:00:00Z","routeCompleted":true,"bonusPoints":35}""", HttpStatusCode.Created)
            } else {
                json(catalogueAfterClaim)
            }
        })

        val outcome = checkIn.claim(code, fix)

        assertEquals(CheckInOutcome.Claimed(id, 10, 80, routeCompleted = true, bonusPoints = 35), outcome)
        assertEquals(listOf(Triple(id, true, 35)), told)
        // The balance already has the bonus in it.
        assertEquals(80, points.balance.value)
        joinSync()
    }

    @Test
    fun anOrdinaryClaimTellsTheRouteWithoutCompletion() = runTest {
        val told = mutableListOf<Triple<String, Boolean, Int>>()
        val (_, checkIn) = setupWithHook({ a, done, bonus -> told += Triple(a, done, bonus) }, { req ->
            if (req.url.encodedPath == "/claims") json("""{"attractionId":"$id","pointsAwarded":10,"pointsBalance":30,"claimedAt":"2026-12-01T10:00:00Z"}""", HttpStatusCode.Created)
            else json(catalogueAfterClaim)
        })
        checkIn.claim(code, fix)
        assertEquals(listOf(Triple(id, false, 0)), told)
        joinSync()
    }

    @Test
    fun anAlreadyClaimedAnswerTellsTheRouteButARefusalDoesNot() = runTest {
        val told = mutableListOf<String>()
        val (_, again) = setupWithHook({ a, _, _ -> told += a }, answer(HttpStatusCode.Conflict, "ALREADY_CLAIMED"))
        again.claim(code, fix)
        assertEquals(listOf(id), told)
        joinSync()

        val (_, refused) = setupWithHook({ a, _, _ -> told += a }, answer(HttpStatusCode.Conflict, "TOO_FAR"))
        refused.claim(code, fix)
        assertEquals(listOf(id), told)
    }
}
