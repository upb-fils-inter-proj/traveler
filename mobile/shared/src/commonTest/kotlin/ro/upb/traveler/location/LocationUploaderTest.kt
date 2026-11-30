@file:OptIn(ExperimentalCoroutinesApi::class)

package ro.upb.traveler.location

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import ro.upb.traveler.api.ApiException
import ro.upb.traveler.api.LocationReport
import ro.upb.traveler.api.LocationReportResult
import ro.upb.traveler.api.NetworkException
import ro.upb.traveler.map.MapFixtures
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LocationUploaderTest {
    /** The backend of the test: records what it gets and when, and answers as told. */
    private class Backend(private val clock: () -> Long) {
        val received = mutableListOf<LocationReport>()
        val times = mutableListOf<Long>()
        var answer: suspend () -> LocationReportResult = { LocationReportResult.Accepted }

        suspend fun send(report: LocationReport): LocationReportResult {
            received += report
            times += clock()
            return answer()
        }
    }

    private fun TestScope.setup(settings: LocationSettings = LocationSettings()): Pair<Backend, LocationUploader> {
        val clock = testClock()
        val backend = Backend { clock.nowMillis() - BASE_TIME_MS }
        val uploader = LocationUploader(backend::send, clock, settings)
        backgroundScope.launch { uploader.run() }
        runCurrent()
        return backend to uploader
    }

    private fun TestScope.at(meters: Double) = fix(MapFixtures.northOfPeles(meters))

    @Test
    fun theFirstFixIsSentAtOnceWithTheBackendFields() = runTest(UnconfinedTestDispatcher()) {
        val (backend, uploader) = setup()
        uploader.offer(UserLocation(45.36, 25.54, 7.5f, BASE_TIME_MS))
        runCurrent()
        val report = backend.received.single()
        assertEquals(45.36, report.lat)
        assertEquals(25.54, report.lon)
        assertEquals(7.5f, report.accuracyM)
        assertEquals("2001-09-09T01:46:40Z", report.recordedAt)
    }

    @Test
    fun anUnknownAccuracyIsSentAsTheWorstTheBackendTakes() {
        assertEquals(10_000f, UserLocation(1.0, 2.0, null, 0).toReport().accuracyM)
        assertEquals(0.1f, UserLocation(1.0, 2.0, 0f, 0).toReport().accuracyM)
        assertEquals(10_000f, UserLocation(1.0, 2.0, 50_000f, 0).toReport().accuracyM)
    }

    @Test
    fun atMostOneUploadEveryFiveSecondsAndOnlyTheLatestFix() = runTest(UnconfinedTestDispatcher()) {
        val (backend, uploader) = setup()
        uploader.offer(at(0.0))
        runCurrent()
        // The user walks: a new fix every 2 s, each one 50 m further. They wait for the next tick, and only the last is sent.
        for (meters in listOf(50.0, 100.0, 150.0)) {
            advance(1_600)
            uploader.offer(at(meters))
        }
        advance(199)
        assertEquals(1, backend.received.size, "the 5 s have not passed")
        advance(1)
        assertEquals(2, backend.received.size)
        assertEquals(MapFixtures.northOfPeles(150.0).latitude, backend.received.last().lat, "the newest fix, not a queue of old ones")
        assertEquals(listOf(0L, 5_000L), backend.times)
    }

    @Test
    fun aFixThatMovedLessThan10MetresIsNotSent() = runTest(UnconfinedTestDispatcher()) {
        val (backend, uploader) = setup()
        uploader.offer(at(0.0))
        advance(6_000)
        uploader.offer(at(4.0))
        advance(6_000)
        assertEquals(1, backend.received.size)
        uploader.offer(at(11.0))
        advance(6_000)
        assertEquals(2, backend.received.size)
    }

    @Test
    fun aUserWhoStandsStillIsStillReportedEveryMinute() = runTest(UnconfinedTestDispatcher()) {
        val (backend, uploader) = setup()
        uploader.offer(at(0.0))
        runCurrent()
        repeat(40) {
            advance(2_000)
            uploader.offer(at(0.0))
        }
        // 80 s of heartbeats at the same place: the first one and one more after 60 s.
        assertEquals(listOf(0L, 60_000L), backend.times)
    }

    @Test
    fun theDistanceAndTheIntervalAreConfigurable() = runTest(UnconfinedTestDispatcher()) {
        val (backend, uploader) = setup(LocationSettings(minIntervalMs = 2_000, minDistanceM = 50f))
        uploader.offer(at(0.0))
        advance(2_000)
        uploader.offer(at(30.0))
        advance(2_000)
        assertEquals(1, backend.received.size)
        uploader.offer(at(60.0))
        runCurrent()
        assertEquals(listOf(0L, 4_000L), backend.times)
    }

    // Server errors: feedback within 5 s, a retry on the next tick, cleared on success.

    @Test
    fun aServerErrorIsReportedAtOnceAndTheLatestFixIsRetriedOnTheNextTick() = runTest(UnconfinedTestDispatcher()) {
        val (backend, uploader) = setup()
        backend.answer = { throw ApiException(503) }
        uploader.offer(at(0.0))
        runCurrent()
        assertTrue(uploader.serverFailing.value, "feedback at the moment of the failure, well within 5 s")

        // A newer fix arrives meanwhile: the retry sends it, not the old one.
        advance(2_000)
        uploader.offer(at(40.0))
        advance(2_999)
        assertEquals(1, backend.received.size)
        backend.answer = { LocationReportResult.Accepted }
        advance(1)
        assertEquals(listOf(0L, 5_000L), backend.times)
        assertEquals(MapFixtures.northOfPeles(40.0).latitude, backend.received.last().lat)
        assertFalse(uploader.serverFailing.value, "cleared by the next success")
    }

    @Test
    fun theRetryNeedsNoNewFix() = runTest(UnconfinedTestDispatcher()) {
        val (backend, uploader) = setup()
        backend.answer = { throw NetworkException(RuntimeException("down")) }
        uploader.offer(at(0.0))
        advance(30_000)
        // 0, 5, 10, ... 30 s: one attempt per tick, never faster.
        assertEquals(listOf(0L, 5_000L, 10_000L, 15_000L, 20_000L, 25_000L, 30_000L), backend.times)
        assertTrue(uploader.serverFailing.value)
        backend.answer = { LocationReportResult.Accepted }
        advance(5_000)
        assertFalse(uploader.serverFailing.value)
        advance(30_000)
        assertEquals(8, backend.received.size, "after the success the fix that was sent is not repeated")
    }

    @Test
    fun anUploadThatIsNotAnsweredCountsAsFailedAfterFourSeconds() = runTest(UnconfinedTestDispatcher()) {
        val (backend, uploader) = setup()
        backend.answer = {
            delay(60_000)
            LocationReportResult.Accepted
        }
        uploader.offer(at(0.0))
        advance(3_999)
        assertFalse(uploader.serverFailing.value)
        advance(1)
        assertTrue(uploader.serverFailing.value)
    }

    @Test
    fun aRejectedFixIsDroppedWithoutAWarningAndNotRepeated() = runTest(UnconfinedTestDispatcher()) {
        val (backend, uploader) = setup()
        backend.answer = { LocationReportResult.Rejected }
        uploader.offer(at(0.0))
        advance(30_000)
        assertEquals(1, backend.received.size, "a 400 is final")
        assertFalse(uploader.serverFailing.value)
        // The next fresh fix goes through.
        backend.answer = { LocationReportResult.Accepted }
        uploader.offer(at(30.0))
        advance(5_000)
        assertEquals(2, backend.received.size)
    }

    @Test
    fun tooManyRequestsBackOffSilentlyThenSendTheLatestFix() = runTest(UnconfinedTestDispatcher()) {
        val (backend, uploader) = setup()
        backend.answer = { LocationReportResult.RateLimited }
        uploader.offer(at(0.0))
        runCurrent()
        assertFalse(uploader.serverFailing.value)
        backend.answer = { LocationReportResult.Accepted }
        advance(3_000)
        uploader.offer(at(60.0))
        advance(6_999)
        assertEquals(1, backend.received.size, "backing off for 10 s")
        advance(1)
        assertEquals(listOf(0L, 10_000L), backend.times)
        assertEquals(MapFixtures.northOfPeles(60.0).latitude, backend.received.last().lat)
        assertFalse(uploader.serverFailing.value)
    }

    @Test
    fun resetForgetsThePendingFixAndTheWarning() = runTest(UnconfinedTestDispatcher()) {
        val (backend, uploader) = setup()
        backend.answer = { throw ApiException(500) }
        uploader.offer(at(0.0))
        runCurrent()
        assertTrue(uploader.serverFailing.value)
        uploader.reset()
        assertFalse(uploader.serverFailing.value)
        advance(30_000)
        assertEquals(1, backend.received.size, "nothing is retried after the reset")
    }
}
