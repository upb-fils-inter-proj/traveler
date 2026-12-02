package ro.upb.traveler.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import ro.upb.traveler.api.AttractionDto
import ro.upb.traveler.api.CatalogueResponse
import ro.upb.traveler.api.TouristApi

/** Result of one catalogue sync. */
sealed interface SyncResult {
    /** The answer was 200: the cache now holds [count] attractions. */
    data class Updated(val count: Int) : SyncResult

    /** The answer was 304: the cache is current. */
    data object NotModified : SyncResult

    /** No answer or an error. The cache is unchanged, so the map keeps showing the last catalogue. */
    data class Failed(val cause: Exception) : SyncResult
}

/**
 * The app asks for catalogue changes every 20 seconds while it is open (spec, process P9; US-09: a danger flag must be
 * on every map within 30 s). The request is conditional (the stored `version`), so an unchanged catalogue costs a 304
 * with no body.
 */
const val CATALOGUE_POLL_INTERVAL_MS = 20_000L

/**
 * Keeps the [cache] in step with `GET /attractions`. It sends the stored `version`: 304 keeps the cache, 200
 * replaces it, an error keeps it. The version depends on the language and on the user (it includes the user's
 * claims), so it is only sent when the cache was loaded in the same [language] for the same [userId]; if the
 * user is another one, the cache is emptied first, because it holds the claims of somebody else.
 */
class CatalogueSync(
    private val api: TouristApi,
    private val cache: AttractionCache,
    private val userId: String,
    private val language: () -> String,
) {
    suspend fun sync(): SyncResult {
        val lang = language()
        val state = cache.catalogueState()
        if (state != null && state.userId != userId) cache.clear()
        val known = cache.catalogueState()?.takeIf { it.userId == userId && it.lang == lang }
        return try {
            when (val response = api.catalogue(lang, known?.version)) {
                CatalogueResponse.NotModified -> SyncResult.NotModified
                is CatalogueResponse.Updated -> {
                    val items = response.catalogue.attractions.map { it.toCached(lang) }
                    cache.replaceAll(response.catalogue.version, lang, userId, items)
                    SyncResult.Updated(items.size)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            SyncResult.Failed(e)
        }
    }

    /** Syncs now, then every [intervalMs]. Runs until it is cancelled (when the app goes to the background). */
    suspend fun pollForever(intervalMs: Long = CATALOGUE_POLL_INTERVAL_MS, onResult: (SyncResult) -> Unit = {}): Nothing =
        pollEvery(intervalMs) { onResult(sync()) }
}

/** Runs [action] now and then every [intervalMs] until the coroutine is cancelled. */
suspend fun pollEvery(intervalMs: Long, action: suspend () -> Unit): Nothing {
    while (true) {
        action()
        delay(intervalMs)
    }
}

internal fun AttractionDto.toCached(lang: String): CachedAttraction {
    val english = lang == "en"
    return CachedAttraction(
        id = id,
        status = status,
        latitude = location.lat,
        longitude = location.lon,
        pointValue = pointValue,
        visitMinutes = visitMinutes,
        dangerRadiusM = dangerRadiusM,
        dangerFlag = dangerFlag,
        dangerMessage = dangerMessage,
        photoKey = photoUrl,
        nameRo = if (english) "" else name,
        descriptionRo = if (english) "" else description,
        historyRo = if (english) "" else history,
        nameEn = if (english) name else "",
        descriptionEn = if (english) description else "",
        historyEn = if (english) history else "",
        claimed = claimed,
    )
}
