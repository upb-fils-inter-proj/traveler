package ro.upb.traveler.data

import kotlinx.serialization.builtins.ListSerializer
import ro.upb.traveler.api.AppJson
import ro.upb.traveler.api.RewardCatalogueDto
import ro.upb.traveler.api.RewardDto
import ro.upb.traveler.api.RewardLocationDto
import ro.upb.traveler.api.VoucherDto
import ro.upb.traveler.api.VoucherStoreDto
import ro.upb.traveler.db.TravelerDatabase
import ro.upb.traveler.market.MarketCache
import ro.upb.traveler.market.SavedRewards
import ro.upb.traveler.market.SavedVouchers

/**
 * The vouchers and the rewards list in the local database, for the offline wallet. Like the attraction cache it belongs
 * to one user: a call for another user finds nothing and removes what was there.
 */
class MarketStore(private val database: TravelerDatabase) : MarketCache {
    private val queries get() = database.marketQueries
    private val locationsSerializer = ListSerializer(RewardLocationDto.serializer())

    override fun replaceVouchers(userId: String, vouchers: List<VoucherDto>, nowMillis: Long) {
        database.transaction {
            queries.deleteVouchers()
            vouchers.forEach(::insert)
            queries.saveWalletState(userId, nowMillis)
        }
    }

    override fun saveVoucher(userId: String, voucher: VoucherDto, nowMillis: Long) {
        database.transaction {
            val state = queries.selectWalletState().executeAsOneOrNull()
            if (state != null && state.user_id != userId) queries.deleteVouchers()
            insert(voucher)
            // The other vouchers are as old as they were: the time of the list changes only for a full answer.
            val savedAt = state?.takeIf { it.user_id == userId }?.saved_at ?: nowMillis
            queries.saveWalletState(userId, savedAt)
        }
    }

    private fun insert(v: VoucherDto) {
        queries.saveVoucher(
            v.id, v.rewardTitle, v.store.partnerId, v.store.name, v.store.address, v.pointsSpent.toLong(),
            v.status, v.issuedAt, v.expiresAt, v.usedAt, v.qrToken,
        )
    }

    override fun loadVouchers(userId: String): SavedVouchers? {
        val state = queries.selectWalletState().executeAsOneOrNull() ?: return null
        if (state.user_id != userId) {
            clear()
            return null
        }
        val vouchers = queries.selectVouchers().executeAsList().map { row ->
            VoucherDto(
                id = row.id,
                rewardTitle = row.reward_title,
                store = VoucherStoreDto(row.partner_id, row.store_name, row.store_address),
                pointsSpent = row.points_spent.toInt(),
                status = row.status,
                issuedAt = row.issued_at,
                expiresAt = row.expires_at,
                usedAt = row.used_at,
                qrToken = row.qr_token,
            )
        }
        return SavedVouchers(vouchers, state.saved_at)
    }

    override fun saveRewards(userId: String, catalogue: RewardCatalogueDto, nowMillis: Long) {
        database.transaction {
            queries.deleteRewards()
            catalogue.rewards.forEachIndexed { index, r ->
                queries.saveReward(
                    index.toLong(), r.id, r.title, r.description, r.pointCost.toLong(), r.voucherValidDays.toLong(),
                    AppJson.encodeToString(locationsSerializer, r.locations),
                )
            }
            queries.saveRewardsState(userId, catalogue.pointsBalance.toLong(), nowMillis)
        }
    }

    override fun loadRewards(userId: String): SavedRewards? {
        val state = queries.selectRewardsState().executeAsOneOrNull() ?: return null
        if (state.user_id != userId) {
            clear()
            return null
        }
        val balance = state.points_balance.toInt()
        val rewards = queries.selectRewards().executeAsList().map { row ->
            val cost = row.point_cost.toInt()
            RewardDto(
                id = row.id,
                title = row.title,
                description = row.description,
                pointCost = cost,
                voucherValidDays = row.voucher_valid_days.toInt(),
                affordable = cost <= balance,
                missingPoints = (cost - balance).coerceAtLeast(0),
                locations = AppJson.decodeFromString(locationsSerializer, row.locations),
            )
        }
        return SavedRewards(RewardCatalogueDto(balance, rewards), state.saved_at)
    }

    override fun clear() {
        database.transaction {
            queries.deleteVouchers()
            queries.deleteWalletState()
            queries.deleteRewards()
            queries.deleteRewardsState()
        }
    }
}
