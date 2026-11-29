package ro.upb.traveler.privacy

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import ro.upb.traveler.api.ApiException
import ro.upb.traveler.api.ExportDto
import ro.upb.traveler.api.ExportFileResult
import ro.upb.traveler.api.ExportStatus
import ro.upb.traveler.api.NetworkException
import ro.upb.traveler.auth.EpochClock
import ro.upb.traveler.auth.SystemEpochClock

/** Where the data export is. */
enum class ExportPhase {
    /** The list of exports is being read for the first time. */
    Loading,

    /** No export yet: the button "Download a copy of my data" is shown. */
    None,

    /** `POST /me/export` is running. */
    Requesting,
    Queued,
    Running,
    Ready,
    Failed,

    /** The export was ready, but its 7 days are over. */
    Expired,
}

/** Short results shown under the buttons. Each has a Romanian and an English text. */
enum class PrivacyMessage {
    NoInternet,
    ServerError,
    Saved,
    SaveFailed,

    /** The file is not on the server any more. */
    ExportGone,
}

data class ExportState(
    val phase: ExportPhase = ExportPhase.Loading,
    /** The end of the 7 days, as `dd.MM.yyyy HH:mm` in UTC; set when the export is ready (or expired). */
    val availableUntil: String? = null,
    /** The file is being downloaded and given to the user. */
    val saving: Boolean = false,
    val message: PrivacyMessage? = null,
)

data class DeleteState(
    val dialogOpen: Boolean = false,
    /** What the user typed in the confirmation field. */
    val confirmText: String = "",
    /** The word to type, in the language of the screen. */
    val expectedWord: String = "",
    val deleting: Boolean = false,
    val message: PrivacyMessage? = null,
) {
    /** The confirm button of the dialog is enabled only when the word was typed. */
    val confirmed: Boolean get() = matchesConfirmationWord(confirmText, expectedWord)
}

data class PrivacyState(val export: ExportState = ExportState(), val delete: DeleteState = DeleteState())

/**
 * True if [input] is the confirmation word. Case, spaces around the word and the Romanian diacritics do not
 * matter: a keyboard without "Ș" must still work ("STERGE" is accepted for "ȘTERGE").
 */
fun matchesConfirmationWord(input: String, expected: String): Boolean {
    val wanted = foldForComparison(expected)
    return wanted.isNotEmpty() && foldForComparison(input) == wanted
}

private fun foldForComparison(text: String): String =
    text.trim().uppercase().map {
        when (it) {
            'Ș', 'Ş' -> 'S'
            'Ț', 'Ţ' -> 'T'
            'Ă', 'Â' -> 'A'
            'Î' -> 'I'
            else -> it
        }
    }.joinToString("")

/**
 * The state of "Your data": the export of the personal data (request, status, polling, save) and the deletion of
 * the account. [onAccountDeleted] gets `deletionScheduledFor` after `DELETE /me` succeeded; the sign-out follows there.
 *
 * The screen calls [onVisible] when it is on screen and [onHidden] when it is not: the list of exports is asked
 * every [pollIntervalMs] only while an export is queued or running and the screen is visible.
 */
