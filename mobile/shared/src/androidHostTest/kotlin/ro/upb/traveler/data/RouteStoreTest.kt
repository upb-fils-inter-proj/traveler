package ro.upb.traveler.data

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import ro.upb.traveler.db.TravelerDatabase
import ro.upb.traveler.route.ActiveRoute
import ro.upb.traveler.route.RouteStop
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The active route in the local database: save, restore after a restart, claim updates, expiry and the clean-ups. */
class RouteStoreTest {
    private lateinit var driver: JdbcSqliteDriver
    private lateinit var database: TravelerDatabase
    private lateinit var store: RouteStore

    private val expires = 1_000_000L

    private fun route(id: String = "r1", expiresAt: Long = expires) = ActiveRoute(
        id = id,
        durationMinutes = 60,
        totalMinutes = 52,
        expiresAtMillis = expiresAt,
        stops = listOf(
            RouteStop("a", 1, 40, 45.36, 25.54, "Peleș", claimed = false),
            RouteStop("b", 2, 25, 45.35, 25.55, "Pelișor", claimed = false),
            RouteStop("c", 3, 10, null, null, "Fără poziție", claimed = true),
        ),
    )

    @BeforeTest
    fun setUp() {
        driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        TravelerDatabase.Schema.create(driver)
        database = TravelerDatabase(driver)
        store = RouteStore(database)
    }

    @AfterTest
    fun tearDown() = driver.close()

    @Test
    fun nothingIsStoredAtFirst() {
        assertNull(store.load("user", 0))
    }

    @Test
    fun aSavedRouteComesBackAsItWasSaved() {
        store.save("user", route())
        // A new store over the same database is what the app has after a restart.
        assertEquals(route(), RouteStore(database).load("user", expires - 1))
    }

    @Test
    fun savingReplacesTheRouteAndItsStops() {
        store.save("user", route("r1"))
        val shorter = route("r2").copy(stops = listOf(RouteStop("z", 1, 5, 45.0, 25.0, "Z", false)))
        store.save("user", shorter)
        assertEquals(shorter, store.load("user", 0))
    }

    @Test
    fun aClaimMarksOnlyThatStop() {
        store.save("user", route())
        store.markClaimed("a")
        store.markClaimed("not-on-the-route")
        val loaded = store.load("user", 0)!!
        assertEquals(listOf(true, false, true), loaded.stops.map { it.claimed })
        assertEquals(1, loaded.stopsLeft)
        // The pinned points do not change with a claim.
        assertEquals(listOf(40, 25, 10), loaded.stops.map { it.pinnedPoints })
    }

    @Test
    fun aRoutePastItsExpiryIsDroppedAndDeleted() {
        store.save("user", route())
        assertNull(store.load("user", expires))
        // It is gone for good, also for a reader that looks at an earlier time.
        assertNull(store.load("user", 0))
    }

    @Test
    fun aRouteOfAnotherUserIsNotRestoredAndIsDeleted() {
        store.save("user", route())
        assertNull(store.load("other", 0))
        assertNull(store.load("user", 0))
    }

    @Test
    fun clearDeletesTheRouteAndTheStops() {
        store.save("user", route())
        store.clear()
        assertNull(store.load("user", 0))
        assertTrue(database.routeQueries.selectStops().executeAsList().isEmpty())
        assertFalse(database.routeQueries.selectRoute().executeAsList().isNotEmpty())
    }

    @Test
    fun theAttractionCacheClearLeavesTheRouteAlone() {
        store.save("user", route())
        AttractionCache(database).clear()
        assertEquals(route(), store.load("user", 0))
    }
}
