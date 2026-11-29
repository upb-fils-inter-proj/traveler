@file:OptIn(ExperimentalCoroutinesApi::class)

package ro.upb.traveler.location

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LocationFeedbackTest {
    private val gps = MutableStateFlow(GpsIssue.None)
    private val server = MutableStateFlow(false)

    private fun TestScope.feedback(settings: LocationSettings = LocationSettings()) = LocationFeedback(backgroundScope, gps, server, settings)

    @Test
    fun showsNothingWhileAllIsWell() = runTest(UnconfinedTestDispatcher()) {
        val feedback = feedback()
        assertEquals(LocationBanner.None, feedback.banner.value)
        assertFalse(feedback.dimmed.value)
    }

    @Test
    fun lostGpsShowsTheBannerAndDimsTheDot() = runTest(UnconfinedTestDispatcher()) {
        val feedback = feedback()
        gps.value = GpsIssue.Lost
        assertEquals(LocationBanner.GpsLost, feedback.banner.value)
        assertTrue(feedback.dimmed.value)
        gps.value = GpsIssue.Weak
        assertEquals(LocationBanner.GpsWeak, feedback.banner.value)
        assertTrue(feedback.dimmed.value)
    }

    @Test
    fun whenTheSignalComesBackTheWarningIsReplacedByTheGreenBannerFor2Seconds() = runTest(UnconfinedTestDispatcher()) {
        val feedback = feedback()
        gps.value = GpsIssue.Lost
        gps.value = GpsIssue.None
        assertEquals(LocationBanner.Recovered, feedback.banner.value, "the old warning is gone")
        assertFalse(feedback.dimmed.value)
        advance(1_999)
        assertEquals(LocationBanner.Recovered, feedback.banner.value)
        advance(1)
        assertEquals(LocationBanner.None, feedback.banner.value)
    }

    @Test
    fun theServerErrorShowsAndIsClearedOnSuccess() = runTest(UnconfinedTestDispatcher()) {
        val feedback = feedback()
        server.value = true
        assertEquals(LocationBanner.ServerError, feedback.banner.value)
        assertFalse(feedback.dimmed.value, "a server error says nothing about the GPS")
        server.value = false
        assertEquals(LocationBanner.Recovered, feedback.banner.value)
        advance(2_000)
        assertEquals(LocationBanner.None, feedback.banner.value)
    }

    @Test
    fun lostGpsWinsOverAServerErrorAndTheGreenBannerWaitsForBoth() = runTest(UnconfinedTestDispatcher()) {
        val feedback = feedback()
        server.value = true
        gps.value = GpsIssue.Lost
        assertEquals(LocationBanner.GpsLost, feedback.banner.value)
        gps.value = GpsIssue.None
        assertEquals(LocationBanner.ServerError, feedback.banner.value, "one problem is left")
        server.value = false
        assertEquals(LocationBanner.Recovered, feedback.banner.value)
    }

    @Test
    fun aNewProblemReplacesTheGreenBannerAtOnce() = runTest(UnconfinedTestDispatcher()) {
        val feedback = feedback()
        gps.value = GpsIssue.Lost
        gps.value = GpsIssue.None
        advance(500)
        gps.value = GpsIssue.Lost
        assertEquals(LocationBanner.GpsLost, feedback.banner.value)
        advance(5_000)
        assertEquals(LocationBanner.GpsLost, feedback.banner.value, "the old timer does not clear it")
    }

    @Test
    fun resetShowsNoRecoveryForAProblemThatEndedInTheBackground() = runTest(UnconfinedTestDispatcher()) {
        val feedback = feedback()
        gps.value = GpsIssue.Lost
        feedback.reset()
        assertEquals(LocationBanner.None, feedback.banner.value)
        gps.value = GpsIssue.None
        assertEquals(LocationBanner.None, feedback.banner.value)
    }

    @Test
    fun theTimeOfTheGreenBannerIsConfigurable() = runTest(UnconfinedTestDispatcher()) {
        val feedback = feedback(LocationSettings(recoveredBannerMs = 500))
        gps.value = GpsIssue.Lost
        gps.value = GpsIssue.None
        advance(500)
        assertEquals(LocationBanner.None, feedback.banner.value)
    }
}
