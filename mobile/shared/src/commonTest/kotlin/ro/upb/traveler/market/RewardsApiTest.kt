package ro.upb.traveler.market

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import ro.upb.traveler.api.ApiClient
import ro.upb.traveler.api.ApiException
import ro.upb.traveler.api.IDEMPOTENCY_KEY_HEADER
import ro.upb.traveler.api.NetworkException
import ro.upb.traveler.api.RedeemRefusal
import ro.upb.traveler.api.RedeemResponse
import ro.upb.traveler.api.TouristApi
import ro.upb.traveler.api.createHttpClient
import ro.upb.traveler.auth.FakeClock
import ro.upb.traveler.auth.InMemoryTokenStore
import ro.upb.traveler.auth.OidcClient
import ro.upb.traveler.auth.Recorder
import ro.upb.traveler.auth.StoredTokens
import ro.upb.traveler.auth.TEST_CONFIG
import ro.upb.traveler.auth.TokenManager
import ro.upb.traveler.auth.json
import ro.upb.traveler.auth.tokenJson
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The calls of the rewards and vouchers, through [ApiClient] and a mock server. */
class RewardsApiTest {
    private val clock = FakeClock()
    private val store = InMemoryTokenStore(StoredTokens("old", clock.now + 600_000, "r1", clock.now))

    private fun setup(handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData): Pair<Recorder, TouristApi> {
        val rec = Recorder(handler)
        val tokens = TokenManager(store, OidcClient(rec.client, TEST_CONFIG), clock)
        return rec to TouristApi(ApiClient(rec.client, "https://api.test", tokens), rec.client, "https://api.test")
    }

    private fun HttpRequestData.bodyJson(): JsonObject =
        Json.parseToJsonElement((body as OutgoingContent.ByteArrayContent).bytes().decodeToString()) as JsonObject

    private val voucherJson = """{"id":"v1","rewardId":"r1","rewardTitle":"Free coffee",
        "store":{"partnerId":"p1","name":"Cafe Central","address":"Strada Mare 1"},
        "pointsSpent":150,"status":"issued","issuedAt":"2026-12-01T10:00:00Z","expiresAt":"2026-12-31T10:00:00Z",
        "qrToken":"TRVV1.abc.def","pointsBalance":50}"""

    // --- GET /rewards ---

    @Test
    fun rewardsAreMappedWithTheirStores() = runTest {
        val (rec, api) = setup {
            json(
                """{"pointsBalance":200,"rewards":[
                {"id":"r1","title":"Free coffee","description":"A cup","pointCost":150,"voucherValidDays":30,"affordable":true,"missingPoints":0,
                 "locations":[{"partnerId":"p1","name":"Cafe Central","address":"Strada Mare 1","location":{"lat":45.35,"lon":25.55}},
                              {"partnerId":"p2","name":"Cabana","address":"Bucegi","location":{"lat":45.3,"lon":25.5}}]},
                {"id":"r2","title":"Cake","pointCost":400,"voucherValidDays":7,"affordable":false,"missingPoints":200,"locations":[]}]}""",
            )
        }
        val catalogue = api.rewards()
        assertEquals(200, catalogue.pointsBalance)
        assertEquals(listOf("r1", "r2"), catalogue.rewards.map { it.id })
        val first = catalogue.rewards[0]
        assertEquals("A cup", first.description)
        assertEquals(150, first.pointCost)
        assertEquals(30, first.voucherValidDays)
        assertTrue(first.affordable)
        assertEquals(listOf("p1", "p2"), first.locations.map { it.partnerId })
        assertEquals("Cabana", first.locations[1].name)
        val second = catalogue.rewards[1]
        assertEquals(200, second.missingPoints)
        assertEquals("", second.description)
        // Bearer token and the right call.
        val request = rec.to("/rewards").single()
        assertEquals(HttpMethod.Get, request.method)
        assertEquals("Bearer old", request.headers[HttpHeaders.Authorization])
    }

    @Test
    fun anEmptyCatalogueIsMapped() = runTest {
        val (_, api) = setup { json("""{"pointsBalance":0,"rewards":[]}""") }
        val catalogue = api.rewards()
        assertEquals(0, catalogue.pointsBalance)
        assertTrue(catalogue.rewards.isEmpty())
    }

    @Test
    fun rewardsFailureStatusIsAnApiException() = runTest {
        val (_, api) = setup { json("""{"detail":"down"}""", HttpStatusCode.ServiceUnavailable) }
        assertEquals(503, assertFailsWith<ApiException> { api.rewards() }.status)
    }

