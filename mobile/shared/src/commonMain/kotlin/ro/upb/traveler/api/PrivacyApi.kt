package ro.upb.traveler.api

import io.ktor.client.call.body
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.url
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable

/** The state of a data export on the backend. */
enum class ExportStatus {
    Queued,
    Running,
    Ready,

    /** `failed`, and any status that this version of the app does not know: it is not polled again. */
    Failed;

    /** The export is still being prepared, so the app asks again every few seconds. */
    val inProgress: Boolean get() = this == Queued || this == Running

    companion object {
        fun parse(value: String?): ExportStatus =
            when (value?.lowercase()) {
                "queued" -> Queued
                "running" -> Running
                "ready" -> Ready
                else -> Failed
            }
    }
}

/** One element of `GET /me/exports`. The times are ISO 8601 instants. */
@Serializable
data class ExportDto(
    val exportId: String,
    val status: String,
    val requestedAt: String? = null,
    val completedAt: String? = null,
    val expiresAt: String? = null,
    val downloadUrl: String? = null,
) {
    val state: ExportStatus get() = ExportStatus.parse(status)
}

/** Answer of `POST /me/export` (202). */
@Serializable
data class ExportAcceptedDto(val exportId: String, val status: String)

/** Answer of `DELETE /me` (202): [deletionScheduledFor] is the latest moment of the purge, an ISO 8601 instant. */
@Serializable
data class DeletionDto(val deletionScheduledFor: String)

/** Answer of `GET /me/exports/{id}/file`. */
sealed interface ExportFileResult {
    class Content(val bytes: ByteArray) : ExportFileResult

    /** 404 or 410: the export does not exist any more (it is kept 7 days). */
    data object Gone : ExportFileResult
}

/** Answer of `POST /me/deletion/cancel`. */
sealed interface CancelDeletionResult {
    data object Cancelled : CancelDeletionResult

    /** 404 or 501: the backend has no cancellation (or nothing to cancel). The option is hidden. */
    data object Unsupported : CancelDeletionResult
}

/** `POST /me/export`. Other statuses throw [ApiException]. */
suspend fun TouristApi.requestExport(): ExportAcceptedDto {
    val response = request("/me/export") { method = HttpMethod.Post }
    if (response.status.isSuccess()) return response.body<ExportAcceptedDto>()
    throw ApiException(response.status.value)
}

/** `GET /me/exports`. */
suspend fun TouristApi.listExports(): List<ExportDto> {
    val response = request("/me/exports") { method = HttpMethod.Get }
    if (response.status.isSuccess()) return response.body<List<ExportDto>>()
    throw ApiException(response.status.value)
}

/**
 * `GET /me/exports/{id}/file`. The path is built from the id and never taken from `downloadUrl`, so the
 * Bearer token only goes to the backend of the app.
 */
suspend fun TouristApi.downloadExport(exportId: String): ExportFileResult {
    val response = request("/me/exports/$exportId/file") { method = HttpMethod.Get }
    return when {
        response.status.isSuccess() -> ExportFileResult.Content(response.body<ByteArray>())
        response.status == HttpStatusCode.NotFound || response.status == HttpStatusCode.Gone -> ExportFileResult.Gone
        else -> throw ApiException(response.status.value)
    }
}

/** `DELETE /me`. The account is deactivated at once. Other statuses throw [ApiException]. */
suspend fun TouristApi.deleteAccount(): DeletionDto {
    val response = request("/me") { method = HttpMethod.Delete }
    if (response.status.isSuccess()) return response.body<DeletionDto>()
    throw ApiException(response.status.value)
}

/**
 * `POST /me/deletion/cancel` with an explicit access token: it is called after a sign-in that ended with "account
 * deactivated", when no session is stored. 404 and 501 are [CancelDeletionResult.Unsupported]; other statuses
 * throw [ApiException].
 */
suspend fun TouristApi.cancelDeletion(accessToken: String): CancelDeletionResult {
    val response = rawRequest("/me/deletion/cancel") {
        method = HttpMethod.Post
        header(HttpHeaders.Authorization, "Bearer $accessToken")
    }
    return when {
        response.status.isSuccess() -> CancelDeletionResult.Cancelled
        response.status == HttpStatusCode.NotFound || response.status == HttpStatusCode.NotImplemented -> CancelDeletionResult.Unsupported
        else -> throw ApiException(response.status.value)
    }
}
