@file:OptIn(ExperimentalCoroutinesApi::class)

package ro.upb.traveler.privacy

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import ro.upb.traveler.api.ApiException
import ro.upb.traveler.api.DeletionDto
import ro.upb.traveler.api.ExportAcceptedDto
import ro.upb.traveler.api.ExportDto
import ro.upb.traveler.api.ExportFileResult
import ro.upb.traveler.api.NetworkException
import ro.upb.traveler.auth.FakeClock
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FakePrivacyBackend : PrivacyBackend {
    var exports: () -> List<ExportDto> = { emptyList() }
    var listCalls = 0
    var requestCalls = 0
    val downloads = mutableListOf<String>()
    var deleteCalls = 0
    var requestAnswer: () -> ExportAcceptedDto = { ExportAcceptedDto("e1", "queued") }
    var fileAnswer: () -> ExportFileResult = { ExportFileResult.Content("{}".encodeToByteArray()) }
    var deleteAnswer: () -> DeletionDto = { DeletionDto("2026-12-29T10:00:00Z") }

    override suspend fun requestExport(): ExportAcceptedDto {
        requestCalls++
        return requestAnswer()
    }

    override suspend fun listExports(): List<ExportDto> {
        listCalls++
        return exports()
    }

    override suspend fun downloadExport(exportId: String): ExportFileResult {
        downloads += exportId
        return fileAnswer()
    }

    override suspend fun deleteAccount(): DeletionDto {
        deleteCalls++
        return deleteAnswer()
    }
}

class FakeFileSaver : FileSaver {
    class Saved(val name: String, val mime: String, val content: ByteArray)

    val saved = mutableListOf<Saved>()
    var answer: () -> FileSaveResult = { FileSaveResult.Saved }

    override suspend fun save(fileName: String, mimeType: String, content: ByteArray): FileSaveResult {
        saved += Saved(fileName, mimeType, content)
        return answer()
    }
}

class PrivacyModelTest {
    private val backend = FakePrivacyBackend()
    private val saver = FakeFileSaver()
    private val clock = FakeClock(now = 1_795_000_000_000L) // 2026-11-18
    private val deleted = mutableListOf<String>()

    private fun TestScope.model() =
        PrivacyModel(backend, saver, CoroutineScope(backgroundScope.coroutineContext), { deleted += it }, clock, pollIntervalMs = 10_000)

    private fun export(status: String, id: String = "e1", requested: String = "2026-11-29T10:00:00Z", expires: String? = null) =
        ExportDto(id, status, requested, if (status == "ready") "2026-11-29T10:01:30Z" else null, expires, if (status == "ready") "/me/exports/$id/file" else null)

    // ---- the export state machine

    @Test
    fun noExportShowsTheRequestButton() = runTest {
        val m = model()
        assertEquals(ExportPhase.Loading, m.state.value.export.phase)
        m.onVisible()
        runCurrent()
        assertEquals(ExportPhase.None, m.state.value.export.phase)
    }

    @Test
    fun requestMovesToQueuedAndThePollingFollowsTheBackendToRunningAndReady() = runTest {
        val m = model()
        m.onVisible()
        runCurrent()
        backend.exports = { listOf(export("queued")) }
        m.requestExport()
        assertEquals(ExportPhase.Requesting, m.state.value.export.phase)
        runCurrent()
        assertEquals(1, backend.requestCalls)
        assertEquals(ExportPhase.Queued, m.state.value.export.phase)

        backend.exports = { listOf(export("running")) }
        advanceTimeBy(10_000)
        runCurrent()
        assertEquals(ExportPhase.Running, m.state.value.export.phase)

        backend.exports = { listOf(export("ready", expires = "2026-12-06T10:01:30Z")) }
        advanceTimeBy(10_000)
        runCurrent()
        val ready = m.state.value.export
        assertEquals(ExportPhase.Ready, ready.phase)
        assertEquals("06.12.2026 10:01", ready.availableUntil)
    }

    @Test
    fun pollsEveryTenSecondsAndStopsWhenReady() = runTest {
        backend.exports = { listOf(export("running")) }
        val m = model()
        m.onVisible()
        runCurrent()
        assertEquals(ExportPhase.Running, m.state.value.export.phase)
        assertEquals(1, backend.listCalls)
        advanceTimeBy(9_999)
        runCurrent()
        assertEquals(1, backend.listCalls)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(2, backend.listCalls)
        backend.exports = { listOf(export("ready", expires = "2026-12-06T10:01:30Z")) }
        advanceTimeBy(10_000)
        runCurrent()
        assertEquals(3, backend.listCalls)
        advanceTimeBy(60_000)
        runCurrent()
        assertEquals(3, backend.listCalls, "no more requests after ready")
    }

    @Test
    fun pollingStopsWhenTheExportFails() = runTest {
        backend.exports = { listOf(export("queued")) }
        val m = model()
        m.onVisible()
        runCurrent()
        backend.exports = { listOf(export("failed")) }
        advanceTimeBy(10_000)
        runCurrent()
        assertEquals(ExportPhase.Failed, m.state.value.export.phase)
        val calls = backend.listCalls
        advanceTimeBy(60_000)
        runCurrent()
        assertEquals(calls, backend.listCalls)
    }