class PrivacyModel(
    private val backend: PrivacyBackend,
    private val saver: FileSaver,
    private val scope: CoroutineScope,
    private val onAccountDeleted: (scheduledFor: String) -> Unit,
    private val clock: EpochClock = SystemEpochClock,
    private val pollIntervalMs: Long = POLL_INTERVAL_MS,
) {
    private val mutableState = MutableStateFlow(PrivacyState())
    val state: StateFlow<PrivacyState> = mutableState.asStateFlow()

    private var pollJob: Job? = null
    private var visible = false
    private var latest: ExportDto? = null

    // ---- export

    /** The screen is shown: reads the exports now and keeps asking while one is in progress. */
    fun onVisible() {
        visible = true
        startPolling(immediate = true)
    }

    /** The screen is hidden (another tab, the background): no more requests. */
    fun onHidden() {
        visible = false
        pollJob?.cancel()
        pollJob = null
    }

    private fun startPolling(immediate: Boolean) {
        pollJob?.cancel()
        if (!visible) return
        pollJob = scope.launch {
            if (immediate) refresh()
            while (mutableState.value.export.phase.inProgress) {
                delay(pollIntervalMs)
                refresh()
            }
        }
    }

    private suspend fun refresh() {
        try {
            applyList(backend.listExports())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val message = if (e is NetworkException) PrivacyMessage.NoInternet else PrivacyMessage.ServerError
            mutableState.update { s ->
                // The first read that fails leaves the request button usable; a later one keeps what is shown.
                val phase = if (s.export.phase == ExportPhase.Loading) ExportPhase.None else s.export.phase
                s.copy(export = s.export.copy(phase = phase, message = message))
            }
        }
    }

    private fun applyList(list: List<ExportDto>) {
        // The newest request counts. A list in the order of the backend breaks ties.
        val newest = list.withIndex().maxWithOrNull(compareBy({ parseInstantMillis(it.value.requestedAt) ?: 0L }, { it.index }))?.value
        latest = newest
        mutableState.update { s ->
            val keep = s.export.message?.takeIf { it != PrivacyMessage.NoInternet && it != PrivacyMessage.ServerError }
            s.copy(export = s.export.copy(phase = phaseOf(newest), availableUntil = untilOf(newest), message = keep))
        }
    }

    private fun phaseOf(export: ExportDto?): ExportPhase {
        if (export == null) return ExportPhase.None
        return when (export.state) {
            ExportStatus.Queued -> ExportPhase.Queued
            ExportStatus.Running -> ExportPhase.Running
            ExportStatus.Failed -> ExportPhase.Failed
            ExportStatus.Ready -> {
                val expires = parseInstantMillis(export.expiresAt)
                if (expires != null && expires <= clock.nowMillis()) ExportPhase.Expired else ExportPhase.Ready
            }
        }
    }

    private fun untilOf(export: ExportDto?): String? =
        if (phaseOf(export) == ExportPhase.Ready) parseInstantMillis(export?.expiresAt)?.let(::formatDateTimeUtc) else null

    /** "Download a copy of my data": `POST /me/export`, then the status is polled. */
    fun requestExport() {
        val phase = mutableState.value.export.phase
        if (phase.inProgress || phase == ExportPhase.Requesting || phase == ExportPhase.Loading) return
        mutableState.update { it.copy(export = it.export.copy(phase = ExportPhase.Requesting, message = null, availableUntil = null)) }
        scope.launch {
            try {
                val accepted = backend.requestExport()
                latest = ExportDto(accepted.exportId, accepted.status)
                mutableState.update { it.copy(export = it.export.copy(phase = phaseOf(latest))) }
                startPolling(immediate = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val message = if (e is NetworkException) PrivacyMessage.NoInternet else PrivacyMessage.ServerError
                mutableState.update { it.copy(export = it.export.copy(phase = phaseOf(latest), availableUntil = untilOf(latest), message = message)) }
            }
        }
    }

    /** "Save": downloads the file with the Bearer token and gives it to the platform [FileSaver]. */
    fun save() {
        val current = state.value.export
        val export = latest
        if (current.phase != ExportPhase.Ready || current.saving || export == null) return
        mutableState.update { it.copy(export = it.export.copy(saving = true, message = null)) }
        scope.launch {
            var message: PrivacyMessage? = null
            try {
                when (val file = backend.downloadExport(export.exportId)) {
                    ExportFileResult.Gone -> {
                        message = PrivacyMessage.ExportGone
                        refresh()
                    }
                    is ExportFileResult.Content -> {
                        val result = saver.save(fileNameFor(export), "application/json", file.bytes)
                        if (result == FileSaveResult.Saved) message = PrivacyMessage.Saved
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: NetworkException) {
                message = PrivacyMessage.NoInternet
            } catch (e: ApiException) {
                message = PrivacyMessage.ServerError
            } catch (e: Exception) {
                message = PrivacyMessage.SaveFailed
            }
            mutableState.update { it.copy(export = it.export.copy(saving = false, message = message)) }
        }
    }

    private fun fileNameFor(export: ExportDto): String {
        val day = parseInstantMillis(export.completedAt ?: export.requestedAt)?.let(::formatIsoDateUtc)
        return if (day != null) "traveler-data-$day.json" else "traveler-data.json"
    }

    // ---- deletion

    /** Opens the confirmation dialog. [expectedWord] is the word to type, in the language of the screen. */
    fun openDeleteDialog(expectedWord: String) {
        mutableState.update { it.copy(delete = DeleteState(dialogOpen = true, expectedWord = expectedWord)) }
    }

    fun closeDeleteDialog() {
        if (mutableState.value.delete.deleting) return
        mutableState.update { it.copy(delete = DeleteState()) }
    }

    fun onConfirmText(text: String) {
        mutableState.update { it.copy(delete = it.delete.copy(confirmText = text, message = null)) }
    }

    /** Calls `DELETE /me`, but only if the confirmation word was typed. Then [onAccountDeleted] runs. */
    fun confirmDelete() {
        val current = state.value.delete
        if (!current.dialogOpen || current.deleting || !current.confirmed) return
        mutableState.update { it.copy(delete = it.delete.copy(deleting = true, message = null)) }
        scope.launch {
            try {
                val answer = backend.deleteAccount()
                onHidden()
                onAccountDeleted(answer.deletionScheduledFor)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val message = if (e is NetworkException) PrivacyMessage.NoInternet else PrivacyMessage.ServerError
                mutableState.update { it.copy(delete = it.delete.copy(deleting = false, message = message)) }
            }
        }
    }

    /** Sign-out: forgets everything, so that the next account starts clean. */
    fun reset() {
        onHidden()
        latest = null
        mutableState.value = PrivacyState()
    }

    companion object {
        const val POLL_INTERVAL_MS = 10_000L
    }
}

private val ExportPhase.inProgress: Boolean get() = this == ExportPhase.Queued || this == ExportPhase.Running
