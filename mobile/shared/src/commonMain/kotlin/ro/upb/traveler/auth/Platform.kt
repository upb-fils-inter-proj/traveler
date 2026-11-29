package ro.upb.traveler.auth

import ro.upb.traveler.privacy.FileSaver

/** Opens the provider page in the system browser and waits for the redirect. Android: Custom Tabs, iOS: ASWebAuthenticationSession. */
interface BrowserSession {
    /**
     * Shows [authorizationUrl] and returns the URL that the browser was redirected to (it starts with the
     * redirect URI, whose scheme is [redirectScheme]), or null if the user closed the browser.
     */
    suspend fun authorize(authorizationUrl: String, redirectScheme: String): String?
}

/** Tells whether the phone has a working network connection. */
fun interface ConnectivityMonitor {
    /** Android: the active network is validated. iOS: the network path is satisfied. */
    fun isOnline(): Boolean
}

/** The parts of the app that are different on each platform. */
class AuthPlatform(
    val tokenStore: TokenStore,
    val connectivity: ConnectivityMonitor,
    val browser: BrowserSession,
    val fileSaver: FileSaver,
)