    @Test
    fun noPollingWhileTheScreenIsHiddenAndItResumesWhenVisible() = runTest {
        backend.exports = { listOf(export("running")) }
        val m = model()
        m.onVisible()
        runCurrent()
        m.onHidden()
        advanceTimeBy(60_000)
        runCurrent()
        assertEquals(1, backend.listCalls)
        m.onVisible()
        runCurrent()
        assertEquals(2, backend.listCalls)
        advanceTimeBy(10_000)
        runCurrent()
        assertEquals(3, backend.listCalls)
    }

    @Test
    fun theNewestExportCounts() = runTest {
        backend.exports = {
            listOf(
                export("ready", id = "old", requested = "2026-11-01T10:00:00Z", expires = "2026-12-30T00:00:00Z"),
                export("queued", id = "new", requested = "2026-11-29T10:00:00Z"),
            )
        }
        val m = model()
        m.onVisible()
        runCurrent()
        assertEquals(ExportPhase.Queued, m.state.value.export.phase)
    }

    @Test
    fun aReadyExportPastItsExpiryIsExpiredAndCanBeRequestedAgain() = runTest {
        backend.exports = { listOf(export("ready", expires = "2026-11-17T00:00:00Z")) }
        val m = model()
        m.onVisible()
        runCurrent()
        assertEquals(ExportPhase.Expired, m.state.value.export.phase)
        assertNull(m.state.value.export.availableUntil)
        m.requestExport()
        runCurrent()
        assertEquals(1, backend.requestCalls)
    }

    @Test
    fun noSecondRequestWhileOneIsInProgress() = runTest {
        backend.exports = { listOf(export("running")) }
        val m = model()
        m.onVisible()
        runCurrent()
        m.requestExport()
        runCurrent()
        assertEquals(0, backend.requestCalls)
    }

    @Test
    fun networkAndServerErrorsKeepTheStateAndPollingContinues() = runTest {
        backend.exports = { listOf(export("running")) }
        val m = model()
        m.onVisible()
        runCurrent()
        backend.exports = { throw NetworkException(RuntimeException("offline")) }
        advanceTimeBy(10_000)
        runCurrent()
        assertEquals(ExportPhase.Running, m.state.value.export.phase)
        assertEquals(PrivacyMessage.NoInternet, m.state.value.export.message)
        backend.exports = { listOf(export("ready", expires = "2026-12-06T10:01:30Z")) }
        advanceTimeBy(10_000)
        runCurrent()
        assertEquals(ExportPhase.Ready, m.state.value.export.phase)
        assertNull(m.state.value.export.message)
    }

    @Test
    fun aFailedRequestReturnsToTheButtonWithAMessage() = runTest {
        val m = model()
        m.onVisible()
        runCurrent()
        backend.requestAnswer = { throw ApiException(500) }
        m.requestExport()
        runCurrent()
        assertEquals(ExportPhase.None, m.state.value.export.phase)
        assertEquals(PrivacyMessage.ServerError, m.state.value.export.message)
    }

    @Test
    fun theFirstListThatFailsStillOffersTheButton() = runTest {
        backend.exports = { throw NetworkException(RuntimeException("offline")) }
        val m = model()
        m.onVisible()
        runCurrent()
        assertEquals(ExportPhase.None, m.state.value.export.phase)
        assertEquals(PrivacyMessage.NoInternet, m.state.value.export.message)
    }

    // ---- saving

    @Test
    fun saveDownloadsTheFileAndPassesTheContentAndTheNameToTheSaver() = runTest {
        backend.exports = { listOf(export("ready", id = "e9", expires = "2026-12-06T10:01:30Z")) }
        backend.fileAnswer = { ExportFileResult.Content("""{"firstName":"Ana"}""".encodeToByteArray()) }
        val m = model()
        m.onVisible()
        runCurrent()
        m.save()
        assertTrue(m.state.value.export.saving)
        runCurrent()
        assertEquals(listOf("e9"), backend.downloads)
        val file = saver.saved.single()
        assertEquals("traveler-data-2026-11-29.json", file.name)
        assertEquals("application/json", file.mime)
        assertContentEquals("""{"firstName":"Ana"}""".encodeToByteArray(), file.content)
        assertFalse(m.state.value.export.saving)
        assertEquals(PrivacyMessage.Saved, m.state.value.export.message)
    }

    @Test
    fun savingCancelledByTheUserShowsNoMessage() = runTest {
        backend.exports = { listOf(export("ready", expires = "2026-12-06T10:01:30Z")) }
        saver.answer = { FileSaveResult.Cancelled }
        val m = model()
        m.onVisible()
        runCurrent()
        m.save()
        runCurrent()
        assertNull(m.state.value.export.message)
        assertFalse(m.state.value.export.saving)
    }

