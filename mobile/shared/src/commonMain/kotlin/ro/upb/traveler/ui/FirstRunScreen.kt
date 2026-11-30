package ro.upb.traveler.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import ro.upb.traveler.data.FirstRunState
import ro.upb.traveler.resources.Res
import ro.upb.traveler.resources.map_first_run_error
import ro.upb.traveler.resources.map_first_run_message
import ro.upb.traveler.resources.map_first_run_retry
import ro.upb.traveler.resources.map_first_run_title
import kotlin.math.roundToInt

/** The first start after the installation: a progress bar while the attractions and the map of Sinaia are downloaded. */
@Composable
fun FirstRunScreen(state: FirstRunState, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxSize().safeDrawingPadding().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(stringResource(Res.string.map_first_run_title), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
        Spacer(Modifier.height(16.dp))
        if (state is FirstRunState.Failed) {
            Text(stringResource(Res.string.map_first_run_error), style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
            Spacer(Modifier.height(24.dp))
            Button(onClick = onRetry) { Text(stringResource(Res.string.map_first_run_retry)) }
        } else {
            val progress = (state as? FirstRunState.Running)?.progress ?: 0f
            Text(stringResource(Res.string.map_first_run_message), style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
            Spacer(Modifier.height(24.dp))
            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            Text("${(progress * 100).roundToInt()}%", style = MaterialTheme.typography.labelLarge)
        }
    }
}
