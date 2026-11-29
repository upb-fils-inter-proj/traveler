package ro.upb.traveler.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import ro.upb.traveler.resources.Res
import ro.upb.traveler.resources.map_scan_button

/** First screen of the app. The map itself is added in the next step; the camera button floats over it. */
@Composable
fun MapScreen(onScanClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(modifier = modifier.fillMaxSize()) {
        FloatingActionButton(
            onClick = onScanClick,
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
        ) {
            Icon(imageVector = CameraIcon, contentDescription = stringResource(Res.string.map_scan_button))
        }
    }
}
