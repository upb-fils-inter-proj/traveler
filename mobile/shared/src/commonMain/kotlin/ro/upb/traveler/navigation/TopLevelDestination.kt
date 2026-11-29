package ro.upb.traveler.navigation

import org.jetbrains.compose.resources.StringResource
import ro.upb.traveler.resources.Res
import ro.upb.traveler.resources.nav_map
import ro.upb.traveler.resources.nav_marketplace
import ro.upb.traveler.resources.nav_profile
import ro.upb.traveler.resources.nav_vouchers

/** Route of the QR scan screen, opened from the floating camera button on the map. */
const val SCAN_ROUTE = "scan"

/** Name of the optional argument of the scan screen: the attraction that the check-in shortcut preselects. */
const val SCAN_ATTRACTION_ARG = "attractionId"

/** The route pattern of the scan screen with its optional argument. */
const val SCAN_ROUTE_PATTERN = "$SCAN_ROUTE?$SCAN_ATTRACTION_ARG={$SCAN_ATTRACTION_ARG}"

/** The route that opens the scan screen, with [attractionId] preselected when it is not null (the ids are UUIDs, safe in a route). */
fun scanRoute(attractionId: String? = null): String =
    if (attractionId == null) SCAN_ROUTE else "$SCAN_ROUTE?$SCAN_ATTRACTION_ARG=$attractionId"

/**
 * Route of the "Complete your profile" screen, where a new account lands after the first sign-in
 * (`profileComplete=false`). It is a placeholder: the profile form is built in US-02.4, which replaces
 * the content of the screen and keeps this route.
 */
const val COMPLETE_PROFILE_ROUTE = "complete-profile"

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
