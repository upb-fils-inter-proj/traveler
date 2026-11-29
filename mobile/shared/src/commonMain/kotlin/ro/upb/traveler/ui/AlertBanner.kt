package ro.upb.traveler.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import ro.upb.traveler.alerts.AlertCenter
import ro.upb.traveler.alerts.DangerAlert
import ro.upb.traveler.features.FeatureKey
import ro.upb.traveler.resources.Res
import ro.upb.traveler.resources.alert_dismiss
import ro.upb.traveler.resources.alert_points
import ro.upb.traveler.resources.alert_title

/** The danger warnings that are on screen, over every tab, until the user closes them. */
@Composable
fun DangerAlertBanners(center: AlertCenter, modifier: Modifier = Modifier) {
    val alerts by center.pending.collectAsState()
    // While the alerts feature is off nothing is shown; the warnings that were already received come back with it.
    if (alerts.isEmpty() || !rememberFeatureAccess(FeatureKey.Alerts).isEnabled) return
    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState()).padding(12.dp),
    ) {
        alerts.forEach { alert -> DangerAlertBanner(alert, onDismiss = { center.dismiss(alert.key) }) }
    }
}

/**
 * One warning: a red box with the name of the attraction, the message of the administrators and, when the flag gave
 * points, how many. It is an assertive live region, so a screen reader announces it as soon as it appears.
 */
@Composable
fun DangerAlertBanner(alert: DangerAlert, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MapColors.Danger),
        elevation = CardDefaults.cardElevation(defaultElevation = 6.dp),
        modifier = modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Assertive },
    ) {
        Column(modifier = Modifier.padding(start = 16.dp, top = 12.dp, end = 8.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(Res.string.alert_title, alert.name), style = MaterialTheme.typography.titleMedium, color = MapColors.White)
            if (alert.message.isNotBlank()) Text(alert.message, style = MaterialTheme.typography.bodyMedium, color = MapColors.White)
            if (alert.pointsAwarded > 0) {
                Text(stringResource(Res.string.alert_points, alert.pointsAwarded), style = MaterialTheme.typography.labelLarge, color = MapColors.White)
            }
            Row(horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                TextButton(onClick = onDismiss) { Text(stringResource(Res.string.alert_dismiss), color = MapColors.White) }
            }
        }
    }
}
