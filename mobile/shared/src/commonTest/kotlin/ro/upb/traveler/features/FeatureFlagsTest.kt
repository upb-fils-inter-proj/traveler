@file:OptIn(ExperimentalCoroutinesApi::class)

package ro.upb.traveler.features

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import ro.upb.traveler.api.ApiException
import ro.upb.traveler.api.FeatureFlagDto
import ro.upb.traveler.api.FeaturesDto
import ro.upb.traveler.auth.EpochClock
import ro.upb.traveler.ui.bannerKeys
import ro.upb.traveler.ui.routeEntry
import ro.upb.traveler.route.RouteUiState
import ro.upb.traveler.ui.RouteEntry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** The answer of `GET /features`: every feature on, except the given ones (key to reason). */
internal fun featuresDto(vararg off: Pair<String, String?>): FeaturesDto {
    val disabled = off.toMap()
    return FeaturesDto(
        FeatureKey.entries.map { FeatureFlagDto(it.wire, enabled = it.wire !in disabled, reason = disabled[it.wire]) },
        "2026-11-29T10:00:00Z",
    )
}

internal class FakeFeatureBackend : FeatureBackend {
    var calls = 0
    var answer: () -> FeaturesDto = { featuresDto() }

    override suspend fun features(): FeaturesDto {
        calls++
        return answer()
    }
}

/** The clock of the test scheduler: the virtual time, so that `delay` and the clock agree. */
internal fun TestScope.fakeClock() = EpochClock { 1_800_000_000_000L + testScheduler.currentTime }

class FeatureFlagsTest {
    private val backend = FakeFeatureBackend()

    private fun TestScope.flags() = FeatureFlags(backgroundScope, backend, fakeClock())

    private fun TestScope.elapse(ms: Long) {
        advanceTimeBy(ms)
        runCurrent()
    }

    @Test
    fun everythingIsOnUntilTheBackendSaysOtherwise() = runTest {
        val flags = flags()
        FeatureKey.entries.forEach { assertTrue(flags.isEnabled(it)) }
        assertEquals(emptyList(), flags.disabled())
    }

    @Test
    fun pollsAtOnceAndThenEveryMinute() = runTest {
        val flags = flags()
        val job = backgroundScope.launch { flags.run() }
        runCurrent()
        assertEquals(1, backend.calls)
        elapse(59_999)
        assertEquals(1, backend.calls)
        elapse(1)
        assertEquals(2, backend.calls)
        elapse(60_000)
        assertEquals(3, backend.calls)
        job.cancel()
    }

    @Test
    fun pollsOnlyInTheForeground() = runTest {
        // The app runs it from repeatOnLifecycle(STARTED): the background cancels it, and the foreground starts it again.
        val flags = flags()
        val job = backgroundScope.launch { flags.run() }
        runCurrent()
        elapse(60_000)
        assertEquals(2, backend.calls)
        job.cancel()
        elapse(600_000)
        assertEquals(2, backend.calls)

        val again = backgroundScope.launch { flags.run() }
        runCurrent()
        assertEquals(3, backend.calls)
        again.cancel()
    }

    @Test
    fun aFlagOfTheBackendDisablesTheFeatureAndKeepsTheReason() = runTest {
        backend.answer = { featuresDto("marketplace" to "maintenance", "checkin" to "unavailable", "routes" to null) }
        val flags = flags()
        assertTrue(flags.refresh())
        assertEquals(FeatureReason.Maintenance, flags.reason(FeatureKey.Marketplace))
        assertEquals(FeatureReason.Unavailable, flags.reason(FeatureKey.Checkin))
        assertEquals(FeatureReason.Unavailable, flags.reason(FeatureKey.Routes))
        assertEquals(null, flags.reason(FeatureKey.Profile))
    }

    @Test
    fun aGatedCallThatAnswers503DisablesTheFeatureAtOnce() = runTest {
        backend.answer = { featuresDto("checkin" to "unavailable") }
        val flags = flags()
        assertTrue(flags.isEnabled(FeatureKey.Checkin))

        flags.featureUnavailable("checkin", 30)

        // No time has passed and the backend has not been asked yet.
        assertEquals(0, testScheduler.currentTime)
        assertFalse(flags.isEnabled(FeatureKey.Checkin))
        assertEquals(FeatureReason.Unavailable, flags.reason(FeatureKey.Checkin))
        // The flags are read right after.
        runCurrent()
        assertEquals(1, backend.calls)
    }

