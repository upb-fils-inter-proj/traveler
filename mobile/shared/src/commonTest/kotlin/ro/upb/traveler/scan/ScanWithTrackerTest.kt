@file:OptIn(ExperimentalCoroutinesApi::class)

package ro.upb.traveler.scan

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import ro.upb.traveler.location.AccuracyMode
import ro.upb.traveler.location.DefaultLocationTracker
import ro.upb.traveler.location.FakeLocationSource
import ro.upb.traveler.location.GpsState
import ro.upb.traveler.location.advance
import ro.upb.traveler.location.fix
import ro.upb.traveler.location.testClock
import ro.upb.traveler.map.GeoPoint
import ro.upb.traveler.map.MapFixtures
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** The scan controller with the real tracker: a code is sent only while the GPS state is OK (US-06). */
class ScanWithTrackerTest {
    private companion object {
        const val PELES_ID = "0f8fad5b-d9cb-469f-a165-70867728950e"
    }

    private val peles = GeoPoint(MapFixtures.PELES_LAT, MapFixtures.PELES_LON)
    private val code = "TRV1.AAAA.AAAA"
    private val sent = mutableListOf<String>()

    private fun TestScope.setup(source: FakeLocationSource): Pair<DefaultLocationTracker, ScanController> {
        val tracker = DefaultLocationTracker(source, backgroundScope, testClock())
        val controller = ScanController(
            scope = this,
            clock = testClock(),
            location = { tracker.location.value },
            lookup = { null },
            claim = { c, _ ->
                sent += c
                CheckInOutcome.Claimed(PELES_ID, 10, 30)
            },
            checkInAllowed = { tracker.checkInAllowed.value },
        )
        return tracker to controller
    }

    @Test
    fun aWeakFixHoldsTheCodeBackAndAGoodFixSendsIt() = runTest(UnconfinedTestDispatcher()) {
        val source = FakeLocationSource()
        val (tracker, controller) = setup(source)
        tracker.start()
        source.deliver(fix(peles, accuracyM = 80f))
        assertEquals(GpsState.WEAK, tracker.gpsState.value)
        controller.onCode(code)
        assertEquals(ScanState.WaitingForLocation(LocationGate.Weak), controller.state.value)
        assertTrue(sent.isEmpty())

        source.deliver(fix(peles, accuracyM = 8f))
        controller.onCode(code)
        assertIs<ScanState.Success>(controller.state.value)
        assertEquals(listOf(code), sent)
    }

    @Test
    fun aLostSignalHoldsTheCodeBackEvenWithAFreshLookingFix() = runTest(UnconfinedTestDispatcher()) {
        val source = FakeLocationSource()
        val (tracker, controller) = setup(source)
        tracker.start()
        source.deliver(fix(peles, accuracyM = 8f))
        advance(5_000) // the watchdog: no fix for 5 s is LOST, though the fix is younger than the 10 s of the gate
        assertEquals(GpsState.LOST, tracker.gpsState.value)
        controller.onCode(code)
        assertEquals(ScanState.WaitingForLocation(LocationGate.NotAllowed), controller.state.value)
        assertTrue(sent.isEmpty())
    }

    @Test
    fun theScannerAsksForThePreciseMode() = runTest(UnconfinedTestDispatcher()) {
        val source = FakeLocationSource()
        val (tracker, _) = setup(source)
        tracker.start()
        source.deliver(fix(MapFixtures.northOfPeles(5_000.0), accuracyM = 8f))
        assertEquals(AccuracyMode.Balanced, tracker.accuracyMode.value)
        tracker.setScannerOpen(true)
        assertEquals(AccuracyMode.High, tracker.accuracyMode.value)
        tracker.setScannerOpen(false)
        assertEquals(AccuracyMode.Balanced, tracker.accuracyMode.value)
    }
}
