package ro.upb.traveler.profile

import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import ro.upb.traveler.api.ApiClient
import ro.upb.traveler.api.ApiException
import ro.upb.traveler.api.DEFAULT_RETRY_AFTER_SECONDS
import ro.upb.traveler.api.ProfileDto
import ro.upb.traveler.api.ProfileRequest
import ro.upb.traveler.api.ProfileResult
import ro.upb.traveler.api.SaveProfileResult
import ro.upb.traveler.api.SendCodeResult
import ro.upb.traveler.api.TouristApi
import ro.upb.traveler.api.loadProfile
import ro.upb.traveler.api.saveProfile
import ro.upb.traveler.api.sendPhoneCode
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

/** The profile calls through `ApiClient` with a mock engine: each backend answer gives the right result. */
class ProfileApiTest {
    private val clock = FakeClock()
    private val store = InMemoryTokenStore(StoredTokens("tok", clock.now + 600_000, "r1", clock.now))

    private fun setup(handler: MockRequestHandleScope.(HttpRequestData) -> HttpResponseData): Pair<Recorder, TouristApi> {
        val rec = Recorder(handler)
        val tokens = TokenManager(store, OidcClient(rec.client, TEST_CONFIG), clock)
        return rec to TouristApi(ApiClient(rec.client, "https://api.test", tokens), rec.client, "https://api.test")
    }

    private fun MockRequestHandleScope.problem(status: HttpStatusCode, code: String, extra: String = "", retryAfter: String? = null) =
        respond(
            """{"type":"about:blank","title":"x","status":${status.value},"code":"$code"$extra}""",
            status,
            if (retryAfter == null) {
                headersOf(HttpHeaders.ContentType, "application/problem+json")
            } else {
                headersOf(HttpHeaders.ContentType to listOf("application/problem+json"), HttpHeaders.RetryAfter to listOf(retryAfter))
            },
        )

    private fun HttpRequestData.jsonBody(): JsonObject =
        Json.parseToJsonElement((body as OutgoingContent.ByteArrayContent).bytes().decodeToString()).jsonObject

    private val request = ProfileRequest("Ana", "Pop", "+40721234567", "123456", true, "ro")
    private val profileJson = """{"userId":"u1","firstName":"Ana","lastName":"Pop","phone":"+40721234567","language":"ro","pointsBalance":120,"status":"active"}"""

    // ---- POST /me/phone/send-code

    @Test
    fun sendCodeSendsThePhoneWithTheBearerToken() = runTest {
        val (rec, api) = setup { respond("", HttpStatusCode.Accepted) }
        assertEquals(SendCodeResult.Sent, api.sendPhoneCode("+40721234567"))
        val call = rec.to("/me/phone/send-code").single()
        assertEquals(HttpMethod.Post, call.method)
        assertEquals("Bearer tok", call.headers[HttpHeaders.Authorization])
        assertEquals("+40721234567", call.jsonBody()["phone"]?.jsonPrimitive?.content)
    }

    @Test
    fun sendCodeMapsTheErrors() = runTest {
        var answer: MockRequestHandleScope.() -> HttpResponseData = { respond("", HttpStatusCode.Accepted) }
        val (_, api) = setup { answer() }
        answer = { problem(HttpStatusCode.BadRequest, "VALIDATION_FAILED") }
        assertEquals(SendCodeResult.PhoneInvalid, api.sendPhoneCode("123"))
        answer = { problem(HttpStatusCode.Conflict, "PHONE_ALREADY_USED") }
        assertEquals(SendCodeResult.PhoneAlreadyUsed, api.sendPhoneCode("+40721234567"))
        answer = { problem(HttpStatusCode.InternalServerError, "INTERNAL") }
        assertEquals(500, assertFailsWith<ApiException> { api.sendPhoneCode("+40721234567") }.status)
    }

    @Test
    fun sendCodeReadsRetryAfterOn429() = runTest {
        var retryAfter: String? = "42"
        val (_, api) = setup { problem(HttpStatusCode.TooManyRequests, "RATE_LIMITED", retryAfter = retryAfter) }
        assertEquals(SendCodeResult.RateLimited(42), api.sendPhoneCode("+40721234567"))
        retryAfter = null
        assertEquals(SendCodeResult.RateLimited(DEFAULT_RETRY_AFTER_SECONDS), api.sendPhoneCode("+40721234567"))
        retryAfter = "Wed, 21 Oct 2026 07:28:00 GMT" // a date is not used: the default applies
        assertEquals(SendCodeResult.RateLimited(DEFAULT_RETRY_AFTER_SECONDS), api.sendPhoneCode("+40721234567"))
        retryAfter = "0"
        assertEquals(SendCodeResult.RateLimited(DEFAULT_RETRY_AFTER_SECONDS), api.sendPhoneCode("+40721234567"))
    }

    // ---- PUT /me/profile

