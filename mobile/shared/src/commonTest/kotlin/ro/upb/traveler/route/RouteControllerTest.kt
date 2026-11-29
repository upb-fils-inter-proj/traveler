@file:OptIn(ExperimentalCoroutinesApi::class)

package ro.upb.traveler.route

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import ro.upb.traveler.api.ApiException
import ro.upb.traveler.api.CurrentRoute
import ro.upb.traveler.api.FeatureUnavailableException
import ro.upb.traveler.api.NetworkException
import ro.upb.traveler.api.RouteDto
import ro.upb.traveler.api.RouteGeneration
import ro.upb.traveler.api.RouteLocationDto
import ro.upb.traveler.api.RouteRequestDto
import ro.upb.traveler.api.RouteStopDto
import ro.upb.traveler.auth.FakeClock
import ro.upb.traveler.location.UserLocation
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val EXPIRES = "2026-12-02T00:00:00+02:00"

private fun dto(id: String = "r1", minutes: Int = 60, claimed: Set<String> = emptySet(), ids: List<String> = listOf("a", "b", "c")) =
    RouteDto(
        id = id,
        durationMinutes = minutes,
        totalMinutes = 50,
        expiresAt = EXPIRES,
        stopsLeft = ids.count { it !in claimed },
        stops = ids.mapIndexed { i, a -> RouteStopDto(a, i + 1, 10 * (i + 1), RouteLocationDto(45.0 + i / 100.0, 25.0), "Stop $a", a in claimed) },
    )

/** A backend that answers from a script and records the calls. [gate] holds the answers back until completed. */
private class FakeBackend : RouteBackend {
    val generated = mutableListOf<Pair<RouteRequestDto, String>>()
    var generateAnswer: () -> RouteGeneration = { RouteGeneration.Created(dto()) }
    var currentAnswer: () -> CurrentRoute = { CurrentRoute.None }
    var currentCalls = 0
    var dismissCalls = 0
    var dismissFails = false
    var gate: CompletableDeferred<Unit>? = null

    override suspend fun generate(request: RouteRequestDto, lang: String): RouteGeneration {
        generated += request to lang
        val held = gate
        val answer = generateAnswer()
        held?.await()
        return answer
    }

    override suspend fun current(lang: String): CurrentRoute {
        currentCalls++
        return currentAnswer()
    }

    override suspend fun dismiss() {
        dismissCalls++
        if (dismissFails) throw NetworkException(Exception("offline"))
    }
}

private class FakePersistence : RoutePersistence {
    var user: String? = null
    var route: ActiveRoute? = null
    var clears = 0

    override fun save(userId: String, route: ActiveRoute) {
        user = userId
        this.route = route
    }

    override fun load(userId: String, nowMillis: Long): ActiveRoute? {
        val stored = route ?: return null
        if (user != userId || stored.isExpired(nowMillis)) {
            clear()
            return null
        }
        return stored
    }

    override fun markClaimed(attractionId: String) {
        route = route?.withClaimed(attractionId)
    }

    override fun clear() {
        clears++
        route = null
    }
}

/** The duration choice, refresh and dismiss state machine, the stops left after claims, the restore and the completion. */
class RouteControllerTest {
    private val clock = FakeClock(now = 1_796_000_000_000L)
    private val backend = FakeBackend()
    private val store = FakePersistence()
    private var fix: UserLocation? = UserLocation(45.0, 25.0, 5f, 0)

    private fun TestScope.controller(scope: CoroutineScope = this, language: String = "ro") =
        RouteController(scope, backend, store, "user", clock, { fix }, { language })

    @Test
    fun theDefaultDurationIsSixtyMinutesAndNothingIsShown() = runTest {
        val state = controller().state.value
        assertEquals(RouteDuration.Hour, state.duration)
        assertNull(state.route)
        assertFalse(state.panelOpen)
    }

    @Test
    fun theRouteButtonMakesARouteForSixtyMinutesFromTheLatestFix() = runTest {
        val c = controller(language = "en")
        c.start()
        assertTrue(c.state.value.loading)
        assertTrue(c.state.value.panelOpen)
        runCurrent()

        val (request, lang) = backend.generated.single()
        assertEquals(RouteRequestDto(45.0, 25.0, 60), request)
        assertEquals("en", lang)
        val state = c.state.value
        assertFalse(state.loading)
        assertEquals(listOf("a", "b", "c"), state.route!!.stops.map { it.attractionId })
        assertEquals(3, state.route.stopsLeft)
        // It is stored at once, so it survives a restart.
        assertEquals("r1", store.route!!.id)
    }

