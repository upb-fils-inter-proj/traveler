package ro.upb.traveler.privacy

import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import ro.upb.traveler.api.ApiClient
import ro.upb.traveler.api.ApiException
import ro.upb.traveler.api.CancelDeletionResult
import ro.upb.traveler.api.ExportFileResult
import ro.upb.traveler.api.ExportStatus
import ro.upb.traveler.api.NetworkException
import ro.upb.traveler.api.TouristApi
import ro.upb.traveler.api.cancelDeletion
import ro.upb.traveler.api.deleteAccount
import ro.upb.traveler.api.downloadExport
import ro.upb.traveler.api.listExports
import ro.upb.traveler.api.requestExport
import ro.upb.traveler.auth.FakeClock
import ro.upb.traveler.auth.InMemoryTokenStore
import ro.upb.traveler.auth.OidcClient
import ro.upb.traveler.auth.Recorder
import ro.upb.traveler.auth.StoredTokens
import ro.upb.traveler.auth.TEST_CONFIG
import ro.upb.traveler.auth.TokenManager
import ro.upb.traveler.auth.json
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull

/** The privacy calls through `ApiClient` with a mock engine: each backend answer gives the right result. */
class PrivacyApiTest {
    private val clock = FakeClock()
    private val store = InMemoryTokenStore(StoredTokens("tok", clock.now + 600_000, "r1", clock.now))

    private fun setup(handler: MockRequestHandleScope.(HttpRequestData) -> HttpResponseData): Pair<Recorder, TouristApi> {
        val rec = Recorder(handler)
        val tokens = TokenManager(store, OidcClient(rec.client, TEST_CONFIG), clock)
        return rec to TouristApi(ApiClient(rec.client, "https://api.test", tokens), rec.client, "https://api.test")
    }

    @Test
    fun requestExportReadsThe202() = runTest {
        val (rec, api) = setup { json("""{"exportId":"e1","status":"queued"}""", HttpStatusCode.Accepted) }
        val accepted = api.requestExport()
        assertEquals("e1", accepted.exportId)
        assertEquals("queued", accepted.status)
        val call = rec.to("/me/export").single()
        assertEquals(HttpMethod.Post, call.method)
        assertEquals("Bearer tok", call.headers[HttpHeaders.Authorization])
    }

    @Test
    fun requestExportWithAnotherStatusThrows() = runTest {
        val (_, api) = setup { json("{}", HttpStatusCode.InternalServerError) }
        assertEquals(500, assertFailsWith<ApiException> { api.requestExport() }.status)
    }

    @Test
    fun listExportsReadsEveryStatusAndTheOptionalFields() = runTest {
        val (rec, api) = setup {
            json(
                """[
                {"exportId":"e1","status":"queued","requestedAt":"2026-11-29T10:00:00Z"},
                {"exportId":"e2","status":"running","requestedAt":"2026-11-29T10:00:00Z"},
                {"exportId":"e3","status":"ready","requestedAt":"2026-11-29T10:00:00Z","completedAt":"2026-11-29T10:01:00Z",
                 "expiresAt":"2026-12-06T10:01:00Z","downloadUrl":"/me/exports/e3/file","extra":1},
                {"exportId":"e4","status":"failed","requestedAt":"2026-11-29T10:00:00Z"},
                {"exportId":"e5","status":"something-new"}
                ]""",
            )
        }
        val list = api.listExports()
        assertEquals(
            listOf(ExportStatus.Queued, ExportStatus.Running, ExportStatus.Ready, ExportStatus.Failed, ExportStatus.Failed),
            list.map { it.state },
        )
        assertEquals("/me/exports/e3/file", list[2].downloadUrl)
        assertEquals("2026-12-06T10:01:00Z", list[2].expiresAt)
        assertNull(list[0].downloadUrl)
        assertEquals(HttpMethod.Get, rec.to("/me/exports").single().method)
    }

    @Test
    fun listExportsOfNobodyIsEmptyAndErrorsThrow() = runTest {
        assertEquals(emptyList(), setup { json("[]") }.second.listExports())
        assertEquals(503, assertFailsWith<ApiException> { setup { json("{}", HttpStatusCode.ServiceUnavailable) }.second.listExports() }.status)
    }

    @Test
    fun downloadReturnsTheBytesAndUsesTheBearerTokenOnTheBuiltPath() = runTest {
        val (rec, api) = setup { json("""{"profile":{"firstName":"Ana"}}""") }
        val result = assertIs<ExportFileResult.Content>(api.downloadExport("e3"))
        assertContentEquals("""{"profile":{"firstName":"Ana"}}""".encodeToByteArray(), result.bytes)
        val call = rec.to("/me/exports/e3/file").single()
        assertEquals("Bearer tok", call.headers[HttpHeaders.Authorization])
        assertEquals("api.test", call.url.host)
    }

    @Test
    fun downloadOf404And410IsGoneAndOtherErrorsThrow() = runTest {
        assertEquals(ExportFileResult.Gone, setup { json("{}", HttpStatusCode.NotFound) }.second.downloadExport("e"))
        assertEquals(ExportFileResult.Gone, setup { json("{}", HttpStatusCode.Gone) }.second.downloadExport("e"))
        assertEquals(500, assertFailsWith<ApiException> { setup { json("{}", HttpStatusCode.InternalServerError) }.second.downloadExport("e") }.status)
    }

    @Test
    fun deleteAccountReadsTheScheduledDate() = runTest {
        val (rec, api) = setup { json("""{"deletionScheduledFor":"2026-12-29T10:00:00Z"}""", HttpStatusCode.Accepted) }
        assertEquals("2026-12-29T10:00:00Z", api.deleteAccount().deletionScheduledFor)
        assertEquals(HttpMethod.Delete, rec.to("/me").single().method)
    }

    @Test
    fun deleteAccountWithAnotherStatusThrows() = runTest {
        val (_, api) = setup { json("{}", HttpStatusCode.Forbidden) }
        assertEquals(403, assertFailsWith<ApiException> { api.deleteAccount() }.status)
    }

    @Test
    fun cancelDeletionAnswers() = runTest {
        val (rec, api) = setup { json("{}") }
        assertEquals(CancelDeletionResult.Cancelled, api.cancelDeletion("fresh"))
        val call = rec.to("/me/deletion/cancel").single()
        assertEquals(HttpMethod.Post, call.method)
        // The token of the argument is used: the stored one is not needed after a deactivated sign-in.
        assertEquals("Bearer fresh", call.headers[HttpHeaders.Authorization])
    }

    @Test
    fun cancelDeletion404And501AreUnsupportedAndOthersThrow() = runTest {
        assertEquals(CancelDeletionResult.Unsupported, setup { json("{}", HttpStatusCode.NotFound) }.second.cancelDeletion("t"))
        assertEquals(CancelDeletionResult.Unsupported, setup { json("{}", HttpStatusCode.NotImplemented) }.second.cancelDeletion("t"))
        assertEquals(403, assertFailsWith<ApiException> { setup { json("{}", HttpStatusCode.Forbidden) }.second.cancelDeletion("t") }.status)
    }

    @Test
    fun aMissingConnectionIsANetworkException() = runTest {
        val (_, api) = setup { throw RuntimeException("offline") }
        assertFailsWith<NetworkException> { api.cancelDeletion("t") }
        assertFailsWith<NetworkException> { api.listExports() }
    }
}
