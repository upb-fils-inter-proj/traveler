@file:OptIn(ExperimentalCoroutinesApi::class)

package ro.upb.traveler.market

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import ro.upb.traveler.api.ApiException
import ro.upb.traveler.api.NetworkException
import ro.upb.traveler.api.RedeemResponse
import ro.upb.traveler.api.RewardCatalogueDto
import ro.upb.traveler.api.VoucherDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A cache in memory that behaves like the database: one user at a time. */
class FakeMarketCache : MarketCache {
    var userId: String? = null
    var vouchers: List<VoucherDto>? = null
    var vouchersAt = 0L
    var rewards: RewardCatalogueDto? = null
    var rewardsAt = 0L
    var cleared = 0
    var failing = false

    private fun check() {
        if (failing) error("disk full")
    }

    override fun replaceVouchers(userId: String, vouchers: List<VoucherDto>, nowMillis: Long) {
        check()
        this.userId = userId
        this.vouchers = vouchers
        vouchersAt = nowMillis
    }

    override fun saveVoucher(userId: String, voucher: VoucherDto, nowMillis: Long) {
        check()
        if (vouchers == null) vouchersAt = nowMillis
        this.userId = userId
        vouchers = listOf(voucher) + vouchers.orEmpty().filter { it.id != voucher.id }
    }

    override fun loadVouchers(userId: String): SavedVouchers? {
        check()
        val list = vouchers ?: return null
        return if (this.userId == userId) SavedVouchers(list, vouchersAt) else null
    }

    override fun saveRewards(userId: String, catalogue: RewardCatalogueDto, nowMillis: Long) {
        check()
        this.userId = userId
        rewards = catalogue
        rewardsAt = nowMillis
    }

    override fun loadRewards(userId: String): SavedRewards? {
        check()
        val saved = rewards ?: return null
        return if (this.userId == userId) SavedRewards(saved, rewardsAt) else null
    }

    override fun clear() {
        cleared++
        vouchers = null
        rewards = null
        userId = null
    }
}

/** The offline wallet: what is saved, what is shown when the backend cannot be reached, and what is forgotten at sign-out. */
class MarketWalletTest {
    private val coffee = reward("coffee", 150)
    private val backend = FakeMarketBackend().apply { catalogue = { RewardCatalogueDto(200, listOf(coffee)) } }
    private val clock = TestClock(1_000)
    private val cache = FakeMarketCache()

    private fun TestScope.module(userId: String = "u1", store: MarketCache = cache): MarketModule {
        var n = 0
        return MarketModule(backend, CoroutineScope(UnconfinedTestDispatcher(testScheduler)), clock, { "key-${++n}" }, store, userId)
    }

    private val down: suspend () -> Nothing = { throw NetworkException(RuntimeException("down")) }

    // --- Saved after a good answer ---

    @Test
    fun theVouchersAreSavedAfterEveryGoodLoad() = runTest {
        backend.voucherList = { listOf(voucher("v1"), voucher("v2", status = "used")) }
        val m = module()
        m.loadVouchers()

        assertEquals(listOf("v1", "v2"), cache.vouchers?.map { it.id })
        assertEquals("TRVV1.payload.signature", cache.vouchers?.first()?.qrToken)
        assertEquals(1_000, cache.vouchersAt)

        clock.now = 2_000
        backend.voucherList = { listOf(voucher("v1", status = "used")) }
        m.refreshVouchers()
        assertEquals(listOf("v1"), cache.vouchers?.map { it.id })
        assertEquals("used", cache.vouchers?.single()?.status)
        assertEquals(2_000, cache.vouchersAt)
    }

    @Test
    fun theRewardsAreSavedAfterEveryGoodLoad() = runTest {
        module().load()
        assertEquals(RewardCatalogueDto(200, listOf(coffee)), cache.rewards)
        assertEquals(1_000, cache.rewardsAt)
    }

    @Test
    fun aVoucherIsSavedRightAfterItIsRedeemedAndKeepsTheOtherOnes() = runTest {
        backend.voucherList = { listOf(voucher("old")) }
        val m = module()
        m.load()
        m.loadVouchers()
        // The list endpoint is behind: the saved copy must still have the new voucher.
        backend.voucherList = down
        backend.redeemAnswers += { RedeemResponse.Issued(voucher("new", balance = 50)) }
        m.startRedeem(coffee)
        m.confirm()

        assertEquals(listOf("new", "old"), cache.vouchers?.map { it.id })
        assertEquals("TRVV1.payload.signature", cache.vouchers?.first()?.qrToken)
        // The balance of the answer is not part of the voucher and is not stored with it.
        assertNull(cache.vouchers?.first()?.pointsBalance)
    }

