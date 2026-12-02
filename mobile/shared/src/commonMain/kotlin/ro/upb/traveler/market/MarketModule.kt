package ro.upb.traveler.market

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import ro.upb.traveler.api.ApiException
import ro.upb.traveler.api.NetworkException
import ro.upb.traveler.api.RedeemRefusal
import ro.upb.traveler.api.RedeemResponse
import ro.upb.traveler.api.RewardCatalogueDto
import ro.upb.traveler.api.RewardDto
import ro.upb.traveler.api.VoucherDto
import ro.upb.traveler.auth.EpochClock
import ro.upb.traveler.auth.SessionExpiredException
import ro.upb.traveler.auth.SystemEpochClock
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/**
 * The state of the Marketplace and Vouchers tabs of one signed-in user. It lives as long as the process (see
 * [forUser]), so a redemption that is running survives the rotation of the screen.
 *
 * Redeeming: [startRedeem] opens the confirmation, [pickStore] chooses the store, [confirm] sends `POST /vouchers`.
 * Every attempt has an idempotency key. After a failure whose result is unknown (no answer, 5xx) the key is kept: [retry],
 * and a new confirmation of the same reward and store, send the same key, so the backend takes the points only once.
 *
 * Last data: every good answer for the vouchers and the rewards, and every new voucher, is saved in [cache]. When a load
 * fails and the screen has nothing newer, the saved copy is shown with its time ([VouchersState.Ready.savedAtMillis]).
 * Nothing can be redeemed from a saved list, because redeeming needs the backend.
 */
