package ro.upb.traveler.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import ro.upb.traveler.api.TouristApi

/**
 * Photos of the attractions. A photo is downloaded once with the Bearer token (through [TouristApi]) and kept in
 * the local database, under its `photoUrl`. The url carries the version of the photo (`?v=`), so a new photo has
 * a new url, and the photos of removed attractions are deleted with them (see [AttractionCache.replaceAll]).
 */
class PhotoStore(private val api: TouristApi, private val cache: AttractionCache) {
    /** The bytes of the photo at [path]: from the database, or from the backend (and then stored). Null when there is none. */
    suspend fun get(path: String): ByteArray? {
        cache.photo(path)?.let { return it }
        return try {
            api.photo(path)?.also { cache.savePhoto(path, it) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    /** Downloads the photos that are not stored yet, a few at a time. Photos load after the map, not before it. */
    suspend fun prefetch(paths: Collection<String>, parallelism: Int = 3) {
        val missing = paths.toSet() - cache.cachedPhotoUrls()
        val limit = Semaphore(parallelism)
        coroutineScope {
            missing.map { path -> async { limit.withPermit { get(path) } } }.forEach { it.await() }
        }
    }
}
