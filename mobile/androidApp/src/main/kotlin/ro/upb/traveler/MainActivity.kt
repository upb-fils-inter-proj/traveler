package ro.upb.traveler

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge

class MainActivity : ComponentActivity() {
    private val app get() = application as TravelerApplication

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        app.browserSession.attach(this)
        app.locationSource.attach(this)
        app.fileSaver.attach(this)
        app.notificationPermission.attach(this)
        setContent { App(app.authManager, app.mapPlatform) }
    }

    /** The browser redirected to the app (the activity is singleTask, so it receives the intent here). */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        app.browserSession.onRedirect(intent.data)
    }

    override fun onStop() {
        super.onStop()
        app.browserSession.onActivityStopped()
    }

    override fun onResume() {
        super.onResume()
        app.browserSession.onActivityResumed()
        // The user may have changed the location permission in the settings.
        app.locationSource.refreshPermission()
        // Same for the notification permission: a token is registered when it is granted and deleted when it is taken back.
        app.notificationPermission.refresh()
    }

    override fun onDestroy() {
        app.browserSession.detach(this)
        app.locationSource.detach()
        app.fileSaver.detach(this)
        app.notificationPermission.detach()
        super.onDestroy()
    }
}
