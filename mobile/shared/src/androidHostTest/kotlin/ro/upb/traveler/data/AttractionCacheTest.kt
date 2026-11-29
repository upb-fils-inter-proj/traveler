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

    @Test
    fun claimedFlagIsStoredAndUpdated() {
        cache.apply(1, listOf(attraction("a", 1), attraction("b", 1).copy(claimed = true)))
        assertEquals(listOf(false, true), cache.attractions().sortedBy { it.id }.map { it.claimed })

        cache.apply(2, listOf(attraction("a", 2).copy(claimed = true)))
        assertEquals(listOf(true, true), cache.attractions().sortedBy { it.id }.map { it.claimed })
    }

    @Test
    fun replaceAllDropsWhatTheAnswerDoesNotHaveAndStoresTheOwner() {
        cache.replaceAll(3, "ro", "user-1", listOf(attraction("a", 1), attraction("b", 2)))
        cache.replaceAll(4, "ro", "user-1", listOf(attraction("b", 4)))

        assertEquals(listOf("b"), cache.attractions().map { it.id })
        assertEquals(CatalogueState(4, "ro", "user-1"), cache.catalogueState())
        assertEquals(false, cache.isEmpty())
    }

    @Test
    fun replaceAllDeletesThePhotosOfRemovedAttractions() {
        cache.replaceAll(1, "ro", "u", listOf(attraction("a", 1).copy(photoKey = "/attractions/a/photo?v=1"), attraction("b", 1).copy(photoKey = "/attractions/b/photo?v=1")))
        cache.savePhoto("/attractions/a/photo?v=1", byteArrayOf(1, 2))
        cache.savePhoto("/attractions/b/photo?v=1", byteArrayOf(3))

        cache.replaceAll(2, "ro", "u", listOf(attraction("a", 2).copy(photoKey = "/attractions/a/photo?v=2")))

        assertEquals(emptySet(), cache.cachedPhotoUrls())
        assertNull(cache.photo("/attractions/b/photo?v=1"))
    }

    @Test
    fun photosAreStoredByUrl() {
        cache.savePhoto("/p?v=1", byteArrayOf(9, 8, 7))
        assertEquals(listOf<Byte>(9, 8, 7), cache.photo("/p?v=1")?.toList())
    }

    @Test
    fun clearEmptiesEverything() {
        cache.replaceAll(3, "ro", "u", listOf(attraction("a", 1)))
        cache.savePhoto("/p", byteArrayOf(1))
        cache.clear()

        assertEquals(true, cache.isEmpty())
        assertNull(cache.catalogueState())
        assertEquals(0L, cache.catalogueVersion())
        assertNull(cache.photo("/p"))
    }
}