    @Test
    fun aRedemptionBeforeTheListIsLoadedDoesNotHideTheSavedVouchers() = runTest {
        cache.replaceVouchers("u1", listOf(voucher("old")), 500)
        backend.voucherList = down
        backend.redeemAnswers += { RedeemResponse.Issued(voucher("new", balance = 50)) }
        val m = module()
        m.load()
        m.startRedeem(coffee)
        m.confirm()

        val ready = assertIs<VouchersState.Ready>(m.vouchers.value)
        assertEquals(listOf("new", "old"), ready.vouchers.map { it.id })
        assertEquals(listOf("new", "old"), cache.vouchers?.map { it.id })
    }

    // --- Shown when the load fails ---

    @Test
    fun theSavedVouchersAreShownWithTheirQrWhenThereIsNoNetwork() = runTest {
        backend.voucherList = { listOf(voucher("v1")) }
        module().loadVouchers()

        // The app starts again without signal.
        clock.now = 9_000
        backend.voucherList = down
        val m = module()
        m.loadVouchers()

        val ready = assertIs<VouchersState.Ready>(m.vouchers.value)
        assertEquals(1_000, ready.savedAtMillis)
        assertTrue(ready.fromPhone)
        assertEquals(LoadError.NoConnection, ready.refreshError)
        assertEquals("TRVV1.payload.signature", m.voucher("v1")?.qrToken)
        assertEquals(VoucherStatus.Issued, m.statusOf(ready.vouchers.single()))
    }

    @Test
    fun theSavedVouchersAreShownFor5xxAnd503() = runTest {
        backend.voucherList = { listOf(voucher("v1")) }
        module().loadVouchers()
        for (status in listOf(500, 503)) {
            backend.voucherList = { throw ApiException(status) }
            val m = module()
            m.loadVouchers()
            val ready = assertIs<VouchersState.Ready>(m.vouchers.value)
            assertEquals(LoadError.Unavailable, ready.refreshError)
            assertEquals(listOf("v1"), ready.vouchers.map { it.id })
            assertNotNull(ready.savedAtMillis)
        }
    }

    @Test
    fun withNothingSavedTheErrorIsShownAsBefore() = runTest {
        backend.voucherList = down
        val m = module()
        m.loadVouchers()
        assertEquals(VouchersState.Failed(LoadError.NoConnection), m.vouchers.value)
    }

    @Test
    fun theVouchersOfAnotherUserAreNeverShown() = runTest {
        backend.voucherList = { listOf(voucher("v1")) }
        module("u1").loadVouchers()
        backend.voucherList = down
        val other = module("u2")
        other.loadVouchers()
        assertEquals(VouchersState.Failed(LoadError.NoConnection), other.vouchers.value)
    }

    @Test
    fun aGoodRefreshReplacesTheSavedCopyOnScreen() = runTest {
        backend.voucherList = { listOf(voucher("v1")) }
        module().loadVouchers()
        backend.voucherList = down
        val m = module()
        m.loadVouchers()
        assertTrue(assertIs<VouchersState.Ready>(m.vouchers.value).fromPhone)

        backend.voucherList = { listOf(voucher("v1", status = "used")) }
        m.refreshVouchers()
        val ready = assertIs<VouchersState.Ready>(m.vouchers.value)
        assertFalse(ready.fromPhone)
        assertNull(ready.refreshError)
        assertEquals("used", ready.vouchers.single().status)
    }

    @Test
    fun aFailedRefreshOfAListThatCameFromTheBackendKeepsItAsItWas() = runTest {
        backend.voucherList = { listOf(voucher("v1")) }
        val m = module()
        m.loadVouchers()
        backend.voucherList = down
        m.refreshVouchers()
        val ready = assertIs<VouchersState.Ready>(m.vouchers.value)
        assertNull(ready.savedAtMillis)
        assertEquals(LoadError.NoConnection, ready.refreshError)
    }

    @Test
    fun aSavedVoucherWhoseValidityHasPassedIsNotUsable() = runTest {
        backend.voucherList = { listOf(voucher("v1", expiresAt = "2026-12-31T10:00:00Z")) }
        module().loadVouchers()

        backend.voucherList = down
        clock.now = parseInstantMillis("2026-12-31T10:00:01Z")!!
        val m = module()
        m.loadVouchers()

        val saved = assertIs<VouchersState.Ready>(m.vouchers.value).vouchers.single()
        // The status that was saved is not changed on the phone, but the voucher is shown as expired.
        assertEquals("issued", saved.status)
        assertEquals(VoucherStatus.Expired, m.statusOf(saved))
    }

    @Test
    fun theSavedVouchersAreShownWhenTheServiceIsSwitchedOffWithoutCallingTheBackend() = runTest {
        backend.voucherList = { listOf(voucher("v1")) }
        module().loadVouchers()
        val calls = backend.voucherCalls

        val m = module()
        m.showSavedVouchers()

        assertEquals(calls, backend.voucherCalls)
        assertEquals(listOf("v1"), assertIs<VouchersState.Ready>(m.vouchers.value).vouchers.map { it.id })
        assertTrue(assertIs<VouchersState.Ready>(m.vouchers.value).fromPhone)
    }

