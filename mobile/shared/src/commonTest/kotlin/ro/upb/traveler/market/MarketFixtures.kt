package ro.upb.traveler.market

import ro.upb.traveler.api.RedeemResponse
import ro.upb.traveler.api.RewardCatalogueDto
import ro.upb.traveler.api.RewardDto
import ro.upb.traveler.api.RewardLocationDto
import ro.upb.traveler.api.VoucherDto
import ro.upb.traveler.api.VoucherStoreDto
import ro.upb.traveler.auth.EpochClock

fun store(id: String, name: String = "Store $id") = RewardLocationDto(id, name, "Strada $id")

fun reward(id: String, cost: Int, stores: List<RewardLocationDto> = listOf(store("p1")), title: String = "Reward $id") =
    RewardDto(id, title, "Description $id", cost, 30, locations = stores)

fun voucher(
    id: String = "v1",
    status: String = "issued",
    expiresAt: String = "2026-12-31T10:00:00Z",
    token: String? = if (status == "issued") "TRVV1.payload.signature" else null,
    balance: Int? = null,
    usedAt: String? = null,
    title: String = "Free coffee",
) = VoucherDto(id, title, VoucherStoreDto("p1", "Cafe Central", "Strada Mare 1"), 150, status, "2026-12-01T10:00:00Z", expiresAt, usedAt, token, balance)

/** A clock set by the test. */
class TestClock(var now: Long = 0L) : EpochClock {
    override fun nowMillis() = now
}

/** Scripted backend: the tests queue the answers and read the calls. */
class FakeMarketBackend : MarketBackend {
    var catalogue: suspend () -> RewardCatalogueDto = { RewardCatalogueDto(0, emptyList()) }
    var voucherList: suspend () -> List<VoucherDto> = { emptyList() }
    val redeemAnswers = ArrayDeque<suspend () -> RedeemResponse>()

    var rewardCalls = 0
    var voucherCalls = 0
    val redeemCalls = mutableListOf<Triple<String, String?, String>>()

    override suspend fun rewards(): RewardCatalogueDto {
        rewardCalls++
        return catalogue()
    }

    override suspend fun vouchers(): List<VoucherDto> {
        voucherCalls++
        return voucherList()
    }

    override suspend fun redeem(rewardId: String, partnerId: String?, idempotencyKey: String): RedeemResponse {
        redeemCalls += Triple(rewardId, partnerId, idempotencyKey)
        return redeemAnswers.removeFirst()()
    }
}