    @Test
    fun otherFeaturesStayEnabled() = runTest {
        val flags = flags()
        flags.featureUnavailable("routes", 30)
        assertFalse(flags.isEnabled(FeatureKey.Routes))
        listOf(FeatureKey.Checkin, FeatureKey.Marketplace, FeatureKey.Vouchers, FeatureKey.Profile, FeatureKey.Alerts)
            .forEach { assertTrue(flags.isEnabled(it), it.name) }
        assertEquals(listOf(FeatureKey.Routes), flags.disabled())
    }

    @Test
    fun aFeatureThatTheBackendSwitchesOffComesBackWithinAMinuteOfTheRecovery() = runTest {
        backend.answer = { featuresDto("checkin" to "unavailable") }
        val flags = flags()
        val job = backgroundScope.launch { flags.run() }
        runCurrent()
        assertFalse(flags.isEnabled(FeatureKey.Checkin))

        // The service recovers; the app asks every 15 seconds while something is off.
        elapse(1_000)
        backend.answer = { featuresDto() }
        elapse(14_000)
        assertTrue(flags.isEnabled(FeatureKey.Checkin))
        assertTrue(testScheduler.currentTime <= 60_000)
        job.cancel()
    }

    @Test
    fun theLocalStateEndsWhenTheBackendSaysEnabledAfterTheHold() = runTest {
        val flags = flags()
        flags.featureUnavailable("checkin", 120)
        runCurrent()
        // Right after the 503 the backend still says enabled (it has not noticed yet): the feature stays off.
        assertFalse(flags.isEnabled(FeatureKey.Checkin))
        elapse(FEATURE_LOCAL_HOLD_MS)
        assertFalse(flags.isEnabled(FeatureKey.Checkin))
        // The next read after the hold ends it, long before the Retry-After.
        assertTrue(flags.refresh())
        assertTrue(flags.isEnabled(FeatureKey.Checkin))
        assertTrue(flags.snapshot.value.local.isEmpty())
    }

    @Test
    fun afterTheRetryAfterOneCallMayTryAndAGoodAnswerEndsTheState() = runTest {
        val flags = flags()
        flags.featureUnavailable("routes", 40)
        runCurrent()
        elapse(39_999)
        assertFalse(flags.isEnabled(FeatureKey.Routes))
        elapse(1)
        // The wait is over: the entry point is enabled again for a try, the state is still there.
        assertTrue(flags.isEnabled(FeatureKey.Routes))
        assertEquals(1, flags.snapshot.value.local.size)

        // The try fails with 503 again: off again, for a new wait.
        flags.featureUnavailable("routes", 40)
        assertFalse(flags.isEnabled(FeatureKey.Routes))
        elapse(40_000)
        assertTrue(flags.isEnabled(FeatureKey.Routes))

        flags.callSucceeded("/routes?lang=ro")
        assertTrue(flags.snapshot.value.local.isEmpty())
        assertTrue(flags.isEnabled(FeatureKey.Routes))
    }

    @Test
    fun aGoodCallBeforeTheRetryAfterDoesNotEndTheState() = runTest {
        val flags = flags()
        flags.featureUnavailable("checkin", 60)
        flags.callSucceeded("/claims")
        assertFalse(flags.isEnabled(FeatureKey.Checkin))
    }

    @Test
    fun theBackendFlagWinsOverTheEndOfTheWait() = runTest {
        backend.answer = { featuresDto("checkin" to "maintenance") }
        val flags = flags()
        flags.featureUnavailable("checkin", 5)
        runCurrent()
        elapse(10_000)
        assertFalse(flags.isEnabled(FeatureKey.Checkin))
        assertEquals(FeatureReason.Maintenance, flags.reason(FeatureKey.Checkin))
    }

