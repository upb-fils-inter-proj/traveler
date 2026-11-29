package ro.upb.traveler.map

import androidx.compose.ui.text.intl.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import ro.upb.traveler.api.TouristApi
import ro.upb.traveler.data.AttractionCache
import ro.upb.traveler.data.CatalogueSync
import ro.upb.traveler.data.DatabaseDriverFactory
import ro.upb.traveler.data.FirstRunCoordinator
import ro.upb.traveler.data.PhotoStore
import ro.upb.traveler.data.SyncResult
import ro.upb.traveler.data.TilePrefetcher
import ro.upb.traveler.data.createDatabase
import ro.upb.traveler.db.TravelerDatabase
import ro.upb.traveler.location.LocationTracker

/** What each platform gives to the map: the SQLite driver and the position of the phone. */
class MapPlatform(
    val databaseDriverFactory: DatabaseDriverFactory,
    val locationTracker: LocationTracker,
) {
    /** One database for the whole process. */
    val database: TravelerDatabase by lazy { createDatabase(databaseDriverFactory) }
}

/** `ro` or `en`: the language of the texts of the catalogue. Romanian is the default, as in the resources. */
fun apiLanguage(): String = if (Locale.current.language == "en") "en" else "ro"

/**
 * Everything the map screen needs for one signed-in user: the cache of the catalogue, the sync, the photos, the
 * first-run flow and the proximity monitor. The screen only reads from it.
 */
class MapModule(
    api: TouristApi,
    platform: MapPlatform,
    userId: String,
    scope: CoroutineScope,
    tiles: TilePrefetcher? = SinaiaTilePrefetcher(),
    language: () -> String = ::apiLanguage,
) {
    val cache = AttractionCache(platform.database)
    val tracker: LocationTracker = platform.locationTracker
    val photos = PhotoStore(api, cache)
    val proximity = ProximityMonitor()

    private val sync = CatalogueSync(api, cache, userId, language)

    /** True when the app starts without a catalogue of this user (first start, or another user signed in): the progress screen comes first. */
    val firstRunNeeded: Boolean = FirstRunCoordinator.isNeeded(cache, userId)

    val firstRun = FirstRunCoordinator(scope, sync = { sync.sync() }, tiles = tiles)

    /**
     * Asks for catalogue changes every minute until it is cancelled (the screen runs it only while the app is in
     * the foreground, and again from the start when it comes back). New photos are downloaded after each change.
     */
    suspend fun pollCatalogue(): Nothing = coroutineScope {
        launch { prefetchPhotos() }
        sync.pollForever { result -> if (result is SyncResult.Updated) launch { prefetchPhotos() } }
    }

    private suspend fun prefetchPhotos() = photos.prefetch(cache.attractions().mapNotNull { it.photo_key })
}
