@file:OptIn(ExperimentalCoroutinesApi::class)

package ro.upb.traveler.data

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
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
import ro.upb.traveler.auth.json
import ro.upb.traveler.db.TravelerDatabase
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CatalogueSyncTest {
    private lateinit var driver: JdbcSqliteDriver
    private lateinit var cache: AttractionCache
    private var lang = "ro"
    private var userId = "user-1"
    private val clock = FakeClock()

    @BeforeTest
    fun setUp() {
        driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        TravelerDatabase.Schema.create(driver)
        cache = AttractionCache(TravelerDatabase(driver))
    }

    @AfterTest
    fun tearDown() = driver.close()

    private fun catalogue(version: Long, vararg items: String) = """{"version":$version,"attractions":[${items.joinToString(",")}]}"""

    private fun item(id: String, name: String, claimed: Boolean = false, danger: Boolean = false, photo: String? = null) =
        """{"id":"$id","status":"open","location":{"lat":45.36009,"lon":25.54273},"pointValue":10,"visitMinutes":15,
        "dangerFlag":$danger,"dangerMessage":${if (danger) "\"Atenție\"" else "null"},"dangerRadiusM":${if (danger) 120 else 0},
        "name":"$name","description":"d","history":"h","photoUrl":${photo?.let { "\"$it\"" } ?: "null"},"claimed":$claimed}"""

    private fun setup(handler: MockRequestHandleScope.(HttpRequestData) -> HttpResponseData): Pair<Recorder, CatalogueSync> {
        val rec = Recorder(handler)
        val tokens = TokenManager(InMemoryTokenStore(StoredTokens("tok", clock.now + 600_000, "r1", clock.now)), OidcClient(rec.client, TEST_CONFIG), clock)
        val api = TouristApi(ApiClient(rec.client, "https://api.test", tokens), rec.client, "https://api.test")
        return rec to CatalogueSync(api, cache, userId = userId, language = { lang })
    }

    private fun Recorder.catalogueRequests() = to("/attractions")

    @Test
    fun firstSyncAsksForEverythingAndStoresTheCatalogue() = runTest {
        val (rec, sync) = setup { json(catalogue(5, item("a", "Castelul Peleș", claimed = true), item("b", "Mănăstirea Sinaia"))) }

        val result = sync.sync()

        assertEquals(SyncResult.Updated(2), result)
        val request = rec.catalogueRequests().single()
        assertEquals("ro", request.url.parameters["lang"])
        assertNull(request.url.parameters["version"])
        assertEquals("Bearer tok", request.headers[HttpHeaders.Authorization])
        assertEquals(CatalogueState(5, "ro", "user-1"), cache.catalogueState())
        assertEquals(listOf("Castelul Peleș", "Mănăstirea Sinaia"), cache.attractions().map { it.name_ro })
        assertEquals(listOf(true, false), cache.attractions().map { it.claimed })
    }

    @Test
    fun answer200ReplacesTheCacheAndSendsTheStoredVersion() = runTest {
        var body = catalogue(5, item("a", "Vechi"), item("b", "Șters"))
        val (rec, sync) = setup { json(body) }
        sync.sync()
        body = catalogue(6, item("a", "Nou", claimed = true, danger = true))

        val result = sync.sync()

        assertEquals(SyncResult.Updated(1), result)
        assertEquals("5", rec.catalogueRequests().last().url.parameters["version"])
        val stored = cache.attractions().single()
        assertEquals("Nou", stored.name_ro)
        assertEquals(true, stored.claimed)
        assertEquals(true, stored.danger_flag)
        assertEquals(120L, stored.danger_radius_m)
        assertEquals(6L, cache.catalogueVersion())
    }

    @Test
    fun answer304KeepsTheCache() = runTest {
        var notModified = false
        val (_, sync) = setup {
            if (notModified) respond304() else json(catalogue(5, item("a", "Castelul Peleș")))
        }
        sync.sync()
        notModified = true

        assertEquals(SyncResult.NotModified, sync.sync())
        assertEquals(listOf("Castelul Peleș"), cache.attractions().map { it.name_ro })
        assertEquals(5L, cache.catalogueVersion())
    }

    @Test
    fun aFailureKeepsTheCache() = runTest {
        var failure: String? = null
        val (_, sync) = setup {
            when (failure) {
                "500" -> json("{}", HttpStatusCode.InternalServerError)
                "network" -> throw java.io.IOException("no route")
                "garbage" -> json("not json")
                else -> json(catalogue(5, item("a", "Castelul Peleș")))
            }
        }
        sync.sync()

        for (mode in listOf("500", "network", "garbage")) {
            failure = mode
            assertIs<SyncResult.Failed>(sync.sync(), mode)
            assertEquals(listOf("Castelul Peleș"), cache.attractions().map { it.name_ro }, mode)
            assertEquals(5L, cache.catalogueVersion(), mode)
        }
    }

    @Test
    fun anotherUserGetsAFreshCatalogueNotTheClaimsOfTheFirst() = runTest {
        val (rec, sync) = setup { json(catalogue(5, item("a", "Castelul Peleș", claimed = userId == "user-1"))) }
        sync.sync()
        userId = "user-2"
        val (rec2, sync2) = setup { json(catalogue(5, item("a", "Castelul Peleș", claimed = false))) }

        // Same version number, but it is another user: the cache of the first one must not be reused.
        assertEquals(SyncResult.Updated(1), sync2.sync())
        assertNull(rec2.catalogueRequests().single().url.parameters["version"])
        assertEquals(false, cache.attractions().single().claimed)
        assertEquals("user-2", cache.catalogueState()?.userId)
        assertEquals(1, rec.catalogueRequests().size)
    }

    @Test
    fun aFailureForAnotherUserDoesNotShowTheClaimsOfTheFirst() = runTest {
        val (_, sync) = setup { json(catalogue(5, item("a", "Castelul Peleș", claimed = true))) }
        sync.sync()
        userId = "user-2"
        val (_, sync2) = setup { json("{}", HttpStatusCode.ServiceUnavailable) }

        assertIs<SyncResult.Failed>(sync2.sync())
        assertTrue(cache.isEmpty())
    }

    @Test
    fun aChangeOfLanguageLoadsTheTextsAgain() = runTest {
        val (rec, sync) = setup { req ->
            json(catalogue(5, item("a", if (req.url.parameters["lang"] == "en") "Peleș Castle" else "Castelul Peleș")))
        }
        sync.sync()
        lang = "en"

        sync.sync()

        assertNull(rec.catalogueRequests().last().url.parameters["version"])
        assertEquals("en", rec.catalogueRequests().last().url.parameters["lang"])
        val stored = cache.attractions().single()
        assertEquals("Peleș Castle", stored.name_en)
        assertEquals("", stored.name_ro)
        assertEquals("en", cache.catalogueState()?.lang)
    }

    @Test
    fun pollsEvery20SecondsSoADangerFlagIsOnTheMapWithin30() = runTest {
        var calls = 0
        val job = launch { pollEvery(CATALOGUE_POLL_INTERVAL_MS) { calls++ } }

        runCurrent()
        assertEquals(1, calls)
        advanceTimeBy(19_000)
        assertEquals(1, calls)
        advanceTimeBy(2_000)
        assertEquals(2, calls)
        advanceTimeBy(20_000)
        assertEquals(3, calls)
        job.cancel()
        assertEquals(20_000L, CATALOGUE_POLL_INTERVAL_MS)
        assertTrue(CATALOGUE_POLL_INTERVAL_MS <= 20_000L, "must leave margin under the 30 s criterion")
    }

    @Test
    fun theUnchangedPollIs304AndAFlagAppearsOnTheNextPoll() = runTest {
        var body = catalogue(5, item("a", "Castelul Peleș"))
        var current = "5"
        val (rec, sync) = setup { req ->
            if (req.url.parameters["version"] == current) respond304() else json(body)
        }

        assertEquals(SyncResult.Updated(1), sync.sync())
        assertNull(rec.catalogueRequests().single().url.parameters["version"])
        // The next poll is conditional and costs a 304 with no body.
        assertEquals(SyncResult.NotModified, sync.sync())
        assertEquals("5", rec.catalogueRequests().last().url.parameters["version"])
        assertEquals(false, cache.attractions().single().danger_flag)

        // The backend now answers another version with the flag: the next poll shows it.
        body = catalogue(5_010_000, item("a", "Castelul Peleș", danger = true))
        current = "5010000"
        assertEquals(SyncResult.Updated(1), sync.sync())

        assertEquals(true, cache.attractions().single().danger_flag)
        assertEquals(5_010_000L, cache.catalogueVersion())
    }

    private fun MockRequestHandleScope.respond304(): HttpResponseData =
        respond("", HttpStatusCode.NotModified)
}
