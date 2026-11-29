package ro.upb.traveler.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import ro.upb.traveler.resources.Res
import ro.upb.traveler.resources.back
import ro.upb.traveler.resources.coming_soon
import ro.upb.traveler.resources.marketplace_title
import ro.upb.traveler.resources.profile_title
import ro.upb.traveler.resources.scan_attraction
import ro.upb.traveler.resources.scan_placeholder
import ro.upb.traveler.resources.scan_title
import ro.upb.traveler.resources.sign_out
import ro.upb.traveler.resources.signing_out
import ro.upb.traveler.resources.vouchers_title
import org.jetbrains.compose.resources.StringResource

/** Empty screen with a title and a short note, used until the real screen is built. */
@Composable
fun PlaceholderScreen(title: StringResource, message: StringResource = Res.string.coming_soon, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(text = stringResource(title), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
        Text(
            text = stringResource(message),
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 12.dp),
        )
    }
}

@Composable
fun MarketplaceScreen(modifier: Modifier = Modifier) = PlaceholderScreen(Res.string.marketplace_title, modifier = modifier)

@Composable
fun VouchersScreen(modifier: Modifier = Modifier) = PlaceholderScreen(Res.string.vouchers_title, modifier = modifier)

/** The profile tab. The profile data comes with US-02; for now it only holds the sign-out button. */
@Composable
fun ProfileScreen(onSignOut: () -> Unit, signingOut: Boolean, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = stringResource(Res.string.profile_title),
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
        )
        Button(onClick = onSignOut, enabled = !signingOut, modifier = Modifier.padding(top = 24.dp)) {
            Text(stringResource(if (signingOut) Res.string.signing_out else Res.string.sign_out))
        }
    }
}

/**
 * Empty scan screen. The camera and the QR reader come with the check-in story. When the user comes from the
 * check-in shortcut of the map, [attractionName] is the attraction that was preselected.
 */
@Composable
fun ScanScreen(onBack: () -> Unit, modifier: Modifier = Modifier, attractionName: String? = null) {
    Box(modifier = modifier.fillMaxSize().safeDrawingPadding()) {
        PlaceholderScreen(Res.string.scan_title, Res.string.scan_placeholder)
        if (attractionName != null) {
            Text(
                text = stringResource(Res.string.scan_attraction, attractionName),
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 56.dp, start = 24.dp, end = 24.dp),
            )
        }
        TextButton(onClick = onBack, modifier = Modifier.align(Alignment.TopStart)) {
            Text(stringResource(Res.string.back))
        }
    }
}
