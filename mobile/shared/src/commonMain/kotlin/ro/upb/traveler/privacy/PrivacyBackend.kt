package ro.upb.traveler.privacy

import ro.upb.traveler.api.DeletionDto
import ro.upb.traveler.api.ExportAcceptedDto
import ro.upb.traveler.api.ExportDto
import ro.upb.traveler.api.ExportFileResult
import ro.upb.traveler.api.TouristApi
import ro.upb.traveler.api.deleteAccount
import ro.upb.traveler.api.downloadExport
import ro.upb.traveler.api.listExports
import ro.upb.traveler.api.requestExport

/** The backend calls of the privacy area. The model uses this, so that tests can replace the network. */
interface PrivacyBackend {
    suspend fun requestExport(): ExportAcceptedDto

    suspend fun listExports(): List<ExportDto>

    suspend fun downloadExport(exportId: String): ExportFileResult

    suspend fun deleteAccount(): DeletionDto
}

/** The real calls, through [TouristApi]. Network errors are thrown as `NetworkException`, other statuses as `ApiException`. */
class TouristPrivacyBackend(private val api: TouristApi) : PrivacyBackend {
    override suspend fun requestExport() = api.requestExport()

    override suspend fun listExports() = api.listExports()

    override suspend fun downloadExport(exportId: String) = api.downloadExport(exportId)

    override suspend fun deleteAccount() = api.deleteAccount()
}
