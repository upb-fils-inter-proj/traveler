@file:OptIn(ExperimentalCoroutinesApi::class)

package ro.upb.traveler.alerts

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import ro.upb.traveler.api.AlertDto
import ro.upb.traveler.api.AlertsDto
import ro.upb.traveler.api.AlertsResponse
import ro.upb.traveler.api.NetworkException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal fun alert(id: String = "a", at: String = "2026-11-29T10:00:00Z", points: Int = 0, message: String = "Drum închis") =
    AlertDto(id, "Atracția $id", message, 150, null, at, points)

internal class FakeAlertBackend : AlertBackend {
    val sinceSeen = mutableListOf<String?>()
    var answer: () -> AlertsResponse = { AlertsResponse.Alerts(AlertsDto(emptyList(), "T0")) }
    override suspend fun alerts(since: String?): AlertsResponse {
        sinceSeen += since
        return answer()
    }
}

internal class MemoryCursor(var value: String? = null, var user: String = "u1") : AlertCursor {
    var saves = 0
    override fun load(userId: String) = value.takeIf { user == userId }
    override fun save(userId: String, since: String) {
        user = userId
        value = since
        saves++
    }
    override fun clear() {
        value = null
    }
}

class AlertPollerTest {
    private val backend = FakeAlertBackend()
    private val cursor = MemoryCursor()
    private val route = MutableStateFlow<String?>("r1")
    private var syncs = 0
    private var refreshes = 0
    private var noRoute = 0
    private val center = AlertCenter(sync = { syncs++ }, refreshRoute = { refreshes++ })

    private fun poller() = AlertPoller(backend, cursor, "u1", center, route, onNoRoute = { noRoute++ })

    /** Moves the fake clock and runs what is due at its new time. */
    private fun TestScope.elapse(ms: Long) {
        advanceTimeBy(ms)
        runCurrent()
    }

    private fun TestScope.runPoller() = backgroundScope.launch { poller().run() }

    @Test
    fun pollsAtOnceAndThenEvery15Seconds() = runTest {
        runPoller()
        runCurrent()
        assertEquals(1, backend.sinceSeen.size)
        elapse(14_999)
        assertEquals(1, backend.sinceSeen.size)
        elapse(1)
        assertEquals(2, backend.sinceSeen.size)
        elapse(30_000)
        assertEquals(4, backend.sinceSeen.size)
    }

    @Test
    fun pollsOnlyWhileARouteIsActive() = runTest {
        route.value = null
        runPoller()
        elapse(60_000)
        assertEquals(0, backend.sinceSeen.size)

        route.value = "r2"
        runCurrent()
        assertEquals(1, backend.sinceSeen.size)
        elapse(15_000)
        assertEquals(2, backend.sinceSeen.size)

        route.value = null
        runCurrent()
        elapse(60_000)
        assertEquals(2, backend.sinceSeen.size)
    }

    @Test
    fun aNewRouteStartsAFreshLoopWithAPollAtOnce() = runTest {
        runPoller()
        runCurrent()
        elapse(5_000)
        route.value = "r2"
        runCurrent()
        assertEquals(2, backend.sinceSeen.size)
        elapse(15_000)
        assertEquals(3, backend.sinceSeen.size)
    }

    @Test
    fun pollsOnlyInTheForeground() = runTest {
        // The app runs the poller from repeatOnLifecycle(STARTED): going to the background cancels it.
        val job = runPoller()
        runCurrent()
        elapse(15_000)
        assertEquals(2, backend.sinceSeen.size)
        job.cancel()
        elapse(120_000)
        assertEquals(2, backend.sinceSeen.size)
        // Back in the foreground: it asks at once again.
        runPoller()
        runCurrent()
        assertEquals(3, backend.sinceSeen.size)
    }

    @Test
    fun sendsTheLastServerTimeAsSinceAndStoresIt() = runTest {
        backend.answer = { AlertsResponse.Alerts(AlertsDto(emptyList(), "T${backend.sinceSeen.size}")) }
        runPoller()
        runCurrent()
        elapse(30_000)
        assertEquals(listOf(null, "T1", "T2"), backend.sinceSeen)
        assertEquals("T3", cursor.value)
    }

    @Test
    fun theStoredSinceSurvivesARestart() = runTest {
        cursor.value = "2026-11-29T09:00:00Z"
        runPoller()
        runCurrent()
        assertEquals(listOf<String?>("2026-11-29T09:00:00Z"), backend.sinceSeen)
    }