    @Test
    fun switchedOffWithNothingSavedIsUnavailable() = runTest {
        val m = module()
        m.showSavedVouchers()
        m.showSavedRewards()
        assertEquals(VouchersState.Failed(LoadError.Unavailable), m.vouchers.value)
        assertEquals(CatalogueState.Failed(LoadError.Unavailable), m.catalogue.value)
    }

    @Test
    fun aCacheThatFailsDoesNotBreakTheScreens() = runTest {
        cache.failing = true
        backend.voucherList = { listOf(voucher("v1")) }
        val m = module()
        m.load()
        m.loadVouchers()
        assertEquals(1, assertIs<VouchersState.Ready>(m.vouchers.value).vouchers.size)
        assertIs<CatalogueState.Ready>(m.catalogue.value)

        backend.voucherList = down
        backend.catalogue = down
        val again = module()
        again.loadVouchers()
        again.load()
        assertEquals(VouchersState.Failed(LoadError.NoConnection), again.vouchers.value)
        assertEquals(CatalogueState.Failed(LoadError.NoConnection), again.catalogue.value)
    }

    // --- The rewards from the last data ---

    @Test
    fun theSavedRewardsAreShownWhenTheBackendIsDown() = runTest {
        module().load()
        clock.now = 5_000
        backend.catalogue = { throw ApiException(503) }
        val m = module()
        m.load()

        val ready = assertIs<CatalogueState.Ready>(m.catalogue.value)
        assertEquals(200, ready.balance)
        assertEquals(listOf("coffee"), ready.rewards.map { it.id })
        assertEquals(1_000, ready.savedAtMillis)
        assertEquals(LoadError.Unavailable, ready.refreshError)
    }

    @Test
    fun redeemingIsOffWhileTheListComesFromThePhone() = runTest {
        module().load()
        backend.catalogue = down
        val m = module()
        m.load()
        assertTrue(assertIs<CatalogueState.Ready>(m.catalogue.value).fromPhone)

        m.startRedeem(coffee)

        assertEquals(RedeemState.Idle, m.redeem.value)
        assertTrue(backend.redeemCalls.isEmpty())
    }

    @Test
    fun redeemingWorksAgainWhenTheBackendIsBack() = runTest {
        module().load()
        backend.catalogue = down
        val m = module()
        m.load()

        backend.catalogue = { RewardCatalogueDto(200, listOf(coffee)) }
        m.refresh()
        m.startRedeem(coffee)

        assertIs<RedeemState.Confirming>(m.redeem.value)
        assertFalse(assertIs<CatalogueState.Ready>(m.catalogue.value).fromPhone)
    }

    @Test
    fun withNoSavedRewardsTheFailureIsShown() = runTest {
        backend.catalogue = down
        val m = module()
        m.load()
        assertEquals(CatalogueState.Failed(LoadError.NoConnection), m.catalogue.value)
    }

    // --- Sign-out and deletion of the account ---

    @Test
    fun clearForgetsTheSavedDataAndWhatIsOnScreen() = runTest {
        backend.voucherList = { listOf(voucher("v1")) }
        backend.redeemAnswers += { RedeemResponse.Issued(voucher("v9", balance = 50)) }
        val m = module()
        m.load()
        m.loadVouchers()
        m.startRedeem(coffee)
        m.confirm()
        assertNotNull(m.voucher("v9"))
        assertNotNull(cache.vouchers)
        assertNotNull(cache.rewards)

        m.clear()

        assertNull(cache.vouchers)
        assertNull(cache.rewards)
        assertEquals(VouchersState.Loading, m.vouchers.value)
        assertEquals(CatalogueState.Loading, m.catalogue.value)
        assertEquals(RedeemState.Idle, m.redeem.value)
        assertNull(m.voucher("v9"))
    }

    @Test
    fun afterClearNothingIsShownOfflineEvenForTheSameUser() = runTest {
        backend.voucherList = { listOf(voucher("v1")) }
        val m = module()
        m.load()
        m.loadVouchers()
        m.clear()

        backend.voucherList = down
        backend.catalogue = down
        m.loadVouchers()
        m.load()
        assertEquals(VouchersState.Failed(LoadError.NoConnection), m.vouchers.value)
        assertEquals(CatalogueState.Failed(LoadError.NoConnection), m.catalogue.value)
    }

    @Test
    fun aRedemptionThatIsStillRunningLeavesNothingAfterClear() = runTest {
        val answer = CompletableDeferred<RedeemResponse>()
        backend.redeemAnswers += { answer.await() }
        val m = module()
        m.load()
        m.startRedeem(coffee)
        m.confirm()
        assertIs<RedeemState.Redeeming>(m.redeem.value)

        m.clear()
        answer.complete(RedeemResponse.Issued(voucher("late", balance = 50)))

        assertNull(cache.vouchers)
        assertEquals(RedeemState.Idle, m.redeem.value)
    }
}
