package ro.upb.traveler.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.maplibre.compose.expressions.dsl.asString
import org.maplibre.compose.expressions.dsl.case
import org.maplibre.compose.expressions.dsl.const
import org.maplibre.compose.expressions.dsl.feature
import org.maplibre.compose.expressions.dsl.format
import org.maplibre.compose.expressions.dsl.span
import org.maplibre.compose.expressions.dsl.switch
import org.maplibre.compose.layers.CircleLayer
import org.maplibre.compose.layers.LineLayer
import org.maplibre.compose.layers.SymbolLayer
import org.maplibre.compose.sources.GeoJsonData
import org.maplibre.compose.sources.rememberGeoJsonSource
import ro.upb.traveler.map.GeoPoint
import ro.upb.traveler.map.PROP_LABEL
import ro.upb.traveler.map.PROP_STOP_STATE
import ro.upb.traveler.map.RouteGeoJson
import ro.upb.traveler.map.STOP_CLAIMED
import ro.upb.traveler.route.ActiveRoute

/** Colours of the route. The line and the badges of the stops still to visit share one colour, visited stops are green. */
object RouteColors {
    val Line = Color(0xFF6550A3)
    val Casing = Color(0xFFFFFFFF)
    val Claimed = Color(0xFF1F7A4D)
    val BadgeText = Color(0xFFFFFFFF)
}

/** The font of the style of the map that has the digits of the badges (the glyphs come with the style). */
private val BADGE_FONT = listOf("Noto Sans Bold")

/**
 * The line of the route: the position of the user, then stop 1 to n, in order (no navigation along streets). Put it
 * below the markers. Draws nothing without a route.
 */
@Composable
fun RouteLineLayer(route: ActiveRoute?, userPosition: GeoPoint?) {
    val source = rememberGeoJsonSource(GeoJsonData.JsonString(RouteGeoJson.line(userPosition, route?.stops.orEmpty())))
    LineLayer(id = "route-line-casing", source = source, color = const(RouteColors.Casing), width = const(8.dp), opacity = const(0.9f))
    LineLayer(id = "route-line", source = source, color = const(RouteColors.Line), width = const(4.dp))
}

/** The numbered badges of the stops, above the markers. A visited stop is green. Draws nothing without a route. */
@Composable
fun RouteBadgeLayers(route: ActiveRoute?) {
    val source = rememberGeoJsonSource(GeoJsonData.JsonString(RouteGeoJson.badges(route?.stops.orEmpty())))
    CircleLayer(
        id = "route-badges",
        source = source,
        color = switch(
            feature[PROP_STOP_STATE].asString(),
            listOf(case(STOP_CLAIMED, const(RouteColors.Claimed))),
            const(RouteColors.Line),
        ),
        radius = const(13.dp),
        strokeColor = const(RouteColors.Casing),
        strokeWidth = const(2.dp),
    )
    SymbolLayer(
        id = "route-badge-numbers",
        source = source,
        textField = format(span(feature[PROP_LABEL].asString())),
        textFont = const(BADGE_FONT),
        textSize = const(14.sp),
        textColor = const(RouteColors.BadgeText),
        textAllowOverlap = const(true),
        textIgnorePlacement = const(true),
    )
}