    @Test
    fun theSinceOfAnotherUserIsNotUsed() = runTest {
        cursor.value = "2026-11-29T09:00:00Z"
        cursor.user = "someone-else"
        runCurrent()
        poller().pollOnce()
        assertNull(backend.sinceSeen.single())
    }

    @Test
    fun anErrorKeepsTheSinceAndPollingGoesOn() = runTest {
        cursor.value = "T0"
        backend.answer = { throw NetworkException(Exception("offline")) }
        runPoller()
        runCurrent()
        elapse(15_000)
        assertEquals(listOf<String?>("T0", "T0"), backend.sinceSeen)
        assertEquals("T0", cursor.value)
        assertEquals(0, syncs)
    }

    @Test
    fun newAlertsShowAWarningAndTriggerTheSyncAndTheRouteRefresh() = runTest {
        backend.answer = { AlertsResponse.Alerts(AlertsDto(listOf(alert("a", points = 25)), "T1")) }
        runPoller()
        runCurrent()
        val shown = center.pending.value.single()
        assertEquals("a", shown.attractionId)
        assertEquals("Atracția a", shown.name)
        assertEquals("Drum închis", shown.message)
        assertEquals(25, shown.pointsAwarded)
        assertEquals(1, syncs)
        assertEquals(1, refreshes)
        assertEquals("T1", cursor.value)
    }

    @Test
    fun noAlertsNeitherSyncsNorRefreshes() = runTest {
        runPoller()
        runCurrent()
        assertTrue(center.pending.value.isEmpty())
        assertEquals(0, syncs)
        assertEquals(0, refreshes)
    }

    @Test
    fun theSameAlertIsNotShownTwice() = runTest {
        // The backend repeats the alert (for example the cursor was lost): one warning, one sync.
        backend.answer = { AlertsResponse.Alerts(AlertsDto(listOf(alert("a")), "T")) }
        runPoller()
        runCurrent()
        elapse(45_000)
        assertEquals(4, backend.sinceSeen.size)
        assertEquals(1, center.pending.value.size)
        assertEquals(1, syncs)
        assertEquals(1, refreshes)
    }

    @Test
    fun aDismissedAlertDoesNotComeBack() = runTest {
        backend.answer = { AlertsResponse.Alerts(AlertsDto(listOf(alert("a")), "T")) }
        val p = poller()
        p.pollOnce()
        center.dismiss(center.pending.value.single().key)
        p.pollOnce()
        assertTrue(center.pending.value.isEmpty())
    }

    @Test
    fun anotherFlagOfTheSameAttractionIsANewAlert() = runTest {
        center.accept(listOf(alert("a", at = "2026-11-29T10:00:00Z")))
        assertTrue(center.accept(listOf(alert("a", at = "2026-11-29T11:00:00Z"))))
        assertEquals(2, center.pending.value.size)
    }

    @Test
    fun a204StopsThePollingAndLetsTheAppReadItsRoute() = runTest {
        backend.answer = { AlertsResponse.NoRoute }
        runPoller()
        runCurrent()
        elapse(120_000)
        assertEquals(1, backend.sinceSeen.size)
        assertEquals(1, noRoute)
        assertEquals(0, cursor.saves)

        // A new route starts it again.
        backend.answer = { AlertsResponse.Alerts(AlertsDto(emptyList(), "T")) }
        route.value = "r2"
        runCurrent()
        assertEquals(2, backend.sinceSeen.size)
        elapse(15_000)
        assertEquals(3, backend.sinceSeen.size)
    }

    @Test
    fun failingSyncAndRefreshDoNotBreakThePoll() = runTest {
        val failing = AlertCenter(sync = { throw NetworkException(Exception("x")) }, refreshRoute = { refreshes++ })
        backend.answer = { AlertsResponse.Alerts(AlertsDto(listOf(alert("a")), "T")) }
        val outcome = AlertPoller(backend, cursor, "u1", failing, route).pollOnce()
        assertEquals(PollOutcome.Alerts(fresh = true), outcome)
        assertEquals(1, refreshes)
        assertFalse(failing.pending.value.isEmpty())
    }

    @Test
    fun clearForgetsTheCursorAndTheWarnings() = runTest {
        backend.answer = { AlertsResponse.Alerts(AlertsDto(listOf(alert("a")), "T")) }
        val p = poller()
        p.pollOnce()
        p.clear()
        center.clear()
        assertNull(cursor.value)
        assertTrue(center.pending.value.isEmpty())
        assertTrue(center.accept(listOf(alert("a"))))
    }
}
