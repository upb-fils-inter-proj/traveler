package ro.upb.traveler.data

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import ro.upb.traveler.api.ApiClient
import ro.upb.traveler.api.TouristApi
import ro.upb.traveler.auth.FakeClock
import ro.upb.traveler.auth.InMemoryTokenStore
import ro.upb.traveler.auth.OidcClient
import ro.upb.traveler.auth.Recorder
import ro.upb.traveler.auth.StoredTokens
import ro.upb.traveler.auth.TEST_CONFIG
import ro.upb.traveler.auth.TokenManager
import ro.upb.traveler.db.TravelerDatabase
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PhotoStoreTest {
    private lateinit var driver: JdbcSqliteDriver
    private lateinit var cache: AttractionCache
    private val clock = FakeClock()
    private val webp = byteArrayOf(0x52, 0x49, 0x46, 0x46, 1, 2, 3)

    @BeforeTest
    fun setUp() {
        driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        TravelerDatabase.Schema.create(driver)
        cache = AttractionCache(TravelerDatabase(driver))
    }

    @AfterTest
    fun tearDown() = driver.close()

    private fun store(missing: Set<String> = emptySet()): Pair<Recorder, PhotoStore> {
        val rec = Recorder { req ->
            if (req.url.encodedPath + "?" + req.url.encodedQuery in missing) {
                respond("", HttpStatusCode.NotFound)
            } else {
                respond(webp, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "image/webp"))
            }
        }
        val tokens = TokenManager(InMemoryTokenStore(StoredTokens("tok", clock.now + 600_000, "r1", clock.now)), OidcClient(rec.client, TEST_CONFIG), clock)
        val api = TouristApi(ApiClient(rec.client, "https://api.test", tokens), rec.client, "https://api.test")
        return rec to PhotoStore(api, cache)
    }

    @Test
    fun downloadsWithTheBearerTokenAndKeepsThePhotoOnDisk() = runTest {
        val (rec, photos) = store()

        assertEquals(webp.toList(), photos.get("/attractions/a/photo?v=3")?.toList())
        assertEquals(webp.toList(), photos.get("/attractions/a/photo?v=3")?.toList())

        assertEquals(1, rec.requests.size)
        assertEquals("Bearer tok", rec.requests.single().headers[HttpHeaders.Authorization])
        assertEquals("3", rec.requests.single().url.parameters["v"])
        assertEquals(webp.toList(), cache.photo("/attractions/a/photo?v=3")?.toList())
    }

    @Test
    fun aMissingPhotoIsNull() = runTest {
        val (_, photos) = store(missing = setOf("/attractions/a/photo?v=1"))
        assertNull(photos.get("/attractions/a/photo?v=1"))
        assertNull(cache.photo("/attractions/a/photo?v=1"))
    }

    @Test
    fun prefetchSkipsThePhotosThatAreStored() = runTest {
        cache.savePhoto("/attractions/a/photo?v=1", byteArrayOf(1))
        val (rec, photos) = store()

        photos.prefetch(listOf("/attractions/a/photo?v=1", "/attractions/b/photo?v=1", "/attractions/c/photo?v=1"))

        assertEquals(setOf("/attractions/b/photo", "/attractions/c/photo"), rec.requests.map { it.url.encodedPath }.toSet())
        assertEquals(3, cache.cachedPhotoUrls().size)
    }
}
