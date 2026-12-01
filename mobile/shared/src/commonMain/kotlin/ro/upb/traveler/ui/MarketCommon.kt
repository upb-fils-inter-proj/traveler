package ro.upb.traveler.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import ro.upb.traveler.market.LoadError
import ro.upb.traveler.resources.Res
import ro.upb.traveler.resources.market_error_connection
import ro.upb.traveler.resources.market_error_unavailable
import ro.upb.traveler.resources.market_error_unknown
import ro.upb.traveler.resources.points_count
import ro.upb.traveler.resources.try_again

/** The text that tells why a list could not be loaded. */
fun LoadError.message(): StringResource =
    when (this) {
        LoadError.NoConnection -> Res.string.market_error_connection
        LoadError.Unavailable -> Res.string.market_error_unavailable
        LoadError.Unknown -> Res.string.market_error_unknown
    }

/** "120 puncte" / "1 point": the amount with the plural form of the language. */
@Composable
fun pointsText(points: Int): String = pluralStringResource(Res.plurals.points_count, points, points)

/** Centered progress with a label, announced to screen readers. */
@Composable
fun LoadingBlock(label: StringResource, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxWidth().padding(32.dp).semantics { liveRegion = LiveRegionMode.Polite },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        CircularProgressIndicator()
        Text(stringResource(label), style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
    }
}

/** The error of a list that has nothing to show, with the retry button. */
@Composable
fun ErrorBlock(error: LoadError, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxWidth().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            text = stringResource(error.message()),
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        Button(onClick = onRetry) { Text(stringResource(Res.string.try_again)) }
    }
}

/** The empty state of a list: a title and a hint. */
@Composable
fun EmptyBlock(title: StringResource, hint: StringResource, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxWidth().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(title), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Text(stringResource(hint), style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
    }
}

/** A note over the list when a refresh failed and the old data stays. */
@Composable
fun StaleBanner(text: StringResource, modifier: Modifier = Modifier) {
    Text(
        text = stringResource(text),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.error,
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
    )
}

/** The note over data that comes from the phone: where it is from and when it was saved. A live region, so it is read when it appears. */
@Composable
fun SavedDataNote(text: String, modifier: Modifier = Modifier) {
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.medium, modifier = modifier.fillMaxWidth()) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(12.dp).semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}
