package ro.upb.traveler.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.jsonPrimitive
import org.maplibre.compose.expressions.dsl.asString
import org.maplibre.compose.expressions.dsl.case
import org.maplibre.compose.expressions.dsl.const
import org.maplibre.compose.expressions.dsl.feature
import org.maplibre.compose.expressions.dsl.switch
import org.maplibre.compose.interaction.ClickResult
import org.maplibre.compose.layers.CircleLayer
import org.maplibre.compose.layers.FillLayer
import org.maplibre.compose.layers.LineLayer
import org.maplibre.compose.sources.GeoJsonData
import org.maplibre.compose.sources.rememberGeoJsonSource
import ro.upb.traveler.map.MapAttraction
import ro.upb.traveler.map.MapGeoJson
import ro.upb.traveler.map.MarkerKind
import ro.upb.traveler.map.PROP_ID
import ro.upb.traveler.map.PROP_KIND
import ro.upb.traveler.map.GeoPoint

/** Colours of the markers. Unclaimed places are hollow rings, the others are solid, so the kinds differ by more than colour. */
object MapColors {
    val Unclaimed = Color(0xFF3F3170)
    val Claimed = Color(0xFF1F7A4D)
    val Closed = Color(0xFF757575)
    val Danger = Color(0xFFB3261E)
    val Highlighted = Color(0xFFA85A00)
    val White = Color(0xFFFFFFFF)

    fun of(kind: MarkerKind): Color = when (kind) {
        MarkerKind.Unclaimed -> Unclaimed
        MarkerKind.Claimed -> Claimed
        MarkerKind.Closed -> Closed
        MarkerKind.Dangerous -> Danger
        MarkerKind.Highlighted -> Highlighted
    }
}

/**
 * The layers of the map, in drawing order: the red danger areas, the halo of the highlighted attraction, the
 * markers, and the position of the user (a point in the accent colour of the app).
 */
@Composable
fun AttractionLayers(
    attractions: List<MapAttraction>,
    highlightedId: String?,
    userPosition: GeoPoint?,
    accent: Color,
    userDimmed: Boolean = false,
    onMarkerClick: (String) -> Unit,
) {
    val dangerSource = rememberGeoJsonSource(GeoJsonData.JsonString(MapGeoJson.dangerAreas(attractions)))
    val markerSource = rememberGeoJsonSource(GeoJsonData.JsonString(MapGeoJson.markers(attractions, highlightedId)))
    val haloSource = rememberGeoJsonSource(GeoJsonData.JsonString(MapGeoJson.halo(attractions, highlightedId)))
    val userSource = rememberGeoJsonSource(GeoJsonData.JsonString(MapGeoJson.user(userPosition)))

    FillLayer(id = "danger-fill", source = dangerSource, color = const(MapColors.Danger), opacity = const(0.25f))
    LineLayer(id = "danger-line", source = dangerSource, color = const(MapColors.Danger), width = const(2.dp))

    val kind = feature[PROP_KIND].asString()
    CircleLayer(
        id = "highlight-halo",
        source = haloSource,
        color = const(MapColors.Highlighted),
        opacity = const(0.3f),
        radius = const(26.dp),
    )
    CircleLayer(
        id = "markers",
        source = markerSource,
        color = switch(
            kind,
            MarkerKind.entries.map { case(MapGeoJson.kindName(it), const(if (it == MarkerKind.Unclaimed) MapColors.White else MapColors.of(it))) },
            const(MapColors.White),
        ),
        radius = switch(
            kind,
            listOf(case(MapGeoJson.kindName(MarkerKind.Highlighted), const(14.dp))),
            const(9.dp),
        ),
        strokeColor = switch(
            kind,
            MarkerKind.entries.map { case(MapGeoJson.kindName(it), const(if (it == MarkerKind.Unclaimed) MapColors.Unclaimed else MapColors.White)) },
            const(MapColors.White),
        ),
        strokeWidth = const(3.dp),
        onClick = { features ->
            val id = features.firstOrNull()?.properties?.get(PROP_ID)?.jsonPrimitive?.content
            if (id != null) {
                onMarkerClick(id)
                ClickResult.Consume
            } else {
                ClickResult.Pass
            }
        },
    )

    // The last known position (GPS lost or weak) is drawn dimmed: no halo, a faded dot with a grey rim.
    if (userDimmed) {
        CircleLayer(
            id = "user-dot-dimmed",
            source = userSource,
            color = const(accent.copy(alpha = 0.4f)),
            radius = const(7.dp),
            strokeColor = const(MapColors.Closed),
            strokeWidth = const(2.dp),
        )
    } else {
        CircleLayer(id = "user-halo", source = userSource, color = const(accent), opacity = const(0.25f), radius = const(16.dp))
        CircleLayer(id = "user-dot", source = userSource, color = const(accent), radius = const(7.dp), strokeColor = const(MapColors.White), strokeWidth = const(2.dp))
    }
}
