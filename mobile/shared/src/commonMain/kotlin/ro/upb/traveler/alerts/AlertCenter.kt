package ro.upb.traveler.alerts

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import ro.upb.traveler.api.AlertDto

/**
 * A danger warning on screen. [key] identifies the flag (the attraction and the instant it was flagged), so that the same
 * flag is never shown twice. [pointsAwarded] is 0 when the flag gave no points.
 */
data class DangerAlert(
    val key: String,
    val attractionId: String,
    val name: String,
    val message: String,
    val pointsAwarded: Int,
)

internal fun AlertDto.toDangerAlert() = DangerAlert("$attractionId@$flaggedAt", attractionId, name, dangerMessage, pointsAwarded)

/**
 * Receives the danger alerts, from the poll and from a push message alike, and holds the warnings that are on screen.
 *
 * - [accept] adds the warnings that are new in this run of the app (an alert that was shown is not shown again) and
 *   returns true when there was one.
 * - [react] is what a new alert asks for: a catalogue sync, so that the cache gets the `dangerFlag` and the map draws
 *   the red area, and a refresh of the active route, so that a stop that the flag completed shows as done or awarded.
 *   A failure of either one is not an error here: the 60 second catalogue poll and the next route read repeat them.
 * - [dismiss] removes one warning, [clear] all of them and what was seen (sign-out).
 *
 * Call it from the main thread.
 */
class AlertCenter(
    private val sync: suspend () -> Unit,
    private val refreshRoute: suspend () -> Unit,
) {
    private val seen = HashSet<String>()
    private val mutable = MutableStateFlow<List<DangerAlert>>(emptyList())

    /** The warnings to show, the oldest first. */
    val pending: StateFlow<List<DangerAlert>> = mutable.asStateFlow()

    fun accept(alerts: List<AlertDto>): Boolean {
        val fresh = alerts.map { it.toDangerAlert() }.filter { seen.add(it.key) }
        if (fresh.isEmpty()) return false
        mutable.update { it + fresh }
        return true
    }

    suspend fun react() {
        attempt(sync)
        attempt(refreshRoute)
    }

    fun dismiss(key: String) {
        mutable.update { list -> list.filterNot { it.key == key } }
    }

    fun clear() {
        seen.clear()
        mutable.value = emptyList()
    }

    private suspend fun attempt(step: suspend () -> Unit) {
        try {
            step()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Repeated by the next catalogue poll or route read.
        }
    }
}
