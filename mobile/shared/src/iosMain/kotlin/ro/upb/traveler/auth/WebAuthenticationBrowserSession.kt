package ro.upb.traveler.auth

import kotlinx.coroutines.suspendCancellableCoroutine
import platform.AuthenticationServices.ASPresentationAnchor
import platform.AuthenticationServices.ASWebAuthenticationPresentationContextProvidingProtocol
import platform.AuthenticationServices.ASWebAuthenticationSession
import platform.AuthenticationServices.ASWebAuthenticationSessionErrorCodeCanceledLogin
import platform.Foundation.NSURL
import platform.UIKit.UIApplication
import platform.UIKit.UIWindow
import platform.UIKit.UIWindowScene
import platform.darwin.NSObject
import kotlin.coroutines.resume

/** Shows the provider page with ASWebAuthenticationSession (Safari cookies, system sheet) and returns the redirect URL. */
class WebAuthenticationBrowserSession : BrowserSession {
    private val presentationContext = PresentationContext()
    private var session: ASWebAuthenticationSession? = null

    override suspend fun authorize(authorizationUrl: String, redirectScheme: String): String? =
        suspendCancellableCoroutine { continuation ->
            val url = NSURL.URLWithString(authorizationUrl)
            if (url == null) {
                continuation.resume(null)
                return@suspendCancellableCoroutine
            }
            val created = ASWebAuthenticationSession(
                uRL = url,
                callbackURLScheme = redirectScheme,
                completionHandler = { callbackUrl, error ->
                    session = null
                    if (!continuation.isCompleted) {
                        if (callbackUrl != null) {
                            continuation.resume(callbackUrl.absoluteString)
                        } else if (error?.code == ASWebAuthenticationSessionErrorCodeCanceledLogin) {
                            continuation.resume(null)
                        } else {
                            continuation.resumeWith(Result.failure(IllegalStateException("Web authentication failed: ${error?.localizedDescription}")))
                        }
                    }
                },
            )
            created.presentationContextProvider = presentationContext
            // Shares the cookies of Safari, so that a user who is signed in to the provider does not type the password again.
            created.prefersEphemeralWebBrowserSession = false
            session = created
            continuation.invokeOnCancellation { created.cancel() }
            if (!created.start()) {
                session = null
                continuation.resumeWith(Result.failure(IllegalStateException("The sign-in page could not be started")))
            }
        }

    private class PresentationContext : NSObject(), ASWebAuthenticationPresentationContextProvidingProtocol {
        override fun presentationAnchorForWebAuthenticationSession(session: ASWebAuthenticationSession): ASPresentationAnchor {
            val scenes = UIApplication.sharedApplication.connectedScenes.filterIsInstance<UIWindowScene>()
            val windows = scenes.flatMap { it.windows.filterIsInstance<UIWindow>() }
            return windows.firstOrNull { it.isKeyWindow() } ?: windows.firstOrNull() ?: UIWindow()
        }
    }
}
