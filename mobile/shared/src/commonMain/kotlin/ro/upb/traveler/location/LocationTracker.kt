package ro.upb.traveler.location

import kotlinx.coroutines.flow.StateFlow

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

/**
 * The position of the user, in the foreground only: [start] when the map is on screen, [stop] when it leaves.
 * Android uses the platform LocationManager, iOS uses CLLocationManager.
 *
 * It is kept small on purpose. The tracking of the GPS quality (OK, weak, lost), its banners and the upload of the
 * positions to the backend belong to US-03: they read [location], which carries the accuracy and the time of the
 * fix, and can add their own state next to it without changing the callers of this interface.
 */
interface LocationTracker {
    val permission: StateFlow<LocationPermission>

    /** The last fix, or null before the first one. Old fixes are kept: look at [UserLocation.timeMillis]. */
    val location: StateFlow<UserLocation?>

    /** Shows the system dialog of the permission (Android: fine and approximate location, iOS: when in use). */
    fun requestPermission()

    /** Opens the settings page of the app, where the user can change the permission. */
    fun openSettings()

    /** Starts the updates, if the permission is granted. It is safe to call it again. */
    fun start()

    fun stop()
}
