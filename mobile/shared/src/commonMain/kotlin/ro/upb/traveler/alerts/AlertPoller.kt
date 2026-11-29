package ro.upb.traveler.alerts

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import ro.upb.traveler.api.AlertsResponse
import ro.upb.traveler.api.TouristApi

/** During a route the app asks for danger alerts every 15 seconds (US-09). */
const val ALERT_POLL_INTERVAL_MS = 15_000L

/** The alerts call of the tourist backend, as [AlertPoller] uses it (a fake in the tests). */
fun interface AlertBackend {
    suspend fun alerts(since: String?): AlertsResponse
}

fun TouristApi.alertBackend() = AlertBackend { since -> alerts(since) }

/** Keeps the `since` of the next poll (the `serverTime` of the last answer) between runs of the app. One value, of one user. */
interface AlertCursor {
    fun load(userId: String): String?

    fun save(userId: String, since: String)

    fun clear()
}

/** What one poll found. */
sealed interface PollOutcome {
    /** 200. [fresh] is true when at least one alert was new (a warning is on screen now). */
    data class Alerts(val fresh: Boolean) : PollOutcome

    /** 204: no active route. */
    data object NoRoute : PollOutcome

    /** The alerts feature is switched off: nothing was asked. */
    data object Paused : PollOutcome

    /** No answer or an error: the cursor did not move, the next poll asks the same question. */
    data object Failed : PollOutcome
}

/**
 * Polls `GET /routes/current/alerts` while a route is active.
 *
 * - [run] polls at once and then every [ALERT_POLL_INTERVAL_MS] for as long as [routeKey] (the id of the active route,
 *   null without one) is not null; it starts again for a new route and stops when the route is gone. It never ends by
 *   itself: the app cancels it when it goes to the background, so the polling runs only in the foreground.
 * - 204 means that the backend has no route for the user: the loop stops, and [onNoRoute] lets the app read its
 *   own route again (which then clears it).
 * - Each poll sends the stored `since`. The `serverTime` of a good answer is stored after its alerts were handed to
 *   [center]; an error leaves it. Nothing here needs push: a push message only calls [pollOnce] earlier.
 *
 * - While the alerts feature is off ([enabled] is false) nothing is asked: the caller leaves [routeKey] null, which ends the
 *   loop, and a push message finds [pollOnce] paused.
 *
 * [pollOnce] calls never overlap, so a push and the timer cannot ask twice at once.
 */
class AlertPoller(
    private val backend: AlertBackend,
    private val cursor: AlertCursor,
    private val userId: String,
    private val center: AlertCenter,
    private val routeKey: Flow<String?>,
    private val onNoRoute: suspend () -> Unit = {},
    private val enabled: () -> Boolean = { true },
) {
    private val lock = Mutex()

    suspend fun run(intervalMs: Long = ALERT_POLL_INTERVAL_MS) {
        routeKey.distinctUntilChanged().collectLatest { key ->
            if (key == null) return@collectLatest
            while (true) {
                if (pollOnce() == PollOutcome.NoRoute) {
                    onNoRoute()
                    return@collectLatest
                }
                delay(intervalMs)
            }
        }
    }

    suspend fun pollOnce(): PollOutcome = lock.withLock {
        if (!enabled()) return@withLock PollOutcome.Paused
        val answer = try {
            backend.alerts(cursor.load(userId))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return@withLock PollOutcome.Failed
        }
        when (answer) {
            AlertsResponse.NoRoute -> PollOutcome.NoRoute
            is AlertsResponse.Alerts -> {
                val fresh = center.accept(answer.alerts.alerts)
                cursor.save(userId, answer.alerts.serverTime)
                if (fresh) center.react()
                PollOutcome.Alerts(fresh)
            }
        }
    }

    /** Sign-out: the next user starts from nothing. */
    fun clear() = cursor.clear()
}
