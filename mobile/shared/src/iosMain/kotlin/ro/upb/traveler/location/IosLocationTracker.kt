package ro.upb.traveler.location

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.useContents
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import platform.CoreLocation.CLAuthorizationStatus
import platform.CoreLocation.CLLocation
import platform.CoreLocation.CLLocationManager
import platform.CoreLocation.CLLocationManagerDelegateProtocol
import platform.CoreLocation.kCLAuthorizationStatusAuthorizedAlways
import platform.CoreLocation.kCLAuthorizationStatusAuthorizedWhenInUse
import platform.CoreLocation.kCLAuthorizationStatusDenied
import platform.CoreLocation.kCLAuthorizationStatusRestricted
import platform.CoreLocation.CLActivityTypeFitness
import platform.CoreLocation.kCLDistanceFilterNone
import platform.CoreLocation.kCLLocationAccuracyBest
import platform.CoreLocation.kCLLocationAccuracyNearestTenMeters
import platform.Foundation.NSDate
import platform.Foundation.NSURL
import platform.Foundation.timeIntervalSince1970
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationOpenSettingsURLString
import platform.darwin.NSObject

/**
 * [LocationSource] on CLLocationManager: foreground only (the permission is "when in use").
 * [DefaultLocationTracker] adds the GPS state on top of it.
 *
 * `desiredAccuracy` follows the [AccuracyMode]: the best accuracy in [AccuracyMode.High], ten metres in
 * [AccuracyMode.Balanced] (iOS then uses the GPS less aggressively). The `distanceFilter` is the one of the request,
 * which is none by default, because iOS sends nothing to a user who stands still when a filter is set and the app
 * would take the silence for a lost signal (see [LocationSettings.distanceFilterM]). Automatic pausing is off for the
 * same reason. iOS has no minimum time between updates; with the best accuracy it delivers about one fix per second.
 *
 * Keep one instance for the whole process: the manager holds its delegate weakly.
 */
@OptIn(ExperimentalForeignApi::class)
class IosLocationTracker : LocationSource {
    private val manager = CLLocationManager()
    private val mutablePermission = MutableStateFlow(permissionOf(manager.authorizationStatus))
    private var fixes: FixListener? = null

    // CLLocationManager holds its delegate weakly, so the tracker keeps it. A Kotlin class cannot be an NSObject
    // and implement a Kotlin interface at the same time, which is why the delegate is a class of its own.
    private val delegate = Delegate(
        onAuthorization = { mutablePermission.value = permissionOf(manager.authorizationStatus) },
        onLocation = { fix, cached -> if (cached) fixes?.onCachedFix(fix) else fixes?.onFix(fix) },
    )

    override val permission: StateFlow<LocationPermission> = mutablePermission.asStateFlow()

    init {
        manager.delegate = delegate
        manager.pausesLocationUpdatesAutomatically = false
        manager.activityType = CLActivityTypeFitness
    }

    override fun requestPermission() {
        manager.requestWhenInUseAuthorization()
    }

    override fun openSettings() {
        val url = NSURL.URLWithString(UIApplicationOpenSettingsURLString) ?: return
        UIApplication.sharedApplication.openURL(url, options = emptyMap<Any?, Any?>(), completionHandler = null)
    }

    override fun start(request: SamplingRequest, listener: FixListener) {
        fixes = listener
        manager.desiredAccuracy = if (request.mode == AccuracyMode.High) kCLLocationAccuracyBest else kCLLocationAccuracyNearestTenMeters
        manager.distanceFilter = if (request.distanceM <= 0f) kCLDistanceFilterNone else request.distanceM.toDouble()
        // Starting again with other settings applies them.
        manager.startUpdatingLocation()
    }

    override fun stop() {
        fixes = null
        manager.stopUpdatingLocation()
    }

    private class Delegate(
        private val onAuthorization: () -> Unit,
        private val onLocation: (UserLocation, Boolean) -> Unit,
    ) : NSObject(), CLLocationManagerDelegateProtocol {
        override fun locationManagerDidChangeAuthorization(manager: CLLocationManager) = onAuthorization()

        override fun locationManager(manager: CLLocationManager, didUpdateLocations: List<*>) {
            val fix = didUpdateLocations.lastOrNull() as? CLLocation ?: return
            val (latitude, longitude) = fix.coordinate.useContents { latitude to longitude }
            val timeMillis = (fix.timestamp.timeIntervalSince1970 * 1000).toLong()
            // iOS hands over the position it already had when the updates start: that one can be old.
            val cached = NSDate().timeIntervalSince1970 * 1000 - timeMillis > CACHED_FIX_MS
            onLocation(
                UserLocation(
                    latitude = latitude,
                    longitude = longitude,
                    accuracyM = fix.horizontalAccuracy.takeIf { it >= 0 }?.toFloat(),
                    timeMillis = timeMillis,
                ),
                cached,
            )
        }
    }
}

/** A fix older than this was not measured just now. */
private const val CACHED_FIX_MS = 10_000L

private fun permissionOf(status: CLAuthorizationStatus): LocationPermission = when (status) {
    kCLAuthorizationStatusAuthorizedWhenInUse, kCLAuthorizationStatusAuthorizedAlways -> LocationPermission.Granted
    kCLAuthorizationStatusDenied, kCLAuthorizationStatusRestricted -> LocationPermission.Denied
    else -> LocationPermission.NotAsked
}