    @Test
    fun theRetryAfterIsKeptBetweenLimitsAndHasADefault() = runTest {
        val flags = flags()
        flags.featureUnavailable("checkin", null)
        assertEquals(FEATURE_DEFAULT_RETRY_AFTER_S * 1000, flags.snapshot.value.local.getValue(FeatureKey.Checkin).let { it.retryAt - it.since })
        flags.featureUnavailable("checkin", 0)
        assertEquals(FEATURE_MIN_RETRY_AFTER_S * 1000, flags.snapshot.value.local.getValue(FeatureKey.Checkin).let { it.retryAt - it.since })
        flags.featureUnavailable("checkin", 86_400)
        assertEquals(FEATURE_MAX_RETRY_AFTER_S * 1000, flags.snapshot.value.local.getValue(FeatureKey.Checkin).let { it.retryAt - it.since })
    }

    @Test
    fun anUnknownFeatureChangesNothingButStillReadsTheFlags() = runTest {
        val flags = flags()
        flags.featureUnavailable("something-new", 30)
        runCurrent()
        assertEquals(emptyList(), flags.disabled())
        assertEquals(1, backend.calls)
    }

    @Test
    fun repeatedFailedCallsReadTheFlagsAtOnce() = runTest {
        backend.answer = { featuresDto("marketplace" to "unavailable") }
        val flags = flags()
        flags.callFailed("/attractions")
        flags.callFailed("/claims")
        runCurrent()
        assertEquals(0, backend.calls)
        flags.callFailed("/attractions")
        runCurrent()
        assertEquals(1, backend.calls)
        assertFalse(flags.isEnabled(FeatureKey.Marketplace))
    }

    @Test
    fun aGoodCallInBetweenResetsTheCountAndTheFlagsCallDoesNotCount() = runTest {
        val flags = flags()
        repeat(2) { flags.callFailed("/attractions") }
        flags.callSucceeded("/attractions")
        repeat(2) { flags.callFailed("/attractions") }
        repeat(5) { flags.callFailed("/features") }
        runCurrent()
        assertEquals(0, backend.calls)
    }

    @Test
    fun aFailedReadKeepsTheLastAnswer() = runTest {
        backend.answer = { featuresDto("vouchers" to "unavailable") }
        val flags = flags()
        assertTrue(flags.refresh())
        backend.answer = { throw ApiException(500) }
        assertFalse(flags.refresh())
        assertFalse(flags.isEnabled(FeatureKey.Vouchers))
    }

    @Test
    fun unknownKeysAndMissingKeysAreIgnored() = runTest {
        backend.answer = { FeaturesDto(listOf(FeatureFlagDto("teleport", false), FeatureFlagDto("alerts", false))) }
        val flags = flags()
        flags.refresh()
        assertEquals(listOf(FeatureKey.Alerts), flags.disabled())
    }

    // The gate as plain state.

    @Test
    fun theAccessIsEnabledOrDisabledWithTheReason() = runTest {
        backend.answer = { featuresDto("vouchers" to "maintenance") }
        val flags = flags()
        assertEquals(FeatureAccess.Enabled, flags.access(FeatureKey.Vouchers))
        flags.refresh()
        assertEquals(FeatureAccess.Disabled(FeatureReason.Maintenance), flags.access(FeatureKey.Vouchers))
        assertFalse(flags.access(FeatureKey.Vouchers).isEnabled)
        assertTrue(flags.access(FeatureKey.Marketplace).isEnabled)
    }

    @Test
    fun theAccessFlowFollowsTheFlagsAndOnlyEmitsChanges() = runTest {
        val flags = flags()
        val seen = mutableListOf<FeatureAccess>()
        backgroundScope.launch { flags.accessFlow(FeatureKey.Marketplace).toList(seen) }
        runCurrent()
        flags.featureUnavailable("routes", 30)
        runCurrent()
        flags.featureUnavailable("marketplace", 30)
        runCurrent()
        elapse(30_000)
        assertEquals(
            listOf(FeatureAccess.Enabled, FeatureAccess.Disabled(FeatureReason.Unavailable), FeatureAccess.Enabled),
            seen,
        )
        assertIs<FeatureAccess.Enabled>(seen.last())
    }

