package ro.upb.traveler.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import ro.upb.traveler.api.VoucherDto
import ro.upb.traveler.features.FeatureReason
import ro.upb.traveler.market.MarketModule
import ro.upb.traveler.market.VoucherStatus
import ro.upb.traveler.market.VouchersState
import ro.upb.traveler.market.formatDateTime
import ro.upb.traveler.resources.Res
import ro.upb.traveler.resources.voucher_expired_on
import ro.upb.traveler.resources.voucher_item_description
import ro.upb.traveler.resources.voucher_open_description
import ro.upb.traveler.resources.voucher_status_expired
import ro.upb.traveler.resources.voucher_status_issued
import ro.upb.traveler.resources.voucher_status_used
import ro.upb.traveler.resources.voucher_store
import ro.upb.traveler.resources.voucher_used_on
import ro.upb.traveler.resources.voucher_valid_until
import ro.upb.traveler.resources.vouchers_empty_hint
import ro.upb.traveler.resources.vouchers_empty_title
import ro.upb.traveler.resources.vouchers_loading
import ro.upb.traveler.resources.vouchers_refresh_failed
import ro.upb.traveler.resources.vouchers_title
import ro.upb.traveler.resources.wallet_saved_note

/**
 * The Vouchers tab: the vouchers of the user, newest first, with their status. A valid voucher opens its QR code
 * through [onOpenVoucher]; used and expired ones are greyed out with their dates.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VouchersScreen(
    module: MarketModule,
    onOpenVoucher: (voucherId: String) -> Unit,
    modifier: Modifier = Modifier,
    backendOff: FeatureReason? = null,
) {
    // With the voucher service switched off, only the vouchers that the phone has are shown, and nothing is requested.
    LaunchedEffect(module, backendOff) { if (backendOff == null) module.loadVouchers() else module.showSavedVouchers() }
    val state by module.vouchers.collectAsState()

    Column(modifier = modifier.fillMaxSize().statusBarsPadding()) {
        Text(
            text = stringResource(Res.string.vouchers_title),
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp).semantics { heading() },
        )
        val current = state
        PullToRefreshBox(
            isRefreshing = (current as? VouchersState.Ready)?.refreshing == true,
            onRefresh = if (backendOff == null) module::refreshVouchers else module::showSavedVouchers,
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(16.dp),
            ) {
                when (current) {
                    VouchersState.Loading -> item { LoadingBlock(Res.string.vouchers_loading) }
                    is VouchersState.Failed ->
                        if (backendOff != null) item { FeatureUnavailable(backendOff, Modifier.heightIn(min = 240.dp)) }
                        else item { ErrorBlock(current.error, onRetry = module::reloadVouchers) }
                    is VouchersState.Ready -> {
                        val savedAt = current.savedAtMillis
                        if (savedAt != null) item { SavedDataNote(stringResource(Res.string.wallet_saved_note, formatDateTime(savedAt))) }
                        else current.refreshError?.let { item { StaleBanner(Res.string.vouchers_refresh_failed) } }
                        if (current.vouchers.isEmpty()) {
                            item { EmptyBlock(Res.string.vouchers_empty_title, Res.string.vouchers_empty_hint) }
                        }
                        items(current.vouchers, key = { it.id }) { voucher ->
                            VoucherRow(voucher, module.statusOf(voucher), onOpen = { onOpenVoucher(voucher.id) })
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VoucherRow(voucher: VoucherDto, status: VoucherStatus, onOpen: () -> Unit) {
    val statusText = stringResource(
        when (status) {
            VoucherStatus.Issued -> Res.string.voucher_status_issued
            VoucherStatus.Used -> Res.string.voucher_status_used
            VoucherStatus.Expired -> Res.string.voucher_status_expired
        },
    )
    val dateText = when (status) {
        VoucherStatus.Issued -> stringResource(Res.string.voucher_valid_until, formatDateTime(voucher.expiresAt))
        VoucherStatus.Used -> stringResource(Res.string.voucher_used_on, formatDateTime(voucher.usedAt ?: voucher.expiresAt))
        VoucherStatus.Expired -> stringResource(Res.string.voucher_expired_on, formatDateTime(voucher.expiresAt))
    }
    val storeText = stringResource(Res.string.voucher_store, voucher.store.name)
    val summary = stringResource(
        if (status == VoucherStatus.Issued) Res.string.voucher_open_description else Res.string.voucher_item_description,
        voucher.rewardTitle,
        "$statusText, $dateText",
        storeText,
    )
    val open = status == VoucherStatus.Issued
    Card(
        modifier = Modifier.fillMaxWidth()
            .let { if (open) it.clickable(role = Role.Button, onClick = onOpen) else it }
            .semantics(mergeDescendants = true) { contentDescription = summary }
            // Used and expired vouchers are greyed out.
            .alpha(if (open) 1f else 0.55f),
        colors = if (open) CardDefaults.cardColors() else CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text(voucher.rewardTitle, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Text(statusText, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(start = 8.dp))
            }
            Text(storeText, style = MaterialTheme.typography.bodyMedium)
            Text(dateText, style = MaterialTheme.typography.bodyMedium)
        }
    }
}
