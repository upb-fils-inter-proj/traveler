package ro.upb.traveler.data

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import ro.upb.traveler.api.RewardCatalogueDto
import ro.upb.traveler.api.RewardDto
import ro.upb.traveler.api.RewardLocationDto
import ro.upb.traveler.api.VoucherDto
import ro.upb.traveler.api.VoucherStoreDto
import ro.upb.traveler.db.TravelerDatabase
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The vouchers and the rewards of the offline wallet in the local database. */
class MarketStoreTest {
    private lateinit var driver: JdbcSqliteDriver
    private lateinit var store: MarketStore

    private fun voucher(id: String, issuedAt: String = "2026-12-01T10:00:00Z", status: String = "issued", token: String? = "TOKEN-$id") =
        VoucherDto(id, "Cafea $id", VoucherStoreDto("p1", "Cafe Central", "Strada Mare 1"), 150, status, issuedAt, "2026-12-31T10:00:00Z", null, token, pointsBalance = null)

    private val catalogue = RewardCatalogueDto(
        200,
        listOf(
            RewardDto("coffee", "Cafea", "O cafea", 150, 30, true, 0, listOf(RewardLocationDto("p1", "Cafe Central", "Strada Mare 1"))),
            RewardDto("cake", "Tort", "", 400, 0, false, 200, listOf(RewardLocationDto("p1", "A"), RewardLocationDto("p2", "B", "Str. B"))),
        ),
    )

    @BeforeTest
    fun setUp() {
        driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        TravelerDatabase.Schema.create(driver)
        store = MarketStore(TravelerDatabase(driver))
    }

    @AfterTest
    fun tearDown() = driver.close()

    @Test
    fun nothingIsSavedAtFirst() {
        assertNull(store.loadVouchers("u"))
        assertNull(store.loadRewards("u"))
    }

    @Test
    fun theVouchersKeepEverythingTheScreenNeedsNewestFirst() {
        val old = voucher("old", "2026-11-01T10:00:00Z", "used", token = null).copy(usedAt = "2026-11-02T10:00:00Z")
        val new = voucher("new", "2026-12-01T10:00:00Z")
        store.replaceVouchers("u", listOf(old, new), 1_000)

        val saved = store.loadVouchers("u")!!
        assertEquals(1_000, saved.savedAtMillis)
        assertEquals(listOf(new, old), saved.vouchers)
    }

    @Test
    fun aNewFullAnswerReplacesTheOldVouchers() {
        store.replaceVouchers("u", listOf(voucher("a"), voucher("b")), 1_000)
        store.replaceVouchers("u", listOf(voucher("b", status = "used", token = null)), 2_000)

        val saved = store.loadVouchers("u")!!
        assertEquals(listOf("b"), saved.vouchers.map { it.id })
        assertEquals("used", saved.vouchers.single().status)
        assertEquals(2_000, saved.savedAtMillis)
    }

    @Test
    fun aSingleVoucherIsAddedWithoutTouchingTheOthersOrTheirTime() {
        store.replaceVouchers("u", listOf(voucher("a", "2026-11-01T10:00:00Z")), 1_000)
        store.saveVoucher("u", voucher("b", "2026-12-01T10:00:00Z"), 5_000)

        val saved = store.loadVouchers("u")!!
        assertEquals(listOf("b", "a"), saved.vouchers.map { it.id })
        assertEquals(1_000, saved.savedAtMillis)
    }

    @Test
    fun aSingleVoucherOnAnEmptyWalletGetsItsOwnTime() {
        store.saveVoucher("u", voucher("a"), 5_000)
        assertEquals(5_000, store.loadVouchers("u")!!.savedAtMillis)
    }

    @Test
    fun theRewardsKeepTheirStoresAndTheBalance() {
        store.saveRewards("u", catalogue, 7_000)

        val saved = store.loadRewards("u")!!
        assertEquals(7_000, saved.savedAtMillis)
        assertEquals(catalogue, saved.catalogue)
    }

    @Test
    fun theDataOfAnotherUserIsNeverReturnedAndIsDeleted() {
        store.replaceVouchers("u", listOf(voucher("a")), 1_000)
        store.saveRewards("u", catalogue, 1_000)

        assertNull(store.loadVouchers("other"))
        assertNull(store.loadRewards("u"))
        assertNull(store.loadVouchers("u"))
    }

    @Test
    fun aVoucherOfAnotherUserIsNotMixedIn() {
        store.replaceVouchers("u", listOf(voucher("a")), 1_000)
        store.saveVoucher("other", voucher("b"), 2_000)

        assertEquals(listOf("b"), store.loadVouchers("other")!!.vouchers.map { it.id })
        assertNull(store.loadVouchers("u"))
    }

    @Test
    fun clearRemovesEverything() {
        store.replaceVouchers("u", listOf(voucher("a")), 1_000)
        store.saveRewards("u", catalogue, 1_000)

        store.clear()

        assertNull(store.loadVouchers("u"))
        assertNull(store.loadRewards("u"))
    }
}
