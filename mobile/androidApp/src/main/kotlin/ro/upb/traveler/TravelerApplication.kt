package ro.upb.traveler

import android.app.Application
import com.google.firebase.FirebaseApp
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
import ro.upb.traveler.push.AndroidPushPermission
import ro.upb.traveler.push.FcmPushRegistrar
import ro.upb.traveler.push.NoPushRegistrar
import ro.upb.traveler.push.PushRegistrar
import ro.upb.traveler.push.SafetyAlerts

/** Holds the sign-in, so that it survives screen rotations and the recreation of the activity. */
class TravelerApplication : Application() {
    val browserSession = CustomTabsBrowserSession()

    /** The Android side of the location: the permission dialog and the LocationManager. */
    val locationSource by lazy { AndroidLocationTracker(this) }

    /** One tracker for the whole process: the GPS state survives the recreation of the activity. */
    val locationTracker by lazy { createLocationTracker(locationSource) }

    /** The permission to show notifications (Android 13 and later): the push token is only registered while it is granted. */
    val notificationPermission by lazy { AndroidPushPermission(this) }

    /**
     * Firebase Cloud Messaging when the app was built with a google-services.json (Firebase is initialised then), no
     * push provider otherwise.
     */
    private val push: PushRegistrar by lazy {
        if (FirebaseApp.getApps(this).isEmpty()) NoPushRegistrar("android") else FcmPushRegistrar()
    }

    val mapPlatform: MapPlatform by lazy {
        MapPlatform(AndroidDatabaseDriverFactory(this), locationTracker, push, notificationPermission)
    }

    override fun onCreate() {
        super.onCreate()
        // Before any push arrives: a notification that the system shows for the backend's push needs the channel.
        SafetyAlerts.createChannel(this)
    }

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
