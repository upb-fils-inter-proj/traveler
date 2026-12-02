package ro.upb.traveler.market

import ro.upb.traveler.api.RewardDto
import ro.upb.traveler.api.VoucherDto
import ro.upb.traveler.api.RewardLocationDto

/** Why a list could not be loaded. */
enum class LoadError {
    /** No answer from the backend: no connection or a timeout. */
    NoConnection,

    /** The backend answered 5xx (for example the partner rewards cannot be read): the entry point is temporarily unavailable. */
    Unavailable,

    Unknown,
}

/** The marketplace list. An empty [Ready.rewards] is the "no rewards" state. */
sealed interface CatalogueState {
    data object Loading : CatalogueState

    /**
     * [refreshError] is set when a refresh failed: the last known list stays on screen with a message. [savedAtMillis]
     * is set when the list comes from the phone (the backend could not be reached): then nothing can be redeemed.
     */
    data class Ready(
        val balance: Int,
        val rewards: List<RewardDto>,
        val refreshing: Boolean = false,
        val refreshError: LoadError? = null,
        val savedAtMillis: Long? = null,
    ) : CatalogueState {
        /** True when the list is the copy saved on the phone. */
        val fromPhone: Boolean get() = savedAtMillis != null
    }

    data class Failed(val error: LoadError) : CatalogueState
}

/** Points still needed for [this] reward with the given [balance]; 0 when the reward is affordable. */
fun RewardDto.missingPoints(balance: Int): Int = (pointCost - balance).coerceAtLeast(0)

fun RewardDto.isAffordable(balance: Int): Boolean = missingPoints(balance) == 0

/** The balance after the redemption, which the confirmation shows. */
fun RewardDto.balanceAfter(balance: Int): Int = balance - pointCost

/** True when the user has to choose a store before confirming. */
val RewardDto.needsStoreChoice: Boolean get() = locations.size > 1

/** The store that is used without asking: the only one, or none when the user has to choose. */
val RewardDto.singleStore: RewardLocationDto? get() = locations.singleOrNull()

/** The state of a voucher for the UI. */
enum class VoucherStatus { Issued, Used, Expired }

/** The status of the backend, moved to [VoucherStatus.Expired] when the validity ended after the list was loaded. */
fun VoucherDto.statusAt(nowMillis: Long): VoucherStatus {
    val base = when (status) {
        "issued" -> VoucherStatus.Issued
        "used" -> VoucherStatus.Used
        else -> VoucherStatus.Expired
    }
    if (base != VoucherStatus.Issued) return base
    val expires = parseInstantMillis(expiresAt)
    return if (qrToken == null || (expires != null && expires <= nowMillis)) VoucherStatus.Expired else base
}

/** The voucher list. Issued vouchers come with their QR token and open the QR screen. */
sealed interface VouchersState {
    data object Loading : VouchersState

    /** [savedAtMillis] is set when the vouchers come from the phone (the backend could not be reached): the statuses may be old. */
    data class Ready(
        val vouchers: List<VoucherDto>,
        val refreshing: Boolean = false,
        val refreshError: LoadError? = null,
        val savedAtMillis: Long? = null,
    ) : VouchersState {
        /** True when the list is the copy saved on the phone. */
        val fromPhone: Boolean get() = savedAtMillis != null
    }

    data class Failed(val error: LoadError) : VouchersState
}

/** What the user chose and the key that identifies this attempt on the backend. */
data class RedeemAttempt(
    val rewardId: String,
    val rewardTitle: String,
    val partnerId: String?,
    val idempotencyKey: String,
)

/** Why a redemption failed. */
sealed interface RedeemError {
    /** Nothing came back, or the backend failed (5xx): the points may have been taken. Retry with the same key. */
    data object NoConnection : RedeemError

    data object ServerBusy : RedeemError

    data class NotEnoughPoints(val missingPoints: Int?) : RedeemError

    data object RewardUnavailable : RedeemError

    /** The store has to be chosen again (the locations of the reward changed). */
    data object StoreRequired : RedeemError

    data object ProfileIncomplete : RedeemError

    /** 503 `VOUCHERS_NOT_CONFIGURED`: the vouchers are switched off. */
    data object NotConfigured : RedeemError

    data class Unexpected(val status: Int?) : RedeemError

    /** True when the same key is sent again by [MarketModule.retry]. */
    val canRetry: Boolean get() = this is NoConnection || this is ServerBusy
}

/** The redemption flow: confirm, redeeming, voucher or error. */
sealed interface RedeemState {
    data object Idle : RedeemState

    /** The confirmation modal. [partnerId] is the chosen store; [canConfirm] is false until a store is chosen. */
    data class Confirming(val reward: RewardDto, val balance: Int, val partnerId: String?) : RedeemState {
        val canConfirm: Boolean get() = !reward.needsStoreChoice || partnerId != null
        val balanceAfter: Int get() = reward.balanceAfter(balance)
    }

    data class Redeeming(val attempt: RedeemAttempt) : RedeemState

    data class Issued(val voucher: VoucherDto) : RedeemState

    data class Failed(val attempt: RedeemAttempt, val error: RedeemError) : RedeemState
}