    @Test
    fun rewardsNoConnectionIsANetworkException() = runTest {
        val http = createHttpClient(MockEngine { throw RuntimeException("down") })
        val tokens = TokenManager(store, OidcClient(http, TEST_CONFIG), clock)
        val api = TouristApi(ApiClient(http, "https://api.test", tokens), http, "https://api.test")
        assertFailsWith<NetworkException> { api.rewards() }
    }

    // --- POST /vouchers ---

    @Test
    fun redeemSendsTheKeyAndTheChoiceAndMapsTheVoucher() = runTest {
        val (rec, api) = setup { json(voucherJson, HttpStatusCode.Created) }
        val response = api.redeem("r1", "p1", "key-1")
        val voucher = assertIs<RedeemResponse.Issued>(response).voucher
        assertEquals("v1", voucher.id)
        assertEquals("Free coffee", voucher.rewardTitle)
        assertEquals("Cafe Central", voucher.store.name)
        assertEquals("Strada Mare 1", voucher.store.address)
        assertEquals(150, voucher.pointsSpent)
        assertEquals("issued", voucher.status)
        assertEquals("2026-12-31T10:00:00Z", voucher.expiresAt)
        assertEquals("TRVV1.abc.def", voucher.qrToken)
        assertEquals(50, voucher.pointsBalance)

        val request = rec.to("/vouchers").single()
        assertEquals(HttpMethod.Post, request.method)
        assertEquals("key-1", request.headers[IDEMPOTENCY_KEY_HEADER])
        assertEquals("Idempotency-Key", IDEMPOTENCY_KEY_HEADER)
        val body = request.bodyJson()
        assertEquals("r1", body["rewardId"]?.jsonPrimitive?.content)
        assertEquals("p1", body["partnerId"]?.jsonPrimitive?.content)
    }

    @Test
    fun redeemWithoutAStoreOmitsThePartner() = runTest {
        val (rec, api) = setup { json(voucherJson, HttpStatusCode.Created) }
        api.redeem("r1", null, "key-1")
        val body = rec.to("/vouchers").single().bodyJson()
        assertEquals(setOf("rewardId"), body.keys)
    }

    @Test
    fun aReplayedAnswerIsTheSameVoucher() = runTest {
        // The backend answers 201 again with the same voucher for a known key.
        val (_, api) = setup { json(voucherJson, HttpStatusCode.Created) }
        val a = assertIs<RedeemResponse.Issued>(api.redeem("r1", "p1", "same")).voucher
        val b = assertIs<RedeemResponse.Issued>(api.redeem("r1", "p1", "same")).voucher
        assertEquals(a, b)
    }

    @Test
    fun theKeySurvivesTheTokenRefresh() = runTest {
        val (rec, api) = setup { req ->
            when {
                req.url.encodedPath == "/application/o/token/" -> json(tokenJson("new", "r2"))
                req.headers[HttpHeaders.Authorization] == "Bearer new" -> json(voucherJson, HttpStatusCode.Created)
                else -> json("{}", HttpStatusCode.Unauthorized)
            }
        }
        assertIs<RedeemResponse.Issued>(api.redeem("r1", "p1", "key-9"))
        assertEquals(listOf("key-9", "key-9"), rec.to("/vouchers").map { it.headers[IDEMPOTENCY_KEY_HEADER] })
    }

    private suspend fun refusal(status: HttpStatusCode, body: String): RedeemRefusal {
        val (_, api) = setup { json(body, status) }
        return assertIs<RedeemResponse.Refused>(api.redeem("r1", "p1", "k")).reason
    }

    @Test
    fun notEnoughPointsCarriesTheNumbers() = runTest {
        val reason = refusal(
            HttpStatusCode.Conflict,
            """{"type":"about:blank","title":"Conflict","status":409,"code":"NOT_ENOUGH_POINTS","missingPoints":40,"pointCost":150,"pointsBalance":110}""",
        )
        assertEquals(RedeemRefusal.NotEnoughPoints(missingPoints = 40, pointCost = 150, pointsBalance = 110), reason)
    }

    @Test
    fun rewardUnavailableAndKeyReusedAreTold() = runTest {
        assertEquals(RedeemRefusal.RewardUnavailable, refusal(HttpStatusCode.Conflict, """{"code":"REWARD_UNAVAILABLE"}"""))
        assertEquals(RedeemRefusal.KeyReused, refusal(HttpStatusCode.Conflict, """{"code":"IDEMPOTENCY_KEY_REUSED"}"""))
    }

