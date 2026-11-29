@file:OptIn(ExperimentalCoroutinesApi::class)

package ro.upb.traveler.location

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import ro.upb.traveler.api.ApiClient
import ro.upb.traveler.api.TouristApi
import ro.upb.traveler.auth.FakeClock
import ro.upb.traveler.auth.InMemoryTokenStore
import ro.upb.traveler.auth.OidcClient
import ro.upb.traveler.auth.Recorder
import ro.upb.traveler.auth.StoredTokens
import ro.upb.traveler.auth.TEST_CONFIG
import ro.upb.traveler.auth.TokenManager
import ro.upb.traveler.data.CachedAttraction
import ro.upb.traveler.data.DatabaseDriverFactory
import ro.upb.traveler.db.TravelerDatabase
import ro.upb.traveler.map.MapFixtures
import ro.upb.traveler.map.MapModule
import ro.upb.traveler.map.MapPlatform
import kotlin.coroutines.ContinuationInterceptor
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The location of the app: it runs while the app is in the foreground, on every tab, and stops in the background. */
class LocationSessionTest {
    private lateinit var driver: JdbcSqliteDriver
    private val authClock = FakeClock()

    @BeforeTest
    fun setUp() {
        driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        TravelerDatabase.Schema.create(driver)
    }

    @AfterTest
    fun tearDown() = driver.close()

    private class Setup(val source: FakeLocationSource, val tracker: DefaultLocationTracker, val module: MapModule, val recorder: Recorder)

    private fun TestScope.setup(status: HttpStatusCode = HttpStatusCode.NoContent): Setup {
        val dispatcher = coroutineContext[ContinuationInterceptor] as CoroutineDispatcher
        val recorder = Recorder(dispatcher) { respond("", status) }
        val tokens = TokenManager(InMemoryTokenStore(StoredTokens("tok", authClock.now + 600_000, "r1", authClock.now)), OidcClient(recorder.client, TEST_CONFIG), authClock)
        val api = TouristApi(ApiClient(recorder.client, "https://api.test", tokens), recorder.client, "https://api.test")
        val source = FakeLocationSource()
        val clock = testClock()
        val tracker = DefaultLocationTracker(source, backgroundScope, clock)
        val module = MapModule(api, MapPlatform(DatabaseDriverFactory { driver }, tracker), "user-1", backgroundScope, tiles = null, clock = clock)
        return Setup(source, tracker, module, recorder)
    }

    private fun TestScope.foreground(module: MapModule): Job = backgroundScope.launch { module.runLocation() }

    @Test
    fun theTrackerRunsInTheForegroundAndStopsInTheBackground() = runTest(UnconfinedTestDispatcher()) {
        val (source, tracker, module) = setup().let { Triple(it.source, it.tracker, it.module) }
        assertFalse(source.running)

        val foreground = foreground(module)
        runCurrent()
        assertTrue(source.running, "the app came to the front")

        source.deliver(fix(MapFixtures.northOfPeles(500.0)))
        assertTrue(tracker.checkInAllowed.value)

        foreground.cancel() // what repeatOnLifecycle does when the app goes to the background
        runCurrent()
        assertFalse(source.running, "no GPS in the background")
        assertEquals(1, source.stops)
        assertFalse(tracker.checkInAllowed.value)
        assertEquals(LocationBanner.None, module.feedback.banner.value)

        foreground(module)
        runCurrent()
        assertTrue(source.running, "the app is back")
        assertEquals(2, source.requests.size)
    }

    @Test
    fun theLatestFixIsSentToTheBackendWhileTheAppIsInTheForeground() = runTest(UnconfinedTestDispatcher()) {
        val s = setup()
        val foreground = foreground(s.module)
        runCurrent()
        s.source.deliver(fix(MapFixtures.northOfPeles(500.0)))
        runCurrent()
        assertEquals(1, s.recorder.to("/me/location").size)

        // The user walks on: 2 s later another fix, 40 m further, goes with the next tick (5 s after the first).
        advance(2_000)
        s.source.deliver(fix(MapFixtures.northOfPeles(540.0)))
        advance(2_999)
        assertEquals(1, s.recorder.to("/me/location").size)
        advance(1)
        assertEquals(2, s.recorder.to("/me/location").size)

        foreground.cancel()
        runCurrent()
        advance(60_000)
        assertEquals(2, s.recorder.to("/me/location").size, "nothing is sent in the background")
    }

    @Test
    fun aServerErrorShowsTheBannerWithin5Seconds() = runTest(UnconfinedTestDispatcher()) {
        val s = setup(HttpStatusCode.ServiceUnavailable)
        foreground(s.module)
        runCurrent()
        s.source.deliver(fix(MapFixtures.northOfPeles(500.0)))
        runCurrent()
        assertEquals(LocationBanner.ServerError, s.module.feedback.banner.value)
    }

    @Test
    fun lostGpsShowsTheBannerAfter5SecondsAndTheNextFixConfirmsForTwo() = runTest(UnconfinedTestDispatcher()) {
        val s = setup()
        foreground(s.module)
        runCurrent()
        s.source.deliver(fix(MapFixtures.northOfPeles(500.0)))
        advance(4_999)
        assertEquals(LocationBanner.None, s.module.feedback.banner.value)
        advance(1)
        assertEquals(LocationBanner.GpsLost, s.module.feedback.banner.value)
        assertTrue(s.module.feedback.dimmed.value)
        assertFalse(s.tracker.checkInAllowed.value)

        s.source.deliver(fix(MapFixtures.northOfPeles(500.0)))
        assertEquals(LocationBanner.Recovered, s.module.feedback.banner.value)
        assertFalse(s.module.feedback.dimmed.value)
        advance(2_000)
        assertEquals(LocationBanner.None, s.module.feedback.banner.value)
    }

    @Test
    fun aLostFixIsNotUploaded() = runTest(UnconfinedTestDispatcher()) {
        val s = setup()
        foreground(s.module)
        runCurrent()
        // A position that the system already had is shown but is not a live fix.
        s.source.deliverCached(fix(MapFixtures.northOfPeles(500.0)))
        advance(10_000)
        assertEquals(0, s.recorder.to("/me/location").size)
    }

    @Test
    fun theGpsGoesPreciseNearAnAttractionOfTheCatalogue() = runTest(UnconfinedTestDispatcher()) {
        val s = setup()
        s.module.cache.apply(1, listOf(cached("peles")))
        foreground(s.module)
        runCurrent()
        s.source.deliver(fix(MapFixtures.northOfPeles(150.0)))
        // The catalogue is read on a real thread: wait for it in real time.
        withContext(Dispatchers.Default) {
            withTimeout(5_000) { while (s.tracker.accuracyMode.value != AccuracyMode.High) delay(20) }
        }
        assertEquals(AccuracyMode.High, s.source.requests.last().mode)
    }

    private fun cached(id: String) = CachedAttraction(
        id = id,
        status = "open",
        latitude = MapFixtures.PELES_LAT,
        longitude = MapFixtures.PELES_LON,
        pointValue = 50,
        visitMinutes = 30,
        dangerRadiusM = 0,
        dangerFlag = false,
        dangerMessage = null,
        qrVersion = 1,
        photoKey = null,
        version = 1,
        nameRo = id,
        nameEn = id,
    )
}