    @Test
    fun aSwitchedOffRouteServiceIsTheUnavailableProblemAndTheRouteOnScreenStays() = runTest {
        val c = controller()
        c.start()
        runCurrent()
        val shown = c.state.value.route
        assertNotNull(shown)
        // The routes are off: the route on screen stays, with its actions disabled.
        assertEquals(ro.upb.traveler.ui.RouteEntry.FrozenPanel, ro.upb.traveler.ui.routeEntry(false, c.state.value))
        assertEquals(ro.upb.traveler.ui.RouteEntry.Panel, ro.upb.traveler.ui.routeEntry(true, c.state.value))

        backend.generateAnswer = { throw FeatureUnavailableException("routes", 30) }
        c.refresh()
        runCurrent()
        assertEquals(RouteProblem.Unavailable, c.state.value.problem)
        assertEquals(shown, c.state.value.route)
    }

    @Test
    fun withoutAFixNothingIsSent() = runTest {
        fix = null
        val c = controller()
        c.start()
        runCurrent()
        assertTrue(backend.generated.isEmpty())
        assertEquals(RouteProblem.NoLocation, c.state.value.problem)
        assertFalse(c.state.value.loading)
        assertTrue(c.state.value.panelOpen)
    }

    @Test
    fun changingTheDurationMakesANewRouteForIt() = runTest {
        val c = controller()
        c.start()
        runCurrent()
        backend.generateAnswer = { RouteGeneration.Created(dto("r2", 120, ids = listOf("x", "y"))) }

        c.selectDuration(RouteDuration.TwoHours)
        assertTrue(c.state.value.loading)
        runCurrent()

        assertEquals(120, backend.generated.last().first.durationMinutes)
        assertEquals("r2", c.state.value.route!!.id)
        assertEquals(RouteDuration.TwoHours, c.state.value.duration)
        assertEquals("r2", store.route!!.id)
    }

    @Test
    fun theSameDurationAgainChangesNothing() = runTest {
        val c = controller()
        c.start()
        runCurrent()
        c.selectDuration(RouteDuration.Hour)
        runCurrent()
        assertEquals(1, backend.generated.size)
    }

    @Test
    fun choosingADurationBeforeTheButtonOnlyRemembersIt() = runTest {
        val c = controller()
        c.selectDuration(RouteDuration.HalfHour)
        runCurrent()
        assertTrue(backend.generated.isEmpty())
        c.start()
        runCurrent()
        assertEquals(30, backend.generated.single().first.durationMinutes)
    }

    @Test
    fun refreshMakesAnotherRouteWithTheNewPosition() = runTest {
        val c = controller()
        c.start()
        runCurrent()
        fix = UserLocation(45.5, 25.5, 5f, 0)
        backend.generateAnswer = { RouteGeneration.Created(dto("r2", ids = listOf("d", "e"))) }

        c.refresh()
        runCurrent()

        assertEquals(RouteRequestDto(45.5, 25.5, 60), backend.generated.last().first)
        assertEquals(listOf("d", "e"), c.state.value.route!!.stops.map { it.attractionId })
    }

    @Test
    fun refreshWithoutAnOpenPanelDoesNothing() = runTest {
        val c = controller()
        c.refresh()
        runCurrent()
        assertTrue(backend.generated.isEmpty())
    }

    @Test
    fun theNewestRequestWins() = runTest {
        val c = controller()
        backend.gate = CompletableDeferred()
        backend.generateAnswer = { RouteGeneration.Created(dto("old")) }
        c.start()
        runCurrent()
        // The user changes the duration while the first answer is still on its way.
        backend.generateAnswer = { RouteGeneration.Created(dto("new", 30)) }
        backend.gate = null
        c.selectDuration(RouteDuration.HalfHour)
        runCurrent()
        assertEquals("new", c.state.value.route!!.id)
        assertEquals("new", store.route!!.id)
    }

    @Test
    fun nothingInReachClearsTheRouteAndSaysWhy() = runTest {
        val c = controller()
        c.start()
        runCurrent()
        backend.generateAnswer = { RouteGeneration.NothingInReach("NO_ATTRACTIONS_IN_REACH") }

        c.refresh()
        runCurrent()

        val state = c.state.value
        assertNull(state.route)
        assertTrue(state.nothingInReach)
        assertTrue(state.panelOpen)
        // The backend ended the old route as well.
        assertNull(store.route)

        c.closePanel()
        assertFalse(c.state.value.panelOpen)
        assertFalse(c.state.value.nothingInReach)
    }

