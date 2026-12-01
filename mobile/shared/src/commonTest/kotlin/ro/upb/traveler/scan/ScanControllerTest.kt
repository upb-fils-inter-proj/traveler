package ro.upb.traveler.scan

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import ro.upb.traveler.api.ClaimRefusal
import ro.upb.traveler.auth.FakeClock
import ro.upb.traveler.location.UserLocation
import ro.upb.traveler.map.MapFixtures
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ScanControllerTest {
    private val clock = FakeClock()
    private var fix: UserLocation? = fixAt(clock.now - 1_000, 6f)
    private var allowed = true
    private val sent = mutableListOf<Pair<String, UserLocation>>()
    private var outcome: suspend () -> CheckInOutcome = { CheckInOutcome.Claimed(PELES_ID, 10, 30) }
    private val attractions = mapOf(
        PELES_ID to MapFixtures.attraction(PELES_ID).copy(name = "Peleș", dangerMessage = "Pietre"),
    )

    private fun fixAt(time: Long, accuracy: Float?) = UserLocation(MapFixtures.PELES_LAT, MapFixtures.PELES_LON, accuracy, time)

    private val code = "TRV1.AAAA.AAAA"

    private fun TestScope.controller() = ScanController(
        scope = this,
        clock = clock,
        location = { fix },
        lookup = attractions::get,
        claim = { c, f ->
            sent += c to f
            outcome()
        },
        checkInAllowed = { allowed },
    )

    @Test
    fun aGoodFixIsNotEnoughWhileTheTrackerForbidsCheckIn() = runTest {
        allowed = false
        val c = controller()
        assertEquals(LocationGate.NotAllowed, c.gate.value)
        c.onCode(code)
        testScheduler.runCurrent()
        assertEquals(ScanState.WaitingForLocation(LocationGate.NotAllowed), c.state.value)
        assertTrue(sent.isEmpty())
    }

    @Test
    fun theSameCodeIsSentAsSoonAsTheTrackerAllowsCheckIn() = runTest {
        allowed = false
        val c = controller()
        c.onCode(code)
        testScheduler.runCurrent()
        allowed = true
        assertIs<LocationGate.Ready>(c.refreshGate())
        c.onCode(code)
        testScheduler.runCurrent()
        assertIs<ScanState.Success>(c.state.value)
        assertEquals(1, sent.size)
    }

    @Test
    fun dismissingTheWaitLooksForACodeAgain() = runTest {
        allowed = false
        val c = controller()
        c.onCode(code)
        testScheduler.runCurrent()
        c.dismiss()
        assertEquals(ScanState.Idle, c.state.value)
    }

    @Test
    fun aSwitchedOffCheckInIsAnErrorThatCannotBeRetried() = runTest {
        outcome = { CheckInOutcome.FeatureUnavailable }
        val c = controller()
        c.onCode(code)
        testScheduler.runCurrent()
        assertEquals(ScanState.Error(ScanFailure.FeatureUnavailable), c.state.value)
        assertFalse(ScanFailure.FeatureUnavailable.canRetry)
    }

    @Test
    fun startsIdle() = runTest {
        assertEquals(ScanState.Idle, controller().state.value)
    }

    @Test
    fun goesThroughDecodingAndClaimingToSuccess() = runTest {
        val gate = CompletableDeferred<CheckInOutcome>()
        outcome = { gate.await() }
        val c = controller()
        c.onCode(code)
        assertEquals(ScanState.Decoding, c.state.value)
        testScheduler.runCurrent()
        assertEquals(ScanState.Claiming, c.state.value)
        gate.complete(CheckInOutcome.Claimed(PELES_ID, 10, 30))
        testScheduler.runCurrent()
        assertEquals(ScanState.Success(PELES_ID, "Peleș", 10, 30), c.state.value)
        assertEquals(1, sent.size)
        assertEquals(code, sent.single().first)
        assertEquals(fix, sent.single().second)
    }

    @Test
    fun ignoresOtherCodesWhileOneIsRunning() = runTest {
        val gate = CompletableDeferred<CheckInOutcome>()
        outcome = { gate.await() }
        val c = controller()
        c.onCode(code)
        c.onCode("TRV1.BBBB.BBBB") // while decoding
        testScheduler.runCurrent()
        c.onCode("TRV1.CCCC.CCCC") // while claiming
        testScheduler.runCurrent()
        assertEquals(1, sent.size)
        gate.complete(CheckInOutcome.NoConnection)
        testScheduler.runCurrent()
    }

    @Test
    fun ignoresTheSameCodeForAFewSecondsAndThenReadsItAgain() = runTest {
        outcome = { CheckInOutcome.NoConnection }
        val c = controller()
        c.onCode(code)
        testScheduler.runCurrent()
        c.dismiss()
        c.onCode(code)
        testScheduler.runCurrent()
        assertEquals(1, sent.size)

        clock.now += SAME_CODE_IGNORE_MS
        fix = fixAt(clock.now, 6f)
        c.onCode(code)
        testScheduler.runCurrent()
        assertEquals(2, sent.size)
    }

    @Test
    fun aDifferentCodeIsReadAtOnceAfterAnError() = runTest {
        outcome = { CheckInOutcome.Refused(ClaimRefusal.InvalidCode, null) }
        val c = controller()
        c.onCode(code)
        testScheduler.runCurrent()
        assertEquals(ScanState.Error(ScanFailure.InvalidCode), c.state.value)
        c.onCode("TRV1.BBBB.BBBB")
        testScheduler.runCurrent()
        assertEquals(2, sent.size)
    }

    @Test
    fun aSuccessEndsTheScan() = runTest {
        val c = controller()
        c.onCode(code)
        testScheduler.runCurrent()
        clock.now += 60_000
        fix = fixAt(clock.now, 5f)
        c.onCode("TRV1.BBBB.BBBB")
        c.dismiss()
        testScheduler.runCurrent()
        assertIs<ScanState.Success>(c.state.value)
        assertEquals(1, sent.size)
    }

    @Test
    fun noFixDoesNotCallTheServer() = runTest {
        fix = null
        val c = controller()
        c.onCode(code)
        testScheduler.runCurrent()
        assertEquals(ScanState.WaitingForLocation(LocationGate.NoFix), c.state.value)
        assertTrue(sent.isEmpty())
    }

    @Test
    fun aStaleOrWeakFixDoesNotCallTheServer() = runTest {
        val c = controller()
        fix = fixAt(clock.now - 11_000, 5f)
        c.onCode(code)
        testScheduler.runCurrent()
        assertEquals(ScanState.WaitingForLocation(LocationGate.Stale), c.state.value)
        fix = fixAt(clock.now, 80f)
        c.onCode(code)
        testScheduler.runCurrent()
        assertEquals(ScanState.WaitingForLocation(LocationGate.Weak), c.state.value)
        assertTrue(sent.isEmpty())
    }

    @Test
    fun theSameCodeIsSentAsSoonAsTheLocationIsGood() = runTest {
        fix = null
        val c = controller()
        c.onCode(code)
        testScheduler.runCurrent()
        fix = fixAt(clock.now, 5f)
        c.onCode(code)
        testScheduler.runCurrent()
        assertIs<ScanState.Success>(c.state.value)
        assertEquals(1, sent.size)
    }

    @Test
    fun theGateFollowsTheLocation() = runTest {
        val c = controller()
        assertIs<LocationGate.Ready>(c.gate.value)
        clock.now += 11_000
        assertEquals(LocationGate.Stale, c.refreshGate())
        assertEquals(LocationGate.Stale, c.gate.value)
    }

    @Test
    fun aCodeOfAnotherAppIsInvalidWithoutAnyRequest() = runTest {
        fix = null // the answer does not depend on the location
        val c = controller()
        c.onCode("https://example.com")
        testScheduler.runCurrent()
        assertEquals(ScanState.Error(ScanFailure.InvalidCode), c.state.value)
        assertTrue(sent.isEmpty())
    }

    @Test
    fun retrySendsTheSameCodeAgainWithTheLatestFix() = runTest {
        outcome = { CheckInOutcome.NoConnection }
        val c = controller()
        c.onCode(code)
        testScheduler.runCurrent()
        assertEquals(ScanState.Error(ScanFailure.Network), c.state.value)
        assertTrue(ScanFailure.Network.canRetry)

        outcome = { CheckInOutcome.Claimed(PELES_ID, 10, 30) }
        clock.now += 2_000
        fix = fixAt(clock.now, 4f)
        c.retry()
        testScheduler.runCurrent()
        assertIs<ScanState.Success>(c.state.value)
        assertEquals(listOf(code, code), sent.map { it.first })
        assertEquals(fix, sent.last().second)
    }

    @Test
    fun retryDoesNothingWithoutAnError() = runTest {
        val c = controller()
        c.retry()
        testScheduler.runCurrent()
        assertTrue(sent.isEmpty())
        assertEquals(ScanState.Idle, c.state.value)
    }

    @Test
    fun dismissGoesBackToIdle() = runTest {
        outcome = { CheckInOutcome.Refused(ClaimRefusal.Closed, PELES_ID) }
        val c = controller()
        c.onCode(code)
        testScheduler.runCurrent()
        c.dismiss()
        assertEquals(ScanState.Idle, c.state.value)
    }

    private fun stateAfter(outcome: CheckInOutcome): ScanState {
        this.outcome = { outcome }
        var result: ScanState = ScanState.Idle
        runTest {
            val c = controller()
            c.onCode(code)
            testScheduler.runCurrent()
            result = c.state.value
        }
        return result
    }

    @Test
    fun everyAnswerHasItsOwnFailure() {
        fun failure(reason: ClaimRefusal, id: String? = PELES_ID) = (stateAfter(CheckInOutcome.Refused(reason, id)) as ScanState.Error).failure

        assertEquals(ScanFailure.InvalidCode, failure(ClaimRefusal.InvalidCode, null))
        assertEquals(ScanFailure.Closed("Peleș"), failure(ClaimRefusal.Closed))
        assertEquals(ScanFailure.Dangerous("Peleș", "Pietre"), failure(ClaimRefusal.Dangerous))
        assertEquals(ScanFailure.WeakGps, failure(ClaimRefusal.WeakGps))
        assertEquals(ScanFailure.ProfileIncomplete, failure(ClaimRefusal.ProfileIncomplete, null))
        assertEquals(ScanFailure.NotConfigured, failure(ClaimRefusal.QrNotConfigured, null))
        assertEquals(ScanFailure.Unexpected, failure(ClaimRefusal.Unexpected, null))
        assertEquals(ScanFailure.Network, (stateAfter(CheckInOutcome.NoConnection) as ScanState.Error).failure)
        assertEquals(ScanState.AlreadyYours("Peleș"), stateAfter(CheckInOutcome.AlreadyClaimed(PELES_ID)))
        assertEquals(ScanState.AlreadyYours(null), stateAfter(CheckInOutcome.AlreadyClaimed(null)))
    }

    @Test
    fun tooFarKnowsTheDistanceWhenTheAttractionIsCached() {
        // The fix is 120 m north of the castle.
        val far = MapFixtures.northOfPeles(120.0)
        fix = UserLocation(far.latitude, far.longitude, 5f, clock.now)
        val failure = (stateAfter(CheckInOutcome.Refused(ClaimRefusal.TooFar, PELES_ID)) as ScanState.Error).failure
        val tooFar = assertIs<ScanFailure.TooFar>(failure)
        assertEquals("Peleș", tooFar.attractionName)
        assertEquals(120, tooFar.distanceM)

        val unknown = (stateAfter(CheckInOutcome.Refused(ClaimRefusal.TooFar, "other")) as ScanState.Error).failure
        assertEquals(ScanFailure.TooFar(null, null), unknown)
        assertNull((unknown as ScanFailure.TooFar).distanceM)
    }

    @Test
    fun onlyTransientFailuresCanBeRetried() {
        assertTrue(ScanFailure.Unexpected.canRetry && ScanFailure.WeakGps.canRetry)
        assertTrue(!ScanFailure.InvalidCode.canRetry && !ScanFailure.TooFar(null, null).canRetry && !ScanFailure.ProfileIncomplete.canRetry)
    }

    private companion object {
        const val PELES_ID = "0f8fad5b-d9cb-469f-a165-70867728950e"
    }
}
