package ro.upb.traveler.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import ro.upb.traveler.api.VoucherDto
import ro.upb.traveler.market.MarketModule
import ro.upb.traveler.market.VoucherStatus
import ro.upb.traveler.market.VouchersState
import ro.upb.traveler.market.formatDateTime
import ro.upb.traveler.market.statusAt
import ro.upb.traveler.resources.Res
import ro.upb.traveler.resources.back
import ro.upb.traveler.resources.voucher_not_found
import ro.upb.traveler.resources.voucher_not_usable
import ro.upb.traveler.resources.voucher_qr_description
import ro.upb.traveler.resources.voucher_show_staff
import ro.upb.traveler.resources.voucher_spent
import ro.upb.traveler.resources.voucher_store
import ro.upb.traveler.resources.voucher_valid_until
import ro.upb.traveler.resources.wallet_saved_note

/** The QR code of a voucher, for the store staff to scan. */
@Composable
fun VoucherScreen(module: MarketModule, voucherId: String, onBack: () -> Unit, modifier: Modifier = Modifier) {
    // Read so that the screen follows the list when it is refreshed.
    val list by module.vouchers.collectAsState()
    val voucher = remember(list) { module.voucher(voucherId) }
    Box(modifier = modifier.fillMaxSize().statusBarsPadding()) {
        TextButton(onClick = onBack, modifier = Modifier.align(Alignment.TopStart)) { Text(stringResource(Res.string.back)) }
        if (voucher == null) {
            Text(
                stringResource(Res.string.voucher_not_found),
                modifier = Modifier.align(Alignment.Center).padding(24.dp),
                style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center,
            )
        } else {
            VoucherContent(voucher, module.nowMillis(), (list as? VouchersState.Ready)?.savedAtMillis, Modifier.padding(top = 48.dp))
        }
    }
}

@Composable
private fun VoucherContent(voucher: VoucherDto, nowMillis: Long, savedAtMillis: Long?, modifier: Modifier = Modifier) {
    // Only a valid voucher shows its code.
    val token = voucher.qrToken?.takeIf { voucher.statusAt(nowMillis) == VoucherStatus.Issued }
    Column(
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = voucher.rewardTitle,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        // The voucher comes from the phone: it is shown the same, with a note that its status may be old.
        if (savedAtMillis != null) SavedDataNote(stringResource(Res.string.wallet_saved_note, formatDateTime(savedAtMillis)))
        if (token != null) {
            // The screen stays on while the staff scans the code.
            KeepScreenOn()
            QrCodeView(
                text = token,
                description = stringResource(Res.string.voucher_qr_description, voucher.rewardTitle, voucher.store.name),
                modifier = Modifier.fillMaxWidth().widthIn(max = 420.dp),
            )
            Text(
                stringResource(Res.string.voucher_show_staff),
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
            )
        } else {
            Text(stringResource(Res.string.voucher_not_usable), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        }
        Text(stringResource(Res.string.voucher_store, voucher.store.name), style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
        if (voucher.store.address.isNotBlank()) {
            Text(voucher.store.address, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
        }
        Text(
            stringResource(Res.string.voucher_valid_until, formatDateTime(voucher.expiresAt)),
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
        )
        Text(
            stringResource(Res.string.voucher_spent, pointsText(voucher.pointsSpent)),
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
        )
    }
}
