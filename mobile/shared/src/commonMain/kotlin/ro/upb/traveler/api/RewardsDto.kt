package ro.upb.traveler.api

import kotlinx.serialization.Serializable

/** Answer of `GET /rewards`: the point balance and the available rewards, cheapest first. */
@Serializable
data class RewardCatalogueDto(val pointsBalance: Int, val rewards: List<RewardDto> = emptyList())

/** One reward of the marketplace. [missingPoints] is 0 when [affordable]. */
@Serializable
data class RewardDto(
    val id: String,
    val title: String,
    val description: String = "",
    val pointCost: Int,
    val voucherValidDays: Int = 0,
    val affordable: Boolean = false,
    val missingPoints: Int = 0,
    val locations: List<RewardLocationDto> = emptyList(),
)

/** A store where a reward can be used. */
@Serializable
data class RewardLocationDto(val partnerId: String, val name: String, val address: String = "")

/** Body of `POST /vouchers`. [partnerId] is required by the backend when the reward has several locations. */
@Serializable
data class RedeemRequestDto(val rewardId: String, val partnerId: String? = null)

/** The store of a voucher. */
@Serializable
data class VoucherStoreDto(val partnerId: String, val name: String, val address: String = "")

/**
 * A voucher, as returned by `POST /vouchers` (with [pointsBalance]) and `GET /me/vouchers` (with [usedAt]).
 * [status] is `issued`, `used` or `expired`; [qrToken] is only present while it is `issued`.
 */
@Serializable
data class VoucherDto(
    val id: String,
    val rewardTitle: String,
    val store: VoucherStoreDto,
    val pointsSpent: Int = 0,
    val status: String,
    val issuedAt: String,
    val expiresAt: String,
    val usedAt: String? = null,
    val qrToken: String? = null,
    val pointsBalance: Int? = null,
)

/** The `code` and the numbers of a refused `POST /vouchers` (a ProblemDetail with extra properties). */
@Serializable
internal data class RedeemProblemDto(
    val code: String? = null,
    val missingPoints: Int? = null,
    val pointCost: Int? = null,
    val pointsBalance: Int? = null,
)

/** Why the backend refused a redemption. [Unexpected] covers every answer with no known code. */
sealed interface RedeemRefusal {
    /** 409: the balance dropped since the list was loaded. The numbers are the backend's. */
    data class NotEnoughPoints(val missingPoints: Int?, val pointCost: Int?, val pointsBalance: Int?) : RedeemRefusal

    /** 409: unknown, deactivated or out-of-window reward, or a store that does not offer it. */
    data object RewardUnavailable : RedeemRefusal

    /** 409: the key was used for another reward or store (cannot happen while the app sends one key per choice). */
    data object KeyReused : RedeemRefusal

    /** 400: the reward is at several stores and none was sent. */
    data object PartnerRequired : RedeemRefusal

    /** 403: the account has no profile yet. */
    data object ProfileIncomplete : RedeemRefusal

    /** 503 with the code: the backend has no signing key. */
    data object NotConfigured : RedeemRefusal

    /**
     * Any other status. [serverFault] is true for 5xx and 429: the request may have been processed, so a retry
     * must use the same key. Other 4xx answers are final.
     */
    data class Unexpected(val status: Int) : RedeemRefusal {
        val serverFault: Boolean get() = status >= 500 || status == 429
    }
}

/** Result of `POST /vouchers`. Connection errors are thrown as [NetworkException] instead. */
sealed interface RedeemResponse {
    /** 201, also for a replay of the same key: the voucher is the same. */
    data class Issued(val voucher: VoucherDto) : RedeemResponse

    data class Refused(val reason: RedeemRefusal) : RedeemResponse
}
