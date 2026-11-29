package ro.upb.traveler.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import org.maplibre.compose.camera.CameraPosition
import org.maplibre.compose.map.MaplibreMap
import org.maplibre.compose.map.rememberMapState
import org.maplibre.compose.style.BaseStyle
import org.maplibre.spatialk.geojson.Position
import ro.upb.traveler.map.MapConfig
import ro.upb.traveler.resources.Res
import ro.upb.traveler.resources.map_attribution
import ro.upb.traveler.resources.map_scan_button

/** First screen of the app: the map of Sinaia with the floating camera button. */
@Composable
fun MapScreen(onScanClick: () -> Unit, modifier: Modifier = Modifier) {
    val mapState =
        rememberMapState(
            baseStyle = BaseStyle.Uri(MapConfig.styleUrl),
            initialCameraPosition =
                CameraPosition(
                    center = Position(latitude = MapConfig.SINAIA_LATITUDE, longitude = MapConfig.SINAIA_LONGITUDE),
                    zoom = MapConfig.INITIAL_ZOOM,
                ),
        )
    Box(modifier = modifier.fillMaxSize()) {
        // The default overlay of the map also shows the attribution button of the style.
        MaplibreMap(state = mapState, modifier = Modifier.fillMaxSize())

        // OpenStreetMap data is licensed under the ODbL, which asks for a visible credit.
        Surface(
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.8f),
            shape = MaterialTheme.shapes.small,
            modifier = Modifier.align(Alignment.TopStart).padding(8.dp),
        ) {
            Text(
                text = stringResource(Res.string.map_attribution),
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }

        FloatingActionButton(
            onClick = onScanClick,
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
        ) {
            Icon(imageVector = CameraIcon, contentDescription = stringResource(Res.string.map_scan_button))
        }
    }
}