    @Test
    fun aFailureKeepsTheRouteOnScreenAndShowsTheProblem() = runTest {
        val c = controller()
        c.start()
        runCurrent()
        val problems = listOf(
            NetworkException(Exception("x")) to RouteProblem.Network,
            ApiException(503) to RouteProblem.Unavailable,
            ApiException(400) to RouteProblem.Unexpected,
        )
        for ((error, expected) in problems) {
            backend.generateAnswer = { throw error }
            c.refresh()
            runCurrent()
            assertEquals(expected, c.state.value.problem)
            assertFalse(c.state.value.loading)
            assertEquals("r1", c.state.value.route!!.id)
        }
        // A later success clears the problem.
        backend.generateAnswer = { RouteGeneration.Created(dto("r9")) }
        c.refresh()
        runCurrent()
        assertNull(c.state.value.problem)
        assertEquals("r9", c.state.value.route!!.id)
    }

    @Test
    fun anAnswerWithoutAnExpiryIsAProblemNotARoute() = runTest {
        val c = controller()
        backend.generateAnswer = { RouteGeneration.Created(dto().copy(expiresAt = null)) }
        c.start()
        runCurrent()
        assertNull(c.state.value.route)
        assertEquals(RouteProblem.Unexpected, c.state.value.problem)
    }

    @Test
    fun dismissClearsTheRouteAtOnceAndTellsTheBackendAfterwards() = runTest {
        val c = controller()
        c.start()
        runCurrent()

        c.dismiss()

        // Before any coroutine has run: gone from the screen and from the database, no dialog.
        val state = c.state.value
        assertNull(state.route)
        assertFalse(state.panelOpen)
        assertNull(store.route)
        assertEquals(0, backend.dismissCalls)
        runCurrent()
        assertEquals(1, backend.dismissCalls)
    }

    @Test
    fun aFailedDismissIsRepeatedBeforeTheNextSyncSoTheRouteDoesNotComeBack() = runTest {
        val c = controller()
        c.start()
        runCurrent()
        backend.dismissFails = true
        backend.currentAnswer = { CurrentRoute.Active(dto()) }

        c.dismiss()
        runCurrent()
        c.sync()
        // Still offline: the route that the backend would still return is not taken over.
        assertNull(c.state.value.route)
        assertEquals(0, backend.currentCalls)

        backend.dismissFails = false
        backend.currentAnswer = { CurrentRoute.None }
        c.sync()
        assertEquals(1, backend.currentCalls)
        assertNull(c.state.value.route)
    }

    @Test
    fun aDismissWhileLoadingDropsTheAnswer() = runTest {
        val c = controller()
        backend.gate = CompletableDeferred()
        c.start()
        runCurrent()
        c.dismiss()
        backend.gate!!.complete(Unit)
        runCurrent()
        assertNull(c.state.value.route)
        assertFalse(c.state.value.loading)
        assertNull(store.route)
    }

    @Test
    fun aClaimOfAStopLowersTheStopsLeftAndReadsTheRouteAgain() = runTest {
        val c = controller()
        c.start()
        runCurrent()
        backend.currentAnswer = { CurrentRoute.Active(dto(claimed = setOf("b"))) }

        c.onClaimed("b")
        // At once, from the local state.
        assertEquals(2, c.state.value.route!!.stopsLeft)
        assertEquals(2, store.route!!.stopsLeft)
        runCurrent()
        assertEquals(1, backend.currentCalls)
        assertEquals(2, c.state.value.route!!.stopsLeft)
        // The stops and their pinned points are the ones of the route.
        assertEquals(listOf(10, 20, 30), c.state.value.route!!.stops.map { it.pinnedPoints })
    }

    @Test
    fun aClaimOffTheRouteKeepsTheRouteAsItIs() = runTest {
        val c = controller()
        c.start()
        runCurrent()
        val before = c.state.value.route
        backend.currentAnswer = { CurrentRoute.Active(dto()) }

        c.onClaimed("somewhere-else")
        runCurrent()

        assertEquals(before, c.state.value.route)
        assertEquals(3, c.state.value.route!!.stopsLeft)
        assertNull(c.state.value.completion)
    }

    @Test
    fun stopsCanBeClaimedInAnyOrder() = runTest {
        val c = controller()
        c.start()
        runCurrent()
        for ((i, id) in listOf("c", "a").withIndex()) {
            backend.currentAnswer = { CurrentRoute.Active(dto(claimed = setOf("c", "a").take(i + 1).toSet())) }
            c.onClaimed(id)
            runCurrent()
            assertEquals(2 - i, c.state.value.route!!.stopsLeft)
        }
    }

    @Test
    fun aClaimWithoutARouteChangesNothing() = runTest {
        val c = controller()
        c.onClaimed("a")
        runCurrent()
        assertEquals(RouteUiState(), c.state.value)
        assertEquals(0, backend.currentCalls)
    }

