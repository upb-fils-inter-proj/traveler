package ro.upb.traveler.data

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import ro.upb.traveler.db.TravelerDatabase
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

class FirstRunNeededTest {
    private lateinit var driver: JdbcSqliteDriver
    private lateinit var cache: AttractionCache

    @BeforeTest
    fun setUp() {
        driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        TravelerDatabase.Schema.create(driver)
        cache = AttractionCache(TravelerDatabase(driver))
    }

    @AfterTest
    fun tearDown() = driver.close()

    @Test
    fun theFirstStartNeedsTheDownload() {
        assertEquals(true, FirstRunCoordinator.isNeeded(cache, "user-1"))
    }

    @Test
    fun aCachedCatalogueOfTheSameUserOpensTheMapAtOnce() {
        cache.replaceAll(3, "ro", "user-1", listOf(CachedAttraction("a", "open", 45.0, 25.0, 10, 5, 0, false, null)))
        assertEquals(false, FirstRunCoordinator.isNeeded(cache, "user-1"))
    }

    @Test
    fun anotherUserNeedsTheDownloadAgain() {
        cache.replaceAll(3, "ro", "user-1", emptyList())
        assertEquals(true, FirstRunCoordinator.isNeeded(cache, "user-2"))
    }

    @Test
    fun anEmptyCatalogueOfTheSameUserDoesNotRepeatTheDownload() {
        cache.replaceAll(3, "ro", "user-1", emptyList())
        assertEquals(false, FirstRunCoordinator.isNeeded(cache, "user-1"))
    }
}
