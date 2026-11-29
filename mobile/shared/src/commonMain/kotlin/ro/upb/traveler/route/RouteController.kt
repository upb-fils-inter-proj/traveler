package ro.upb.traveler.route

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import ro.upb.traveler.api.ApiException
import ro.upb.traveler.api.CurrentRoute
import ro.upb.traveler.api.FeatureUnavailableException
import ro.upb.traveler.api.NetworkException
import ro.upb.traveler.api.RouteGeneration
import ro.upb.traveler.api.RouteRequestDto
import ro.upb.traveler.auth.EpochClock
import ro.upb.traveler.auth.OidcException
import ro.upb.traveler.auth.SessionExpiredException
import ro.upb.traveler.location.UserLocation

/** Why a route could not be made or refreshed. The route that was on screen (if any) stays. */
enum class RouteProblem {
    /** The phone has no position yet: nothing was sent. */
    NoLocation,

    /** No answer from the backend. */
    Network,

    /** The route service is switched off or failing (HTTP 503 and other server errors). */
    Unavailable,

    /** Any other answer. */
    Unexpected,
}

/** The route was completed: [bonusPoints] is the bonus of 50% that was added to the balance. */
data class RouteCompletion(val bonusPoints: Int)

/**
 * What the route controls show. [route] is the active route (null when there is none). The panel with the duration
 * choice is open ([panelOpen]) while a route is active, while one is being made, and while the answer "nothing in reach"
 * or a [problem] is shown.
 */
data class RouteUiState(
    val duration: RouteDuration = RouteDuration.Default,
    val route: ActiveRoute? = null,
    val panelOpen: Boolean = false,
    val loading: Boolean = false,
    val nothingInReach: Boolean = false,
    val problem: RouteProblem? = null,
    val completion: RouteCompletion? = null,
)

/**
 * The state machine of the recommended route and the owner of the active route on the phone.
 *
 * - [start] (the route button) opens the panel and makes a route for the chosen duration (60 minutes at first) from the
 *   latest position. [selectDuration] and [refresh] make a new one; the newest request wins. The route is drawn from
 *   [state] as soon as the answer is in, so the time to draw is only the time of the backend.
 * - [dismiss] clears the route at once, with no question; the backend is told afterwards. If that call fails, it is
 *   repeated before the next [sync].
 * - [onClaimed] is called after every check-in (on the route or not): the stop is marked claimed here (database and
 *   [state]), and the route is read again from the backend. When the answer says that the route is completed, the route
 *   is cleared and [RouteUiState.completion] is set. The stops and their pinned points are never changed by the app.
 * - The route is restored from [store] when the controller is made, and [sync] asks the backend for the current one.
 *   A route past its `expiresAt` is dropped, by every call and by [dropIfExpired]. [clear] is for sign-out.
 *
 * Call it from the main thread.
 */