class MarketModule(
    private val backend: MarketBackend,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val clock: EpochClock = SystemEpochClock,
    private val newKey: () -> String = ::randomKey,
    private val cache: MarketCache = NoMarketCache,
    private val userId: String = "",
) {
    private val mutableCatalogue = MutableStateFlow<CatalogueState>(CatalogueState.Loading)
    val catalogue: StateFlow<CatalogueState> = mutableCatalogue.asStateFlow()

    private val mutableVouchers = MutableStateFlow<VouchersState>(VouchersState.Loading)
    val vouchers: StateFlow<VouchersState> = mutableVouchers.asStateFlow()

    private val mutableRedeem = MutableStateFlow<RedeemState>(RedeemState.Idle)
    val redeem: StateFlow<RedeemState> = mutableRedeem.asStateFlow()

    /** The vouchers issued in this process: the QR screen can open them before the list has caught up. */
    private val issuedHere = mutableMapOf<String, VoucherDto>()

    /** Attempts whose result is unknown, by reward and store. Their key is reused. */
    private val uncertain = mutableMapOf<Pair<String, String?>, RedeemAttempt>()

    private var catalogueJob: Job? = null
    private var vouchersJob: Job? = null
    private var redeemJob: Job? = null

    /** The current time, for the status of the vouchers that expire while the list is open. */
    fun nowMillis(): Long = clock.nowMillis()

    /** The status of [voucher] now: a voucher that expired while the list was open is shown as expired. */
    fun statusOf(voucher: VoucherDto): VoucherStatus = voucher.statusAt(clock.nowMillis())

    // --- Marketplace list ---

    /** Loads the list the first time the tab opens. Later visits keep what is shown and refresh it silently. */
    fun load() {
        if (mutableCatalogue.value is CatalogueState.Ready) refresh() else reload()
    }

    /** Loads again from the start: the full screen progress, for the first load and for "try again". */
    fun reload() {
        mutableCatalogue.value = CatalogueState.Loading
        fetchCatalogue()
    }

    /** Pull to refresh: the list stays on screen. */
    fun refresh() {
        val current = mutableCatalogue.value
        if (current is CatalogueState.Ready) {
            mutableCatalogue.value = current.copy(refreshing = true, refreshError = null)
            fetchCatalogue()
        } else {
            reload()
        }
    }

    private fun fetchCatalogue() {
        catalogueJob?.cancel()
        catalogueJob = scope.launch {
            val result = guarded { backend.rewards() }
            if (result is Outcome.Ok) quietly { cache.saveRewards(userId, result.value, clock.nowMillis()) }
            // Read outside the state update: the update may run more than once.
            val saved = if (result is Outcome.Fail) quietly { cache.loadRewards(userId) } else null
            mutableCatalogue.update { current ->
                when (result) {
                    is Outcome.Ok -> result.value.toReady()
                    is Outcome.Fail -> when {
                        // What a good answer put on screen stays, with the message.
                        current is CatalogueState.Ready && !current.fromPhone -> current.copy(refreshing = false, refreshError = result.error)
                        saved != null -> saved.toReady(result.error)
                        current is CatalogueState.Ready -> current.copy(refreshing = false, refreshError = result.error)
                        else -> CatalogueState.Failed(result.error)
                    }
                }
            }
        }
    }

    private fun RewardCatalogueDto.toReady() = CatalogueState.Ready(pointsBalance, rewards)

    private fun SavedRewards.toReady(error: LoadError?) =
        CatalogueState.Ready(catalogue.pointsBalance, catalogue.rewards, refreshError = error, savedAtMillis = savedAtMillis)

    /**
     * The backend of the marketplace is switched off (feature flag): shows the saved list without calling it. With no
     * saved list the state becomes [CatalogueState.Failed] with [LoadError.Unavailable].
     */
    fun showSavedRewards() {
        catalogueJob?.cancel()
        val saved = quietly { cache.loadRewards(userId) }
        mutableCatalogue.update { current ->
            when {
                current is CatalogueState.Ready && !current.fromPhone -> current
                saved != null -> saved.toReady(LoadError.Unavailable)
                else -> CatalogueState.Failed(LoadError.Unavailable)
            }
        }
    }

    private fun setBalance(balance: Int) {
        mutableCatalogue.update { if (it is CatalogueState.Ready) it.copy(balance = balance) else it }
    }

    // --- Redemption ---

    /** Opens the confirmation for [reward]. It does nothing when the reward is not affordable or a redemption is running. */
    fun startRedeem(reward: RewardDto) {
        val state = mutableCatalogue.value as? CatalogueState.Ready ?: return
        // A saved list is old, and redeeming needs the backend.
        if (state.fromPhone) return
        if (!reward.isAffordable(state.balance)) return
        val current = mutableRedeem.value
        if (current is RedeemState.Redeeming) return
        mutableRedeem.value = RedeemState.Confirming(reward, state.balance, reward.singleStore?.partnerId)
    }

    /** Chooses the store of a reward that is offered at several. */
    fun pickStore(partnerId: String) {
        mutableRedeem.update {
            if (it is RedeemState.Confirming && it.reward.locations.any { l -> l.partnerId == partnerId }) it.copy(partnerId = partnerId) else it
        }
    }

    /** "Redeem" in the modal. A second tap while the request runs does nothing. */
    fun confirm() {
        val state = mutableRedeem.value as? RedeemState.Confirming ?: return
        if (!state.canConfirm) return
        val slot = state.reward.id to state.partnerId
        val attempt = uncertain[slot]
            ?: RedeemAttempt(state.reward.id, state.reward.title, state.partnerId, newKey())
        if (!mutableRedeem.compareAndSet(state, RedeemState.Redeeming(attempt))) return
        send(attempt)
    }

    /** "Try again" after a failure with an unknown result: the same key. */
    fun retry() {
        val state = mutableRedeem.value as? RedeemState.Failed ?: return
        if (!state.error.canRetry) return
        if (!mutableRedeem.compareAndSet(state, RedeemState.Redeeming(state.attempt))) return
        send(state.attempt)
    }

    /** Closes the modal, the error or the voucher notice. */
    fun dismissRedeem() {
        val state = mutableRedeem.value
        if (state is RedeemState.Redeeming) return
        mutableRedeem.value = RedeemState.Idle
        // The unknown result may have been a success: look at the balance and the voucher list again.
        if (state is RedeemState.Failed && state.error.canRetry) {
            refresh()
            refreshVouchers()
        }
    }

    private fun send(attempt: RedeemAttempt) {
        redeemJob = scope.launch {
            val slot = attempt.rewardId to attempt.partnerId
            val result = guarded { backend.redeem(attempt.rewardId, attempt.partnerId, attempt.idempotencyKey) }
            val next: RedeemState = when (result) {
                is Outcome.Fail -> {
                    uncertain[slot] = attempt
                    RedeemState.Failed(attempt, if (result.error == LoadError.NoConnection) RedeemError.NoConnection else RedeemError.ServerBusy)
                }
                is Outcome.Ok -> when (val response = result.value) {
                    is RedeemResponse.Issued -> {
                        uncertain.remove(slot)
                        onIssued(response.voucher)
                        RedeemState.Issued(response.voucher)
                    }
                    is RedeemResponse.Refused -> {
                        val error = response.reason.toError()
                        // A final answer: nothing was taken, so the key is not needed any more. A 5xx may have been processed.
                        if (error.canRetry) uncertain[slot] = attempt else uncertain.remove(slot)
                        onRefused(response.reason)
                        RedeemState.Failed(attempt, error)
                    }
                }
            }
            mutableRedeem.value = next
        }
    }

    private fun onIssued(voucher: VoucherDto) {
        issuedHere[voucher.id] = voucher
        voucher.pointsBalance?.let(::setBalance)
        // Saved at once, next to the vouchers that are already saved, so that the QR code works without a connection.
        quietly { cache.saveVoucher(userId, voucher.withoutBalance(), clock.nowMillis()) }
        val saved = quietly { cache.loadVouchers(userId) }
        mutableVouchers.update { state ->
            when {
                state is VouchersState.Ready -> state.copy(vouchers = listOf(voucher) + state.vouchers.filter { it.id != voucher.id })
                // The list was not loaded yet: the new voucher goes on top of the saved ones, not alone.
                saved != null -> VouchersState.Ready(saved.vouchers.filter { it.id != voucher.id }.let { listOf(voucher) + it }, savedAtMillis = saved.savedAtMillis)
                else -> VouchersState.Ready(listOf(voucher))
            }
        }
        // The costs and the balance come from the backend; the rewards that are no longer affordable get their numbers.
        refresh()
        refreshVouchers()
    }

    private fun onRefused(reason: RedeemRefusal) {
        if (reason is RedeemRefusal.NotEnoughPoints) reason.pointsBalance?.let(::setBalance)
        // The list on screen is out of date for every refusal except a missing profile or a switched-off service.
        if (reason !is RedeemRefusal.ProfileIncomplete && reason !is RedeemRefusal.NotConfigured) refresh()
    }

    private fun RedeemRefusal.toError(): RedeemError = when (this) {
        is RedeemRefusal.NotEnoughPoints -> RedeemError.NotEnoughPoints(missingPoints)
        RedeemRefusal.RewardUnavailable -> RedeemError.RewardUnavailable
        RedeemRefusal.PartnerRequired -> RedeemError.StoreRequired
        RedeemRefusal.ProfileIncomplete -> RedeemError.ProfileIncomplete
        RedeemRefusal.NotConfigured -> RedeemError.NotConfigured
        // A key that was used for another choice: this attempt is lost, and a new confirmation starts a new one.
        RedeemRefusal.KeyReused -> RedeemError.Unexpected(409)
        is RedeemRefusal.Unexpected -> if (serverFault) RedeemError.ServerBusy else RedeemError.Unexpected(status)
    }

    // --- Voucher list ---

    fun loadVouchers() {
        if (mutableVouchers.value is VouchersState.Ready) refreshVouchers() else reloadVouchers()
    }

    fun reloadVouchers() {
        mutableVouchers.value = VouchersState.Loading
        fetchVouchers()
    }

    fun refreshVouchers() {
        val current = mutableVouchers.value
        if (current is VouchersState.Ready) {
            mutableVouchers.value = current.copy(refreshing = true, refreshError = null)
            fetchVouchers()
        } else {
            reloadVouchers()
        }
    }

    private fun fetchVouchers() {
        vouchersJob?.cancel()
        vouchersJob = scope.launch {
            val result = guarded { backend.vouchers() }
            val shown = if (result is Outcome.Ok) issuedHere.values.filter { v -> result.value.none { it.id == v.id } } + result.value else null
            if (shown != null) quietly { cache.replaceVouchers(userId, shown.map { it.withoutBalance() }, clock.nowMillis()) }
            val saved = if (result is Outcome.Fail) quietly { cache.loadVouchers(userId) } else null
            mutableVouchers.update { current ->
                when (result) {
                    is Outcome.Ok -> VouchersState.Ready(shown.orEmpty())
                    is Outcome.Fail -> when {
                        current is VouchersState.Ready && !current.fromPhone -> current.copy(refreshing = false, refreshError = result.error)
                        saved != null -> saved.toReady(result.error)
                        current is VouchersState.Ready -> current.copy(refreshing = false, refreshError = result.error)
                        else -> VouchersState.Failed(result.error)
                    }
                }
            }
        }
    }

    private fun SavedVouchers.toReady(error: LoadError?) = VouchersState.Ready(vouchers, refreshError = error, savedAtMillis = savedAtMillis)

    /**
     * The voucher service is switched off (feature flag): shows the saved vouchers without calling the backend. With
     * nothing saved the state becomes [VouchersState.Failed] with [LoadError.Unavailable].
     */
    fun showSavedVouchers() {
        vouchersJob?.cancel()
        val saved = quietly { cache.loadVouchers(userId) }
        mutableVouchers.update { current ->
            when {
                current is VouchersState.Ready && !current.fromPhone -> current
                saved != null -> saved.toReady(LoadError.Unavailable)
                else -> VouchersState.Failed(LoadError.Unavailable)
            }
        }
    }

    /** A voucher of the list (or the one just issued) for the QR screen. */
    fun voucher(id: String): VoucherDto? =
        (mutableVouchers.value as? VouchersState.Ready)?.vouchers?.firstOrNull { it.id == id } ?: issuedHere[id]

    // --- Sign-out ---

    /**
     * Forgets everything of the user: the saved vouchers and rewards, what is on screen and the redemption keys. It runs
     * at sign-out and after the deletion of the account. A running request ends without a trace.
     */
    fun clear() {
        catalogueJob?.cancel()
        vouchersJob?.cancel()
        redeemJob?.cancel()
        quietly { cache.clear() }
        issuedHere.clear()
        uncertain.clear()
        mutableCatalogue.value = CatalogueState.Loading
        mutableVouchers.value = VouchersState.Loading
        mutableRedeem.value = RedeemState.Idle
    }

    /** The balance of a redemption answer is not part of the voucher. */
    private fun VoucherDto.withoutBalance() = copy(pointsBalance = null)

    /** A failing cache must not break the screen: the data is simply not saved or not found. */
    private inline fun <T> quietly(block: () -> T): T? =
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }

    // --- Errors ---

    private sealed interface Outcome<out T> {
        data class Ok<T>(val value: T) : Outcome<T>

        data class Fail(val error: LoadError) : Outcome<Nothing>
    }

    private suspend fun <T> guarded(call: suspend () -> T): Outcome<T> =
        try {
            Outcome.Ok(call())
        } catch (e: CancellationException) {
            throw e
        } catch (_: NetworkException) {
            Outcome.Fail(LoadError.NoConnection)
        } catch (e: ApiException) {
            Outcome.Fail(if (e.status >= 500) LoadError.Unavailable else LoadError.Unknown)
        } catch (_: SessionExpiredException) {
            // The app returns to the login screen by itself.
            Outcome.Fail(LoadError.Unknown)
        } catch (_: Exception) {
            Outcome.Fail(LoadError.Unknown)
        }

    companion object {
        private var current: Pair<String, MarketModule>? = null

        /**
         * The module of the signed-in user [userId]. The same instance is returned until another user signs in, so a
         * recreated activity finds its state again, and the data of a user is not shown to the next one.
         */
        fun forUser(userId: String, create: () -> MarketModule): MarketModule {
            current?.let { (id, module) -> if (id == userId) return module }
            return create().also { current = userId to it }
        }
    }
}

@OptIn(ExperimentalUuidApi::class)
private fun randomKey(): String = Uuid.random().toString()