    @Test
    fun saveFailuresHaveTheirOwnMessages() = runTest {
        backend.exports = { listOf(export("ready", expires = "2026-12-06T10:01:30Z")) }
        val m = model()
        m.onVisible()
        runCurrent()
        saver.answer = { throw RuntimeException("disk full") }
        m.save()
        runCurrent()
        assertEquals(PrivacyMessage.SaveFailed, m.state.value.export.message)
        backend.fileAnswer = { throw NetworkException(RuntimeException("offline")) }
        m.save()
        runCurrent()
        assertEquals(PrivacyMessage.NoInternet, m.state.value.export.message)
    }

    @Test
    fun aFileThatIsGoneRefreshesTheList() = runTest {
        backend.exports = { listOf(export("ready", expires = "2026-12-06T10:01:30Z")) }
        val m = model()
        m.onVisible()
        runCurrent()
        backend.fileAnswer = { ExportFileResult.Gone }
        backend.exports = { emptyList() }
        m.save()
        runCurrent()
        assertEquals(ExportPhase.None, m.state.value.export.phase)
        assertEquals(PrivacyMessage.ExportGone, m.state.value.export.message)
        assertTrue(saver.saved.isEmpty())
    }

    @Test
    fun saveDoesNothingBeforeTheExportIsReady() = runTest {
        backend.exports = { listOf(export("running")) }
        val m = model()
        m.onVisible()
        runCurrent()
        m.save()
        runCurrent()
        assertTrue(backend.downloads.isEmpty())
    }

    // ---- the deletion

    @Test
    fun theDeleteButtonNeedsTheConfirmationWord() = runTest {
        val m = model()
        m.openDeleteDialog("ȘTERGE")
        assertTrue(m.state.value.delete.dialogOpen)
        assertFalse(m.state.value.delete.confirmed)
        m.confirmDelete()
        runCurrent()
        assertEquals(0, backend.deleteCalls, "no call without the word")
        m.onConfirmText("sterg")
        m.confirmDelete()
        runCurrent()
        assertEquals(0, backend.deleteCalls)
        m.onConfirmText("ȘTERGE")
        assertTrue(m.state.value.delete.confirmed)
        m.confirmDelete()
        runCurrent()
        assertEquals(1, backend.deleteCalls)
        assertEquals(listOf("2026-12-29T10:00:00Z"), deleted)
    }

    @Test
    fun theWordIsAcceptedInAnyCaseWithoutDiacriticsAndWithSpaces() {
        assertTrue(matchesConfirmationWord("  stergE ", "ȘTERGE"))
        assertTrue(matchesConfirmationWord("ŞTERGE", "ȘTERGE"))
        assertTrue(matchesConfirmationWord("delete", "DELETE"))
        assertFalse(matchesConfirmationWord("", "DELETE"))
        assertFalse(matchesConfirmationWord("DELET", "DELETE"))
        assertFalse(matchesConfirmationWord("anything", ""))
    }

    @Test
    fun closingTheDialogResetsTheWordAndCallsNothing() = runTest {
        val m = model()
        m.openDeleteDialog("DELETE")
        m.onConfirmText("DELETE")
        m.closeDeleteDialog()
        runCurrent()
        assertFalse(m.state.value.delete.dialogOpen)
        assertEquals("", m.state.value.delete.confirmText)
        m.confirmDelete()
        runCurrent()
        assertEquals(0, backend.deleteCalls)
        assertTrue(deleted.isEmpty())
    }

    @Test
    fun aFailedDeleteKeepsTheDialogSignsNobodyOutAndCanBeRepeated() = runTest {
        val m = model()
        m.openDeleteDialog("DELETE")
        m.onConfirmText("DELETE")
        backend.deleteAnswer = { throw NetworkException(RuntimeException("offline")) }
        m.confirmDelete()
        runCurrent()
        assertTrue(m.state.value.delete.dialogOpen)
        assertFalse(m.state.value.delete.deleting)
        assertEquals(PrivacyMessage.NoInternet, m.state.value.delete.message)
        assertTrue(deleted.isEmpty())
        backend.deleteAnswer = { throw ApiException(500) }
        m.confirmDelete()
        runCurrent()
        assertEquals(PrivacyMessage.ServerError, m.state.value.delete.message)
        backend.deleteAnswer = { DeletionDto("2026-12-29T10:00:00Z") }
        m.confirmDelete()
        runCurrent()
        assertEquals(1, deleted.size)
    }

    @Test
    fun resetForgetsEverything() = runTest {
        backend.exports = { listOf(export("running")) }
        val m = model()
        m.onVisible()
        runCurrent()
        m.openDeleteDialog("DELETE")
        m.reset()
        assertEquals(PrivacyState(), m.state.value)
        val calls = backend.listCalls
        advanceTimeBy(60_000)
        runCurrent()
        assertEquals(calls, backend.listCalls)
    }

    @Test
    fun datesAreFormattedInUtc() {
        assertEquals("06.12.2026 10:01", formatDateTimeUtc(parseInstantMillis("2026-12-06T10:01:30Z")!!))
        assertEquals("29.02.2028", formatDateUtc(parseInstantMillis("2028-02-29T23:59:59Z")!!))
        assertEquals("1970-01-01", formatIsoDateUtc(0))
        assertEquals("1969-12-31", formatIsoDateUtc(-1))
        assertNull(parseInstantMillis("not a date"))
    }
}
