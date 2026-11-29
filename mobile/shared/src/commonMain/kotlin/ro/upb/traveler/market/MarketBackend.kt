package ro.upb.traveler.market

import ro.upb.traveler.api.RedeemResponse
import ro.upb.traveler.api.RewardCatalogueDto
import ro.upb.traveler.api.TouristApi
import ro.upb.traveler.api.VoucherDto

/** What the marketplace and the vouchers need from the backend. The tests replace it with a fake. */
interface MarketBackend {
    suspend fun rewards(): RewardCatalogueDto

    suspend fun redeem(rewardId: String, partnerId: String?, idempotencyKey: String): RedeemResponse

    suspend fun vouchers(): List<VoucherDto>
}

/** The real backend: the calls of [TouristApi]. */
class TouristMarketBackend(private val api: TouristApi) : MarketBackend {
    override suspend fun rewards() = api.rewards()

    override suspend fun redeem(rewardId: String, partnerId: String?, idempotencyKey: String) =
        api.redeem(rewardId, partnerId, idempotencyKey)

    override suspend fun vouchers() = api.myVouchers()
}
