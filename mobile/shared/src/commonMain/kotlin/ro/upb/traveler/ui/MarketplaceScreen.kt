package ro.upb.traveler.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import ro.upb.traveler.api.RewardDto
import ro.upb.traveler.features.FeatureReason
import ro.upb.traveler.market.CatalogueState
import ro.upb.traveler.market.MarketModule
import ro.upb.traveler.market.RedeemError
import ro.upb.traveler.market.RedeemState
import ro.upb.traveler.market.formatDateTime
import ro.upb.traveler.market.missingPoints
import ro.upb.traveler.market.needsStoreChoice
import ro.upb.traveler.resources.Res
import ro.upb.traveler.resources.cancel
import ro.upb.traveler.resources.close
import ro.upb.traveler.resources.market_balance_label
import ro.upb.traveler.resources.market_cost
import ro.upb.traveler.resources.market_empty_hint
import ro.upb.traveler.resources.market_empty_title
import ro.upb.traveler.resources.market_loading
import ro.upb.traveler.resources.market_refresh_failed
import ro.upb.traveler.resources.market_stores
import ro.upb.traveler.resources.marketplace_title
import ro.upb.traveler.resources.redeem_button
import ro.upb.traveler.resources.redeem_button_unavailable
import ro.upb.traveler.resources.redeem_confirm_balance_after
import ro.upb.traveler.resources.redeem_confirm_button
import ro.upb.traveler.resources.redeem_confirm_title
import ro.upb.traveler.resources.redeem_error_busy
import ro.upb.traveler.resources.redeem_error_no_connection
import ro.upb.traveler.resources.redeem_error_not_configured
import ro.upb.traveler.resources.redeem_error_not_enough
import ro.upb.traveler.resources.redeem_error_profile
import ro.upb.traveler.resources.redeem_error_store
import ro.upb.traveler.resources.redeem_error_title
import ro.upb.traveler.resources.redeem_error_unavailable
import ro.upb.traveler.resources.redeem_error_unknown
import ro.upb.traveler.resources.redeem_in_progress
import ro.upb.traveler.resources.redeem_missing_points
import ro.upb.traveler.resources.redeem_pick_store
import ro.upb.traveler.resources.redeem_pick_store_required
import ro.upb.traveler.resources.reward_valid_days
import ro.upb.traveler.resources.redeem_needs_connection
import ro.upb.traveler.resources.rewards_saved_note
import ro.upb.traveler.resources.try_again

