package ro.upb.traveler.navigation

import org.jetbrains.compose.resources.StringResource
import ro.upb.traveler.resources.Res
import ro.upb.traveler.resources.nav_map
import ro.upb.traveler.resources.nav_marketplace
import ro.upb.traveler.resources.nav_profile
import ro.upb.traveler.resources.nav_vouchers

/** Route of the QR scan screen, opened from the floating camera button on the map. */
const val SCAN_ROUTE = "scan"

/** The four screens of the bottom bar, in display order. The map comes first and is the start screen. */
enum class TopLevelDestination(val route: String, val label: StringResource) {
    Map("map", Res.string.nav_map),
    Marketplace("marketplace", Res.string.nav_marketplace),
    Vouchers("vouchers", Res.string.nav_vouchers),
    Profile("profile", Res.string.nav_profile),
    ;

    companion object {
        val start: TopLevelDestination = Map
    }
}
