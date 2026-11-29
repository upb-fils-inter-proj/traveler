package ro.upb.traveler.data

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import ro.upb.traveler.db.Attraction
import ro.upb.traveler.db.TravelerDatabase

/** Fields of InternalAttraction (tourist backend) that the app stores. */
data class CachedAttraction(
    val id: String,
    val status: String,
    val latitude: Double,
    val longitude: Double,
    val pointValue: Long,
    val visitMinutes: Long,
    val dangerRadiusM: Long,
    val dangerFlag: Boolean,
    val dangerMessage: String?,
    val qrVersion: Long = 0,
    val photoKey: String? = null,
    val version: Long = 0,
    val nameRo: String = "",
    val descriptionRo: String = "",
    val historyRo: String = "",
    val nameEn: String = "",
    val descriptionEn: String = "",
    val historyEn: String = "",
    /** True when the signed-in user has already checked in here. */
    val claimed: Boolean = false,
) {
    val removed: Boolean get() = status == STATUS_REMOVED

    companion object {
        const val STATUS_REMOVED = "removed"
    }
}

/** What the cache knows about its content: the version, and the language and the user it was loaded for. */
data class CatalogueState(val version: Long, val lang: String?, val userId: String?)

/** Reads and updates the local attraction catalogue. */
class AttractionCache(private val database: TravelerDatabase, private val ioDispatcher: CoroutineDispatcher = Dispatchers.Default) {
    private val queries get() = database.attractionQueries

    /** Highest catalogue version stored, 0 when the cache is empty. Send it as "since". */
    fun catalogueVersion(): Long = queries.selectCatalogueVersion().executeAsOneOrNull() ?: 0L

    /** The state of the last full sync, or null for a cache that was never filled. */
    fun catalogueState(): CatalogueState? =
        queries.selectCatalogueState { version, lang, userId -> CatalogueState(version, lang, userId) }.executeAsOneOrNull()

    fun attractions(): List<Attraction> = queries.selectAll().executeAsList()

    fun attraction(id: String): Attraction? = queries.selectById(id).executeAsOneOrNull()

    fun isEmpty(): Boolean = queries.countAttractions().executeAsOne() == 0L

    fun observeAttractions(): Flow<List<Attraction>> = queries.selectAll().asFlow().mapToList(ioDispatcher)

    /**
     * Applies one answer of the catalogue endpoint in a single transaction: removed attractions
     * are deleted, the others are inserted or replaced, and the version is stored.
     */
    fun apply(version: Long, changes: List<CachedAttraction>) {
        database.transaction {
            changes.forEach { item ->
                if (item.removed) {
                    queries.deleteById(item.id)
                } else {
                    queries.upsert(
                        id = item.id,
                        status = item.status,
                        latitude = item.latitude,
                        longitude = item.longitude,
                        point_value = item.pointValue,
                        visit_minutes = item.visitMinutes,
                        danger_radius_m = item.dangerRadiusM,
                        danger_flag = item.dangerFlag,
                        danger_message = item.dangerMessage,
                        qr_version = item.qrVersion,
                        photo_key = item.photoKey,
                        version = item.version,
                        name_ro = item.nameRo,
                        description_ro = item.descriptionRo,
                        history_ro = item.historyRo,
                        name_en = item.nameEn,
                        description_en = item.descriptionEn,
                        history_en = item.historyEn,
                        claimed = item.claimed,
                    )
                }
            }
            queries.ensureCatalogueState()
            queries.saveCatalogueVersion(version)
        }
    }

    /**
     * Applies a full answer of `GET /attractions` (HTTP 200): the cache then holds exactly [items], and
     * remembers that it was loaded in [lang] for [userId]. Attractions that are not in the answer were
     * removed, and so are their photos.
     */
    fun replaceAll(version: Long, lang: String, userId: String?, items: List<CachedAttraction>) {
        database.transaction {
            queries.deleteAll()
            apply(version, items)
            queries.saveCatalogueOwner(lang, userId)
            queries.deleteUnusedPhotos()
        }
    }

    /**
     * Marks the attraction as claimed by the user, right after a check-in, so that the marker turns green at once
     * ([observeAttractions] emits). The next catalogue sync confirms it with the version that includes the claim.
     * An id that is not in the cache changes nothing.
     */
    fun markClaimed(id: String) = queries.markClaimed(id)

    /** The cached bytes of the photo at [url] (the `photo_key` of an attraction), or null. */
    fun photo(url: String): ByteArray? = queries.selectPhoto(url).executeAsOneOrNull()

    fun savePhoto(url: String, bytes: ByteArray) = queries.insertPhoto(url, bytes)

    fun cachedPhotoUrls(): Set<String> = queries.selectCachedPhotoUrls().executeAsList().toSet()

    /** Empties the cache: the user changed, or signed out. */
    fun clear() {
        database.transaction {
            queries.deleteAll()
            queries.deleteAllPhotos()
            queries.deleteCatalogueState()
        }
    }
}
