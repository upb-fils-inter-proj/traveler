package ro.upb.traveler.push

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import ro.upb.traveler.MainActivity
import ro.upb.traveler.R

/**
 * The notification channel of the danger alerts and the notification the app shows itself. The backend names the same
 * channel in its push (`android.notification.channel_id`), and the manifest makes it the default channel of Firebase, so
 * a notification that the system shows for a background message lands here with high importance.
 */
object SafetyAlerts {
    const val CHANNEL_ID = "safety_alerts"
    private const val NOTIFICATION_ID = 9001

    /** Creates the channel (it is safe to call it again). The name and description follow the language of the phone. */
    fun createChannel(context: Context) {
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.channel_safety_alerts_name),
            NotificationManager.IMPORTANCE_HIGH,
        ).apply { description = context.getString(R.string.channel_safety_alerts_description) }
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    /** A danger notification that opens the app on the map. [title] and [text] come from the message, or fall back to a generic text. */
    fun show(context: Context, title: String?, text: String?, attractionId: String?) {
        createChannel(context)
        val open = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .also { intent -> attractionId?.let { intent.putExtra("attractionId", it) } }
        val pending = PendingIntent.getActivity(context, 0, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_alert)
            .setContentTitle(title?.takeIf { it.isNotBlank() } ?: context.getString(R.string.notification_danger_title))
            .setContentText(text?.takeIf { it.isNotBlank() } ?: context.getString(R.string.notification_danger_text))
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(pending)
            .setAutoCancel(true)
            .build()
        notify(context, notification)
    }

    // Without the permission (Android 13 and later) the notification is dropped by the system, and a revoked permission
    // can also throw: the in-app alert and the poll still work.
    private fun notify(context: Context, notification: Notification) {
        try {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
        } catch (_: SecurityException) {
            // Permission refused.
        }
    }
}
