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
    val qrVersion: Long,
    val photoKey: String?,
    val version: Long,
    val nameRo: String = "",
    val descriptionRo: String = "",
    val historyRo: String = "",
    val nameEn: String = "",
    val descriptionEn: String = "",
    val historyEn: String = "",
) {
    val removed: Boolean get() = status == STATUS_REMOVED

    companion object {
        const val STATUS_REMOVED = "removed"
    }
}

/** Reads and updates the local attraction catalogue. */
class AttractionCache(private val database: TravelerDatabase, private val ioDispatcher: CoroutineDispatcher = Dispatchers.Default) {
    private val queries get() = database.attractionQueries

    /** Highest catalogue version stored, 0 when the cache is empty. Send it as "since". */
    fun catalogueVersion(): Long = queries.selectCatalogueVersion().executeAsOneOrNull() ?: 0L

    fun attractions(): List<Attraction> = queries.selectAll().executeAsList()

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
                    )
                }
            }
            queries.saveCatalogueVersion(version)
        }
    }
}
