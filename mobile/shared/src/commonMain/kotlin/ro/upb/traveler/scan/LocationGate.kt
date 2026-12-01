package ro.upb.traveler.scan

import ro.upb.traveler.location.MAX_USABLE_ACCURACY_M
import ro.upb.traveler.location.UserLocation

/** A fix older than this is not used to check in: the user may have walked away from where it was taken. */
const val MAX_FIX_AGE_MS = 10_000L

/** Whether the last fix is good enough to send with a check-in. The server refuses anything above 50 m of accuracy. */
sealed interface LocationGate {
    /** [fix] can be sent. */
    data class Ready(val fix: UserLocation) : LocationGate

    /** There is no fix yet (no permission, no signal, or the tracker has not started). */
    data object NoFix : LocationGate

    /** The last fix is older than [MAX_FIX_AGE_MS]. */
    data object Stale : LocationGate

    /** The last fix is not accurate enough, or the platform did not tell its accuracy. */
    data object Weak : LocationGate

    /** The fix looks usable, but the tracker says check-in is not allowed (its GPS state is WEAK or LOST). */
    data object NotAllowed : LocationGate

    val ready: Boolean get() = this is Ready
}

/**
 * Looks at the latest [fix] at time [nowMillis]. This is the only place that decides if a check-in may leave the
 * phone. When US-03 has its own GPS states (OK, weak, lost), this function is the one to switch to them.
 */
fun locationGate(fix: UserLocation?, nowMillis: Long): LocationGate = when {
    fix == null -> LocationGate.NoFix
    // A fix from the future (the clock was changed) is as unreliable as an old one.
    nowMillis - fix.timeMillis > MAX_FIX_AGE_MS || fix.timeMillis - nowMillis > MAX_FIX_AGE_MS -> LocationGate.Stale
    fix.accuracyM == null || fix.accuracyM > MAX_USABLE_ACCURACY_M -> LocationGate.Weak
    else -> LocationGate.Ready(fix)
}
