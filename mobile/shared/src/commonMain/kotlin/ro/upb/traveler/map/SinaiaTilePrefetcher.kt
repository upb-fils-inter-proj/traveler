package ro.upb.traveler.map

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.transformWhile
import org.maplibre.compose.map.DefaultMapRuntime
import org.maplibre.compose.offline.DownloadProgress
import org.maplibre.compose.offline.DownloadStatus
import org.maplibre.compose.offline.OfflinePackDefinition
import org.maplibre.compose.offline.OfflineStorageState
import org.maplibre.compose.offline.offlineStorage
import org.maplibre.spatialk.geojson.BoundingBox
import org.maplibre.spatialk.geojson.Position
import ro.upb.traveler.data.TilePrefetcher

/** The download of the offline pack did not work (error of the map engine, or too many tiles). */
class TileDownloadException(message: String) : Exception(message)

/**
 * Downloads the tiles of central Sinaia with the offline pack API of MapLibre Native, through MapLibre Compose
 * ([org.maplibre.compose.offline.OfflineStorage] of the default map runtime, the same one that the map uses). The
 * pack holds the style, the sprites, the fonts and the vector tiles for zoom 10 to 15 of [SINAIA_CENTER_BOUNDS],
 * which is a few megabytes. It is created once; the next start finds it and goes on if it was not finished.
 * Tiles that the user sees outside the pack are cached by the ambient cache of MapLibre.
 */
class SinaiaTilePrefetcher(private val styleUrl: String = MapConfig.styleUrl) : TilePrefetcher {
    private val definition = OfflinePackDefinition.TilePyramid(
        styleUrl = styleUrl,
        bounds = SINAIA_CENTER_BOUNDS,
        pixelRatio = PIXEL_RATIO,
        minZoom = MIN_ZOOM,
        maxZoom = MAX_ZOOM,
    )

    override fun prefetch(): Flow<Float> = flow {
        val storage = DefaultMapRuntime.instance.offlineStorage
        val ready = storage.state.first { it is OfflineStorageState.Ready || it is OfflineStorageState.Failed }
        val packs = (ready as? OfflineStorageState.Ready)?.packs ?: throw TileDownloadException("The offline storage is not available")
        val pack = packs.firstOrNull { it.definition == definition } ?: storage.create(definition)
        storage.resume(pack)
        emitAll(
            pack.downloadProgress.transformWhile { progress ->
                when (progress) {
                    is DownloadProgress.Healthy -> {
                        emit(fraction(progress))
                        progress.status != DownloadStatus.Complete
                    }
                    is DownloadProgress.Error -> throw TileDownloadException(progress.message)
                    is DownloadProgress.TileLimitExceeded -> throw TileDownloadException("More than ${progress.limit} tiles")
                    else -> true
                }
            },
        )
    }

    private fun fraction(progress: DownloadProgress.Healthy): Float {
        if (progress.status == DownloadStatus.Complete) return 1f
        val required = progress.requiredResourceCount
        if (required <= 0) return 0f
        return (progress.completedResourceCount.toFloat() / required).coerceIn(0f, 0.99f)
    }

    companion object {
        /** Central Sinaia: Peleș Castle, the monastery, the casino, the railway station and the park, with some margin. */
        val SINAIA_CENTER_BOUNDS = BoundingBox(
            southwest = Position(longitude = 25.525, latitude = 45.335),
            northeast = Position(longitude = 25.570, latitude = 45.370),
        )
        const val PIXEL_RATIO = 2f
        const val MIN_ZOOM = 10.0
        const val MAX_ZOOM = 15.0
    }
}
