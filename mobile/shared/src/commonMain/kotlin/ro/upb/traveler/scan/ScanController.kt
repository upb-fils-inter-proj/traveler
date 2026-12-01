package ro.upb.traveler.scan

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import ro.upb.traveler.api.ClaimRefusal
import ro.upb.traveler.auth.EpochClock
import ro.upb.traveler.location.UserLocation
import ro.upb.traveler.map.GeoMath
import ro.upb.traveler.map.GeoPoint
import ro.upb.traveler.map.MapAttraction
import kotlin.math.roundToInt

/** The same code is not sent again for this long after it was read (the camera sees a code in every frame). */
const val SAME_CODE_IGNORE_MS = 4_000L

/** Why a scan did not end in a claim. */
sealed interface ScanFailure {
    /** Not a Traveler code, or the backend does not know it. */
    data object InvalidCode : ScanFailure

    data class Closed(val attractionName: String?) : ScanFailure

    data class Dangerous(val attractionName: String?, val warning: String?) : ScanFailure

    /** The backend measured an accuracy above 50 m (the phone's own gate passed, so this is rare). */
    data object WeakGps : ScanFailure

    /** More than 50 m from the attraction. [distanceM] is known when the attraction is in the cache. */
    data class TooFar(val attractionName: String?, val distanceM: Int?) : ScanFailure

    data object ProfileIncomplete : ScanFailure

    data object NotConfigured : ScanFailure

    /** Check-in is switched off for now: the entry points are disabled until the feature is back. */
    data object FeatureUnavailable : ScanFailure

    /** No connection: [retry][ScanController.retry] sends the same code again. */
    data object Network : ScanFailure

    /** Any other answer of the backend: [retry][ScanController.retry] may work. */
    data object Unexpected : ScanFailure

    /** The failures where trying the same code again can help. */
    val canRetry: Boolean get() = this is Network || this is Unexpected || this is WeakGps
}

/** What the scan screen shows. */
sealed interface ScanState {
    /** The camera looks for a code. */
    data object Idle : ScanState

    /** A code was read and is being checked on the phone. */
    data object Decoding : ScanState

    /** The location is not good enough yet: nothing was sent. */
    data class WaitingForLocation(val gate: LocationGate) : ScanState

    /** The request is on its way. */
    data object Claiming : ScanState

    data class Success(val attractionId: String, val attractionName: String?, val pointsAwarded: Int, val pointsBalance: Int) : ScanState

    /** The attraction was already claimed: counts as done, with no points. */
    data class AlreadyYours(val attractionName: String?) : ScanState

    data class Error(val failure: ScanFailure) : ScanState
}

/**
 * The state machine of the scan screen: idle, decoding, claiming, then success or error.
 *
 * - While a code is being decoded or sent, other codes are ignored. After a success the screen is done.
 * - The same code is ignored for [SAME_CODE_IGNORE_MS] after it was read; a different one is accepted at once.
 * - The latest fix must pass [locationGate] and the tracker must allow check-in (GPS state OK); if not, nothing is sent ([ScanState.WaitingForLocation]).
 *
 * Call it from the main thread. [lookup] finds an attraction of the cache by id (for names and distances).
 */
