package ro.upb.traveler.push

import ro.upb.traveler.alerts.PUSH_TYPE_DANGER

/**
 * Whether the app has to show the notification of a push message itself. The backend sends a message with a
 * notification, which the system shows (and the service never sees) while the app is in the background. The app only
 * shows one for a danger message that has none (a data-only message), and only when the app is not in the foreground:
 * in the foreground the red warning of the app is the alert.
 */
fun needsOwnNotification(data: Map<String, String>, hasSystemNotification: Boolean, appInForeground: Boolean): Boolean =
    data["type"] == PUSH_TYPE_DANGER && !hasSystemNotification && !appInForeground
