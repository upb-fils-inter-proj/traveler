package ro.upb.traveler.location

import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull
import ro.upb.traveler.api.LocationReport
import ro.upb.traveler.api.LocationReportResult
import ro.upb.traveler.auth.EpochClock
import ro.upb.traveler.auth.SystemEpochClock
import ro.upb.traveler.map.GeoMath
import ro.upb.traveler.map.GeoPoint

/** The body of `POST /me/location` for a fix. An unknown accuracy is sent as the worst the backend accepts. */
fun UserLocation.toReport() = LocationReport(
    lat = latitude,
    lon = longitude,
    accuracyM = (accuracyM ?: MAX_REPORTED_ACCURACY_M).coerceIn(MIN_REPORTED_ACCURACY_M, MAX_REPORTED_ACCURACY_M),
    recordedAt = Instant.fromEpochMilliseconds(timeMillis).toString(),
)

/** The backend takes an accuracy above 0 and up to 10 000 m. */
private const val MIN_REPORTED_ACCURACY_M = 0.1f
private const val MAX_REPORTED_ACCURACY_M = 10_000f

/**
 * Sends the position to the backend, at most once every [LocationSettings.minIntervalMs]. It keeps only the latest
 * fix ([offer] replaces the one that waits), so a slow or failing server never builds a queue of old positions.
 *
 * - A fix is sent when the user moved [LocationSettings.minDistanceM] from the last sent one, or after
 *   [LocationSettings.stationaryUploadMs] of standing still, or when the previous attempt has to be repeated.
 * - Failure (5xx, no network, no answer in [LocationSettings.uploadTimeoutMs]): [serverFailing] turns true at once
 *   and the latest fix is tried again on the next tick, 5 s later. The next success turns it off.
 * - 400: the fix is too old or too far ahead, so it is dropped and nothing is shown (the next one is fresh).
 * - 429: nothing is sent for [LocationSettings.rateLimitBackoffMs] and nothing is shown. The latest fix goes after that.
 *
 * [run] does the work and is cancelled when the app goes to the background; [reset] forgets the pending fix.
 */
class LocationUploader(
    private val send: suspend (LocationReport) -> LocationReportResult,
    private val clock: EpochClock = SystemEpochClock,
    private val settings: LocationSettings = LocationSettings(),
) {
    private val failing = MutableStateFlow(false)

    /** True after an upload failed because of the server or the network, until one succeeds. */
    val serverFailing: StateFlow<Boolean> = failing.asStateFlow()

    private var latest: UserLocation? = null
    private var lastSent: UserLocation? = null
    private var lastSentAt = 0L
    private var lastAttemptAt: Long? = null
    private var backoffUntil = 0L
    private var retry = false
    private val wake = Channel<Unit>(Channel.CONFLATED)

    /** The newest position. It replaces the one that has not been sent yet. */
    fun offer(fix: UserLocation) {
        latest = fix
        wake.trySend(Unit)
    }

    fun reset() {
        latest = null
        retry = false
        backoffUntil = 0L
        failing.value = false
        wake.tryReceive()
    }

    suspend fun run(): Nothing {
        while (true) {
            // When something has to be repeated no new fix is needed to wake up: the tick does it.
            if (retry) withTimeoutOrNull(settings.minIntervalMs) { wake.receive() } else wake.receive()
            val wait = maxOf(lastAttemptAt?.let { it + settings.minIntervalMs } ?: 0L, backoffUntil) - clock.nowMillis()
            if (wait > 0) delay(wait)
            val fix = latest ?: continue
            if (!due(fix)) continue
            attempt(fix)
        }
    }

    private fun due(fix: UserLocation): Boolean {
        val sent = lastSent ?: return true
        if (retry || clock.nowMillis() - lastSentAt >= settings.stationaryUploadMs) return true
        return GeoMath.distanceM(GeoPoint(sent.latitude, sent.longitude), GeoPoint(fix.latitude, fix.longitude)) >= settings.minDistanceM
    }

    private suspend fun attempt(fix: UserLocation) {
        lastAttemptAt = clock.nowMillis()
        val result = try {
            withTimeoutOrNull(settings.uploadTimeoutMs) { send(fix.toReport()) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        when (result) {
            LocationReportResult.Accepted -> {
                lastSent = fix
                lastSentAt = clock.nowMillis()
                retry = false
                failing.value = false
            }
            LocationReportResult.Rejected -> {
                // Dropped for good: the next fix is a fresh one. A banner of an earlier failure stays until one gets through.
                latest = null
                retry = failing.value
            }
            LocationReportResult.RateLimited -> {
                retry = true
                backoffUntil = clock.nowMillis() + settings.rateLimitBackoffMs
            }
            null -> {
                retry = true
                failing.value = true
            }
        }
    }
}
