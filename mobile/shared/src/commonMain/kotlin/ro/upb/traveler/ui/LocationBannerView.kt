package ro.upb.traveler.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import ro.upb.traveler.location.LocationBanner
import ro.upb.traveler.resources.Res
import ro.upb.traveler.resources.location_banner_gps_lost
import ro.upb.traveler.resources.location_banner_gps_weak
import ro.upb.traveler.resources.location_banner_recovered
import ro.upb.traveler.resources.location_banner_server_error

/** Colours of the banners. The text is white on dark backgrounds with a contrast above 4.5:1. */
object BannerColors {
    val Error = Color(0xFFB3261E)
    val Warning = Color(0xFF8A4B00)
    val Success = Color(0xFF1B5E20)
    val OnBanner = Color(0xFFFFFFFF)
}

/** The text of [banner], or null for [LocationBanner.None]. */
fun LocationBanner.text(): StringResource? = when (this) {
    LocationBanner.None -> null
    LocationBanner.GpsWeak -> Res.string.location_banner_gps_weak
    LocationBanner.GpsLost -> Res.string.location_banner_gps_lost
    LocationBanner.ServerError -> Res.string.location_banner_server_error
    LocationBanner.Recovered -> Res.string.location_banner_recovered
}

private fun LocationBanner.color(): Color = when (this) {
    LocationBanner.Recovered -> BannerColors.Success
    LocationBanner.GpsWeak -> BannerColors.Warning
    else -> BannerColors.Error
}

/**
 * A banner that does not block the screen. It is a live region, so a screen reader reads it when it appears: the
 * problems are announced at once (assertive), the green confirmation politely.
 */
@Composable
fun LocationBannerView(banner: LocationBanner, modifier: Modifier = Modifier) {
    // Keep the last text while the banner fades out.
    var shown by remember { mutableStateOf(banner) }
    if (banner != LocationBanner.None) shown = banner
    AnimatedVisibility(visible = banner != LocationBanner.None, modifier = modifier) {
        val resource = shown.text() ?: return@AnimatedVisibility
        Surface(
            color = shown.color(),
            contentColor = BannerColors.OnBanner,
            shape = MaterialTheme.shapes.medium,
            shadowElevation = 4.dp,
            modifier = Modifier.fillMaxWidth().semantics {
                liveRegion = if (shown == LocationBanner.Recovered) LiveRegionMode.Polite else LiveRegionMode.Assertive
            },
        ) {
            Text(
                text = stringResource(resource),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            )
        }
    }
}
