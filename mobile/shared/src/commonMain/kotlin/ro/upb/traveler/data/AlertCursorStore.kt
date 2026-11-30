package ro.upb.traveler.data

import ro.upb.traveler.alerts.AlertCursor
import ro.upb.traveler.db.TravelerDatabase

/** The `since` of the alert poll in the local database. The value of another user is never returned. */
class AlertCursorStore(private val database: TravelerDatabase) : AlertCursor {
    private val queries get() = database.alertQueries

    override fun load(userId: String): String? =
        queries.selectCursor().executeAsOneOrNull()?.takeIf { it.user_id == userId }?.since

    override fun save(userId: String, since: String) {
        queries.saveCursor(userId, since)
    }

    override fun clear() {
        queries.deleteCursor()
    }
}