    @Test
    fun theLastStopShowsTheCompletionWithTheBonusAndClearsTheRoute() = runTest {
        val c = controller()
        c.start()
        runCurrent()

        c.onClaimed("c", routeCompleted = true, bonusPoints = 30)

        val state = c.state.value
        assertEquals(RouteCompletion(30), state.completion)
        assertNull(state.route)
        assertFalse(state.panelOpen)
        assertNull(store.route)
        runCurrent()
        // The route is over: there is nothing to read again.
        assertEquals(0, backend.currentCalls)

        c.dismissCompletion()
        assertNull(c.state.value.completion)
    }

    @Test
    fun aClaimThatIsNotTheLastOneShowsNoCompletion() = runTest {
        val c = controller()
        c.start()
        runCurrent()
        c.onClaimed("a", routeCompleted = false, bonusPoints = 0)
        assertNull(c.state.value.completion)
    }

    @Test
    fun theStoredRouteIsRestoredAtOnceAndKeepsItsDuration() = runTest {
        store.save("user", dto("saved", 120, claimed = setOf("a")).toActiveRoute()!!)
        val c = controller()
        val state = c.state.value
        assertEquals("saved", state.route!!.id)
        assertEquals(RouteDuration.TwoHours, state.duration)
        assertTrue(state.panelOpen)
        assertEquals(2, state.route.stopsLeft)
        // No request was needed for that.
        runCurrent()
        assertEquals(0, backend.currentCalls)
    }

    @Test
    fun anExpiredStoredRouteIsDropped() = runTest {
        store.save("user", dto("old").toActiveRoute()!!)
        clock.now = store.route!!.expiresAtMillis
        val c = controller()
        assertNull(c.state.value.route)
        assertNull(store.route)
    }

    @Test
    fun aRouteOfAnotherUserIsNotRestored() = runTest {
        store.save("somebody-else", dto("theirs").toActiveRoute()!!)
        assertNull(controller().state.value.route)
    }

    @Test
    fun syncTakesOverTheRouteOfTheBackend() = runTest {
        store.save("user", dto("saved", claimed = emptySet()).toActiveRoute()!!)
        val c = controller()
        backend.currentAnswer = { CurrentRoute.Active(dto("saved", claimed = setOf("a", "b"))) }
        c.sync()
        assertEquals(1, c.state.value.route!!.stopsLeft)
        assertEquals(1, store.route!!.stopsLeft)
    }

    @Test
    fun syncFindsARouteMadeOnAnotherPhone() = runTest {
        val c = controller()
        backend.currentAnswer = { CurrentRoute.Active(dto("elsewhere", 30)) }
        c.sync()
        val state = c.state.value
        assertEquals("elsewhere", state.route!!.id)
        assertEquals(RouteDuration.HalfHour, state.duration)
        assertTrue(state.panelOpen)
    }

    @Test
    fun noRouteAtTheBackendDropsTheStoredOne() = runTest {
        store.save("user", dto("saved").toActiveRoute()!!)
        val c = controller()
        backend.currentAnswer = { CurrentRoute.None }
        c.sync()
        assertNull(c.state.value.route)
        assertNull(store.route)
        assertFalse(c.state.value.panelOpen)
    }

    @Test
    fun syncKeepsTheLocalRouteWhenTheBackendCannotBeReached() = runTest {
        store.save("user", dto("saved").toActiveRoute()!!)
        val c = controller()
        backend.currentAnswer = { throw NetworkException(Exception("offline")) }
        c.sync()
        assertNotNull(c.state.value.route)
        assertNotNull(store.route)
    }

    @Test
    fun syncDoesNotBringBackAnExpiredRoute() = runTest {
        val c = controller()
        backend.currentAnswer = { CurrentRoute.Active(dto("late")) }
        clock.now = 1_796_162_400_000L
        c.sync()
        assertNull(c.state.value.route)
    }

    @Test
    fun theRouteExpiresWhenItsTimeComes() = runTest {
        store.save("user", dto("saved").toActiveRoute()!!)
        val c = controller()
        assertEquals(162_400_000L, c.millisToExpiry())
        assertFalse(c.dropIfExpired())
        clock.now += 162_400_000L
        assertEquals(0L, c.millisToExpiry())
        assertTrue(c.dropIfExpired())
        assertNull(c.state.value.route)
        assertNull(store.route)
        assertNull(c.millisToExpiry())
    }

    @Test
    fun clearForgetsEverythingAtSignOut() = runTest {
        val c = controller()
        c.start()
        runCurrent()
        c.onClaimed("c", routeCompleted = true, bonusPoints = 5)
        c.clear()
        assertEquals(RouteUiState(), c.state.value)
        assertNull(store.route)
    }
}