class ScanController(
    private val scope: CoroutineScope,
    private val clock: EpochClock,
    private val location: () -> UserLocation?,
    private val lookup: (String) -> MapAttraction?,
    private val claim: suspend (code: String, fix: UserLocation) -> CheckInOutcome,
    /** `LocationTracker.checkInAllowed`: true only while the GPS state is OK. A fix that passes the gate is not enough without it. */
    private val checkInAllowed: () -> Boolean = { true },
) {
    private val mutableState = MutableStateFlow<ScanState>(ScanState.Idle)
    private val mutableGate = MutableStateFlow(currentGate())
    private var lastCode: String? = null
    private var lastCodeAt = 0L

    val state: StateFlow<ScanState> = mutableState.asStateFlow()

    /** The state of the location now; the screen shows it and disables scanning while it is not [LocationGate.Ready]. */
    val gate: StateFlow<LocationGate> = mutableGate.asStateFlow()

    /** Looks at the location again. The screen calls it when a fix arrives and every second (a fix gets old). */
    fun refreshGate(): LocationGate = currentGate().also { mutableGate.value = it }

    /** The gate of the fix, and then the GPS state of the tracker: while it is WEAK or LOST, nothing is sent. */
    private fun currentGate(): LocationGate {
        val gate = locationGate(location(), clock.nowMillis())
        return if (gate is LocationGate.Ready && !checkInAllowed()) LocationGate.NotAllowed else gate
    }

    /** A code was read by the camera. */
    fun onCode(code: String) {
        val now = clock.nowMillis()
        when (mutableState.value) {
            ScanState.Decoding, ScanState.Claiming, is ScanState.Success, is ScanState.AlreadyYours -> return
            is ScanState.WaitingForLocation -> {
                // Cheap while the camera reads the code in every frame: no coroutine until the location is good.
                val gate = refreshGate()
                if (!gate.ready) {
                    mutableState.value = ScanState.WaitingForLocation(gate)
                    return
                }
            }
            else -> Unit
        }
        if (code == lastCode && now - lastCodeAt < SAME_CODE_IGNORE_MS) return
        lastCode = code
        lastCodeAt = now
        start(code)
    }

    /** The "try again" button after a failure that can be retried: the same code is sent again, with the latest fix. */
    fun retry() {
        val code = lastCode ?: return
        if (mutableState.value !is ScanState.Error) return
        start(code)
    }

    /** Closes the message and looks for a code again. */
    fun dismiss() {
        if (mutableState.value is ScanState.Error || mutableState.value is ScanState.WaitingForLocation) {
            // The code that was just read stays ignored until SAME_CODE_IGNORE_MS is over, so that a code that is still
            // in front of the camera does not bring the message back at once.
            mutableState.value = ScanState.Idle
        }
    }

    private fun start(code: String) {
        mutableState.value = ScanState.Decoding
        scope.launch { process(code) }
    }

    private suspend fun process(code: String) {
        if (!QrCode.looksLikeOurs(code)) {
            mutableState.value = ScanState.Error(ScanFailure.InvalidCode)
            return
        }
        val gate = refreshGate()
        if (gate !is LocationGate.Ready) {
            // Not an error and not remembered: the same code is read again as soon as the location is good.
            lastCode = null
            mutableState.value = ScanState.WaitingForLocation(gate)
            return
        }
        mutableState.value = ScanState.Claiming
        mutableState.value = stateOf(claim(code, gate.fix), gate.fix)
    }

    private fun stateOf(outcome: CheckInOutcome, fix: UserLocation): ScanState = when (outcome) {
        is CheckInOutcome.Claimed -> ScanState.Success(
            attractionId = outcome.attractionId,
            attractionName = lookup(outcome.attractionId)?.name,
            pointsAwarded = outcome.pointsAwarded,
            pointsBalance = outcome.pointsBalance,
        )
        is CheckInOutcome.AlreadyClaimed -> ScanState.AlreadyYours(outcome.attractionId?.let(lookup)?.name)
        CheckInOutcome.NoConnection -> ScanState.Error(ScanFailure.Network)
        CheckInOutcome.FeatureUnavailable -> ScanState.Error(ScanFailure.FeatureUnavailable)
        // The app moves to the login screen by itself; this is only what the screen shows until then.
        CheckInOutcome.SessionEnded -> ScanState.Error(ScanFailure.Unexpected)
        is CheckInOutcome.Refused -> {
            val attraction = outcome.attractionId?.let(lookup)
            ScanState.Error(
                when (outcome.reason) {
                    ClaimRefusal.InvalidCode -> ScanFailure.InvalidCode
                    ClaimRefusal.Closed -> ScanFailure.Closed(attraction?.name)
                    ClaimRefusal.Dangerous -> ScanFailure.Dangerous(attraction?.name, attraction?.dangerMessage?.takeIf { it.isNotBlank() })
                    ClaimRefusal.WeakGps -> ScanFailure.WeakGps
                    ClaimRefusal.TooFar -> ScanFailure.TooFar(
                        attractionName = attraction?.name,
                        distanceM = attraction?.let { GeoMath.distanceM(GeoPoint(fix.latitude, fix.longitude), it.position).roundToInt() },
                    )
                    ClaimRefusal.ProfileIncomplete -> ScanFailure.ProfileIncomplete
                    ClaimRefusal.QrNotConfigured -> ScanFailure.NotConfigured
                    // AlreadyClaimed is turned into AlreadyYours by CheckIn; it is listed so that the when stays complete.
                    ClaimRefusal.AlreadyClaimed, ClaimRefusal.Unexpected -> ScanFailure.Unexpected
                },
            )
        }
    }
}
