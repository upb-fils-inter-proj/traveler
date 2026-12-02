package ro.upb.traveler.alerts

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** The data of a push message, as FCM and APNs deliver it: `{"type": "danger", "attractionId": "..."}`. */
const val PUSH_TYPE_DANGER = "danger"

/**
 * Handles a push message of the backend. A danger message ({type: danger, attractionId}) is treated like a polled alert:
 * the alert is read from the backend at once ([AlertPoller.pollOnce], which shows the warning with the points and syncs),
 * and when the poll brought nothing new (the user has no route, or the poll failed) the catalogue and the route are
 * still refreshed, because the message says that something changed. Other types and messages without an
 * `attractionId` are ignored.
 *
 * The push service of the provider passes the data of each message to [PushDispatcher.dispatch] (on Android when the app
 * is built with a `google-services.json`, see "Push notifications" in the README).
 */
class PushMessageHandler(
    private val poller: AlertPoller,
    private val center: AlertCenter,
) {
    /** True when the message was a danger message that this handler acted on. */
    suspend fun handle(data: Map<String, String>): Boolean {
        if (data["type"] != PUSH_TYPE_DANGER || data["attractionId"].isNullOrBlank()) return false
        val outcome = poller.pollOnce()
        if (outcome != PollOutcome.Alerts(fresh = true)) {
            center.react()
        }
        return true
    }
}

/**
 * Where a push provider hands its messages to. The app attaches the handler of the signed-in user while it is on screen
 * and detaches it afterwards; a message that arrives with nothing attached is dropped ([dispatch] returns false), and the
 * next foreground poll and catalogue sync bring the same information.
 */
object PushDispatcher {
    @kotlin.concurrent.Volatile
    private var target: Pair<PushMessageHandler, CoroutineScope>? = null

    fun attach(handler: PushMessageHandler, scope: CoroutineScope) {
        target = handler to scope
    }

    fun detach(handler: PushMessageHandler) {
        if (target?.first === handler) target = null
    }

    /** Called by the push service with the data of a message. True when a handler took it. */
    fun dispatch(data: Map<String, String>): Boolean {
        val (handler, scope) = target ?: return false
        scope.launch { handler.handle(data) }
        return true
    }
}