    @Test
    fun theBannerShowsTheFeaturesOfTheScreenThatAreOffAndNothingForTheAlerts() = runTest {
        backend.answer = { featuresDto("checkin" to null, "alerts" to null, "marketplace" to null) }
        val flags = flags()
        flags.refresh()
        assertEquals(listOf(FeatureKey.Checkin), bannerKeys(flags, listOf(FeatureKey.Checkin, FeatureKey.Routes)))
        assertEquals(emptyList(), bannerKeys(flags, listOf(FeatureKey.Alerts)))
        assertEquals(listOf(FeatureKey.Marketplace), bannerKeys(flags, listOf(FeatureKey.Marketplace, FeatureKey.Profile)))
    }

    // The entry points.

    @Test
    fun theCheckInAndRouteEntryPointsAreDisabledWhenTheirFlagsAreOff() = runTest {
        val flags = flags()
        assertEquals(EntryPoints(checkIn = true, routes = true, alerts = true), flags.entryPoints())

        backend.answer = { featuresDto("checkin" to "unavailable", "routes" to "maintenance") }
        flags.refresh()
        assertEquals(EntryPoints(checkIn = false, routes = false, alerts = true), flags.entryPoints())

        // Only the check-in off: the route button stays.
        backend.answer = { featuresDto("checkin" to "unavailable") }
        flags.refresh()
        assertEquals(EntryPoints(checkIn = false, routes = true, alerts = true), flags.entryPoints())
    }

    @Test
    fun theRouteControlsFollowTheFlagAndKeepARouteThatIsOnScreen() {
        val none = RouteUiState()
        assertEquals(RouteEntry.Button, routeEntry(true, none))
        assertEquals(RouteEntry.Panel, routeEntry(true, none.copy(panelOpen = true)))
        assertEquals(RouteEntry.Unavailable, routeEntry(false, none))
        // A panel that only shows a loading state or a problem has nothing to keep.
        assertEquals(RouteEntry.Unavailable, routeEntry(false, none.copy(panelOpen = true, loading = true)))
    }

    @Test
    fun theKeysOfThePathsAreTheGatedOnes() {
        assertEquals(FeatureKey.Checkin, FeatureKey.forPath("/claims"))
        assertEquals(FeatureKey.Routes, FeatureKey.forPath("/routes"))
        assertEquals(FeatureKey.Routes, FeatureKey.forPath("/routes/current?lang=ro"))
        assertEquals(FeatureKey.Alerts, FeatureKey.forPath("/routes/current/alerts?since=x"))
        assertEquals(FeatureKey.Routes, FeatureKey.forPath("/routes/current"))
        assertEquals(FeatureKey.Marketplace, FeatureKey.forPath("/rewards"))
        assertEquals(FeatureKey.Marketplace, FeatureKey.forPath("/rewards?lang=en"))
        assertEquals(FeatureKey.Marketplace, FeatureKey.forPath("/vouchers"))
        assertEquals(FeatureKey.Vouchers, FeatureKey.forPath("/me/vouchers"))
        assertEquals(FeatureKey.Vouchers, FeatureKey.forPath("/me/vouchers?status=active"))
        assertEquals(FeatureKey.Profile, FeatureKey.forPath("/me/profile"))
        assertEquals(FeatureKey.Profile, FeatureKey.forPath("/me/phone/send-code"))
        assertEquals(null, FeatureKey.forPath("/vouchers-archive"))
        assertEquals(null, FeatureKey.forPath("/routes-old"))
        assertEquals(null, FeatureKey.forPath("/me/profiles"))
        assertEquals(null, FeatureKey.forPath("/me/exports"))
        assertEquals(null, FeatureKey.forPath("/me/location"))
        assertEquals(null, FeatureKey.forPath("/me"))
        assertEquals(null, FeatureKey.forPath("/attractions"))
        assertEquals(null, FeatureKey.forPath("/features"))
        assertEquals(FeatureKey.Marketplace, FeatureKey.fromWire("marketplace"))
        assertEquals(null, FeatureKey.fromWire("other"))
    }
}
