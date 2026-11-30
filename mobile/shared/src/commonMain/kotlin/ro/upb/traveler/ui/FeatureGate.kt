package ro.upb.traveler.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.flowOf
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import ro.upb.traveler.features.EntryPoints
import ro.upb.traveler.features.FeatureAccess
import ro.upb.traveler.features.FeatureFlags
import ro.upb.traveler.features.FeatureKey
import ro.upb.traveler.features.FeatureReason
import ro.upb.traveler.resources.Res
import ro.upb.traveler.resources.back
import ro.upb.traveler.resources.feature_banner_checkin
import ro.upb.traveler.resources.feature_banner_marketplace
import ro.upb.traveler.resources.feature_banner_profile
import ro.upb.traveler.resources.feature_banner_routes
import ro.upb.traveler.resources.feature_banner_vouchers
import ro.upb.traveler.resources.feature_maintenance_message
import ro.upb.traveler.resources.feature_maintenance_title
import ro.upb.traveler.resources.feature_unavailable_message
import ro.upb.traveler.resources.feature_unavailable_title

/** The flags of the signed-in user. Without them (a preview) every feature counts as enabled. */
val LocalFeatureFlags = compositionLocalOf<FeatureFlags?> { null }

/** The access to [key] now, and again each time the flags change. */
@Composable
fun rememberFeatureAccess(key: FeatureKey): FeatureAccess {
    val flags = LocalFeatureFlags.current
    val source = remember(flags, key) { flags?.accessFlow(key) ?: flowOf(FeatureAccess.Enabled) }
    val access by source.collectAsState(initial = flags?.access(key) ?: FeatureAccess.Enabled)
    return access
}

/**
 * Shows [content] while the feature [key] is on, and [unavailable] (by default the [FeatureUnavailable] placeholder) while it
 * is off. The gate is for actions and screens that need the backend of the feature: data that the phone already has
 * (the cache of the attractions, a route that is on screen) is not put behind it. A screen that holds an action and
 * something that must stay (the sign-out button) gates only the action: see "Feature flags" in the README.
 */
@Composable
fun FeatureGate(
    key: FeatureKey,
    modifier: Modifier = Modifier,
    unavailable: @Composable (FeatureReason) -> Unit = { reason -> FeatureUnavailable(reason, modifier) },
    content: @Composable () -> Unit,
) {
    when (val access = rememberFeatureAccess(key)) {
        FeatureAccess.Enabled -> content()
        is FeatureAccess.Disabled -> unavailable(access.reason)
    }
}

/** The entry points of the map now, and again each time they change. */
@Composable
fun rememberEntryPoints(): EntryPoints {
    val flags = LocalFeatureFlags.current
    val source = remember(flags) { flags?.entryPointsFlow() ?: flowOf(EntryPoints()) }
    val entry by source.collectAsState(initial = flags?.entryPoints() ?: EntryPoints())
    return entry
}

internal fun FeatureReason.titleRes(): StringResource =
    if (this == FeatureReason.Maintenance) Res.string.feature_maintenance_title else Res.string.feature_unavailable_title

internal fun FeatureReason.messageRes(): StringResource =
    if (this == FeatureReason.Maintenance) Res.string.feature_maintenance_message else Res.string.feature_unavailable_message

/** What replaces a screen of a feature that is off. It is a live region, so a screen reader reads it when it appears. */
@Composable
fun FeatureUnavailable(reason: FeatureReason = FeatureReason.Unavailable, modifier: Modifier = Modifier, onBack: (() -> Unit)? = null) {
    Column(
        modifier = modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
            Text(stringResource(reason.titleRes()), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
            Text(
                text = stringResource(reason.messageRes()),
                style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 12.dp),
            )
        }
        if (onBack != null) TextButton(onClick = onBack, modifier = Modifier.padding(top = 16.dp)) { Text(stringResource(Res.string.back)) }
    }
}

internal fun FeatureKey.bannerRes(): StringResource? = when (this) {
    FeatureKey.Checkin -> Res.string.feature_banner_checkin
    FeatureKey.Routes -> Res.string.feature_banner_routes
    FeatureKey.Marketplace -> Res.string.feature_banner_marketplace
    FeatureKey.Vouchers -> Res.string.feature_banner_vouchers
    FeatureKey.Profile -> Res.string.feature_banner_profile
    // The danger alerts pause without a message: nothing is shown while they are off.
    FeatureKey.Alerts -> null
}

/** Which of [keys] show a banner now: the ones that are off and have a text. Plain state, tested without the UI. */
fun bannerKeys(flags: FeatureFlags, keys: List<FeatureKey>): List<FeatureKey> =
    keys.filter { !flags.isEnabled(it) && it.bannerRes() != null }

/** A small banner for the features of the current screen that are off. It is a live region and it goes away by itself. */
@Composable
fun FeatureBanner(keys: List<FeatureKey>, modifier: Modifier = Modifier) {
    val flags = LocalFeatureFlags.current ?: return
    // Reading the snapshot makes the banner follow every change of the flags.
    val snapshot by flags.snapshot.collectAsState()
    val shown = remember(snapshot, keys) { bannerKeys(flags, keys) }
    if (shown.isEmpty()) return
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, modifier = modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            shown.forEach { key -> key.bannerRes()?.let { Text(stringResource(it), style = MaterialTheme.typography.bodySmall) } }
        }
    }
}

/**
 * A round button that cannot be pressed, with a short explanation next to it: the entry point of a feature that is off.
 * [description] is what a screen reader says.
 */
@Composable
fun UnavailableFab(icon: ImageVector, description: String, modifier: Modifier = Modifier) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = modifier) {
        Surface(color = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f), shape = MaterialTheme.shapes.small) {
            Text(
                text = stringResource(Res.string.feature_unavailable_title),
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
        FilledIconButton(onClick = {}, enabled = false, modifier = Modifier.size(56.dp)) {
            Icon(imageVector = icon, contentDescription = description)
        }
    }
}

/** A wide button that cannot be pressed, for the check-in shortcut and the check-in button of the attraction card. */
@Composable
fun UnavailableButton(label: String, modifier: Modifier = Modifier) {
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Button(onClick = {}, enabled = false, modifier = Modifier.fillMaxWidth()) { Text(label) }
        Text(
            text = stringResource(Res.string.feature_unavailable_title),
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
}
