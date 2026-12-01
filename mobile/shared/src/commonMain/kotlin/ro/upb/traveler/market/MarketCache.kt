package ro.upb.traveler.market

import ro.upb.traveler.api.RewardCatalogueDto
import ro.upb.traveler.api.VoucherDto

/** The vouchers of a user as they were saved, and when (epoch milliseconds of the phone's clock). */
data class SavedVouchers(val vouchers: List<VoucherDto>, val savedAtMillis: Long)

/** The marketplace list of a user as it was saved, and when. */
data class SavedRewards(val catalogue: RewardCatalogueDto, val savedAtMillis: Long)

/**
 * The last data of the Vouchers and Marketplace tabs, kept on the phone ([ro.upb.traveler.data.MarketStore], or a fake
 * in the tests). Loads return nothing for a user other than the one who saved. [clear] runs at sign-out and when the
 * account is deleted.
 */
interface MarketCache {
    /** Replaces the saved vouchers of [userId] with [vouchers] (what the backend answered). */
    fun replaceVouchers(userId: String, vouchers: List<VoucherDto>, nowMillis: Long)

    /** Adds or replaces one voucher (a new redemption) without touching the others. */
    fun saveVoucher(userId: String, voucher: VoucherDto, nowMillis: Long)

    fun loadVouchers(userId: String): SavedVouchers?

    fun saveRewards(userId: String, catalogue: RewardCatalogueDto, nowMillis: Long)

    fun loadRewards(userId: String): SavedRewards?

    fun clear()
}

/** No saved data: what a module without a database uses. */
object NoMarketCache : MarketCache {
    override fun replaceVouchers(userId: String, vouchers: List<VoucherDto>, nowMillis: Long) = Unit

    override fun saveVoucher(userId: String, voucher: VoucherDto, nowMillis: Long) = Unit

    override fun loadVouchers(userId: String): SavedVouchers? = null

    override fun saveRewards(userId: String, catalogue: RewardCatalogueDto, nowMillis: Long) = Unit

    override fun loadRewards(userId: String): SavedRewards? = null

    override fun clear() = Unit
}
