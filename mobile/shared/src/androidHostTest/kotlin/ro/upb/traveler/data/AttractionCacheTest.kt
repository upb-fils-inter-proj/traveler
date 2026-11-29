package ro.upb.traveler.data

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import ro.upb.traveler.db.TravelerDatabase
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AttractionCacheTest {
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

    private fun attraction(id: String, version: Long, status: String = "open", nameRo: String = "Castelul Peleș") =
        CachedAttraction(
            id = id,
            status = status,
            latitude = 45.3599,
            longitude = 25.5428,
            pointValue = 50,
            visitMinutes = 30,
            dangerRadiusM = 0,
            dangerFlag = false,
            dangerMessage = null,
            qrVersion = 1,
            photoKey = null,
            version = version,
            nameRo = nameRo,
            nameEn = "Peleș Castle",
        )

    @Test
    fun emptyCacheHasVersionZero() {
        assertEquals(0L, cache.catalogueVersion())
        assertEquals(emptyList(), cache.attractions())
    }

    @Test
    fun applyStoresAttractionsAndVersion() {
        cache.apply(2, listOf(attraction("a", 1), attraction("b", 2, nameRo = "Mănăstirea Sinaia")))

        assertEquals(2L, cache.catalogueVersion())
        assertEquals(listOf("Castelul Peleș", "Mănăstirea Sinaia"), cache.attractions().map { it.name_ro })
        assertEquals("Peleș Castle", cache.attractions().first().name_en)
    }

    @Test
    fun applyReplacesChangedAndDeletesRemovedAttractions() {
        cache.apply(2, listOf(attraction("a", 1), attraction("b", 2)))
        cache.apply(5, listOf(attraction("a", 3, nameRo = "Peleș"), attraction("b", 5, status = "removed")))

        val stored = cache.attractions()
        assertEquals(listOf("a"), stored.map { it.id })
        assertEquals("Peleș", stored.single().name_ro)
        assertEquals(3L, stored.single().version)
        assertEquals(5L, cache.catalogueVersion())
    }

    @Test
    fun optionalFieldsStayNull() {
        cache.apply(1, listOf(attraction("a", 1)))
        val stored = cache.attractions().single()
        assertNull(stored.photo_key)
        assertNull(stored.danger_message)
        assertEquals(false, stored.danger_flag)
    }
}