    @Test
    fun saveProfileSendsTheBodyAndReadsTheProfile() = runTest {
        val (rec, api) = setup { json(profileJson) }
        val result = assertIs<SaveProfileResult.Saved>(api.saveProfile(request))
        assertEquals(ProfileDto("u1", "Ana", "Pop", "+40721234567", "ro", 120, "active"), result.profile)
        val call = rec.to("/me/profile").single()
        assertEquals(HttpMethod.Put, call.method)
        val body = call.jsonBody()
        assertEquals("Ana", body["firstName"]?.jsonPrimitive?.content)
        assertEquals("Pop", body["lastName"]?.jsonPrimitive?.content)
        assertEquals("+40721234567", body["phone"]?.jsonPrimitive?.content)
        assertEquals("123456", body["code"]?.jsonPrimitive?.content)
        assertEquals(true, body["ageConfirmed"]?.jsonPrimitive?.boolean)
        assertEquals("ro", body["language"]?.jsonPrimitive?.content)
    }

    @Test
    fun saveProfileMapsTheCodeErrors() = runTest {
        var code = "CODE_INVALID"
        val (_, api) = setup { problem(HttpStatusCode.BadRequest, code) }
        assertEquals(SaveProfileResult.CodeInvalid, api.saveProfile(request))
        code = "CODE_EXPIRED"
        assertEquals(SaveProfileResult.CodeExpired, api.saveProfile(request))
        code = "TOO_MANY_ATTEMPTS"
        assertEquals(SaveProfileResult.TooManyAttempts, api.saveProfile(request))
    }

    @Test
    fun saveProfileMapsAgeNotConfirmed() = runTest {
        val (_, api) = setup {
            problem(HttpStatusCode.BadRequest, "VALIDATION_FAILED", ""","errors":[{"field":"ageConfirmed","code":"AGE_NOT_CONFIRMED"}]""")
        }
        assertEquals(SaveProfileResult.AgeNotConfirmed, api.saveProfile(request.copy(ageConfirmed = false)))
    }

    @Test
    fun saveProfileReturnsTheOtherFieldErrors() = runTest {
        val (_, api) = setup {
            problem(
                HttpStatusCode.BadRequest,
                "VALIDATION_FAILED",
                ""","errors":[{"field":"firstName","code":"REQUIRED"},{"field":"phone","code":"REQUIRED"}]""",
            )
        }
        assertEquals(
            SaveProfileResult.FieldErrors(mapOf("firstName" to "REQUIRED", "phone" to "REQUIRED")),
            api.saveProfile(request),
        )
    }

    @Test
    fun saveProfileTreatsATooLongCodeAsAWrongCode() = runTest {
        val (_, api) = setup {
            problem(HttpStatusCode.BadRequest, "VALIDATION_FAILED", ""","errors":[{"field":"code","code":"CODE_INVALID"}]""")
        }
        assertEquals(SaveProfileResult.CodeInvalid, api.saveProfile(request))
    }

    @Test
    fun saveProfileMapsTheOtherStatuses() = runTest {
        var answer: MockRequestHandleScope.() -> HttpResponseData = { problem(HttpStatusCode.Conflict, "PHONE_ALREADY_USED") }
        val (_, api) = setup { answer() }
        assertEquals(SaveProfileResult.PhoneAlreadyUsed, api.saveProfile(request))
        answer = { problem(HttpStatusCode.TooManyRequests, "RATE_LIMITED", retryAfter = "30") }
        assertEquals(SaveProfileResult.RateLimited(30), api.saveProfile(request))
        answer = { problem(HttpStatusCode.BadRequest, "SOMETHING_NEW") }
        assertEquals(400, assertFailsWith<ApiException> { api.saveProfile(request) }.status)
        answer = { respond("not json", HttpStatusCode.BadRequest) }
        assertEquals(400, assertFailsWith<ApiException> { api.saveProfile(request) }.status)
        answer = { problem(HttpStatusCode.InternalServerError, "INTERNAL") }
        assertEquals(500, assertFailsWith<ApiException> { api.saveProfile(request) }.status)
    }

    // ---- GET /me/profile

    @Test
    fun loadProfileReadsTheProfile() = runTest {
        val (rec, api) = setup { json(profileJson) }
        val result = assertIs<ProfileResult.Found>(api.loadProfile())
        assertEquals("Ana", result.profile.firstName)
        assertEquals(120, result.profile.pointsBalance)
        assertEquals(HttpMethod.Get, rec.to("/me/profile").single().method)
    }

    @Test
    fun loadProfileMapsTheNotFound() = runTest {
        var status = HttpStatusCode.NotFound
        val (_, api) = setup { problem(status, if (status == HttpStatusCode.NotFound) "PROFILE_NOT_FOUND" else "INTERNAL") }
        assertEquals(ProfileResult.NotFound, api.loadProfile())
        status = HttpStatusCode.InternalServerError
        assertEquals(500, assertFailsWith<ApiException> { api.loadProfile() }.status)
    }
}
