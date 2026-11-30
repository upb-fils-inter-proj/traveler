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
import ro.upb.traveler.api.RedeemRefusal
import ro.upb.traveler.api.RedeemResponse
import ro.upb.traveler.api.RewardCatalogueDto
import ro.upb.traveler.auth.SessionExpiredException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class MarketModuleTest {
    private val coffee = reward("coffee", 150, listOf(store("p1")))
    private val cake = reward("cake", 400, listOf(store("p1"), store("p2")))
    private val backend = FakeMarketBackend().apply {
        catalogue = { RewardCatalogueDto(200, listOf(coffee, cake)) }
    }
    private val clock = TestClock()

    private fun TestScope.module(): MarketModule {
        var n = 0
        return MarketModule(backend, CoroutineScope(UnconfinedTestDispatcher(testScheduler)), clock, newKey = { "key-${++n}" })
    }

    private fun MarketModule.ready() = assertIs<CatalogueState.Ready>(catalogue.value)

    // --- The reward list ---

    @Test
    fun loadsTheBalanceAndTheRewards() = runTest {
        val m = module()
        assertEquals(CatalogueState.Loading, m.catalogue.value)
        m.load()
        val ready = m.ready()
        assertEquals(200, ready.balance)
        assertEquals(listOf("coffee", "cake"), ready.rewards.map { it.id })
        assertFalse(ready.refreshing)
        assertNull(ready.refreshError)
    }

    @Test
    fun anEmptyCatalogueIsReadyWithNoRewards() = runTest {
        backend.catalogue = { RewardCatalogueDto(30, emptyList()) }
        val m = module()
        m.load()
        assertEquals(CatalogueState.Ready(30, emptyList()), m.catalogue.value)
    }

    @Test
    fun theFirstLoadFailsWithTheReason() = runTest {
        val m = module()
        backend.catalogue = { throw NetworkException(RuntimeException("down")) }
        m.load()
        assertEquals(CatalogueState.Failed(LoadError.NoConnection), m.catalogue.value)

        backend.catalogue = { throw ApiException(503) }
        m.reload()
        assertEquals(CatalogueState.Failed(LoadError.Unavailable), m.catalogue.value)

        backend.catalogue = { throw ApiException(404) }
        m.reload()
        assertEquals(CatalogueState.Failed(LoadError.Unknown), m.catalogue.value)

        backend.catalogue = { throw SessionExpiredException() }
        m.reload()
        assertEquals(CatalogueState.Failed(LoadError.Unknown), m.catalogue.value)
    }

    @Test
    fun tryAgainAfterAnErrorLoads() = runTest {
        val m = module()
        val original = backend.catalogue
        backend.catalogue = { throw NetworkException(RuntimeException("down")) }
        m.load()
        backend.catalogue = original
        m.reload()
        assertEquals(200, m.ready().balance)
    }

    @Test
    fun aFailedRefreshKeepsTheListAndSaysSo() = runTest {
        val m = module()
        m.load()
        backend.catalogue = { throw NetworkException(RuntimeException("down")) }
        m.refresh()
        val ready = m.ready()
        assertEquals(2, ready.rewards.size)
        assertEquals(LoadError.NoConnection, ready.refreshError)
        assertFalse(ready.refreshing)
        // The next refresh clears the message.
        backend.catalogue = { RewardCatalogueDto(250, listOf(coffee)) }
        m.refresh()
        assertEquals(CatalogueState.Ready(250, listOf(coffee)), m.catalogue.value)
    }

    @Test
    fun refreshShowsTheProgressWhileTheListStaysOnScreen() = runTest {
        val m = module()
        m.load()
        val gate = CompletableDeferred<Unit>()
        backend.catalogue = {
            gate.await()
            RewardCatalogueDto(999, listOf(coffee))
        }
        m.refresh()
        val during = m.ready()
        assertTrue(during.refreshing)
        assertEquals(2, during.rewards.size)
        gate.complete(Unit)
        assertEquals(CatalogueState.Ready(999, listOf(coffee)), m.catalogue.value)
    }

    @Test
    fun loadingAgainKeepsWhatIsShown() = runTest {
        val m = module()
        m.load()
        val before = backend.rewardCalls
        m.load()
        assertEquals(before + 1, backend.rewardCalls)
        assertTrue(m.catalogue.value is CatalogueState.Ready)
    }

    // --- Starting a redemption ---

    @Test
    fun aRewardThatIsNotAffordableCannotBeRedeemed() = runTest {
        val m = module()
        m.load()
        m.startRedeem(cake)
        assertEquals(RedeemState.Idle, m.redeem.value)
    }

    @Test
    fun theConfirmationShowsTheRewardTheCostAndTheBalanceAfter() = runTest {
        val m = module()
        m.load()
        m.startRedeem(coffee)
        val confirming = assertIs<RedeemState.Confirming>(m.redeem.value)
        assertEquals(coffee, confirming.reward)
        assertEquals(200, confirming.balance)
        assertEquals(50, confirming.balanceAfter)
        // One store: no choice, it is used.
        assertEquals("p1", confirming.partnerId)
        assertTrue(confirming.canConfirm)
    }

    @Test
    fun aRewardWithSeveralStoresNeedsAChoiceBeforeConfirming() = runTest {
        val rich = reward("big", 100, listOf(store("p1"), store("p2")))
        backend.catalogue = { RewardCatalogueDto(500, listOf(rich)) }
        val m = module()
        m.load()
        m.startRedeem(rich)
        val first = assertIs<RedeemState.Confirming>(m.redeem.value)
        assertNull(first.partnerId)
        assertFalse(first.canConfirm)

        // Confirming without a store sends nothing.
        m.confirm()
        assertTrue(backend.redeemCalls.isEmpty())
        assertIs<RedeemState.Confirming>(m.redeem.value)

        // A store the reward does not have is ignored.
        m.pickStore("other")
        assertNull(assertIs<RedeemState.Confirming>(m.redeem.value).partnerId)

        m.pickStore("p2")
        assertTrue(assertIs<RedeemState.Confirming>(m.redeem.value).canConfirm)
        backend.redeemAnswers += { RedeemResponse.Issued(voucher("v1", balance = 400)) }
        m.confirm()
        assertEquals(listOf(Triple<String, String?, String>("big", "p2", "key-1")), backend.redeemCalls)
    }

    @Test
    fun cancellingTheConfirmationSendsNothing() = runTest {
        val m = module()
        m.load()
        m.startRedeem(coffee)
        m.dismissRedeem()
        assertEquals(RedeemState.Idle, m.redeem.value)
        assertTrue(backend.redeemCalls.isEmpty())
    }

    // --- Redeeming ---

    @Test
    fun confirmingIssuesTheVoucherAndUpdatesTheBalance() = runTest {
        val m = module()
        m.load()
        backend.redeemAnswers += { RedeemResponse.Issued(voucher("v9", balance = 50, title = "Free coffee")) }
        m.startRedeem(coffee)
        m.confirm()

        val issued = assertIs<RedeemState.Issued>(m.redeem.value)
        assertEquals("v9", issued.voucher.id)
        assertEquals("TRVV1.payload.signature", issued.voucher.qrToken)
        assertEquals(listOf(Triple<String, String?, String>("coffee", "p1", "key-1")), backend.redeemCalls)
        // The voucher is in the list, and the screen can open it.
        assertNotNull(m.voucher("v9"))
        assertEquals("v9", (m.vouchers.value as VouchersState.Ready).vouchers.first().id)
        // The list was loaded again from the backend.
        assertEquals(2, backend.rewardCalls)
    }

    @Test
    fun theBalanceFromTheAnswerIsShownEvenBeforeTheListIsRefreshed() = runTest {
        val m = module()
        m.load()
        val gate = CompletableDeferred<Unit>()
        backend.redeemAnswers += { RedeemResponse.Issued(voucher("v9", balance = 50)) }
        // The refresh after the redemption is slow.
        var calls = 0
        val original = backend.catalogue
        backend.catalogue = {
            if (++calls == 1) gate.await()
            original()
        }
        m.startRedeem(coffee)
        m.confirm()
        assertEquals(50, m.ready().balance)
        gate.complete(Unit)
    }

    @Test
    fun whileTheRequestRunsTheStateIsRedeemingAndCannotBeClosed() = runTest {
        val m = module()
        m.load()
        val answer = CompletableDeferred<RedeemResponse>()
        // A suspended backend: the call waits for the answer.
        val slowBackend = object : MarketBackend by backend {
            override suspend fun redeem(rewardId: String, partnerId: String?, idempotencyKey: String): RedeemResponse {
                backend.redeemCalls += Triple(rewardId, partnerId, idempotencyKey)
                return answer.await()
            }
        }
        val slow = MarketModule(slowBackend, CoroutineScope(UnconfinedTestDispatcher(testScheduler)), clock, newKey = { "k" })
        slow.load()
        slow.startRedeem(coffee)
        slow.confirm()
        val redeeming = assertIs<RedeemState.Redeeming>(slow.redeem.value)
        assertEquals("k", redeeming.attempt.idempotencyKey)
        // A second tap on Confirm is not possible (the state is not Confirming any more), and nothing else is sent.
        slow.confirm()
        assertEquals(1, backend.redeemCalls.size)
        slow.dismissRedeem()
        assertIs<RedeemState.Redeeming>(slow.redeem.value)
        slow.startRedeem(coffee)
        assertIs<RedeemState.Redeeming>(slow.redeem.value)
        answer.complete(RedeemResponse.Issued(voucher("v1", balance = 50)))
        assertIs<RedeemState.Issued>(slow.redeem.value)
    }

    // --- Failures with an unknown result: the same key ---

    @Test
    fun aRetryAfterANetworkFailureReusesTheKey() = runTest {
        val m = module()
        m.load()
        backend.redeemAnswers += { throw NetworkException(RuntimeException("down")) }
        backend.redeemAnswers += { RedeemResponse.Issued(voucher("v1", balance = 50)) }
        m.startRedeem(coffee)
        m.confirm()
        val failed = assertIs<RedeemState.Failed>(m.redeem.value)
        assertEquals(RedeemError.NoConnection, failed.error)
        assertTrue(failed.error.canRetry)

        m.retry()
        assertIs<RedeemState.Issued>(m.redeem.value)
        assertEquals(listOf("key-1", "key-1"), backend.redeemCalls.map { it.third })
    }

    @Test
    fun closingTheErrorAndConfirmingAgainStillReusesTheKey() = runTest {
        val m = module()
        m.load()
        backend.redeemAnswers += { throw NetworkException(RuntimeException("down")) }
        backend.redeemAnswers += { RedeemResponse.Issued(voucher("v1", balance = 50)) }
        m.startRedeem(coffee)
        m.confirm()
        m.dismissRedeem()
        // Closing looks at the balance and the vouchers: the request may have gone through.
        assertEquals(1, backend.voucherCalls)
        assertEquals(2, backend.rewardCalls)

        m.startRedeem(coffee)
        m.confirm()
        assertEquals(listOf("key-1", "key-1"), backend.redeemCalls.map { it.third })
    }

    @Test
    fun anotherChoiceGetsAnotherKey() = runTest {
        val m = module()
        backend.catalogue = { RewardCatalogueDto(1000, listOf(coffee, cake)) }
        m.load()
        backend.redeemAnswers += { throw NetworkException(RuntimeException("down")) }
        backend.redeemAnswers += { throw NetworkException(RuntimeException("down")) }
        backend.redeemAnswers += { RedeemResponse.Issued(voucher("v1", balance = 850)) }
        m.startRedeem(coffee)
        m.confirm()
        m.dismissRedeem()
        m.startRedeem(cake)
        m.pickStore("p2")
        m.confirm()
        m.dismissRedeem()
        // The coffee again: its own key from before.
        m.startRedeem(coffee)
        m.confirm()
        assertEquals(listOf("key-1", "key-2", "key-1"), backend.redeemCalls.map { it.third })
        assertEquals(listOf("p1", "p2", "p1"), backend.redeemCalls.map { it.second })
    }

    @Test
    fun aServerErrorMayHaveBeenProcessedSoTheKeyIsKept() = runTest {
        val m = module()
        m.load()
        backend.redeemAnswers += { RedeemResponse.Refused(RedeemRefusal.Unexpected(503)) }
        backend.redeemAnswers += { RedeemResponse.Issued(voucher("v1", balance = 50)) }
        m.startRedeem(coffee)
        m.confirm()
        assertEquals(RedeemError.ServerBusy, assertIs<RedeemState.Failed>(m.redeem.value).error)
        m.retry()
        assertIs<RedeemState.Issued>(m.redeem.value)
        assertEquals(listOf("key-1", "key-1"), backend.redeemCalls.map { it.third })
    }

    @Test
    fun aSuccessEndsTheAttemptSoTheNextRedemptionHasANewKey() = runTest {
        val m = module()
        backend.catalogue = { RewardCatalogueDto(1000, listOf(coffee)) }
        m.load()
        backend.redeemAnswers += { throw NetworkException(RuntimeException("down")) }
        backend.redeemAnswers += { RedeemResponse.Issued(voucher("v1", balance = 850)) }
        backend.redeemAnswers += { RedeemResponse.Issued(voucher("v2", balance = 700)) }
        m.startRedeem(coffee)
        m.confirm()
        m.retry()
        m.dismissRedeem()
        m.startRedeem(coffee)
        m.confirm()
        assertEquals(listOf("key-1", "key-1", "key-2"), backend.redeemCalls.map { it.third })
    }

    // --- Refusals ---

    @Test
    fun notEnoughPointsShowsTheNewBalanceAndRefreshesTheList() = runTest {
        val m = module()
        m.load()
        // The balance dropped on another device; the list now says so.
        backend.catalogue = { RewardCatalogueDto(100, listOf(coffee, cake)) }
        backend.redeemAnswers += { RedeemResponse.Refused(RedeemRefusal.NotEnoughPoints(missingPoints = 50, pointCost = 150, pointsBalance = 100)) }
        m.startRedeem(coffee)
        m.confirm()
        val failed = assertIs<RedeemState.Failed>(m.redeem.value)
        assertEquals(RedeemError.NotEnoughPoints(50), failed.error)
        assertFalse(failed.error.canRetry)
        assertEquals(100, m.ready().balance)
        assertEquals(2, backend.rewardCalls)
        // Now the coffee is missing 50 points.
        assertEquals(50, coffee.missingPoints(m.ready().balance))
        m.startRedeem(coffee)
        assertIs<RedeemState.Failed>(m.redeem.value)
        m.dismissRedeem()
        m.startRedeem(coffee)
        assertEquals(RedeemState.Idle, m.redeem.value)
    }

    @Test
    fun aRefusalIsFinalSoTheNextAttemptHasANewKey() = runTest {
        val m = module()
        m.load()
        backend.redeemAnswers += { RedeemResponse.Refused(RedeemRefusal.RewardUnavailable) }
        backend.redeemAnswers += { RedeemResponse.Issued(voucher("v1", balance = 50)) }
        m.startRedeem(coffee)
        m.confirm()
        assertEquals(RedeemError.RewardUnavailable, assertIs<RedeemState.Failed>(m.redeem.value).error)
        assertFalse(assertIs<RedeemState.Failed>(m.redeem.value).error.canRetry)
        // Retry is not offered: nothing is sent.
        m.retry()
        assertEquals(1, backend.redeemCalls.size)
        m.dismissRedeem()
        m.startRedeem(coffee)
        m.confirm()
        assertEquals(listOf("key-1", "key-2"), backend.redeemCalls.map { it.third })
    }

    @Test
    fun everyRefusalHasItsError() = runTest {
        val cases = listOf(
            RedeemRefusal.RewardUnavailable to RedeemError.RewardUnavailable,
            RedeemRefusal.PartnerRequired to RedeemError.StoreRequired,
            RedeemRefusal.ProfileIncomplete to RedeemError.ProfileIncomplete,
            RedeemRefusal.NotConfigured to RedeemError.NotConfigured,
            RedeemRefusal.KeyReused to RedeemError.Unexpected(409),
            RedeemRefusal.Unexpected(404) to RedeemError.Unexpected(404),
            RedeemRefusal.Unexpected(502) to RedeemError.ServerBusy,
            RedeemRefusal.NotEnoughPoints(null, null, null) to RedeemError.NotEnoughPoints(null),
        )
        for ((refusal, error) in cases) {
            val m = module()
            m.load()
            backend.redeemAnswers += { RedeemResponse.Refused(refusal) }
            m.startRedeem(coffee)
            m.confirm()
            assertEquals(error, assertIs<RedeemState.Failed>(m.redeem.value).error, "for $refusal")
        }
    }

    @Test
    fun refusalsThatNeedNoRefreshDoNotReloadTheList() = runTest {
        val m = module()
        m.load()
        backend.redeemAnswers += { RedeemResponse.Refused(RedeemRefusal.ProfileIncomplete) }
        m.startRedeem(coffee)
        m.confirm()
        assertEquals(1, backend.rewardCalls)
    }

    @Test
    fun anUnknownExceptionIsTreatedAsUnknownResult() = runTest {
        val m = module()
        m.load()
        backend.redeemAnswers += { throw SessionExpiredException() }
        m.startRedeem(coffee)
        m.confirm()
        val failed = assertIs<RedeemState.Failed>(m.redeem.value)
        assertTrue(failed.error.canRetry)
    }

    // --- The voucher list ---

    @Test
    fun theVoucherListLoads() = runTest {
        backend.voucherList = { listOf(voucher("v2"), voucher("v1", status = "expired")) }
        val m = module()
        assertEquals(VouchersState.Loading, m.vouchers.value)
        m.loadVouchers()
        val ready = assertIs<VouchersState.Ready>(m.vouchers.value)
        assertEquals(listOf("v2", "v1"), ready.vouchers.map { it.id })
        assertEquals(VoucherStatus.Issued, m.statusOf(ready.vouchers[0]))
        assertEquals(VoucherStatus.Expired, m.statusOf(ready.vouchers[1]))
    }

    @Test
    fun anEmptyVoucherListIsReadyWithNothing() = runTest {
        val m = module()
        m.loadVouchers()
        assertEquals(VouchersState.Ready(emptyList()), m.vouchers.value)
    }

    @Test
    fun theVoucherListFailsAndRecovers() = runTest {
        val m = module()
        backend.voucherList = { throw NetworkException(RuntimeException("down")) }
        m.loadVouchers()
        assertEquals(VouchersState.Failed(LoadError.NoConnection), m.vouchers.value)
        backend.voucherList = { listOf(voucher("v1")) }
        m.reloadVouchers()
        assertEquals(1, assertIs<VouchersState.Ready>(m.vouchers.value).vouchers.size)
    }

    @Test
    fun aFailedRefreshKeepsTheVouchers() = runTest {
        backend.voucherList = { listOf(voucher("v1")) }
        val m = module()
        m.loadVouchers()
        backend.voucherList = { throw ApiException(500) }
        m.refreshVouchers()
        val ready = assertIs<VouchersState.Ready>(m.vouchers.value)
        assertEquals(1, ready.vouchers.size)
        assertEquals(LoadError.Unavailable, ready.refreshError)
    }

    @Test
    fun aVoucherThatExpiresWhileTheListIsOpenIsShownAsExpired() = runTest {
        backend.voucherList = { listOf(voucher("v1", expiresAt = "2026-12-31T10:00:00Z")) }
        val m = module()
        m.loadVouchers()
        val v = (m.vouchers.value as VouchersState.Ready).vouchers.single()
        clock.now = parseInstantMillis("2026-12-31T09:59:59Z")!!
        assertEquals(VoucherStatus.Issued, m.statusOf(v))
        clock.now = parseInstantMillis("2026-12-31T10:00:01Z")!!
        assertEquals(VoucherStatus.Expired, m.statusOf(v))
    }

    @Test
    fun aNewVoucherStaysInTheListEvenIfTheBackendListIsBehind() = runTest {
        val m = module()
        m.load()
        backend.voucherList = { emptyList() }
        backend.redeemAnswers += { RedeemResponse.Issued(voucher("v9", balance = 50)) }
        m.startRedeem(coffee)
        m.confirm()
        assertEquals(listOf("v9"), (m.vouchers.value as VouchersState.Ready).vouchers.map { it.id })
        assertNotNull(m.voucher("v9"))
        assertNull(m.voucher("unknown"))
    }

    // --- One module per user ---

    @Test
    fun theSameUserGetsTheSameModuleAndAnotherUserANewOne() = runTest {
        val a = MarketModule.forUser("u1") { module() }
        assertSame(a, MarketModule.forUser("u1") { error("not created again") })
        val b = MarketModule.forUser("u2") { module() }
        assertNotEquals(a, b)
        // The data of the first user is gone.
        val c = MarketModule.forUser("u1") { module() }
        assertNotEquals(a, c)
    }
}
