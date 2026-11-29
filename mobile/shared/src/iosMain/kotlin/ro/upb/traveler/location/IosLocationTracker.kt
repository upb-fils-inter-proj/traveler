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
import platform.CoreLocation.kCLLocationAccuracyBest
import platform.Foundation.NSURL
import platform.Foundation.timeIntervalSince1970
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationOpenSettingsURLString
import platform.darwin.NSObject

/**
 * [LocationTracker] on CLLocationManager: foreground only (the permission is "when in use"), best accuracy, and an
 * update after 10 m of movement. iOS has no minimum time between updates; with the distance filter it delivers a
 * fix about once a second while the user walks.
 *
 * Keep one instance for the whole process: the manager holds its delegate weakly.
 */
@OptIn(ExperimentalForeignApi::class)
class IosLocationTracker : LocationTracker {
    private val manager = CLLocationManager()
    private val mutablePermission = MutableStateFlow(permissionOf(manager.authorizationStatus))
    private val mutableLocation = MutableStateFlow<UserLocation?>(null)
    private var wanted = false

    // CLLocationManager holds its delegate weakly, so the tracker keeps it. A Kotlin class cannot be an NSObject
    // and implement a Kotlin interface at the same time, which is why the delegate is a class of its own.
    private val delegate = Delegate(
        onAuthorization = {
            mutablePermission.value = permissionOf(manager.authorizationStatus)
            if (wanted && mutablePermission.value == LocationPermission.Granted) manager.startUpdatingLocation()
        },
        onLocation = { mutableLocation.value = it },
    )

    override val permission: StateFlow<LocationPermission> = mutablePermission.asStateFlow()
    override val location: StateFlow<UserLocation?> = mutableLocation.asStateFlow()

    init {
        manager.delegate = delegate
        manager.desiredAccuracy = kCLLocationAccuracyBest
        manager.distanceFilter = LOCATION_MIN_DISTANCE_M.toDouble()
    }

    override fun requestPermission() {
        manager.requestWhenInUseAuthorization()
    }

    override fun openSettings() {
        val url = NSURL.URLWithString(UIApplicationOpenSettingsURLString) ?: return
        UIApplication.sharedApplication.openURL(url, options = emptyMap<Any?, Any?>(), completionHandler = null)
    }

    override fun start() {
        wanted = true
        if (mutablePermission.value == LocationPermission.Granted) manager.startUpdatingLocation()
    }

    override fun stop() {
        wanted = false
        manager.stopUpdatingLocation()
    }

    private class Delegate(
        private val onAuthorization: () -> Unit,
        private val onLocation: (UserLocation) -> Unit,
    ) : NSObject(), CLLocationManagerDelegateProtocol {
        override fun locationManagerDidChangeAuthorization(manager: CLLocationManager) = onAuthorization()

        override fun locationManager(manager: CLLocationManager, didUpdateLocations: List<*>) {
            val fix = didUpdateLocations.lastOrNull() as? CLLocation ?: return
            val (latitude, longitude) = fix.coordinate.useContents { latitude to longitude }
            onLocation(
                UserLocation(
                    latitude = latitude,
                    longitude = longitude,
                    accuracyM = fix.horizontalAccuracy.takeIf { it >= 0 }?.toFloat(),
                    timeMillis = (fix.timestamp.timeIntervalSince1970 * 1000).toLong(),
                ),
            )
        }
    }
}

private fun permissionOf(status: CLAuthorizationStatus): LocationPermission = when (status) {
    kCLAuthorizationStatusAuthorizedWhenInUse, kCLAuthorizationStatusAuthorizedAlways -> LocationPermission.Granted
    kCLAuthorizationStatusDenied, kCLAuthorizationStatusRestricted -> LocationPermission.Denied
    else -> LocationPermission.NotAsked
}
