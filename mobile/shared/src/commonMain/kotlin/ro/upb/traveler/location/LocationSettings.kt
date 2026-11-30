package ro.upb.traveler.location

import kotlinx.coroutines.flow.StateFlow

/** How the GPS quality is judged, see [DefaultLocationTracker]. */
enum class GpsState {
    /** A fix arrived in the last 5 s and its accuracy is 50 m or better. */
    OK,

    /** The last fix is less accurate than 50 m: it is drawn dimmed and check-in is off. */
    WEAK,

    /** No fix for 5 s (or the tracker is stopped, or it has no fix yet). */
    LOST,
}

/** What the user is told about the GPS: nothing, a weak position, or no position. */
enum class GpsIssue { None, Weak, Lost }

/** How precisely the platform is asked for the position. High costs more battery. */
enum class AccuracyMode {
    /** Cheap: network or cell based on Android, coarser desired accuracy on iOS. Far from every attraction. */
    Balanced,

    /** GPS: within [LocationSettings.preciseRadiusM] of an attraction to check in at, or while the scanner is open. */
    High,
}

/** What the platform source is asked for. [distanceM] is 0 on purpose, see [LocationSettings.distanceFilterM]. */
data class SamplingRequest(val mode: AccuracyMode, val intervalMs: Long, val distanceM: Float)

/**
 * The tuning of the location tracking. Change a value here (or pass another instance to [DefaultLocationTracker])
 * to trade battery for freshness. The reasons for the defaults are in `mobile/README.md`.
 */
data class LocationSettings(
    /**
     * The minimum time between two uploads of the position to the backend (at most one every 5 s, as the backend
     * accepts), and the time without a fix after which the GPS counts as lost ([lostAfterMs]).
     */
    val minIntervalMs: Long = LOCATION_INTERVAL_MS,
    /**
     * The distance filter of 10 m: a fix is uploaded only after the user moved this far from the last uploaded one
     * (or after [stationaryUploadMs]). It is applied here and not by the platform, see [distanceFilterM].
     */
    val minDistanceM: Float = LOCATION_MIN_DISTANCE_M,
    /**
     * How often the platform is asked for a fix. Shorter than [lostAfterMs], so that every missing fix can be told from
     * a user who stands still.
     */
    val sampleIntervalMs: Long = SAMPLE_INTERVAL_MS,
    /**
     * The distance filter given to the platform: none. A platform filter of 10 m sends nothing to a user who stands still
     * or walks slowly, and then the 5 s watchdog could not tell it from a lost signal (a tourist who stops at an
     * attraction to scan its code would be "without GPS").
     */
    val distanceFilterM: Float = 0f,
    /** No fix for this long means LOST. */
    val lostAfterMs: Long = LOCATION_INTERVAL_MS,
    /** A fix less accurate than this is WEAK. */
    val weakAccuracyM: Float = MAX_USABLE_ACCURACY_M,
    /** Within this distance of an attraction to check in at the GPS runs in [AccuracyMode.High]... */
    val preciseRadiusM: Double = PRECISE_RADIUS_M,
    /** ...and goes back to [AccuracyMode.Balanced] only beyond this one, so that it does not flap at the border. */
    val preciseReleaseM: Double = PRECISE_RELEASE_M,
    /** A user who stands still is uploaded at least this often, because the backend keeps a position for 10 minutes. */
    val stationaryUploadMs: Long = 60_000L,
    /** An upload that is not answered in this time counts as failed, so the banner shows within 5 s. */
    val uploadTimeoutMs: Long = 4_000L,
    /** After a 429 nothing is sent for this long. */
    val rateLimitBackoffMs: Long = 10_000L,
    /** How long the green "location updated" banner stays. */
    val recoveredBannerMs: Long = 2_000L,
) {
    /** The request for the platform in [mode]. */
    fun request(mode: AccuracyMode) = SamplingRequest(mode, sampleIntervalMs, distanceFilterM)

    companion object {
        const val SAMPLE_INTERVAL_MS = 2_000L
        const val PRECISE_RADIUS_M = 200.0
        const val PRECISE_RELEASE_M = 250.0
    }
}

/** The platform side of [DefaultLocationTracker]: the permission and the raw fixes. */
interface LocationSource {
    val permission: StateFlow<LocationPermission>

    fun requestPermission()

    fun openSettings()

    /** Starts the updates, or applies the new [request] when they already run. Only called when the permission is granted. */
    fun start(request: SamplingRequest, listener: FixListener)

    fun stop()
}

/** Receives what a [LocationSource] finds. */
interface FixListener {
    /** A fix that the platform just measured. */
    fun onFix(fix: UserLocation)

    /** A position that the system already had (maybe old): it is shown, but it does not count as a signal. */
    fun onCachedFix(fix: UserLocation)
}
