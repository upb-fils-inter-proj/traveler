package ro.upb.traveler.location

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import ro.upb.traveler.map.GeoPoint

/** One position of the phone. [accuracyM] is the radius of the 68 % circle, when the platform tells it. */
data class UserLocation(
    val latitude: Double,
    val longitude: Double,
    val accuracyM: Float?,
    /** When the fix was taken, in milliseconds since 1970. */
    val timeMillis: Long,
)

/** The state of the location permission of the app. */
enum class LocationPermission {
    /** The user was not asked yet: show the rationale first, then the system dialog. */
    NotAsked,

    Granted,

    /** The user said no (or the system does not show the dialog any more): only the system settings can change it. */
    Denied,
}

/** The phone is asked for a position at least every 5 seconds... */
const val LOCATION_INTERVAL_MS = 5_000L

/** ...and only when it moved at least 10 metres, which saves the battery. */
const val LOCATION_MIN_DISTANCE_M = 10f

/**
 * A fix with an accuracy worse than this (the "weak GPS" limit of the spec) is drawn on the map but not used to
 * highlight attractions, because it can be hundreds of metres away from the real position.
 */
const val MAX_USABLE_ACCURACY_M = 50f

/** Always OK, the value of the members that a tracker without GPS monitoring inherits. */
private val AlwaysOk: StateFlow<GpsState> = MutableStateFlow(GpsState.OK)
private val AlwaysAllowed: StateFlow<Boolean> = MutableStateFlow(true)
private val NoIssue: StateFlow<GpsIssue> = MutableStateFlow(GpsIssue.None)
private val AlwaysBalanced: StateFlow<AccuracyMode> = MutableStateFlow(AccuracyMode.Balanced)

/**
 * The position of the user, while the app is in the foreground: [start] when the app comes to the front, [stop]
 * when it goes to the background (the app does this once, for every tab, see `MapModule.runLocation`).
 * [DefaultLocationTracker] is the implementation. It reads the platform through a [LocationSource]
 * (LocationManager on Android, CLLocationManager on iOS) and adds the GPS state, the last known position and the
 * accuracy mode.
 *
 * The members after [stop] were added by US-03. They have defaults, so a fake tracker that only knows the position
 * (for example in a test of another feature) still compiles and behaves as if the GPS were always fine.
 */
interface LocationTracker {
    val permission: StateFlow<LocationPermission>

    /**
     * The last fix, or null before the first one. Old fixes are kept (the last known position stays on the map when
     * the signal is lost): look at [UserLocation.timeMillis], or at [gpsState].
     */
    val location: StateFlow<UserLocation?>

    /** Shows the system dialog of the permission (Android: fine and approximate location, iOS: when in use). */
    fun requestPermission()

    /** Opens the settings page of the app, where the user can change the permission. */
    fun openSettings()

    /** Starts the updates, if the permission is granted (and as soon as it is). It is safe to call it again. */
    fun start()

    fun stop()

    /** OK, WEAK (accuracy worse than 50 m) or LOST (no fix for 5 s). LOST while the tracker is stopped. */
    val gpsState: StateFlow<GpsState> get() = AlwaysOk

    /** True only while [gpsState] is OK: there is a fix that is not older than 5 s and it is accurate enough. Check-in needs it. */
    val checkInAllowed: StateFlow<Boolean> get() = AlwaysAllowed

    /** The state that the user is told about (a weak fix is expected while the cheap [AccuracyMode.Balanced] mode runs). */
    val gpsIssue: StateFlow<GpsIssue> get() = NoIssue

    /** How the platform is asked for the position now. */
    val accuracyMode: StateFlow<AccuracyMode> get() = AlwaysBalanced

    /** The attractions that can be checked in at: within 200 m of one of them the GPS runs in [AccuracyMode.High]. */
    fun setPrecisionTargets(targets: List<GeoPoint>) = Unit

    /** The scanner needs the best position: [AccuracyMode.High] while it is open, wherever the user is. */
    fun setScannerOpen(open: Boolean) = Unit
}
