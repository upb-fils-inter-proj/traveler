package ro.upb.traveler.push

import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * [PushRegistrar] on Firebase Cloud Messaging. [currentToken] reads the token of the phone; [start] listens to the
 * refreshes that [TravelerMessagingService.onNewToken] reports through [FcmTokens].
 */
class FcmPushRegistrar : PushRegistrar {
    override val platform: String = "android"

    override fun start(onToken: (String) -> Unit) {
        FcmTokens.listener = onToken
    }

    override fun stop() {
        FcmTokens.listener = null
    }

    override suspend fun currentToken(): String? = suspendCancellableCoroutine { continuation ->
        // No token yet (no network, Google Play services missing or too old): null, the next sync tries again.
        FirebaseMessaging.getInstance().token.addOnCompleteListener { task ->
            if (continuation.isActive) continuation.resume(if (task.isSuccessful) task.result?.takeIf { it.isNotBlank() } else null)
        }
    }
}

/** Hands the refreshed tokens of the messaging service to the registrar of the running app, if there is one. */
object FcmTokens {
    @Volatile
    var listener: ((String) -> Unit)? = null

    fun onNewToken(token: String) {
        listener?.invoke(token)
    }
}
