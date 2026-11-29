package ro.upb.traveler.auth

import android.app.Activity
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.lang.ref.WeakReference

/**
 * Shows the provider page in a Custom Tab (the user's browser, with its saved logins) and waits for the
 * redirect to the custom scheme. The redirect reaches MainActivity (launchMode singleTask), which closes the
 * tab and passes the URL to [onRedirect]. The activity also reports its lifecycle, so that closing the tab
 * without finishing the login counts as cancelled.
 *
 * One instance lives as long as the process, so a screen rotation during the login keeps the pending request.
 */
class CustomTabsBrowserSession : BrowserSession {
    private var activity: WeakReference<Activity>? = null
    private var pending: CompletableDeferred<String?>? = null
    private var browserShown = false

    /** Called from onCreate of the activity. */
    fun attach(activity: Activity) {
        this.activity = WeakReference(activity)
    }

    /** Called from onDestroy of the activity. */
    fun detach(activity: Activity) {
        if (this.activity?.get() === activity) this.activity = null
    }

    override suspend fun authorize(authorizationUrl: String, redirectScheme: String): String? {
        val deferred = CompletableDeferred<String?>()
        withContext(Dispatchers.Main) {
            val host = activity?.get() ?: error("No activity to show the browser")
            pending?.complete(null)
            pending = deferred
            browserShown = false
            CustomTabsIntent.Builder().build().launchUrl(host, Uri.parse(authorizationUrl))
        }
        try {
            return deferred.await()
        } finally {
            if (pending === deferred) pending = null
        }
    }

    /** The activity received the redirect intent. Returns true if it was the answer to a pending login. */
    fun onRedirect(uri: Uri?): Boolean {
        val deferred = pending ?: return false
        uri ?: return false
        return deferred.complete(uri.toString())
    }

    /** The activity went to the background: the browser is on screen. */
    fun onActivityStopped() {
        if (pending != null) browserShown = true
    }

    /** The activity is back. If the browser was shown and no redirect came, the user closed it. */
    fun onActivityResumed() {
        if (browserShown) {
            browserShown = false
            pending?.complete(null)
        }
    }
}
