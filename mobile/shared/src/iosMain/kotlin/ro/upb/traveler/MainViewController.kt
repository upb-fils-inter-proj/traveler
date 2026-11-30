package ro.upb.traveler

import androidx.compose.ui.window.ComposeUIViewController
import ro.upb.traveler.auth.AuthPlatform
import ro.upb.traveler.auth.IosConnectivityMonitor
import ro.upb.traveler.auth.KeychainTokenStore
import ro.upb.traveler.auth.WebAuthenticationBrowserSession
import ro.upb.traveler.auth.createAuthManager
import ro.upb.traveler.data.IosDatabaseDriverFactory
import ro.upb.traveler.location.createLocationTracker
import ro.upb.traveler.location.IosLocationTracker
import ro.upb.traveler.map.MapPlatform
import ro.upb.traveler.privacy.PlatformFileSaver

/** One sign-in for the whole process, so that it survives the recreation of the view controller. */
private val authManager by lazy {
    createAuthManager(
        AuthPlatform(
            tokenStore = KeychainTokenStore(),
            connectivity = IosConnectivityMonitor(),
            browser = WebAuthenticationBrowserSession(),
            fileSaver = PlatformFileSaver(),
        ),
    )
}

/** One database and one location tracker for the whole process (CLLocationManager keeps its delegate weakly). */
private val mapPlatform by lazy { MapPlatform(IosDatabaseDriverFactory(), createLocationTracker(IosLocationTracker())) }

/** Called from SwiftUI (iosApp) to get the root view controller of the shared Compose UI. */
fun MainViewController() = ComposeUIViewController { App(authManager, mapPlatform) }
