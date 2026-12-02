package ro.upb.traveler.push

import android.app.ActivityManager
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import ro.upb.traveler.alerts.PushDispatcher

/**
 * Receives the messages of Firebase Cloud Messaging. While the app is in the foreground (and for a data-only message
 * in the background) [onMessageReceived] runs: the data goes to [PushDispatcher], which shows the red warning in the
 * app, and a data-only danger message gets a notification when the app is not on screen. A message with a
 * notification that arrives in the background is shown by the system, in the channel the backend names, without
 * calling this service.
 */
class TravelerMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        FcmTokens.onNewToken(token)
    }

    override fun onMessageReceived(message: RemoteMessage) {
        val data = message.data
        PushDispatcher.dispatch(data)
        if (needsOwnNotification(data, hasSystemNotification = message.notification != null, appInForeground = inForeground())) {
            SafetyAlerts.show(this, data["title"], data["body"], data["attractionId"])
        }
    }

    private fun inForeground(): Boolean {
        val state = ActivityManager.RunningAppProcessInfo()
        ActivityManager.getMyMemoryState(state)
        return state.importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
    }
}
