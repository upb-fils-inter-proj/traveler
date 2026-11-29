package ro.upb.traveler.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import ro.upb.traveler.location.LocationPermission
import ro.upb.traveler.resources.Res
import ro.upb.traveler.resources.map_location_allow
import ro.upb.traveler.resources.map_location_denied
import ro.upb.traveler.resources.map_location_not_now
import ro.upb.traveler.resources.map_location_rationale
import ro.upb.traveler.resources.map_location_settings

/**
 * Asks for the location permission. Before the system dialog, the user reads why it is needed (the rationale).
 * If the permission was refused, the card points to the settings of the app. Nothing is shown once it is granted.
 */
@Composable
fun LocationPrompt(
    permission: LocationPermission,
    onAllow: () -> Unit,
    onOpenSettings: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (permission == LocationPermission.Granted) return
    val denied = permission == LocationPermission.Denied
    Card(modifier = modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                text = stringResource(if (denied) Res.string.map_location_denied else Res.string.map_location_rationale),
                style = MaterialTheme.typography.bodyMedium,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), modifier = Modifier.fillMaxWidth()) {
                TextButton(onClick = onDismiss) { Text(stringResource(Res.string.map_location_not_now)) }
                Button(onClick = if (denied) onOpenSettings else onAllow) {
                    Text(stringResource(if (denied) Res.string.map_location_settings else Res.string.map_location_allow))
                }
            }
        }
    }
}
