package ro.upb.traveler.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.decodeToImageBitmap
import org.jetbrains.compose.resources.stringResource
import ro.upb.traveler.data.PhotoStore
import ro.upb.traveler.map.DistanceFormat
import ro.upb.traveler.map.MapAttraction
import ro.upb.traveler.resources.Res
import ro.upb.traveler.resources.card_checkin
import ro.upb.traveler.resources.feature_checkin_unavailable
import ro.upb.traveler.resources.card_close
import ro.upb.traveler.resources.card_closed
import ro.upb.traveler.resources.card_danger_title
import ro.upb.traveler.resources.card_distance
import ro.upb.traveler.resources.card_distance_unknown
import ro.upb.traveler.resources.card_photo_description
import ro.upb.traveler.resources.card_points
import ro.upb.traveler.resources.card_visited

/**
 * The card of an attraction: photo, name, description, points and distance. The text, the points and the distance
 * come from the local cache and the position of the phone, so the card opens at once; the photo comes from the
 * disk, or from the backend the first time.
 */
@Composable
fun AttractionCard(
    attraction: MapAttraction,
    distanceM: Double?,
    lang: String,
    photos: PhotoStore,
    canCheckIn: Boolean,
    onCheckIn: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    checkInAvailable: Boolean = true,
) {
    Card(modifier = modifier.fillMaxWidth()) {
        Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
            AttractionPhoto(attraction, photos, Modifier.fillMaxWidth().height(160.dp))
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(attraction.name, style = MaterialTheme.typography.titleLarge)
                if (attraction.dangerFlag) DangerWarning(attraction.dangerMessage)
                if (attraction.description.isNotBlank()) Text(attraction.description, style = MaterialTheme.typography.bodyMedium)
                Text(stringResource(Res.string.card_points, attraction.pointValue), style = MaterialTheme.typography.labelLarge)
                Text(
                    text = if (distanceM != null) {
                        stringResource(Res.string.card_distance, DistanceFormat.format(distanceM, lang))
                    } else {
                        stringResource(Res.string.card_distance_unknown)
                    },
                    style = MaterialTheme.typography.labelLarge,
                )
                if (attraction.claimed) Text(stringResource(Res.string.card_visited), style = MaterialTheme.typography.labelLarge, color = MapColors.Claimed)
                if (!attraction.open) Text(stringResource(Res.string.card_closed), style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), modifier = Modifier.fillMaxWidth()) {
                    TextButton(onClick = onClose) { Text(stringResource(Res.string.card_close)) }
                    if (canCheckIn && checkInAvailable) Button(onClick = onCheckIn) { Text(stringResource(Res.string.card_checkin)) }
                }
                // The close button stays; the check-in is explained instead of offered while the feature is off.
                if (canCheckIn && !checkInAvailable) UnavailableButton(stringResource(Res.string.feature_checkin_unavailable))
            }
        }
    }
}

/** The warning of a dangerous attraction: a red box with the message of the administrators. */
@Composable
private fun DangerWarning(message: String?) {
    Card(colors = CardDefaults.cardColors(containerColor = MapColors.Danger), modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(stringResource(Res.string.card_danger_title), style = MaterialTheme.typography.titleSmall, color = MapColors.White)
            if (!message.isNullOrBlank()) Text(message, style = MaterialTheme.typography.bodyMedium, color = MapColors.White)
        }
    }
}

@Composable
private fun AttractionPhoto(attraction: MapAttraction, photos: PhotoStore, modifier: Modifier) {
    val path = attraction.photoPath ?: return
    val image by produceState<ImageBitmap?>(initialValue = null, path) {
        value = withContext(Dispatchers.Default) {
            try {
                photos.get(path)?.decodeToImageBitmap()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
        }
    }
    Box(modifier = modifier.clip(MaterialTheme.shapes.medium).background(MaterialTheme.colorScheme.surfaceVariant)) {
        image?.let {
            Image(
                bitmap = it,
                contentDescription = stringResource(Res.string.card_photo_description, attraction.name),
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize(),
            )
        }
    }
}
