package ro.upb.traveler

import android.app.Application
import ro.upb.traveler.auth.AndroidConnectivityMonitor
import ro.upb.traveler.auth.AuthManager
import ro.upb.traveler.auth.AuthPlatform
import ro.upb.traveler.auth.CustomTabsBrowserSession
import ro.upb.traveler.auth.createAndroidTokenStore
import ro.upb.traveler.auth.createAuthManager
import ro.upb.traveler.data.AndroidDatabaseDriverFactory
import ro.upb.traveler.location.AndroidLocationTracker
import ro.upb.traveler.location.createLocationTracker
import ro.upb.traveler.map.MapPlatform
import ro.upb.traveler.privacy.PlatformFileSaver

/** Holds the sign-in, so that it survives screen rotations and the recreation of the activity. */
class TravelerApplication : Application() {
    val browserSession = CustomTabsBrowserSession()

    /** The Android side of the location: the permission dialog and the LocationManager. */
    val locationSource by lazy { AndroidLocationTracker(this) }

    /** One tracker for the whole process: the GPS state survives the recreation of the activity. */
    val locationTracker by lazy { createLocationTracker(locationSource) }

    val mapPlatform: MapPlatform by lazy { MapPlatform(AndroidDatabaseDriverFactory(this), locationTracker) }

    val fileSaver = PlatformFileSaver()

    val authManager: AuthManager by lazy {
        createAuthManager(
            AuthPlatform(
                tokenStore = createAndroidTokenStore(this),
                connectivity = AndroidConnectivityMonitor(this),
                browser = browserSession,
                fileSaver = fileSaver,
            ),
        )
    }
}
