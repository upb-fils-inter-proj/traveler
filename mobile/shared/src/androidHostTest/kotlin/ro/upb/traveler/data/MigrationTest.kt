package ro.upb.traveler.data

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import ro.upb.traveler.api.VoucherDto
import ro.upb.traveler.api.VoucherStoreDto
import ro.upb.traveler.db.TravelerDatabase
import ro.upb.traveler.route.ActiveRoute
import ro.upb.traveler.route.RouteStop
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The database of the skeleton (version 1) must open with the catalogue of the tourist API and the route (version 3) and the alert cursor (version 4) and keep its rows. */
class MigrationTest {
    private val schemaVersion1 = listOf(
        """CREATE TABLE attraction (
            id TEXT NOT NULL PRIMARY KEY, status TEXT NOT NULL, latitude REAL NOT NULL, longitude REAL NOT NULL,
            point_value INTEGER NOT NULL, visit_minutes INTEGER NOT NULL, danger_radius_m INTEGER NOT NULL,
            danger_flag INTEGER NOT NULL DEFAULT 0, danger_message TEXT, qr_version INTEGER NOT NULL, photo_key TEXT,
            version INTEGER NOT NULL, name_ro TEXT NOT NULL DEFAULT '', description_ro TEXT NOT NULL DEFAULT '',
            history_ro TEXT NOT NULL DEFAULT '', name_en TEXT NOT NULL DEFAULT '', description_en TEXT NOT NULL DEFAULT '',
            history_en TEXT NOT NULL DEFAULT '')""",
        "CREATE TABLE catalogue_state (id INTEGER NOT NULL PRIMARY KEY CHECK (id = 1), version INTEGER NOT NULL)",
        "INSERT INTO attraction VALUES ('a', 'open', 45.36, 25.54, 50, 30, 0, 0, NULL, 1, NULL, 7, 'Castelul Peleș', '', '', 'Peleș Castle', '', '')",
        "INSERT INTO catalogue_state VALUES (1, 7)",
    )

    @Test
    fun version5IsTheCurrentSchema() {
        assertEquals(5L, TravelerDatabase.Schema.version)
    }

    @Test
    fun migratingKeepsTheRowsAndAddsTheNewColumns() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        schemaVersion1.forEach { driver.execute(null, it, 0) }

        TravelerDatabase.Schema.migrate(driver, 1, TravelerDatabase.Schema.version).value
        val cache = AttractionCache(TravelerDatabase(driver))

        val stored = cache.attractions().single()
        assertEquals("Castelul Peleș", stored.name_ro)
        assertEquals(false, stored.claimed)
        assertEquals(7L, cache.catalogueVersion())
        assertEquals(CatalogueState(7, null, null), cache.catalogueState())

        // The new features work on the migrated database.
        cache.replaceAll(8, "en", "user", listOf(CachedAttraction("b", "open", 45.0, 25.0, 10, 5, 0, false, null, claimed = true)))
        cache.savePhoto("/p", byteArrayOf(1))
        assertEquals(true, cache.attractions().single().claimed)
        assertNull(cache.photo("/q"))
        driver.close()
    }

    @Test
    fun migratingFromVersion2AddsTheRouteTablesAndKeepsTheCatalogue() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        schemaVersion1.forEach { driver.execute(null, it, 0) }
        TravelerDatabase.Schema.migrate(driver, 1, 2).value

        TravelerDatabase.Schema.migrate(driver, 2, 3).value
        val database = TravelerDatabase(driver)

        assertEquals("Castelul Peleș", AttractionCache(database).attractions().single().name_ro)
        val store = RouteStore(database)
        assertNull(store.load("user", 0))
        val route = ActiveRoute("r", 60, 55, 10_000, listOf(RouteStop("a", 1, 40, 45.36, 25.54, "Peleș", false)))
        store.save("user", route)
        assertEquals(route, store.load("user", 0))
        driver.close()
    }

    @Test
    fun migratingFromVersion3AddsTheAlertCursorAndKeepsTheRoute() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        schemaVersion1.forEach { driver.execute(null, it, 0) }
        TravelerDatabase.Schema.migrate(driver, 1, 3).value
        val route = ActiveRoute("r", 60, 55, 10_000, listOf(RouteStop("a", 1, 40, 45.36, 25.54, "Peleș", false)))
        RouteStore(TravelerDatabase(driver)).save("user", route)

        TravelerDatabase.Schema.migrate(driver, 3, 4).value
        val database = TravelerDatabase(driver)

        assertEquals(route, RouteStore(database).load("user", 0))
        val cursor = AlertCursorStore(database)
        assertNull(cursor.load("user"))
        cursor.save("user", "2026-11-29T10:00:00Z")
        assertEquals("2026-11-29T10:00:00Z", cursor.load("user"))
        driver.close()
    }

    @Test
    fun migratingFromVersion4AddsTheWalletTablesAndKeepsTheCursor() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        schemaVersion1.forEach { driver.execute(null, it, 0) }
        TravelerDatabase.Schema.migrate(driver, 1, 4).value
        AlertCursorStore(TravelerDatabase(driver)).save("user", "2026-11-29T10:00:00Z")

        TravelerDatabase.Schema.migrate(driver, 4, 5).value
        val database = TravelerDatabase(driver)

        assertEquals("2026-11-29T10:00:00Z", AlertCursorStore(database).load("user"))
        val store = MarketStore(database)
        assertNull(store.loadVouchers("user"))
        assertNull(store.loadRewards("user"))
        store.replaceVouchers("user", listOf(VoucherDto("v", "Cafea", VoucherStoreDto("p", "Cafe"), 10, "issued", "2026-12-01T10:00:00Z", "2026-12-31T10:00:00Z", null, "TOKEN")), 5)
        assertEquals("TOKEN", store.loadVouchers("user")?.vouchers?.single()?.qrToken)
        driver.close()
    }
}