    @Test
    fun partnerRequiredProfileIncompleteAndNotConfigured() = runTest {
        assertEquals(RedeemRefusal.PartnerRequired, refusal(HttpStatusCode.BadRequest, """{"code":"PARTNER_REQUIRED"}"""))
        assertEquals(RedeemRefusal.ProfileIncomplete, refusal(HttpStatusCode.Forbidden, """{"code":"PROFILE_INCOMPLETE"}"""))
        assertEquals(RedeemRefusal.NotConfigured, refusal(HttpStatusCode.ServiceUnavailable, """{"code":"VOUCHERS_NOT_CONFIGURED"}"""))
    }

    @Test
    fun otherAnswersAreUnexpectedAndSayIfTheServerFailed() = runTest {
        // 503 without code (the rewards of the partners cannot be read) and 500: the result is unknown.
        val busy = refusal(HttpStatusCode.ServiceUnavailable, """{"detail":"down"}""")
        assertEquals(RedeemRefusal.Unexpected(503), busy)
        assertTrue((busy as RedeemRefusal.Unexpected).serverFault)
        assertTrue((refusal(HttpStatusCode.InternalServerError, "") as RedeemRefusal.Unexpected).serverFault)
        assertTrue((refusal(HttpStatusCode.TooManyRequests, "{}") as RedeemRefusal.Unexpected).serverFault)
        // A bad request without a known code is final.
        val bad = refusal(HttpStatusCode.BadRequest, "not json at all") as RedeemRefusal.Unexpected
        assertEquals(400, bad.status)
        assertFalse(bad.serverFault)
        // A known code with the wrong status is not trusted.
        assertEquals(RedeemRefusal.Unexpected(400), refusal(HttpStatusCode.BadRequest, """{"code":"NOT_ENOUGH_POINTS"}"""))
    }

    @Test
    fun redeemNoConnectionIsANetworkException() = runTest {
        val http = createHttpClient(MockEngine { throw RuntimeException("down") })
        val tokens = TokenManager(store, OidcClient(http, TEST_CONFIG), clock)
        val api = TouristApi(ApiClient(http, "https://api.test", tokens), http, "https://api.test")
        assertFailsWith<NetworkException> { api.redeem("r1", "p1", "k") }
    }

    // --- GET /me/vouchers ---

    @Test
    fun voucherListIsMappedWithStatusesAndTokens() = runTest {
        val (rec, api) = setup {
            json(
                """[
                {"id":"v3","rewardTitle":"Coffee","store":{"partnerId":"p1","name":"Cafe","address":"A"},"pointsSpent":150,"status":"issued",
                 "issuedAt":"2026-12-03T10:00:00Z","expiresAt":"2027-01-02T10:00:00Z","qrToken":"TRVV1.a.b"},
                {"id":"v2","rewardTitle":"Cake","store":{"partnerId":"p2","name":"Cabana","address":"B"},"pointsSpent":400,"status":"used",
                 "issuedAt":"2026-12-02T10:00:00Z","expiresAt":"2027-01-01T10:00:00Z","usedAt":"2026-12-05T09:00:00Z"},
                {"id":"v1","rewardTitle":"Tea","store":{"partnerId":"p1","name":"Cafe","address":"A"},"pointsSpent":50,"status":"expired",
                 "issuedAt":"2026-10-01T10:00:00Z","expiresAt":"2026-10-31T10:00:00Z"}]""",
            )
        }
        val list = api.myVouchers()
        assertEquals(listOf("v3", "v2", "v1"), list.map { it.id })
        assertEquals(listOf("issued", "used", "expired"), list.map { it.status })
        assertEquals("TRVV1.a.b", list[0].qrToken)
        assertNull(list[1].qrToken)
        assertEquals("2026-12-05T09:00:00Z", list[1].usedAt)
        assertNull(list[2].qrToken)
        assertNull(list[0].pointsBalance)
        assertEquals("Bearer old", rec.to("/me/vouchers").single().headers[HttpHeaders.Authorization])
    }

    @Test
    fun anEmptyVoucherListAndAFailure() = runTest {
        val (_, api) = setup { json("[]") }
        assertTrue(api.myVouchers().isEmpty())
        val (_, failing) = setup { json("{}", HttpStatusCode.InternalServerError) }
        assertEquals(500, assertFailsWith<ApiException> { failing.myVouchers() }.status)
    }
}
