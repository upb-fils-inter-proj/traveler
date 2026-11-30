@file:OptIn(ExperimentalCoroutinesApi::class)

package ro.upb.traveler.alerts

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import ro.upb.traveler.api.AlertDto
import ro.upb.traveler.features.FeatureBackend
import ro.upb.traveler.features.FeatureFlags
import ro.upb.traveler.features.FeatureKey
import ro.upb.traveler.features.FakeFeatureBackend
import ro.upb.traveler.features.featuresDto
import ro.upb.traveler.features.fakeClock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** While the alerts feature is off the poll pauses and the warnings are not shown; it starts again by itself. */
class AlertPauseTest {
    private val backend = FakeAlertBackend()
    private val features = FakeFeatureBackend()
    private val route = MutableStateFlow<String?>("r1")
    private val center = AlertCenter(sync = {}, refreshRoute = {})

    private fun TestScope.flags() = FeatureFlags(backgroundScope, features as FeatureBackend, fakeClock())

    private fun TestScope.poller(flags: FeatureFlags) = AlertPoller(
        backend = backend,
        cursor = MemoryCursor(),
        userId = "u1",
        center = center,
        // The same wiring as MapModule.
        routeKey = combine(route, flags.enabledFlow(FeatureKey.Alerts)) { id, on -> id.takeIf { on } },
        enabled = { flags.isEnabled(FeatureKey.Alerts) },
    )

    private fun TestScope.elapse(ms: Long) {
        advanceTimeBy(ms)
        runCurrent()
    }

    @Test
    fun thePollPausesWhileTheFeatureIsOffAndResumesWhenItIsBack() = runTest {
        val flags = flags()
        backgroundScope.launch { poller(flags).run() }
        runCurrent()
        assertEquals(1, backend.sinceSeen.size)
        elapse(15_000)
        assertEquals(2, backend.sinceSeen.size)

        // A 503 of the alerts call switches the feature off: no further poll.
        flags.featureUnavailable("alerts", 60)
        runCurrent()
        val before = backend.sinceSeen.size
        elapse(45_000)
        assertEquals(before, backend.sinceSeen.size)

        // The wait is over: one poll is tried at once and the timer goes on.
        elapse(15_000)
        assertEquals(before + 1, backend.sinceSeen.size)
        elapse(15_000)
        assertEquals(before + 2, backend.sinceSeen.size)
    }

    @Test
    fun aFlagOfTheBackendPausesItToo() = runTest {
        val flags = flags()
        features.answer = { featuresDto("alerts" to "unavailable") }
        backgroundScope.launch { poller(flags).run() }
        runCurrent()
        assertEquals(1, backend.sinceSeen.size)
        flags.refresh()
        runCurrent()
        elapse(120_000)
        assertEquals(1, backend.sinceSeen.size)

        features.answer = { featuresDto() }
        flags.refresh()
        runCurrent()
        assertEquals(2, backend.sinceSeen.size)
    }

    @Test
    fun aPushMessageFindsThePollPaused() = runTest {
        val flags = flags()
        val poller = poller(flags)
        flags.featureUnavailable("alerts", 60)
        assertEquals(PollOutcome.Paused, poller.pollOnce())
        assertEquals(0, backend.sinceSeen.size)
    }

    @Test
    fun nothingIsShownWhileTheFeatureIsOff() = runTest {
        // The banners read the access of the alerts feature: the received warning stays in the center and comes back with it.
        val flags = flags()
        center.accept(listOf(AlertDto("a", "Peleș", "Drum închis", 150, null, "2026-11-29T10:00:00Z", 0)))
        assertEquals(1, center.pending.value.size)
        flags.featureUnavailable("alerts", 30)
        assertTrue(!flags.entryPoints().alerts)
        assertEquals(1, center.pending.value.size)
    }
}
