package ro.upb.traveler

import androidx.compose.ui.window.ComposeUIViewController
import ro.upb.traveler.auth.AuthPlatform
import ro.upb.traveler.auth.IosConnectivityMonitor
import ro.upb.traveler.auth.KeychainTokenStore
import ro.upb.traveler.auth.WebAuthenticationBrowserSession
import ro.upb.traveler.auth.createAuthManager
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

/** Called from SwiftUI (iosApp) to get the root view controller of the shared Compose UI. */
fun MainViewController() = ComposeUIViewController { App(authManager) }
