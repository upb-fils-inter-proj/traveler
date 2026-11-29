@file:OptIn(ExperimentalCoroutinesApi::class)

package ro.upb.traveler.location

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import ro.upb.traveler.map.MapFixtures
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DefaultLocationTrackerTest {
    private val here = MapFixtures.northOfPeles(500.0)

    private fun TestScope.tracker(
        source: FakeLocationSource,
        settings: LocationSettings = LocationSettings(),
    ) = DefaultLocationTracker(source, backgroundScope, testClock(), settings)

    @Test
    fun beginsLostAndNothingRunsBeforeStart() = runTest(UnconfinedTestDispatcher()) {
        val source = FakeLocationSource()
        val tracker = tracker(source)
        assertEquals(GpsState.LOST, tracker.gpsState.value)
        assertFalse(tracker.checkInAllowed.value)
        assertNull(tracker.location.value)
        assertFalse(source.running)
    }

    @Test
    fun anAccurateFixIsOkAndAllowsCheckIn() = runTest(UnconfinedTestDispatcher()) {
        val source = FakeLocationSource()
        val tracker = tracker(source)
        tracker.start()
        source.deliver(fix(here, accuracyM = 8f))
        assertEquals(GpsState.OK, tracker.gpsState.value)
        assertTrue(tracker.checkInAllowed.value)
        assertEquals(GpsIssue.None, tracker.gpsIssue.value)
        assertEquals(here.latitude, tracker.location.value?.latitude)
    }

    @Test
    fun accuracyWorseThan50MetresIsWeakAndForbidsCheckIn() = runTest(UnconfinedTestDispatcher()) {
        val source = FakeLocationSource()
        val tracker = tracker(source)
        tracker.start()
        source.deliver(fix(here, accuracyM = 50f))
        assertEquals(GpsState.OK, tracker.gpsState.value, "exactly 50 m is still fine")
        source.deliver(fix(here, accuracyM = 50.5f))
        assertEquals(GpsState.WEAK, tracker.gpsState.value)
        assertFalse(tracker.checkInAllowed.value)
        source.deliver(fix(here, accuracyM = 12f))
        assertEquals(GpsState.OK, tracker.gpsState.value)
        assertTrue(tracker.checkInAllowed.value)
    }

    @Test
    fun noFixForFiveSecondsIsLostAndTheLastPositionStays() = runTest(UnconfinedTestDispatcher()) {
        val source = FakeLocationSource()
        val tracker = tracker(source)
        tracker.start()
        source.deliver(fix(here))
        advance(4_999)
        assertEquals(GpsState.OK, tracker.gpsState.value)
        assertTrue(tracker.checkInAllowed.value)
        advance(1)
        assertEquals(GpsState.LOST, tracker.gpsState.value)
        assertEquals(GpsIssue.Lost, tracker.gpsIssue.value)
        assertFalse(tracker.checkInAllowed.value)
        // Last known position: still there, and it is the same fix.
        assertEquals(here.latitude, tracker.location.value?.latitude)
        assertEquals(here.longitude, tracker.location.value?.longitude)
        advance(60_000)
        assertNotNull(tracker.location.value)
    }

    @Test
    fun everyFixRestartsTheWatchdog() = runTest(UnconfinedTestDispatcher()) {
        val source = FakeLocationSource()
        val tracker = tracker(source)
        tracker.start()
        repeat(20) {
            source.deliver(fix(here))
            advance(2_000)
            assertEquals(GpsState.OK, tracker.gpsState.value, "fix ${it + 1}")
        }
        assertEquals(GpsIssue.None, tracker.gpsIssue.value)
    }

    @Test
    fun aNewFixAfterLostIsOkAgain() = runTest(UnconfinedTestDispatcher()) {
        val source = FakeLocationSource()
        val tracker = tracker(source)
        tracker.start()
        source.deliver(fix(here))
        advance(5_000)
        assertEquals(GpsState.LOST, tracker.gpsState.value)
        source.deliver(fix(here))
        assertEquals(GpsState.OK, tracker.gpsState.value)
        assertEquals(GpsIssue.None, tracker.gpsIssue.value)
        assertTrue(tracker.checkInAllowed.value)
    }

    @Test
    fun withoutAnyFixTheUserIsToldAfterFiveSecondsNotBefore() = runTest(UnconfinedTestDispatcher()) {
        val source = FakeLocationSource()
        val tracker = tracker(source)
        tracker.start()
        assertEquals(GpsIssue.None, tracker.gpsIssue.value, "the first fix may still come")
        advance(4_999)
        assertEquals(GpsIssue.None, tracker.gpsIssue.value)
        advance(1)
        assertEquals(GpsIssue.Lost, tracker.gpsIssue.value)
    }

    @Test
    fun aCachedFixIsShownButIsNotASignal() = runTest(UnconfinedTestDispatcher()) {
        val source = FakeLocationSource()
        val tracker = tracker(source)
        tracker.start()
        source.deliverCached(fix(here, timeMillis = BASE_TIME_MS - 30_000))
        assertEquals(here.latitude, tracker.location.value?.latitude)
        assertEquals(GpsState.LOST, tracker.gpsState.value)
        assertFalse(tracker.checkInAllowed.value)
        // And it never replaces a real position.
        source.deliver(fix(MapFixtures.northOfPeles(10.0)))
        source.deliverCached(fix(here))
        assertEquals(MapFixtures.northOfPeles(10.0).latitude, tracker.location.value?.latitude)
    }

    @Test
    fun waitsForThePermissionAndStopsWhenItIsTakenAway() = runTest(UnconfinedTestDispatcher()) {
        val source = FakeLocationSource(LocationPermission.NotAsked)
        val tracker = tracker(source)
        tracker.start()
        assertFalse(source.running, "no permission, no updates")
        advance(10_000)
        assertEquals(GpsIssue.None, tracker.gpsIssue.value, "a missing permission is not a lost GPS")

        source.permissionFlow.value = LocationPermission.Granted
        assertTrue(source.running)
        source.deliver(fix(here))
        assertTrue(tracker.checkInAllowed.value)

        source.permissionFlow.value = LocationPermission.Denied
        assertFalse(source.running)
        assertFalse(tracker.checkInAllowed.value)
        assertEquals(GpsIssue.None, tracker.gpsIssue.value)
    }

    @Test
    fun theAskedIntervalIsShorterThanTheWatchdogAndHasNoDistanceFilter() = runTest(UnconfinedTestDispatcher()) {
        val source = FakeLocationSource()
        val tracker = tracker(source)
        tracker.start()
        val request = source.requests.single()
        assertEquals(LocationSettings().sampleIntervalMs, request.intervalMs)
        assertTrue(request.intervalMs < LocationSettings().lostAfterMs)
        assertEquals(0f, request.distanceM)
        assertEquals(5_000L, tracker.settings.minIntervalMs)
        assertEquals(10f, tracker.settings.minDistanceM)
    }

    @Test
    fun theSettingsAreConfigurable() = runTest(UnconfinedTestDispatcher()) {
        val source = FakeLocationSource()
        val settings = LocationSettings(lostAfterMs = 3_000, weakAccuracyM = 20f, sampleIntervalMs = 1_000, minIntervalMs = 7_000, minDistanceM = 25f)
        val tracker = tracker(source, settings)
        tracker.start()
        assertEquals(1_000L, source.requests.single().intervalMs)
        source.deliver(fix(here, accuracyM = 25f))
        assertEquals(GpsState.WEAK, tracker.gpsState.value)
        source.deliver(fix(here, accuracyM = 15f))
        advance(2_999)
        assertEquals(GpsState.OK, tracker.gpsState.value)
        advance(1)
        assertEquals(GpsState.LOST, tracker.gpsState.value)
    }

    // The lifecycle: stop in the background, start again on resume.

    @Test
    fun stopStopsThePlatformAndTheWatchdogAndStartRestartsThem() = runTest(UnconfinedTestDispatcher()) {
        val source = FakeLocationSource()
        val tracker = tracker(source)
        tracker.start()
        source.deliver(fix(here))
        tracker.stop()
        assertFalse(source.running)
        assertEquals(1, source.stops)
        assertEquals(GpsState.LOST, tracker.gpsState.value)
        assertFalse(tracker.checkInAllowed.value)
        assertEquals(GpsIssue.None, tracker.gpsIssue.value, "nobody is told about a stopped tracker")
        advance(60_000)
        assertEquals(GpsIssue.None, tracker.gpsIssue.value, "the watchdog does not run in the background")
        assertNotNull(tracker.location.value, "the last position is kept")

        tracker.start()
        assertTrue(source.running)
        assertEquals(2, source.requests.size)
        source.deliver(fix(here))
        assertEquals(GpsState.OK, tracker.gpsState.value)
    }

    @Test
    fun startIsSafeToCallTwice() = runTest(UnconfinedTestDispatcher()) {
        val source = FakeLocationSource()
        val tracker = tracker(source)
        tracker.start()
        tracker.start()
        assertEquals(1, source.requests.size)
    }

    // The accuracy mode: GPS only near an unclaimed attraction or while the scanner is open.

    @Test
    fun startsCheapAndSwitchesToGpsWithin200MetresOfAnAttraction() = runTest(UnconfinedTestDispatcher()) {
        val source = FakeLocationSource()
        val tracker = tracker(source)
        tracker.setPrecisionTargets(listOf(MapFixtures.northOfPeles(0.0)))
        tracker.start()
        assertEquals(AccuracyMode.Balanced, tracker.accuracyMode.value)
        assertEquals(AccuracyMode.Balanced, source.requests.last().mode)

        source.deliver(fix(MapFixtures.northOfPeles(300.0)))
        assertEquals(AccuracyMode.Balanced, tracker.accuracyMode.value)
        source.deliver(fix(MapFixtures.northOfPeles(199.0)))
        assertEquals(AccuracyMode.High, tracker.accuracyMode.value)
        assertEquals(AccuracyMode.High, source.requests.last().mode)
        assertEquals(2, source.requests.size, "the platform is asked again only when the mode changes")
    }

    @Test
    fun staysPreciseUntil250MetresSoItDoesNotFlap() = runTest(UnconfinedTestDispatcher()) {
        val source = FakeLocationSource()
        val tracker = tracker(source)
        tracker.setPrecisionTargets(listOf(MapFixtures.northOfPeles(0.0)))
        tracker.start()
        source.deliver(fix(MapFixtures.northOfPeles(150.0)))
        assertEquals(AccuracyMode.High, tracker.accuracyMode.value)
        source.deliver(fix(MapFixtures.northOfPeles(230.0)))
        assertEquals(AccuracyMode.High, tracker.accuracyMode.value)
        source.deliver(fix(MapFixtures.northOfPeles(260.0)))
        assertEquals(AccuracyMode.Balanced, tracker.accuracyMode.value)
        source.deliver(fix(MapFixtures.northOfPeles(230.0)))
        assertEquals(AccuracyMode.Balanced, tracker.accuracyMode.value, "coming back needs 200 m")
        assertEquals(listOf(AccuracyMode.Balanced, AccuracyMode.High, AccuracyMode.Balanced), source.requests.map { it.mode })
    }

    @Test
    fun theScannerAlwaysNeedsGps() = runTest(UnconfinedTestDispatcher()) {
        val source = FakeLocationSource()
        val tracker = tracker(source)
        tracker.start()
        source.deliver(fix(MapFixtures.northOfPeles(5_000.0)))
        assertEquals(AccuracyMode.Balanced, tracker.accuracyMode.value)
        tracker.setScannerOpen(true)
        assertEquals(AccuracyMode.High, tracker.accuracyMode.value)
        assertEquals(AccuracyMode.High, source.requests.last().mode)
        tracker.setScannerOpen(false)
        assertEquals(AccuracyMode.Balanced, tracker.accuracyMode.value)
    }

    @Test
    fun newTargetsChangeTheModeAtOnce() = runTest(UnconfinedTestDispatcher()) {
        val source = FakeLocationSource()
        val tracker = tracker(source)
        tracker.start()
        source.deliver(fix(MapFixtures.northOfPeles(100.0)))
        assertEquals(AccuracyMode.Balanced, tracker.accuracyMode.value, "no attraction to check in at is known")
        tracker.setPrecisionTargets(listOf(MapFixtures.northOfPeles(0.0)))
        assertEquals(AccuracyMode.High, tracker.accuracyMode.value)
        // The attraction is claimed: it is no target any more, the GPS can rest.
        tracker.setPrecisionTargets(emptyList())
        assertEquals(AccuracyMode.Balanced, tracker.accuracyMode.value)
    }

    @Test
    fun aWeakFixIsOnlyReportedInThePreciseMode() = runTest(UnconfinedTestDispatcher()) {
        val source = FakeLocationSource()
        val tracker = tracker(source)
        tracker.setPrecisionTargets(listOf(MapFixtures.northOfPeles(0.0)))
        tracker.start()
        // Far away, cheap mode: a rough fix is expected and nobody is nagged, but check-in is off all the same.
        source.deliver(fix(MapFixtures.northOfPeles(900.0), accuracyM = 120f))
        assertEquals(GpsState.WEAK, tracker.gpsState.value)
        assertEquals(GpsIssue.None, tracker.gpsIssue.value)
        assertFalse(tracker.checkInAllowed.value)
        // Near an attraction, precise mode: a rough fix is a problem.
        source.deliver(fix(MapFixtures.northOfPeles(100.0), accuracyM = 120f))
        assertEquals(GpsState.WEAK, tracker.gpsState.value)
        assertEquals(GpsIssue.Weak, tracker.gpsIssue.value)
    }

    @Test
    fun aTrackerWithoutGpsMonitoringBehavesAsIfTheGpsWereFine() {
        // A fake that only knows the position (what the other features implement) still compiles and is "OK".
        val fake = object : LocationTracker {
            override val permission = kotlinx.coroutines.flow.MutableStateFlow(LocationPermission.Granted)
            override val location = kotlinx.coroutines.flow.MutableStateFlow<UserLocation?>(null)

            override fun requestPermission() = Unit

            override fun openSettings() = Unit

            override fun start() = Unit

            override fun stop() = Unit
        }
        assertEquals(GpsState.OK, fake.gpsState.value)
        assertTrue(fake.checkInAllowed.value)
        assertEquals(GpsIssue.None, fake.gpsIssue.value)
    }
}