class RouteController(
    private val scope: CoroutineScope,
    private val backend: RouteBackend,
    private val store: RoutePersistence,
    private val userId: String,
    private val clock: EpochClock,
    private val location: () -> UserLocation?,
    private val language: () -> String,
) {
    private val mutable: MutableStateFlow<RouteUiState>
    private var generation: Job? = null

    /** Counts the requests that make or end a route: only the newest one may change the state with its answer. */
    private var generationTicket = 0

    /** Counts every change of the route that the phone makes itself, so that an older read of the backend is ignored. */
    private var changes = 0
    private var dismissPending = false

    init {
        val saved = store.load(userId, clock.nowMillis())
        mutable = MutableStateFlow(
            RouteUiState(
                duration = saved?.let { RouteDuration.fromMinutes(it.durationMinutes) } ?: RouteDuration.Default,
                route = saved,
                panelOpen = saved != null,
            ),
        )
    }

    val state: StateFlow<RouteUiState> = mutable.asStateFlow()

    /** The route button: opens the panel and makes a route for the chosen duration. */
    fun start() {
        mutable.update { it.copy(panelOpen = true) }
        generate()
    }

    /** The duration chips. The same duration of the route on screen changes nothing; any other one makes a new route. */
    fun selectDuration(duration: RouteDuration) {
        val before = mutable.value
        mutable.update { it.copy(duration = duration) }
        if (!before.panelOpen) return
        if (duration == before.duration && before.route != null && before.problem == null) return
        generate()
    }

    /** The refresh button: a new route for the same duration and the position of now. */
    fun refresh() {
        if (mutable.value.panelOpen) generate()
    }

    /** Closes the panel when it only shows "nothing in reach" or a problem (there is no route to keep). */
    fun closePanel() {
        if (mutable.value.route != null) return
        generation?.cancel()
        generationTicket++
        mutable.update { it.copy(panelOpen = false, loading = false, nothingInReach = false, problem = null) }
    }

    /** The dismiss button: the route is gone at once. No confirmation, no penalty. */
    fun dismiss() {
        generation?.cancel()
        generationTicket++
        changes++
        store.clear()
        mutable.update { it.copy(route = null, panelOpen = false, loading = false, nothingInReach = false, problem = null) }
        scope.launch { endOnBackend() }
    }

    /** The completion dialog was closed. */
    fun dismissCompletion() {
        mutable.update { it.copy(completion = null) }
    }

    /**
     * A check-in was recorded for [attractionId] (or it was already claimed). [routeCompleted] and [bonusPoints] are
     * from the answer of `POST /claims`.
     */
    fun onClaimed(attractionId: String, routeCompleted: Boolean = false, bonusPoints: Int = 0) {
        changes++
        store.markClaimed(attractionId)
        if (routeCompleted) {
            store.clear()
            mutable.update {
                it.copy(route = null, panelOpen = false, nothingInReach = false, problem = null, completion = RouteCompletion(bonusPoints))
            }
            return
        }
        if (mutable.value.route == null) return
        mutable.update { it.copy(route = it.route?.withClaimed(attractionId)) }
        // The backend knows the claim now: read the route again (it also brings a stop that a danger flag completed).
        scope.launch { sync() }
    }

    /**
     * Reads `GET /routes/current` and takes it over: the route of the backend replaces the local one, and 204 drops it
     * (it was completed, dismissed or expired). When the backend cannot be reached the local route stays.
     */
    suspend fun sync() {
        if (dropIfExpired()) return
        if (!endPendingDismiss()) return
        val seen = changes
        val answer = try {
            backend.current(language())
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return
        }
        if (seen != changes) return
        when (answer) {
            is CurrentRoute.Active -> {
                val route = answer.route.toActiveRoute() ?: return
                if (route.isExpired(clock.nowMillis())) return
                store.save(userId, route)
                mutable.update {
                    it.copy(
                        route = route,
                        duration = RouteDuration.fromMinutes(route.durationMinutes) ?: it.duration,
                        panelOpen = true,
                        nothingInReach = false,
                        problem = null,
                    )
                }
            }
            CurrentRoute.None -> if (mutable.value.route != null) {
                store.clear()
                mutable.update { it.copy(route = null, panelOpen = false) }
            }
        }
    }

    /** Drops the route when it is past its `expiresAt`. True when it did. */
    fun dropIfExpired(): Boolean {
        val route = mutable.value.route ?: return false
        if (!route.isExpired(clock.nowMillis())) return false
        store.clear()
        mutable.update { it.copy(route = null, panelOpen = false, nothingInReach = false, problem = null) }
        return true
    }

    /** Milliseconds until the route expires, or null without a route. For the timer that calls [dropIfExpired]. */
    fun millisToExpiry(): Long? = mutable.value.route?.let { (it.expiresAtMillis - clock.nowMillis()).coerceAtLeast(0) }

    /** Sign-out: nothing of the route stays on the phone. */
    fun clear() {
        generation?.cancel()
        generationTicket++
        changes++
        dismissPending = false
        store.clear()
        mutable.value = RouteUiState()
    }

    private fun generate() {
        dropIfExpired()
        val fix = location()
        if (fix == null) {
            generation?.cancel()
            generationTicket++
            mutable.update { it.copy(panelOpen = true, loading = false, problem = RouteProblem.NoLocation, nothingInReach = false) }
            return
        }
        generation?.cancel()
        val ticket = ++generationTicket
        changes++
        mutable.update { it.copy(panelOpen = true, loading = true, problem = null, nothingInReach = false) }
        val request = RouteRequestDto(fix.latitude, fix.longitude, mutable.value.duration.minutes)
        generation = scope.launch {
            val answer = try {
                backend.generate(request, language())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (ticket == generationTicket) fail(e)
                return@launch
            }
            if (ticket != generationTicket) return@launch
            changes++
            when (answer) {
                is RouteGeneration.Created -> {
                    val route = answer.route.toActiveRoute()
                    if (route == null) {
                        mutable.update { it.copy(loading = false, problem = RouteProblem.Unexpected) }
                    } else {
                        dismissPending = false
                        store.save(userId, route)
                        mutable.update {
                            it.copy(route = route, loading = false, panelOpen = true, duration = RouteDuration.fromMinutes(route.durationMinutes) ?: it.duration)
                        }
                    }
                }
                is RouteGeneration.NothingInReach -> {
                    // The backend ended the previous route too.
                    dismissPending = false
                    store.clear()
                    mutable.update { it.copy(route = null, loading = false, nothingInReach = true, panelOpen = true) }
                }
            }
        }
    }

    private fun fail(e: Exception) {
        val problem = when (e) {
            is NetworkException, is OidcException -> RouteProblem.Network
            is FeatureUnavailableException -> RouteProblem.Unavailable
            is ApiException -> if (e.status >= 500) RouteProblem.Unavailable else RouteProblem.Unexpected
            // The session ended: the app opens the login screen by itself.
            is SessionExpiredException -> RouteProblem.Network
            else -> RouteProblem.Unexpected
        }
        mutable.update { it.copy(loading = false, problem = problem) }
    }

    private suspend fun endOnBackend() {
        dismissPending = true
        endPendingDismiss()
    }

    /** Repeats a dismissal that did not reach the backend. False while it still does not, so that [sync] does not bring the route back. */
    private suspend fun endPendingDismiss(): Boolean {
        if (!dismissPending) return true
        return try {
            backend.dismiss()
            dismissPending = false
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }
}