/**
 * The Marketplace tab: the balance and the rewards (AC-30), the redeem button with the missing points (AC-31) and the
 * confirmation modal (AC-32). After a redemption [onVoucherIssued] opens the QR screen of the new voucher.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MarketplaceScreen(
    module: MarketModule,
    onVoucherIssued: (voucherId: String) -> Unit,
    modifier: Modifier = Modifier,
    backendOff: FeatureReason? = null,
) {
    // With the marketplace switched off, only the rewards that the phone has are shown, and nothing is requested.
    LaunchedEffect(module, backendOff) { if (backendOff == null) module.load() else module.showSavedRewards() }
    val catalogue by module.catalogue.collectAsState()
    val redeem by module.redeem.collectAsState()

    LaunchedEffect(redeem) {
        val issued = redeem as? RedeemState.Issued ?: return@LaunchedEffect
        onVoucherIssued(issued.voucher.id)
        module.dismissRedeem()
    }

    Column(modifier = modifier.fillMaxSize().statusBarsPadding()) {
        Text(
            text = stringResource(Res.string.marketplace_title),
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp).semantics { heading() },
        )
        val current = catalogue
        if (current is CatalogueState.Ready) BalanceCard(current.balance)
        PullToRefreshBox(
            isRefreshing = (current as? CatalogueState.Ready)?.refreshing == true,
            onRefresh = if (backendOff == null) module::refresh else module::showSavedRewards,
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            ) {
                when (current) {
                    CatalogueState.Loading -> item { LoadingBlock(Res.string.market_loading) }
                    is CatalogueState.Failed ->
                        if (backendOff != null) item { FeatureUnavailable(backendOff, Modifier.heightIn(min = 240.dp)) }
                        else item { ErrorBlock(current.error, onRetry = module::reload) }
                    is CatalogueState.Ready -> {
                        val savedAt = current.savedAtMillis
                        if (savedAt != null) item { SavedDataNote(stringResource(Res.string.rewards_saved_note, formatDateTime(savedAt))) }
                        else current.refreshError?.let { item { StaleBanner(Res.string.market_refresh_failed) } }
                        if (current.rewards.isEmpty()) {
                            item { EmptyBlock(Res.string.market_empty_title, Res.string.market_empty_hint) }
                        }
                        items(current.rewards, key = { it.id }) { reward ->
                            RewardCard(reward, current.balance, fromPhone = current.fromPhone, onRedeem = { module.startRedeem(reward) })
                        }
                    }
                }
            }
        }
    }

    RedeemDialog(redeem, module)
}

@Composable
private fun BalanceCard(balance: Int) {
    Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
        Column(modifier = Modifier.padding(16.dp).semantics(mergeDescendants = true) {}) {
            Text(stringResource(Res.string.market_balance_label), style = MaterialTheme.typography.labelLarge)
            Text(pointsText(balance), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun RewardCard(reward: RewardDto, balance: Int, fromPhone: Boolean, onRedeem: () -> Unit) {
    val missing = reward.missingPoints(balance)
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(reward.title, style = MaterialTheme.typography.titleMedium)
            if (reward.description.isNotBlank()) Text(reward.description, style = MaterialTheme.typography.bodyMedium)
            Text(
                stringResource(Res.string.market_cost, pointsText(reward.pointCost)),
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
            )
            if (reward.voucherValidDays > 0) {
                Text(
                    pluralStringResource(Res.plurals.reward_valid_days, reward.voucherValidDays, reward.voucherValidDays),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            if (reward.locations.isNotEmpty()) {
                Text(
                    stringResource(Res.string.market_stores, reward.locations.joinToString(", ") { it.name }),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            Spacer(Modifier.height(4.dp))
            if (fromPhone) {
                // A saved list is old and redeeming needs the backend: the button is off, with the reason next to it.
                val reason = stringResource(Res.string.redeem_needs_connection)
                val unavailable = stringResource(Res.string.redeem_button_unavailable)
                Button(
                    onClick = {},
                    enabled = false,
                    modifier = Modifier.fillMaxWidth().semantics {
                        contentDescription = unavailable
                        stateDescription = reason
                    },
                ) { Text(stringResource(Res.string.redeem_button)) }
                Text(reason, style = MaterialTheme.typography.bodyMedium)
            } else if (missing == 0) {
                Button(onClick = onRedeem, modifier = Modifier.fillMaxWidth()) { Text(stringResource(Res.string.redeem_button)) }
            } else {
                // The reason is part of the button for screen readers, and also written under it.
                val reason = pluralStringResource(Res.plurals.redeem_missing_points, missing, missing)
                val unavailable = stringResource(Res.string.redeem_button_unavailable)
                Button(
                    onClick = {},
                    enabled = false,
                    modifier = Modifier.fillMaxWidth().semantics {
                        contentDescription = unavailable
                        stateDescription = reason
                    },
                ) { Text(stringResource(Res.string.redeem_button)) }
                Text(reason, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

/** The modal of the redemption: confirmation, progress and errors. */
@Composable
private fun RedeemDialog(state: RedeemState, module: MarketModule) {
    when (state) {
        is RedeemState.Confirming -> AlertDialog(
            onDismissRequest = module::dismissRedeem,
            title = { Text(stringResource(Res.string.redeem_confirm_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(state.reward.title, style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(Res.string.market_cost, pointsText(state.reward.pointCost)))
                    Text(stringResource(Res.string.redeem_confirm_balance_after, pointsText(state.balanceAfter)))
                    if (state.reward.needsStoreChoice) {
                        Text(stringResource(Res.string.redeem_pick_store), style = MaterialTheme.typography.labelLarge)
                        Column(Modifier.selectableGroup()) {
                            state.reward.locations.forEach { store ->
                                val selected = store.partnerId == state.partnerId
                                Row(
                                    modifier = Modifier.fillMaxWidth()
                                        .selectable(selected = selected, role = Role.RadioButton, onClick = { module.pickStore(store.partnerId) })
                                        .padding(vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    RadioButton(selected = selected, onClick = null)
                                    Column(Modifier.padding(start = 12.dp)) {
                                        Text(store.name, style = MaterialTheme.typography.bodyLarge)
                                        if (store.address.isNotBlank()) Text(store.address, style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                            }
                        }
                        if (!state.canConfirm) {
                            Text(
                                stringResource(Res.string.redeem_pick_store_required),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }
            },
            confirmButton = {
                val reason = stringResource(Res.string.redeem_pick_store_required)
                Button(
                    onClick = module::confirm,
                    enabled = state.canConfirm,
                    modifier = Modifier.semantics { if (!state.canConfirm) stateDescription = reason },
                ) { Text(stringResource(Res.string.redeem_confirm_button)) }
            },
            dismissButton = { TextButton(onClick = module::dismissRedeem) { Text(stringResource(Res.string.cancel)) } },
        )

        is RedeemState.Redeeming -> AlertDialog(
            // No way out while the request runs: the result decides what comes next.
            onDismissRequest = {},
            confirmButton = {},
            text = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                ) {
                    CircularProgressIndicator()
                    Text(stringResource(Res.string.redeem_in_progress))
                }
            },
        )

        is RedeemState.Failed -> AlertDialog(
            onDismissRequest = module::dismissRedeem,
            title = { Text(stringResource(Res.string.redeem_error_title)) },
            text = { Text(stringResource(state.error.message()), modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) },
            confirmButton = {
                if (state.error.canRetry) {
                    Button(onClick = module::retry) { Text(stringResource(Res.string.try_again)) }
                } else {
                    TextButton(onClick = module::dismissRedeem) { Text(stringResource(Res.string.close)) }
                }
            },
            dismissButton = {
                if (state.error.canRetry) TextButton(onClick = module::dismissRedeem) { Text(stringResource(Res.string.close)) }
            },
        )

        RedeemState.Idle, is RedeemState.Issued -> Unit
    }
}

/** The text of a failed redemption. */
fun RedeemError.message(): StringResource =
    when (this) {
        RedeemError.NoConnection -> Res.string.redeem_error_no_connection
        RedeemError.ServerBusy -> Res.string.redeem_error_busy
        is RedeemError.NotEnoughPoints -> Res.string.redeem_error_not_enough
        RedeemError.RewardUnavailable -> Res.string.redeem_error_unavailable
        RedeemError.StoreRequired -> Res.string.redeem_error_store
        RedeemError.ProfileIncomplete -> Res.string.redeem_error_profile
        RedeemError.NotConfigured -> Res.string.redeem_error_not_configured
        is RedeemError.Unexpected -> Res.string.redeem_error_unknown
    }
